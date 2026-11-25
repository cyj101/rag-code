package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.entity.SearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 阶段 2 多查询检索编排。
 *
 * <p>每条查询变体都单独调用带权限的 HYBRID 检索。有历史时优先使用 standalone
 * query，但原问题仍会执行；无历史时保持原问题排序优先，仅用关键词结果补位。
 * 本阶段不做 RRF，避免提前混入阶段 3 的融合变量。</p>
 */
@Service
public class RagRetrievalService {

    private static final Logger logger = LoggerFactory.getLogger(RagRetrievalService.class);

    private final HybridSearchService hybridSearchService;
    private final RagQueryPlanner queryPlanner;
    private final Executor retrievalExecutor;

    @Autowired
    public RagRetrievalService(HybridSearchService hybridSearchService,
                               RagQueryPlanner queryPlanner,
                               @Qualifier("ragRetrievalExecutor") ThreadPoolTaskExecutor retrievalExecutor) {
        this.hybridSearchService = hybridSearchService;
        this.queryPlanner = queryPlanner;
        this.retrievalExecutor = retrievalExecutor;
    }

    RagRetrievalService(HybridSearchService hybridSearchService,
                        RagQueryPlanner queryPlanner) {
        this(hybridSearchService, queryPlanner, null);
    }

    private Executor executor() {
        return retrievalExecutor != null ? retrievalExecutor : Runnable::run;
    }

    public RetrievalOutcome retrieve(String originalQuestion,
                                     List<Map<String, String>> history,
                                     String userId,
                                     String requesterId,
                                     int topK) {
        RagQueryPlanner.QueryPlan plan = queryPlanner.plan(originalQuestion, history, requesterId);
        List<RagQueryPlanner.QueryVariant> executionOrder = executionOrder(plan, history);
        Map<String, List<SearchResult>> channelResults = new LinkedHashMap<>();
        List<RetrievalChannel> channels = new ArrayList<>();

        boolean historyAware = history != null && !history.isEmpty();
        List<VariantRun> runs;
        if (!historyAware) {
            runs = executeOriginalFirstWithFill(executionOrder, userId, requesterId, topK);
        } else if (executionOrder.size() > 2) {
            runs = executeParallel(executionOrder, userId, requesterId, topK);
        } else {
            runs = executeSequential(executionOrder, userId, requesterId, topK);
        }
        for (VariantRun run : runs) {
            channelResults.put(run.channel().type(), run.results());
            channels.add(run.channel());
        }

        List<SearchResult> finalResults = mergeChannels(
                channelResults, executionOrder, historyAware
        ).stream()
                .limit(Math.max(topK, 0))
                .toList();
        logger.info("多查询检索完成: variants={}, fallback={}, channels={}, results={}",
                plan.variants().stream().map(RagQueryPlanner.QueryVariant::type).toList(),
                plan.fallback(), channels.size(), finalResults.size());
        return new RetrievalOutcome(finalResults, plan, List.copyOf(channels));
    }

    private List<VariantRun> executeSequential(List<RagQueryPlanner.QueryVariant> executionOrder,
                                               String userId,
                                               String requesterId,
                                               int topK) {
        List<VariantRun> runs = new ArrayList<>(executionOrder.size());
        for (int index = 0; index < executionOrder.size(); index++) {
            runs.add(executeVariant(executionOrder.get(index), index + 1, userId, requesterId, topK));
        }
        return runs;
    }

    /**
     * 无历史时先执行原问题；只有候选不足 topK 才执行关键词补位。
     */
    private List<VariantRun> executeOriginalFirstWithFill(
            List<RagQueryPlanner.QueryVariant> executionOrder,
            String userId,
            String requesterId,
            int topK
    ) {
        List<VariantRun> runs = new ArrayList<>();
        for (int index = 0; index < executionOrder.size(); index++) {
            VariantRun run = executeVariant(
                    executionOrder.get(index), index + 1, userId, requesterId, topK
            );
            runs.add(run);
            if (run.results().size() >= Math.max(topK, 1)) {
                break;
            }
        }
        return runs;
    }

    private List<VariantRun> executeParallel(List<RagQueryPlanner.QueryVariant> executionOrder,
                                             String userId,
                                             String requesterId,
                                             int topK) {
        List<CompletableFuture<VariantRun>> futures = new ArrayList<>(executionOrder.size());
        for (int index = 0; index < executionOrder.size(); index++) {
            RagQueryPlanner.QueryVariant variant = executionOrder.get(index);
            int executionRank = index + 1;
            futures.add(CompletableFuture.supplyAsync(
                    () -> executeVariant(variant, executionRank, userId, requesterId, topK),
                    executor()
            ));
        }
        List<VariantRun> runs = new ArrayList<>(futures.size());
        for (CompletableFuture<VariantRun> future : futures) {
            runs.add(future.join());
        }
        return runs;
    }

