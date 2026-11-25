package cn.edu.sit.ragbackend.service.eval;

import cn.edu.sit.ragbackend.service.RagQueryPlanner;
import cn.edu.sit.ragbackend.service.RagRetrievalService;

import java.util.List;

public record EvalCaseResult(
        String id,
        String category,
        String question,
        String referenceAnswer,
        boolean unanswerable,
        List<String> goldSnippets,
        Boolean retrievalHit,
        Integer goldRank,
        Integer negativeRank,
        double evidenceRecallAtK,
        List<RetrievedItem> retrievedItems,
        RagQueryPlanner.QueryPlan queryPlan,
        List<RagRetrievalService.RetrievalChannel> retrievalChannels,
        String answer,
        Integer judgeScore,
        Boolean judgeCorrect,
        String judgeReason,
        String diagnosis,
        String error,
        boolean needsHumanReview,
        String humanReviewReason,
        long retrievalMs,
        long generationMs,
        long judgeMs,
        CitationMetrics citations,
        TokenUsage tokenUsage
) {
    public record RetrievedItem(
            int rank,
            String fileMd5,
            String fileName,
            Integer chunkId,
            Double score,
            String retrievalMode,
            boolean gold,
            List<String> matchedQueryVariants
    ) {
        public RetrievedItem {
            matchedQueryVariants = matchedQueryVariants == null
                    ? List.of()
                    : List.copyOf(matchedQueryVariants);
        }
    }

    public record CitationMetrics(
            int mentionedCount,
            int validCount,
            int invalidCount,
            double precision,
            double coverage
    ) {
    }

    public record TokenUsage(
            int generationPromptTokens,
            int generationCompletionTokens,
            int judgePromptTokens,
            int judgeCompletionTokens
    ) {
    }
}
