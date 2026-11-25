package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.client.AliyunRerankClient;
import cn.edu.sit.ragbackend.config.RerankProperties;
import cn.edu.sit.ragbackend.entity.SearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class RerankService {

    private static final Logger logger = LoggerFactory.getLogger(RerankService.class);

    private final RerankProperties properties;
    private final AliyunRerankClient rerankClient;

    public RerankService(RerankProperties properties, AliyunRerankClient rerankClient) {
        this.properties = properties;
        this.rerankClient = rerankClient;
    }

    public RerankOutcome rerank(String query, List<SearchResult> candidates, int limit) {
        List<SearchResult> safeCandidates = candidates == null ? List.of() : candidates;
        if (!Boolean.TRUE.equals(properties.getEnabled())) {
            return new RerankOutcome(
                    safeCandidates.stream().limit(Math.max(limit, 0)).toList(),
                    new RerankTrace(false, properties.getModel(), 0, 0, 0L, false, null, List.of())
            );
        }
        int candidateCount = Math.min(
                safeCandidates.size(),
                Math.max(properties.getCandidateCount() == null ? 20 : properties.getCandidateCount(), 1)
        );
        List<SearchResult> pool = safeCandidates.stream().limit(candidateCount).toList();
        if (pool.isEmpty()) {
            return new RerankOutcome(
                    List.of(),
                    new RerankTrace(true, properties.getModel(), 0, 0, 0L, false, null, List.of())
            );
        }

        long started = System.nanoTime();
        try {
            List<String> documents = pool.stream().map(this::buildDocument).toList();
            List<AliyunRerankClient.RerankScore> scores =
                    rerankClient.rerank(query, documents);
            validateScores(scores, pool.size());
            List<AliyunRerankClient.RerankScore> ordered = scores.stream()
                    .sorted(Comparator
                            .comparingDouble(AliyunRerankClient.RerankScore::score).reversed()
                            .thenComparingInt(AliyunRerankClient.RerankScore::index))
                    .toList();
            List<SearchResult> results = new ArrayList<>(ordered.size());
            List<RerankItem> traceItems = new ArrayList<>(ordered.size());
            for (int rerankRank = 0; rerankRank < ordered.size(); rerankRank++) {
                AliyunRerankClient.RerankScore score = ordered.get(rerankRank);
                SearchResult result = pool.get(score.index());
                result.setRerankScore(score.score());
                result.setRerankRank(rerankRank + 1);
                result.setRerankModel(properties.getModel());
                result.setRetrievalStrategy("RRF_RERANK");
                result.setScore(score.score());
                results.add(result);
                traceItems.add(new RerankItem(
                        score.index() + 1,
                        rerankRank + 1,
                        result.getChunkId(),
                        result.getParentId(),
                        score.score()
                ));
            }
            List<SearchResult> finalResults = results.stream()
                    .limit(Math.max(limit, 0))
                    .toList();
            long latencyMs = elapsedMs(started);
            logger.info("rerank 完成: candidates={}, returned={}, latencyMs={}",
                    pool.size(), finalResults.size(), latencyMs);
            return new RerankOutcome(
                    finalResults,
                    new RerankTrace(
                            true,
                            properties.getModel(),
                            pool.size(),
                            results.size(),
                            latencyMs,
                            false,
                            null,
                            List.copyOf(traceItems)
                    )
            );
        } catch (Exception exception) {
            long latencyMs = elapsedMs(started);
            logger.error("rerank 失败，回退 RRF 顺序: {}", exception.getMessage());
            return new RerankOutcome(
                    pool.stream().limit(Math.max(limit, 0)).toList(),
                    new RerankTrace(
                            true,
                            properties.getModel(),
                            pool.size(),
                            pool.size(),
                            latencyMs,
                            true,
                            exception.getMessage(),
                            List.of()
                    )
            );
        }
    }

    private String buildDocument(SearchResult result) {
        String section = result.getSectionPath() == null ? "" : result.getSectionPath().trim();
        String text = result.getTextContent() == null ? "" : result.getTextContent().trim();
        String document = section.isBlank() ? text : section + "\n" + text;
        int maxChars = Math.max(properties.getMaxDocumentChars() == null
                ? 1600
                : properties.getMaxDocumentChars(), 1);
        return document.length() <= maxChars ? document : document.substring(0, maxChars);
    }

    private void validateScores(List<AliyunRerankClient.RerankScore> scores, int documentCount) {
        if (scores.size() != documentCount) {
            throw new IllegalStateException("rerank 返回结果数量不完整");
        }
        Set<Integer> indexes = new HashSet<>();
        for (AliyunRerankClient.RerankScore score : scores) {
            if (score.index() < 0 || score.index() >= documentCount
                    || !indexes.add(score.index())) {
                throw new IllegalStateException("rerank 返回重复或越界 index");
            }
        }
    }

    private long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }

    public record RerankOutcome(List<SearchResult> results, RerankTrace trace) {
        public RerankOutcome {
            results = results == null ? List.of() : List.copyOf(results);
        }
    }

    public record RerankTrace(
            boolean enabled,
            String model,
            int candidateCount,
            int returnedCount,
            long latencyMs,
            boolean fallback,
            String error,
            List<RerankItem> items
    ) {
        public RerankTrace {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record RerankItem(
            int rrfRank,
            int rerankRank,
            Integer chunkId,
            String parentId,
            double score
    ) {
    }
}
