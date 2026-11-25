package cn.edu.sit.ragbackend.service.eval;

import cn.edu.sit.ragbackend.entity.SearchResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetrievalMetricsTest {

    private final EvalCase evalCase = new EvalCase(
            "case-1",
            "fact",
            "问题",
            List.of("policy.md"),
            List.of("正确事实"),
            List.of("过期事实"),
            "参考答案",
            List.of("正确事实"),
            false,
            "test"
    );

    @Test
    void matchesGoldUsingFileAndNormalizedEvidence() {
        SearchResult negative = result("wrong.md", "过期事实", "HYBRID");
        SearchResult gold = result("policy.md", "正确　事实", "HYBRID");

        assertEquals(2, RetrievalMetrics.firstGoldRank(List.of(negative, gold), evalCase, 5));
        assertEquals(1, RetrievalMetrics.firstNegativeRank(List.of(negative, gold), evalCase, 5));
        assertEquals(1d, RetrievalMetrics.evidenceRecall(List.of(negative, gold), evalCase, 5));
        assertTrue(RetrievalMetrics.isGold(gold, evalCase));
    }

    @Test
    void ndcgCountsEachNewGoldEvidenceOnlyOnce() {
        EvalCase multiEvidence = new EvalCase(
                "case-2",
                "cross_document",
                "问题",
                List.of("policy.md"),
                List.of("证据一", "证据二"),
                List.of(),
                "参考答案",
                List.of("证据一", "证据二"),
                false,
                "test"
        );
        SearchResult first = result("policy.md", "证据一", "HYBRID_RRF");
        SearchResult second = result("policy.md", "证据一和证据二", "HYBRID_RRF");

        assertEquals(1d, RetrievalMetrics.ndcg(List.of(first, second), multiEvidence, 5), 1e-12);
    }

    private SearchResult result(String fileName, String text, String mode) {
        return new SearchResult(
                "md5", 1, text, 1.0,
                "1", "org", false, fileName,
                1, text, mode, text
        );
    }
}
