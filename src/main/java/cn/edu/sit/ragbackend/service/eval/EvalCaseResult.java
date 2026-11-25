package cn.edu.sit.ragbackend.service.eval;

import cn.edu.sit.ragbackend.service.RagQueryPlanner;
import cn.edu.sit.ragbackend.service.ElasticsearchChannelSearchService;
import cn.edu.sit.ragbackend.service.RerankService;
import cn.edu.sit.ragbackend.service.RrfFusionService;

import java.util.List;
import java.util.Map;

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
        double ndcgAtK,
        List<RetrievedItem> retrievedItems,
        RagQueryPlanner.QueryPlan queryPlan,
        List<ElasticsearchChannelSearchService.ChannelResult> retrievalChannels,
        RrfFusionService.RrfStats rrfStats,
        RerankService.RerankTrace rerankTrace,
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
            String retrievalStrategy,
            boolean gold,
            List<String> matchedQueryVariants,
            List<String> matchedChannels,
            Map<String, Integer> channelRanks,
            Map<String, Double> rrfContributions,
            Integer rrfRank,
            Double rerankScore,
            Integer rerankRank,
            String rerankModel
    ) {
        public RetrievedItem {
            matchedQueryVariants = matchedQueryVariants == null
                    ? List.of()
                    : List.copyOf(matchedQueryVariants);
            matchedChannels = matchedChannels == null ? List.of() : List.copyOf(matchedChannels);
            channelRanks = channelRanks == null ? Map.of() : Map.copyOf(channelRanks);
            rrfContributions = rrfContributions == null ? Map.of() : Map.copyOf(rrfContributions);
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
