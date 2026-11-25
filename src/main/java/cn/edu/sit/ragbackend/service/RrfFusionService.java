package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.config.RrfProperties;
import cn.edu.sit.ragbackend.entity.SearchResult;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 纯 Java Reciprocal Rank Fusion。一个 chunk 在每个独立通道中只贡献一次。
 */
@Service
public class RrfFusionService {

    private final RrfProperties properties;

    public RrfFusionService(RrfProperties properties) {
        this.properties = properties;
    }

    public RrfOutcome fuse(
            List<ElasticsearchChannelSearchService.ChannelResult> channels,
            int limit
    ) {
        return fuse(channels, limit, null);
    }

    public RrfOutcome fuse(
            List<ElasticsearchChannelSearchService.ChannelResult> channels,
            int limit,
            Integer fusionDepthOverride
    ) {
        int k = Math.max(value(properties.getK(), 60), 1);
        int fusionDepth = Math.max(
                fusionDepthOverride == null
                        ? value(properties.getFusionDepth(), 3)
                        : fusionDepthOverride,
                1
        );
        double minScore = Math.max(value(properties.getMinScore(), 0d), 0d);
        double denseWeight = value(properties.getDenseWeight(), 1d);
        double bm25Weight = value(properties.getBm25Weight(), 1d);

        Map<String, CandidateAccumulator> candidates = new LinkedHashMap<>();
        int successfulKnnChannels = 0;
        int successfulBm25Channels = 0;
        int failedChannels = 0;
        int ignoredBelowFusionDepth = 0;
        Map<String, Integer> channelHitCounts = new LinkedHashMap<>();

        for (ElasticsearchChannelSearchService.ChannelResult channel : channels) {
            if (channel.failed()) {
                failedChannels++;
                channelHitCounts.put(channel.id(), 0);
                continue;
            }
            if (ElasticsearchChannelSearchService.KNN.equals(channel.modality())) {
                successfulKnnChannels++;
            } else if (ElasticsearchChannelSearchService.BM25.equals(channel.modality())) {
                successfulBm25Channels++;
            }
            channelHitCounts.put(channel.id(), channel.hits().size());
            ignoredBelowFusionDepth += Math.max(0, channel.hits().size() - fusionDepth);
            double weight = ElasticsearchChannelSearchService.KNN.equals(channel.modality())
                    ? denseWeight
                    : bm25Weight;

            int depth = Math.min(channel.hits().size(), fusionDepth);
            for (int index = 0; index < depth; index++) {
                SearchResult hit = channel.hits().get(index);
                int rank = index + 1;
                double contribution = weight / (k + rank);
                CandidateAccumulator accumulator = candidates.computeIfAbsent(
                        dedupKey(hit),
                        ignored -> new CandidateAccumulator(copy(hit))
                );
                accumulator.rrfScore += contribution;
                accumulator.channelRanks.put(channel.id(), rank);
                accumulator.contributions.put(channel.id(), contribution);
                accumulator.rawScores.put(channel.id(), hit.getScore());
                if (!accumulator.result.getMatchedChannels().contains(channel.id())) {
                    accumulator.result.getMatchedChannels().add(channel.id());
                }
                if (!accumulator.result.getMatchedQueryVariants().contains(channel.queryVariant())) {
                    accumulator.result.getMatchedQueryVariants().add(channel.queryVariant());
                }
            }
        }

        List<CandidateAccumulator> ordered = new ArrayList<>(candidates.values());
        ordered.sort(Comparator
                .comparingDouble(CandidateAccumulator::score).reversed()
                .thenComparing(Comparator.comparingInt(
                        (CandidateAccumulator candidate) -> candidate.result.getMatchedChannels().size()
                ).reversed())
                .thenComparingInt(CandidateAccumulator::bestRank)
                .thenComparing(candidate -> dedupKey(candidate.result)));

        int thresholdDiscarded = (int) ordered.stream()
                .filter(candidate -> candidate.score() < minScore)
                .count();
        List<CandidateAccumulator> retained = ordered.stream()
                .filter(candidate -> candidate.score() >= minScore)
                .limit(Math.max(limit, 0))
                .toList();

        String mode = retrievalMode(
                retained.isEmpty(),
                successfulKnnChannels > 0,
                successfulBm25Channels > 0
        );
        List<SearchResult> results = new ArrayList<>(retained.size());
        for (int index = 0; index < retained.size(); index++) {
            results.add(finalizeCandidate(retained.get(index), mode, index + 1));
        }
        RrfStats stats = new RrfStats(
                ordered.size(),
                thresholdDiscarded,
                results.size(),
                k,
                fusionDepth,
                failedChannels,
                ignoredBelowFusionDepth,
                Map.copyOf(channelHitCounts)
        );
        return new RrfOutcome(results, stats);
    }

