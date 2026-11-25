package cn.edu.sit.ragbackend.service.eval;

import cn.edu.sit.ragbackend.service.ElasticsearchChannelSearchService;
import cn.edu.sit.ragbackend.service.RagQueryPlanner;
import cn.edu.sit.ragbackend.service.RrfFusionService;
import cn.edu.sit.ragbackend.service.RerankService;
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
                true, 1, null, 1d, 1d,
                List.of(new EvalCaseResult.RetrievedItem(
                        1, "md5", "doc.md", 1, 1d, "HYBRID_RRF", "RRF", true,
                        List.of(RagQueryPlanner.ORIGINAL, RagQueryPlanner.KEYWORDS),
                        List.of("ORIGINAL_KNN", "ORIGINAL_BM25"),
                        Map.of("ORIGINAL_KNN", 1, "ORIGINAL_BM25", 1),
                        Map.of("ORIGINAL_KNN", 1d / 61d, "ORIGINAL_BM25", 1d / 61d),
                        1, 0.9, 1, "qwen3.7-text-rerank"
                )),
                queryPlan,
                List.of(new ElasticsearchChannelSearchService.ChannelResult(
                        "ORIGINAL_KNN", RagQueryPlanner.ORIGINAL,
                        ElasticsearchChannelSearchService.KNN, "问题",
                        List.of(), 5L, false, null
                )),
                new RrfFusionService.RrfStats(1, 0, 1, 60, 3, 0, 0, Map.of("ORIGINAL_KNN", 1)),
                new RerankService.RerankTrace(
                        true, "qwen3.7-text-rerank", 1, 1, 50L, false, null,
                        List.of(new RerankService.RerankItem(1, 1, 1, "parent-1", 0.9))
                ),
                "回答", 5, true, "正确", "OK", null,
                false, null, 10L, 20L, 30L,
                new EvalCaseResult.CitationMetrics(1, 1, 0, 1d, 1d),
                new EvalCaseResult.TokenUsage(10, 5, 20, 5)
        );
        Map<String, Long> diagnoses = new LinkedHashMap<>();
        diagnoses.put("OK", 1L);
        EvalReport.Summary summary = new EvalReport.Summary(
                1, 1, 0, 1, 1d, 1, 1d, 1d, 1d, 1d, 0d,
                1, 1, 1, 1d, 5d, 0, 0, null, 1d, 1d,
                diagnoses, Map.of("HYBRID_RRF", 1L), Map.of(),
                new EvalReport.QuerySummary(0, 0, 2d, 12d, 0, 0),
                new EvalReport.RrfSummary(1, 2d, 0, 0, 0),
                new EvalReport.RerankSummary(1, 0, 1d, 50d)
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
        assertEquals(1, decoded.summary().rrfSummary().rrfCases());
    }
}
