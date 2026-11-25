package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.config.RrfProperties;
import cn.edu.sit.ragbackend.entity.SearchResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RrfFusionServiceTest {

    @Test
    void equalWeightsUseK60AndDeduplicateSameChunkAcrossChannels() {
        RrfProperties properties = properties();
        RrfFusionService service = new RrfFusionService(properties);
        SearchResult a = result("doc-1", 1, "a", 0.9);
        SearchResult b = result("doc-1", 2, "b", 0.8);
        SearchResult c = result("doc-2", 1, "c", 0.7);

        RrfFusionService.RrfOutcome outcome = service.fuse(List.of(
                channel("ORIGINAL_KNN", ElasticsearchChannelSearchService.KNN, a, b),
                channel("ORIGINAL_BM25", ElasticsearchChannelSearchService.BM25, a, c)
        ), 3);

        assertEquals(3, outcome.results().size());
        assertEquals(1, outcome.results().get(0).getChunkId());
        assertEquals(2d / 61d, outcome.results().get(0).getRrfScore(), 1e-12);
        assertEquals(1, outcome.results().get(0).getChannelRanks().get("ORIGINAL_KNN"));
        assertEquals(1, outcome.results().get(0).getChannelRanks().get("ORIGINAL_BM25"));
        assertEquals("HYBRID_RRF", outcome.results().get(0).getRetrievalMode());
        assertEquals(3, outcome.stats().unionCandidateCount());
    }

    @Test
    void bm25OnlyIsMarkedAsDegradedMode() {
        RrfFusionService service = new RrfFusionService(properties());
        RrfFusionService.RrfOutcome outcome = service.fuse(List.of(
                new ElasticsearchChannelSearchService.ChannelResult(
                        "ORIGINAL_KNN", RagQueryPlanner.ORIGINAL,
                        ElasticsearchChannelSearchService.KNN, "q",
                        List.of(), 10L, true, "embedding failed"
                ),
                channel("ORIGINAL_BM25", ElasticsearchChannelSearchService.BM25, result("doc-1", 1, "a", 1d))
        ), 5);

        assertEquals("BM25_ONLY_RRF", outcome.results().get(0).getRetrievalMode());
        assertEquals(1, outcome.stats().failedChannelCount());
    }

    @Test
    void thresholdIsReportedAndTopKLimitIsDeterministic() {
        RrfProperties properties = properties();
        properties.setMinScore(0.01d);
        RrfFusionService service = new RrfFusionService(properties);

        RrfFusionService.RrfOutcome outcome = service.fuse(List.of(
                channel("ORIGINAL_KNN", ElasticsearchChannelSearchService.KNN,
                        result("doc-1", 1, "a", 1d),
                        result("doc-1", 2, "b", 0.9))
        ), 1);

        assertEquals(0, outcome.stats().thresholdDiscardedCount());
        assertEquals(1, outcome.results().size());
        assertEquals(1, outcome.stats().returnedCount());
    }

    @Test
    void exactTieUsesChannelCountBeforeBestRank() {
        RrfFusionService service = new RrfFusionService(properties());
        SearchResult twoChannels = result("doc-2", 1, "two", 1d);
        SearchResult oneChannel = result("doc-1", 1, "one", 1d);

        RrfFusionService.RrfOutcome outcome = service.fuse(List.of(
                channel("ORIGINAL_KNN", ElasticsearchChannelSearchService.KNN, oneChannel),
                channel("ORIGINAL_BM25", ElasticsearchChannelSearchService.BM25, twoChannels)
        ), 2);

        assertTrue(outcome.results().get(0).getMatchedChannels().size()
                >= outcome.results().get(1).getMatchedChannels().size());
    }

    @Test
    void onlyConfiguredChannelHeadParticipatesInRrf() {
        RrfProperties properties = properties();
        properties.setFusionDepth(3);
        RrfFusionService service = new RrfFusionService(properties);

        RrfFusionService.RrfOutcome outcome = service.fuse(List.of(
                channel("ORIGINAL_KNN", ElasticsearchChannelSearchService.KNN,
                        result("doc-1", 1, "rank1", 1d),
                        result("doc-1", 2, "rank2", 0.9),
                        result("doc-1", 3, "rank3", 0.8),
                        result("doc-1", 4, "rank4", 0.7))
        ), 10);

        assertEquals(3, outcome.results().size());
        assertEquals(1, outcome.stats().ignoredBelowFusionDepthCount());
        assertEquals(3, outcome.stats().fusionDepth());
    }

    private RrfProperties properties() {
        RrfProperties properties = new RrfProperties();
        properties.setK(60);
        properties.setDenseWeight(1d);
        properties.setBm25Weight(1d);
        properties.setMinScore(0d);
        return properties;
    }

    private ElasticsearchChannelSearchService.ChannelResult channel(
            String id,
            String modality,
            SearchResult... hits
    ) {
        return new ElasticsearchChannelSearchService.ChannelResult(
                id,
                RagQueryPlanner.ORIGINAL,
                modality,
                "q",
                List.of(hits),
                1L,
                false,
                null
        );
    }

    private SearchResult result(String instanceId, int chunkId, String text, double score) {
        return new SearchResult(
                "md5-" + instanceId,
                instanceId,
                "parent-1",
                chunkId,
                text,
                score,
                "7",
                "org",
                false,
                "doc.md",
                null,
                0,
                text.length(),
                null,
                text,
                "KNN",
                text
        );
    }
}