    private SearchResult finalizeCandidate(CandidateAccumulator candidate, String mode, int rrfRank) {
        SearchResult result = candidate.result;
        result.setScore(candidate.score());
        result.setRrfScore(candidate.score());
        result.setRrfRank(rrfRank);
        result.setRetrievalMode(mode);
        result.setRetrievalStrategy("RRF");
        result.setChannelRanks(new LinkedHashMap<>(candidate.channelRanks));
        result.setRrfContributions(new LinkedHashMap<>(candidate.contributions));
        result.setRawChannelScores(new LinkedHashMap<>(candidate.rawScores));
        return result;
    }

    private String retrievalMode(boolean empty, boolean hasKnn, boolean hasBm25) {
        if (empty) {
            return "EMPTY_RRF";
        }
        if (hasKnn && hasBm25) {
            return "HYBRID_RRF";
        }
        return hasKnn ? "KNN_ONLY_RRF" : "BM25_ONLY_RRF";
    }

    private double value(Double value, double fallback) {
        return value == null ? fallback : value;
    }

    private int value(Integer value, int fallback) {
        return value == null ? fallback : value;
    }

    private String dedupKey(SearchResult result) {
        String instance = result.getDocumentInstanceId();
        if (instance == null || instance.isBlank()) {
            instance = result.getFileMd5();
        }
        return instance + ":" + result.getChunkId();
    }

    private SearchResult copy(SearchResult source) {
        SearchResult copy = new SearchResult(
                source.getFileMd5(),
                source.getDocumentInstanceId(),
                source.getParentId(),
                source.getChunkId(),
                source.getTextContent(),
                source.getScore(),
                source.getUserId(),
                source.getOrgTag(),
                Boolean.TRUE.equals(source.getIsPublic()),
                source.getFileName(),
                source.getPageNumber(),
                source.getCharStart(),
                source.getCharEnd(),
                source.getSectionPath(),
                source.getAnchorText(),
                source.getRetrievalMode(),
                source.getMatchedChunkText()
        );
        copy.setRetrievalQuery(source.getRetrievalQuery());
        copy.setQueryVariantType(source.getQueryVariantType());
        copy.setQueryVariantRank(source.getQueryVariantRank());
        return copy;
    }

    private static final class CandidateAccumulator {
        private final SearchResult result;
        private double rrfScore;
        private final Map<String, Integer> channelRanks = new LinkedHashMap<>();
        private final Map<String, Double> contributions = new LinkedHashMap<>();
        private final Map<String, Double> rawScores = new LinkedHashMap<>();

        private CandidateAccumulator(SearchResult result) {
            this.result = result;
        }

        private double score() {
            return rrfScore;
        }

        private int bestRank() {
            return channelRanks.values().stream().mapToInt(Integer::intValue).min().orElse(Integer.MAX_VALUE);
        }
    }

    public record RrfOutcome(List<SearchResult> results, RrfStats stats) {
        public RrfOutcome {
            results = results == null ? List.of() : List.copyOf(results);
        }
    }

    public record RrfStats(
            int unionCandidateCount,
            int thresholdDiscardedCount,
            int returnedCount,
            int k,
            int fusionDepth,
            int failedChannelCount,
            int ignoredBelowFusionDepthCount,
            Map<String, Integer> channelHitCounts
    ) {
        public RrfStats {
            channelHitCounts = channelHitCounts == null ? Map.of() : Map.copyOf(channelHitCounts);
        }
    }
}
