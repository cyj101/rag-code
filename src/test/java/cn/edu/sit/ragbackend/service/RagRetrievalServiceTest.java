package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.config.RrfProperties;
import cn.edu.sit.ragbackend.config.RerankProperties;
import cn.edu.sit.ragbackend.entity.SearchResult;
import cn.edu.sit.ragbackend.repository.FileUploadRepository;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RagRetrievalServiceTest {

    @Mock
    private RagQueryPlanner queryPlanner;
    @Mock
    private ElasticsearchChannelSearchService channelSearchService;
    @Mock
    private RrfFusionService fusionService;
    @Mock
    private SearchAccessResolver accessResolver;
    @Mock
    private FileUploadRepository fileUploadRepository;
    @Mock
    private RerankService rerankService;

    private RagRetrievalService service;
    private RerankProperties rerankProperties;

    @BeforeEach
    void setUp() {
        RrfProperties properties = new RrfProperties();
        properties.setChannelCandidateK(40);
        rerankProperties = new RerankProperties();
        service = new RagRetrievalService(
                queryPlanner, channelSearchService, fusionService,
                accessResolver, fileUploadRepository, properties,
                rerankService, rerankProperties
        );
    }

    @Test
    void noHistoryRunsOnlyOriginalVariantThroughIndependentChannels() {
        RagQueryPlanner.QueryPlan plan = plan(
                variant(RagQueryPlanner.ORIGINAL, "原问题", 1),
                variant(RagQueryPlanner.KEYWORDS, "关键词", 2)
        );
        SearchAccessResolver.SearchAccess access = access();
        List<ElasticsearchChannelSearchService.ChannelResult> channels = List.of(
                channel("ORIGINAL_KNN", ElasticsearchChannelSearchService.KNN, result(1)),
                channel("ORIGINAL_BM25", ElasticsearchChannelSearchService.BM25, result(1))
        );
        RrfFusionService.RrfOutcome fused = new RrfFusionService.RrfOutcome(
                List.of(result(1)),
                new RrfFusionService.RrfStats(1, 0, 1, 60, 3, 0, 0, Map.of("ORIGINAL_KNN", 1))
        );
        when(queryPlanner.plan("原问题", List.of(), "system-eval")).thenReturn(plan);
        when(accessResolver.resolve("7")).thenReturn(access);
        when(channelSearchService.search(anyList(), eq(access), eq("system-eval"), eq(40)))
                .thenReturn(channels);
        when(fusionService.fuse(channels, 1)).thenReturn(fused);

        RagRetrievalService.RetrievalOutcome outcome =
                service.retrieve("原问题", List.of(), "7", "system-eval", 1);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RagQueryPlanner.QueryVariant>> variants =
                ArgumentCaptor.forClass(List.class);
        verify(channelSearchService).search(variants.capture(), eq(access), eq("system-eval"), eq(40));
        assertEquals(1, variants.getValue().size());
        assertEquals(RagQueryPlanner.ORIGINAL, variants.getValue().get(0).type());
        assertEquals(1, outcome.results().size());
    }

    @Test
    void historyRunsAllDeduplicatedVariantsAndResolvesPermissionOnce() {
        List<Map<String, String>> history = List.of(
                Map.of("role", "user", "content", "上一轮问题")
        );
        RagQueryPlanner.QueryPlan plan = plan(
                variant(RagQueryPlanner.ORIGINAL, "它呢？", 1),
                variant(RagQueryPlanner.REWRITE, "完整问题", 2),
                variant(RagQueryPlanner.KEYWORDS, "完整 问题", 3)
        );
        SearchAccessResolver.SearchAccess access = access();
        when(queryPlanner.plan("它呢？", history, "system-eval")).thenReturn(plan);
        when(accessResolver.resolve("7")).thenReturn(access);
        when(channelSearchService.search(anyList(), eq(access), eq("system-eval"), eq(40)))
                .thenReturn(List.of());
        when(fusionService.fuse(List.of(), 5)).thenReturn(new RrfFusionService.RrfOutcome(
                List.of(),
                new RrfFusionService.RrfStats(0, 0, 0, 60, 3, 0, 0, Map.of())
        ));

        service.retrieve("它呢？", history, "7", "system-eval", 5);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RagQueryPlanner.QueryVariant>> variants =
                ArgumentCaptor.forClass(List.class);
        verify(channelSearchService).search(variants.capture(), eq(access), eq("system-eval"), eq(40));
        assertEquals(3, variants.getValue().size());
    }

    @Test
    void permissionResolutionFailureFailsClosedWithoutCallingChannels() {
        when(queryPlanner.plan("q", List.of(), "system-eval")).thenReturn(plan(
                variant(RagQueryPlanner.ORIGINAL, "q", 1)
        ));
        when(accessResolver.resolve("7")).thenThrow(new RuntimeException("user missing"));

        RagRetrievalService.RetrievalOutcome outcome =
                service.retrieve("q", List.of(), "7", "system-eval", 5);

        assertTrue(outcome.results().isEmpty());
        assertEquals("PERMISSION_RESOLUTION_FAILED", outcome.error());
        verify(channelSearchService, never()).search(anyList(), any(), any(), anyInt());
    }

    @Test
    void enabledRerankUsesRewriteQueryAndWiderRrfCandidatePool() {
        rerankProperties.setEnabled(true);
        rerankProperties.setCandidateCount(20);
        rerankProperties.setCandidateFusionDepth(20);
        List<Map<String, String>> history = List.of(
                Map.of("role", "user", "content", "上一轮问题")
        );
        RagQueryPlanner.QueryPlan plan = plan(
                variant(RagQueryPlanner.ORIGINAL, "它呢？", 1),
                variant(RagQueryPlanner.REWRITE, "完整问题", 2)
        );
        SearchAccessResolver.SearchAccess access = access();
        List<ElasticsearchChannelSearchService.ChannelResult> channels = List.of(
                channel("ORIGINAL_KNN", ElasticsearchChannelSearchService.KNN, result(1))
        );
        RrfFusionService.RrfOutcome pooled = new RrfFusionService.RrfOutcome(
                List.of(result(1)),
                new RrfFusionService.RrfStats(1, 0, 1, 60, 20, 0, 0, Map.of())
        );
        RerankService.RerankTrace trace = new RerankService.RerankTrace(
                true, "qwen3.7-text-rerank", 1, 1, 20L, false, null,
                List.of(new RerankService.RerankItem(1, 1, 1, "parent-1", 0.9))
        );
        when(queryPlanner.plan("它呢？", history, "system-eval")).thenReturn(plan);
        when(accessResolver.resolve("7")).thenReturn(access);
        when(channelSearchService.search(anyList(), eq(access), eq("system-eval"), eq(40)))
                .thenReturn(channels);
        when(fusionService.fuse(channels, 20, 20)).thenReturn(pooled);
        when(rerankService.rerank("完整问题", pooled.results(), 1))
                .thenReturn(new RerankService.RerankOutcome(pooled.results(), trace));

        RagRetrievalService.RetrievalOutcome outcome =
                service.retrieve("它呢？", history, "7", "system-eval", 1);

        assertEquals(trace, outcome.rerankTrace());
        verify(fusionService).fuse(channels, 20, 20);
        verify(rerankService).rerank("完整问题", pooled.results(), 1);
    }

    private SearchAccessResolver.SearchAccess access() {
        return new SearchAccessResolver.SearchAccess(
                "7",
                List.of("org"),
                Query.of(q -> q.term(t -> t.field("userId").value("7"))),
                false
        );
    }

    private RagQueryPlanner.QueryPlan plan(RagQueryPlanner.QueryVariant... variants) {
        return new RagQueryPlanner.QueryPlan(
                List.of(variants), false, false, null, 0L, 0, 0, 0
        );
    }

    private RagQueryPlanner.QueryVariant variant(String type, String query, int priority) {
        return new RagQueryPlanner.QueryVariant(type, query, priority);
    }

    private ElasticsearchChannelSearchService.ChannelResult channel(
            String id,
            String modality,
            SearchResult result
    ) {
        return new ElasticsearchChannelSearchService.ChannelResult(
                id,
                RagQueryPlanner.ORIGINAL,
                modality,
                "q",
                List.of(result),
                1L,
                false,
                null
        );
    }

    private SearchResult result(int chunkId) {
        return new SearchResult(
                "md5", "doc-1", "parent-1", chunkId, "text-" + chunkId, 1.0,
                "7", "org", false, "doc.md", null, 0, 10,
                null, "text", ElasticsearchChannelSearchService.KNN, "text"
        );
    }
}
