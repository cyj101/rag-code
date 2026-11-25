package cn.edu.sit.ragbackend.service.eval;

import cn.edu.sit.ragbackend.service.RagQueryPlanner;
import cn.edu.sit.ragbackend.service.RagRetrievalService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class EvalReportSerializationTest {

    @Test
    void reportWithQueryTraceRoundTripsThroughJson() throws Exception {
        RagQueryPlanner.QueryPlan queryPlan = new RagQueryPlanner.QueryPlan(
                List.of(
                        new RagQueryPlanner.QueryVariant(RagQueryPlanner.ORIGINAL, "问题", 1),
                        new RagQueryPlanner.QueryVariant(RagQueryPlanner.KEYWORDS, "关键词", 2)
                ),
                false,
                false,
                null,
                12L,
                0,
                0,
                0
        );
        EvalCaseResult result = new EvalCaseResult(
                "case-1", "fact", "问题", "参考答案", false, List.of("证据"),
                true, 1, null, 1d,
                List.of(new EvalCaseResult.RetrievedItem(
                        1, "md5", "doc.md", 1, 1d, "HYBRID", true,
                        List.of(RagQueryPlanner.ORIGINAL, RagQueryPlanner.KEYWORDS)
                )),
                queryPlan,
                List.of(new RagRetrievalService.RetrievalChannel(
                        RagQueryPlanner.ORIGINAL, "问题", 1, 1, List.of("HYBRID"), 5L, false
                )),
                "回答", 5, true, "正确", "OK", null,
                false, null, 10L, 20L, 30L,
                new EvalCaseResult.CitationMetrics(1, 1, 0, 1d, 1d),
                new EvalCaseResult.TokenUsage(10, 5, 20, 5)
        );
        Map<String, Long> diagnoses = new LinkedHashMap<>();
        diagnoses.put("OK", 1L);
        EvalReport.Summary summary = new EvalReport.Summary(
                1, 1, 0, 1, 1d, 1, 1d, 1d, 1d, 0d,
                1, 1, 1, 1d, 5d, 0, 0, null, 1d, 1d,
                diagnoses, Map.of("HYBRID", 1L), Map.of(),
                new EvalReport.QuerySummary(0, 0, 2d, 12d, 0, 0)
        );
        LocalDateTime now = LocalDateTime.of(2026, 11, 25, 14, 0);
        EvalReport report = new EvalReport(
                new EvalReport.RunInfo(
                        "run-1", "stage2", "multi_turn.jsonl", 5, "1", "system-eval",
                        "generator", "judge", now, now.plusMinutes(1), 60_000L
                ),
                summary,
                List.of(result)
        );

        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        String json = mapper.writeValueAsString(report);
        EvalReport decoded = mapper.readValue(json, EvalReport.class);

        assertNotNull(decoded.cases().get(0).queryPlan());
        assertEquals(
                List.of(RagQueryPlanner.ORIGINAL, RagQueryPlanner.KEYWORDS),
                decoded.cases().get(0).retrievedItems().get(0).matchedQueryVariants()
        );
        assertEquals(2d, decoded.summary().querySummary().meanQueryVariantCount());
    }
}
