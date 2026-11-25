package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.client.EmbeddingClient;
import cn.edu.sit.ragbackend.entity.EsDocument;
import cn.edu.sit.ragbackend.entity.SearchResult;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.TotalHitsRelation;
import co.elastic.clients.util.ObjectBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ElasticsearchChannelSearchServiceTest {

    @Mock
    private ElasticsearchClient esClient;
    @Mock
    private EmbeddingClient embeddingClient;

    @Test
    void batchesEmbeddingsAndAppliesPermissionFilterAndVectorExclusionToEveryChannel() throws Exception {
        when(embeddingClient.embed(anyList(), anyString(), eq(EmbeddingClient.UsageType.QUERY)))
                .thenReturn(List.of(new float[]{0.1f, 0.2f}));
        List<SearchRequest> requests = new ArrayList<>();
        when(esClient.search(
                ArgumentMatchers.<Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>>>any(),
                eq(EsDocument.class)
        )).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Function<SearchRequest.Builder, ObjectBuilder<SearchRequest>> function =
                    invocation.getArgument(0);
            requests.add(function.apply(new SearchRequest.Builder()).build());
            return emptyResponse();
        });

        SearchAccessResolver.SearchAccess access = new SearchAccessResolver.SearchAccess(
                "7",
                List.of("org"),
                Query.of(q -> q.term(t -> t.field("userId").value("7"))),
                false
        );
        ElasticsearchChannelSearchService service =
                new ElasticsearchChannelSearchService(esClient, embeddingClient, Runnable::run);

        List<ElasticsearchChannelSearchService.ChannelResult> channels = service.search(
                List.of(new RagQueryPlanner.QueryVariant(RagQueryPlanner.ORIGINAL, "问题", 1)),
                access,
                "system-eval",
                40
        );

        assertEquals(2, channels.size());
        assertEquals(2, requests.size());
        SearchRequest knn = requests.stream().filter(request -> !request.knn().isEmpty()).findFirst().orElseThrow();
        SearchRequest bm25 = requests.stream().filter(request -> request.query() != null).findFirst().orElseThrow();
        assertFalse(knn.knn().get(0).filter().isEmpty());
        assertEquals("userId", knn.knn().get(0).filter().get(0).term().field());
        assertFalse(bm25.query().bool().filter().isEmpty());
        assertEquals("userId", bm25.query().bool().filter().get(0).term().field());
        assertTrue(knn.source().filter().excludes().contains("vector"));
        assertTrue(bm25.source().filter().excludes().contains("vector"));
        verify(embeddingClient).embed(
                List.of("问题"),
                "system-eval",
                EmbeddingClient.UsageType.QUERY
        );
    }

    @Test
    void channelTraceSerializesCountsButNotFullHitBodies() throws Exception {
        SearchResult hit = new SearchResult(
                "md5", "doc-1", "parent-1", 1, "sensitive full chunk body", 1d,
                "7", "org", false, "doc.md", null, 0, 10,
                null, "anchor", "KNN", "sensitive full chunk body"
        );
        ElasticsearchChannelSearchService.ChannelResult channel =
                new ElasticsearchChannelSearchService.ChannelResult(
                        "ORIGINAL_KNN", RagQueryPlanner.ORIGINAL,
                        ElasticsearchChannelSearchService.KNN, "q",
                        List.of(hit), 12L, false, null
                );

        String json = new ObjectMapper().writeValueAsString(channel);

        assertTrue(json.contains("\"returnedCount\":1"));
        assertFalse(json.contains("sensitive full chunk body"));
        assertFalse(json.contains("textContent"));
    }

    private SearchResponse<EsDocument> emptyResponse() {
        return SearchResponse.of(r -> r
                .took(1)
                .timedOut(false)
                .shards(s -> s.total(1).successful(1).failed(0))
                .hits(h -> h.hits(List.of())
                        .total(t -> t.value(0).relation(TotalHitsRelation.Eq))
                        .maxScore(null)));
    }
}
