package cn.edu.sit.ragbackend.service.eval;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public record EvalReport(
        RunInfo run,
        Summary summary,
        List<EvalCaseResult> cases
) {
    public record RunInfo(
            String runId,
            String label,
            String datasetPath,
            int topK,
            String adminUserId,
            String requesterId,
            String generatorModel,
            String judgeModel,
            LocalDateTime startedAt,
            LocalDateTime finishedAt,
            long durationMs
    ) {
    }

    public record Summary(
            int totalCases,
            int answerableCases,
            int unanswerableCases,
            int retrievalHits,
            double hitAtK,
            int goldTop1,
            double goldTop1Rate,
            double mrr,
            double evidenceRecallAtK,
            double ndcgAtK,
            double negativeHitRate,
            int generatedCases,
            int judgedCases,
            int correctCases,
            Double accuracy,
            Double meanJudgeScore,
            int noAnswerCases,
            int noAnswerCorrect,
            Double noAnswerAccuracy,
            Double meanCitationPrecision,
            Double meanCitationCoverage,
            Map<String, Long> diagnoses,
            Map<String, Long> retrievalModes,
            Map<String, CategorySummary> byCategory,
            QuerySummary querySummary,
            RrfSummary rrfSummary,
            RerankSummary rerankSummary
    ) {
    }

    public record QuerySummary(
            int rewriteAttemptedCases,
            int rewriteFallbackCases,
            double meanQueryVariantCount,
            double meanRewriteLatencyMs,
            int rewritePromptTokens,
            int rewriteCompletionTokens
    ) {
    }

    public record RrfSummary(
            int rrfCases,
            double meanUnionCandidateCount,
            long thresholdDiscardedCount,
            long failedChannelCount,
            long ignoredBelowFusionDepthCount
    ) {
    }

    public record RerankSummary(
            int rerankCases,
            int fallbackCases,
            double meanCandidateCount,
            double meanLatencyMs
    ) {
    }

    public record CategorySummary(
            int totalCases,
            int answerableCases,
            int correctCases,
            Double accuracy,
            Double meanJudgeScore,
            double hitAtK,
            double mrr,
            double evidenceRecallAtK,
            double ndcgAtK,
            double negativeHitRate,
            Map<String, Long> diagnoses
    ) {
    }
}
