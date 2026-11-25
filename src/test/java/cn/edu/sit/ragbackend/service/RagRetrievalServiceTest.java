package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.entity.SearchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RagRetrievalServiceTest {

    @Mock
    private HybridSearchService hybridSearchService;

    @Mock
    private RagQueryPlanner queryPlanner;

    private RagRetrievalService service;

    @BeforeEach
    void setUp() {
        service = new RagRetrievalService(hybridSearchService, queryPlanner);
    }

    @Test
    void historyRewriteRunsFirstButOriginalStillRunsAndDeduplicates() {
        RagQueryPlanner.QueryPlan plan = plan(
                variant(RagQueryPlanner.ORIGINAL, "那超过七天呢？", 1),
                variant(RagQueryPlanner.REWRITE, "退款签收后超过七天怎么办", 2),
                variant(RagQueryPlanner.KEYWORDS, "退款 七天", 3)
        );
        when(queryPlanner.plan("那超过七天呢？", history(), "system-eval")).thenReturn(plan);
        when(hybridSearchService.searchWithPermission(
                "退款签收后超过七天怎么办", "7", "system-eval", 5
        )).thenReturn(List.of(result("doc-1", 1, "rewrite evidence")));
        when(hybridSearchService.searchWithPermission(
                "那超过七天呢？", "7", "system-eval", 5
        )).thenReturn(List.of(
                result("doc-1", 1, "rewrite evidence"),
                result("doc-1", 2, "original evidence")
        ));
        when(hybridSearchService.searchWithPermission(
                "退款 七天", "7", "system-eval", 5
        )).thenReturn(List.of());

        RagRetrievalService.RetrievalOutcome outcome =
                service.retrieve("那超过七天呢？", history(), "7", "system-eval", 5);

        assertEquals(2, outcome.results().size());
        assertEquals(2, outcome.results().get(1).getChunkId());
        assertEquals(
                List.of(RagQueryPlanner.REWRITE, RagQueryPlanner.ORIGINAL),
                outcome.results().get(0).getMatchedQueryVariants()
        );
        assertEquals(3, outcome.channels().size());
        verify(hybridSearchService).searchWithPermission(
                "退款签收后超过七天怎么办", "7", "system-eval", 5
        );
        verify(hybridSearchService).searchWithPermission(
                "那超过七天呢？", "7", "system-eval", 5
        );
        verify(hybridSearchService).searchWithPermission(
                "退款 七天", "7", "system-eval", 5
        );
    }

    @Test
    void noHistoryKeepsOriginalRankingAndUsesKeywordsOnlyAsFill() {
        RagQueryPlanner.QueryPlan plan = plan(
                variant(RagQueryPlanner.ORIGINAL, "P0工单多久响应？", 1),
                variant(RagQueryPlanner.KEYWORDS, "P0 工单 响应", 2)
        );
        when(queryPlanner.plan("P0工单多久响应？", List.of(), "system-eval")).thenReturn(plan);
        when(hybridSearchService.searchWithPermission(
                "P0工单多久响应？", "7", "system-eval", 2
        )).thenReturn(List.of(result("doc-1", 1, "original")));
        when(hybridSearchService.searchWithPermission(
                "P0 工单 响应", "7", "system-eval", 2
        )).thenReturn(List.of(result("doc-2", 1, "keyword")));

        RagRetrievalService.RetrievalOutcome outcome =
                service.retrieve("P0工单多久响应？", List.of(), "7", "system-eval", 2);

        assertEquals(2, outcome.results().size());
        assertEquals("original", outcome.results().get(0).getTextContent());
        assertEquals("keyword", outcome.results().get(1).getTextContent());
    }

    @Test
    void failedVariantDoesNotBlockOtherChannels() {
        RagQueryPlanner.QueryPlan plan = plan(
                variant(RagQueryPlanner.ORIGINAL, "P0呢？", 1),
                variant(RagQueryPlanner.REWRITE, "客户侧P0响应时限", 2)
        );
        when(queryPlanner.plan("P0呢？", history(), "system-eval")).thenReturn(plan);
        when(hybridSearchService.searchWithPermission(
                "客户侧P0响应时限", "7", "system-eval", 5
        )).thenThrow(new RuntimeException("embedding down"));
        when(hybridSearchService.searchWithPermission(
                "P0呢？", "7", "system-eval", 5
        )).thenReturn(List.of(result("doc-1", 1, "original")));

        RagRetrievalService.RetrievalOutcome outcome =
                service.retrieve("P0呢？", history(), "7", "system-eval", 5);

        assertFalse(outcome.results().isEmpty());
        assertTrue(outcome.channels().stream().anyMatch(RagRetrievalService.RetrievalChannel::failed));
    }

    @Test
    void historyMergeInterleavesRewriteAndOriginalInsteadOfDroppingOriginalTopHit() {
        RagQueryPlanner.QueryPlan plan = plan(
                variant(RagQueryPlanner.ORIGINAL, "那国际航班呢？", 1),
                variant(RagQueryPlanner.REWRITE, "国际航班出差报销标准", 2)
        );
        when(queryPlanner.plan("那国际航班呢？", history(), "system-eval")).thenReturn(plan);
        when(hybridSearchService.searchWithPermission(
                "国际航班出差报销标准", "7", "system-eval", 2
        )).thenReturn(List.of(
                result("wrong-1", 1, "domestic one"),
                result("wrong-2", 1, "domestic two")
        ));
        when(hybridSearchService.searchWithPermission(
                "那国际航班呢？", "7", "system-eval", 2
        )).thenReturn(List.of(
                result("gold", 1, "international"),
                result("other", 1, "other")
        ));

        RagRetrievalService.RetrievalOutcome outcome =
                service.retrieve("那国际航班呢？", history(), "7", "system-eval", 2);

        assertEquals("wrong-1", outcome.results().get(0).getDocumentInstanceId());
        assertEquals("gold", outcome.results().get(1).getDocumentInstanceId());
    }

    @Test
    void fullOriginalResultsSkipUnnecessaryKeywordChannel() {
        RagQueryPlanner.QueryPlan plan = plan(
                variant(RagQueryPlanner.ORIGINAL, "P0工单多久响应？", 1),
                variant(RagQueryPlanner.KEYWORDS, "P0 工单 响应", 2)
        );
        when(queryPlanner.plan("P0工单多久响应？", List.of(), "system-eval")).thenReturn(plan);
        when(hybridSearchService.searchWithPermission(
                "P0工单多久响应？", "7", "system-eval", 1
        )).thenReturn(List.of(result("doc-1", 1, "original")));

        RagRetrievalService.RetrievalOutcome outcome =
                service.retrieve("P0工单多久响应？", List.of(), "7", "system-eval", 1);

        assertEquals(1, outcome.channels().size());
        assertEquals(1, outcome.results().size());
        verify(hybridSearchService, org.mockito.Mockito.never()).searchWithPermission(
                "P0 工单 响应", "7", "system-eval", 1
        );
    }

    private RagQueryPlanner.QueryPlan plan(RagQueryPlanner.QueryVariant... variants) {
        return new RagQueryPlanner.QueryPlan(
                List.of(variants), false, false, null, 0L, 0, 0, 2
        );
    }

    private RagQueryPlanner.QueryVariant variant(String type, String query, int priority) {
        return new RagQueryPlanner.QueryVariant(type, query, priority);
    }

    private List<Map<String, String>> history() {
        return List.of(Map.of("role", "user", "content", "P0 工单多久响应？"));
    }

    private SearchResult result(String instanceId, int chunkId, String text) {
        return new SearchResult(
                "md5", instanceId, "parent-" + chunkId, chunkId, text, 1.0,
                "7", "org", false, "policy.md", null,
                0, text.length(), null, text, "HYBRID", text
        );
    }
}
