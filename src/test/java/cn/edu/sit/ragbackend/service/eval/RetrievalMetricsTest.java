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

    private SearchResult result(String fileName, String text, String mode) {
        return new SearchResult(
                "md5", 1, text, 1.0,
                "1", "org", false, fileName,
                1, text, mode, text
        );
    }
}
