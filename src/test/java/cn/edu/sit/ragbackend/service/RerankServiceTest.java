package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.client.AliyunRerankClient;
import cn.edu.sit.ragbackend.config.RerankProperties;
import cn.edu.sit.ragbackend.entity.SearchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RerankServiceTest {

    @Mock
    private AliyunRerankClient rerankClient;

    private RerankProperties properties;
    private RerankService service;

    @BeforeEach
    void setUp() {
        properties = new RerankProperties();
        properties.setEnabled(true);
        properties.setModel("qwen3.7-text-rerank");
        properties.setCandidateCount(20);
        properties.setMaxDocumentChars(500);
        service = new RerankService(properties, rerankClient);
    }

    @Test
    void disabledRerankReturnsRrfOrderWithoutCallingApi() {
        properties.setEnabled(false);

        RerankService.RerankOutcome outcome = service.rerank(
                "问题",
                List.of(result(1, "first"), result(2, "second")),
                1
        );

        assertEquals(1, outcome.results().size());
        assertEquals(1, outcome.results().get(0).getChunkId());
        assertFalse(outcome.trace().enabled());
        verifyNoInteractions(rerankClient);
    }

    @Test
    void rerankReordersCandidatesAndRetainsBothRankings() {
        when(rerankClient.rerank(anyString(), anyList())).thenReturn(List.of(
                new AliyunRerankClient.RerankScore(2, 0.9),
                new AliyunRerankClient.RerankScore(0, 0.8),
                new AliyunRerankClient.RerankScore(1, 0.7)
        ));

        RerankService.RerankOutcome outcome = service.rerank(
                "问题",
                List.of(result(1, "first"), result(2, "second"), result(3, "third")),
                2
        );

        assertEquals(3, outcome.results().get(0).getChunkId());
        assertEquals(3, outcome.results().get(0).getRrfRank());
        assertEquals(1, outcome.results().get(0).getRerankRank());
        assertEquals("RRF_RERANK", outcome.results().get(0).getRetrievalStrategy());
        assertEquals(2, outcome.results().size());
        assertFalse(outcome.trace().fallback());
    }

    @Test
    void apiFailureFallsBackToRrfOrderAndMarksTrace() {
        when(rerankClient.rerank(anyString(), anyList()))
                .thenThrow(new RuntimeException("timeout"));

        RerankService.RerankOutcome outcome = service.rerank(
                "问题",
                List.of(result(1, "first"), result(2, "second")),
                1
        );

        assertTrue(outcome.trace().fallback());
        assertEquals("timeout", outcome.trace().error());
        assertEquals(1, outcome.results().get(0).getChunkId());
    }

    @Test
    void duplicateRerankIndexesFallBack() {
        when(rerankClient.rerank(anyString(), anyList())).thenReturn(List.of(
                new AliyunRerankClient.RerankScore(0, 0.9),
                new AliyunRerankClient.RerankScore(0, 0.8)
        ));

        RerankService.RerankOutcome outcome = service.rerank(
                "问题",
                List.of(result(1, "first"), result(2, "second")),
                2
        );

        assertTrue(outcome.trace().fallback());
        assertEquals(1, outcome.results().get(0).getChunkId());
    }

    private SearchResult result(int chunkId, String text) {
        SearchResult result = new SearchResult(
                "md5", "doc-1", "parent-1", chunkId, text, 0.1,
                "1", "org", false, "doc.md", null, 0, text.length(),
                "章节", text, "HYBRID_RRF", text
        );
        result.setRrfRank(chunkId);
        result.setRetrievalStrategy("RRF");
        return result;
    }
}