    private VariantRun executeVariant(RagQueryPlanner.QueryVariant variant,
                                      int executionRank,
                                      String userId,
                                      String requesterId,
                                      int topK) {
            long started = System.nanoTime();
            try {
                List<SearchResult> results = hybridSearchService.searchWithPermission(
                        variant.query(), userId, requesterId, Math.max(topK, 1)
                );
                List<String> modes = new ArrayList<>();
                for (SearchResult result : results) {
                    if (result == null) {
                        continue;
                    }
                    result.setRetrievalQuery(variant.query());
                    result.setQueryVariantType(variant.type());
                    result.setQueryVariantRank(executionRank);
                    if (result.getMatchedQueryVariants() == null) {
                        result.setMatchedQueryVariants(new ArrayList<>());
                    }
                    if (!result.getMatchedQueryVariants().contains(variant.type())) {
                        result.getMatchedQueryVariants().add(variant.type());
                    }
                    String mode = result.getRetrievalMode() == null ? "UNKNOWN" : result.getRetrievalMode();
                    if (!modes.contains(mode)) {
                        modes.add(mode);
                    }

                }
                return new VariantRun(
                        new RetrievalChannel(
                        variant.type(),
                        variant.query(),
                        executionRank,
                        results.size(),
                        List.copyOf(modes),
                        elapsedMs(started),
                        false
                        ),
                        results
                );
            } catch (Exception exception) {
                logger.warn("查询变体检索失败，继续其他通道: type={}, error={}",
                        variant.type(), exception.getMessage());
                return new VariantRun(
                        new RetrievalChannel(
                                variant.type(),
                                variant.query(),
                                executionRank,
                                0,
                                List.of(),
                                elapsedMs(started),
                                true
                        ),
                        List.of()
                );
            }
    }

    /**
     * 无历史：保持原问题排序，其他通道只补缺。
     * 有历史：改写与原问题按排名交替；关键词最后按排名补缺。
     */
    private List<SearchResult> mergeChannels(
            Map<String, List<SearchResult>> channelResults,
            List<RagQueryPlanner.QueryVariant> executionOrder,
            boolean historyAware
    ) {
        Map<String, SearchResult> merged = new LinkedHashMap<>();
        if (!historyAware) {
            for (RagQueryPlanner.QueryVariant variant : executionOrder) {
                for (SearchResult result : channelResults.getOrDefault(variant.type(), List.of())) {
                    appendResult(merged, result, variant.type());
                }
            }
            return new ArrayList<>(merged.values());
        }

        int maxDepth = executionOrder.stream()
                .mapToInt(variant -> channelResults.getOrDefault(variant.type(), List.of()).size())
                .max()
                .orElse(0);
        for (int rank = 0; rank < maxDepth; rank++) {
            for (RagQueryPlanner.QueryVariant variant : executionOrder) {
                List<SearchResult> results = channelResults.getOrDefault(variant.type(), List.of());
                if (rank < results.size()) {
                    appendResult(merged, results.get(rank), variant.type());
                }
            }
        }
        return new ArrayList<>(merged.values());
    }

    private void appendResult(Map<String, SearchResult> merged,
                              SearchResult result,
                              String variantType) {
        SearchResult existing = merged.get(dedupKey(result));
        if (existing == null) {
            merged.put(dedupKey(result), result);
            return;
        }
        if (existing.getMatchedQueryVariants() == null) {
            existing.setMatchedQueryVariants(new ArrayList<>());
        }
        if (!existing.getMatchedQueryVariants().contains(variantType)) {
            existing.getMatchedQueryVariants().add(variantType);
        }
    }

    private List<RagQueryPlanner.QueryVariant> executionOrder(
            RagQueryPlanner.QueryPlan plan,
            List<Map<String, String>> history
    ) {
        if (plan == null || plan.variants().isEmpty()) {
            return List.of();
        }
        Map<String, RagQueryPlanner.QueryVariant> byType = new LinkedHashMap<>();
        for (RagQueryPlanner.QueryVariant variant : plan.variants()) {
            byType.putIfAbsent(variant.type(), variant);
        }
        List<RagQueryPlanner.QueryVariant> ordered = new ArrayList<>();
        if (history != null && !history.isEmpty()) {
            addIfPresent(ordered, byType, RagQueryPlanner.REWRITE);
            addIfPresent(ordered, byType, RagQueryPlanner.ORIGINAL);
            addIfPresent(ordered, byType, RagQueryPlanner.KEYWORDS);
        } else {
            addIfPresent(ordered, byType, RagQueryPlanner.ORIGINAL);
            addIfPresent(ordered, byType, RagQueryPlanner.REWRITE);
            addIfPresent(ordered, byType, RagQueryPlanner.KEYWORDS);
        }
        return ordered.stream().limit(3).toList();
    }

    private void addIfPresent(List<RagQueryPlanner.QueryVariant> ordered,
                              Map<String, RagQueryPlanner.QueryVariant> byType,
                              String type) {
        RagQueryPlanner.QueryVariant variant = byType.get(type);
        if (variant != null) {
            ordered.add(variant);
        }
    }

    private String dedupKey(SearchResult result) {
        String instance = result.getDocumentInstanceId();
        if (instance == null || instance.isBlank()) {
            instance = result.getFileMd5();
        }
        return instance + ":" + result.getChunkId();
    }

    private long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }

    public record RetrievalOutcome(
            List<SearchResult> results,
            RagQueryPlanner.QueryPlan queryPlan,
            List<RetrievalChannel> channels
    ) {
        public RetrievalOutcome {
            results = results == null ? List.of() : List.copyOf(results);
            channels = channels == null ? List.of() : List.copyOf(channels);
        }
    }

    private record VariantRun(RetrievalChannel channel, List<SearchResult> results) {
    }

    public record RetrievalChannel(
            String type,
            String query,
            int executionRank,
            int returnedCount,
            List<String> retrievalModes,
            long latencyMs,
            boolean failed
    ) {
        public RetrievalChannel {
            retrievalModes = retrievalModes == null ? List.of() : List.copyOf(retrievalModes);
        }
    }
}
