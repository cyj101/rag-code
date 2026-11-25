package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.client.EmbeddingClient;
import cn.edu.sit.ragbackend.config.RrfProperties;
import cn.edu.sit.ragbackend.entity.EsDocument;
import cn.edu.sit.ragbackend.entity.SearchResult;
import com.fasterxml.jackson.annotation.JsonIgnore;
import co.elastic.clients.elasticsearch.ElasticsearchClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 执行相互独立的 KNN 与 BM25 通道。每个 ES 请求都携带同一套权限预过滤条件。
 */
@Service
public class ElasticsearchChannelSearchService {

    public static final String KNN = "KNN";
    public static final String BM25 = "BM25";

    private static final Logger logger = LoggerFactory.getLogger(ElasticsearchChannelSearchService.class);

    private final ElasticsearchClient esClient;
    private final EmbeddingClient embeddingClient;
    private final Executor executor;
    private final RrfProperties properties;

    @Autowired
    public ElasticsearchChannelSearchService(
            ElasticsearchClient esClient,
            EmbeddingClient embeddingClient,
            @Qualifier("ragRetrievalExecutor") ThreadPoolTaskExecutor executor,
            RrfProperties properties
    ) {
        this(esClient, embeddingClient, (Executor) executor, properties);
    }

    ElasticsearchChannelSearchService(ElasticsearchClient esClient,
                                      EmbeddingClient embeddingClient,
                                      Executor executor) {
        this(esClient, embeddingClient, executor, new RrfProperties());
    }

    ElasticsearchChannelSearchService(ElasticsearchClient esClient,
                                      EmbeddingClient embeddingClient,
                                      Executor executor,
                                      RrfProperties properties) {
        this.esClient = esClient;
        this.embeddingClient = embeddingClient;
        this.executor = executor == null ? Runnable::run : executor;
        this.properties = properties == null ? new RrfProperties() : properties;
    }

    public List<ChannelResult> search(
            List<RagQueryPlanner.QueryVariant> variants,
            SearchAccessResolver.SearchAccess access,
            String requesterId,
            int channelK
    ) {
        if (variants == null || variants.isEmpty()) {
            return List.of();
        }
        int normalizedK = Math.max(channelK, 1);
        List<String> queries = variants.stream()
                .map(RagQueryPlanner.QueryVariant::query)
                .toList();

        List<float[]> vectors = null;
        String embeddingError = null;
        try {
            vectors = embeddingClient.embed(
                    queries,
                    requesterId == null || requesterId.isBlank() ? "system" : requesterId,
                    EmbeddingClient.UsageType.QUERY
            );
            if (vectors == null || vectors.size() != variants.size()) {
                embeddingError = "查询向量数量与查询变体数量不一致";
                vectors = null;
            }
        } catch (Exception exception) {
            embeddingError = exception.getMessage();
            logger.warn("批量查询 Embedding 失败，KNN 通道将记为失败: {}", embeddingError);
        }

        List<ChannelTask> tasks = new ArrayList<>(variants.size() * 2);
        for (int index = 0; index < variants.size(); index++) {
            RagQueryPlanner.QueryVariant variant = variants.get(index);
            tasks.add(new ChannelTask(variant, KNN, vectors == null ? null : vectors.get(index), null,
                    embeddingError));
            tasks.add(new ChannelTask(variant, BM25, null, variant.query(), null));
        }

        List<CompletableFuture<ChannelResult>> futures = tasks.stream()
                .map(task -> CompletableFuture.supplyAsync(
                        () -> execute(task, access, normalizedK),
                        executor
                ))
                .toList();
        List<ChannelResult> results = new ArrayList<>(futures.size());
        for (CompletableFuture<ChannelResult> future : futures) {
            results.add(future.join());
        }
        return List.copyOf(results);
    }

    private ChannelResult execute(
            ChannelTask task,
            SearchAccessResolver.SearchAccess access,
            int channelK
    ) {
        long started = System.nanoTime();
        if (task.embeddingError() != null) {
            return failed(task, started, task.embeddingError());
        }
        try {
            List<SearchResult> hits = KNN.equals(task.modality())
                    ? executeKnn(task, access, channelK)
                    : executeBm25(task, access, channelK);
            return new ChannelResult(
                    channelId(task),
                    task.variant().type(),
                    task.modality(),
                    task.variant().query(),
                    hits,
                    elapsedMs(started),
                    false,
                    null
            );
        } catch (Exception exception) {
            logger.warn("ES 检索通道失败: channel={}, error={}", channelId(task), exception.getMessage());
            return failed(task, started, exception.getMessage());
        }
    }

    private List<SearchResult> executeKnn(
            ChannelTask task,
            SearchAccessResolver.SearchAccess access,
            int channelK
    ) throws Exception {
        List<Float> vector = toFloatList(task.vector());
        int multiplier = properties.getNumCandidatesMultiplier() == null
                ? 5
                : Math.max(properties.getNumCandidatesMultiplier(), 1);
        int numCandidates = Math.max(channelK, channelK * multiplier);
        return esClient.search(s -> s
                        .index("knowledge_base")
                        .knn(kn -> kn
                                .field("vector")
                                .queryVector(vector)
                                .k(channelK)
                                .numCandidates(numCandidates)
                                .filter(access.filter())
                        )
                        .source(src -> src.filter(filter -> filter.excludes("vector")))
                        .size(channelK)
                        .trackTotalHits(track -> track.enabled(false)),
                EsDocument.class
        ).hits().hits().stream()
                .filter(hit -> hit.source() != null)
                .map(hit -> toSearchResult(
                        hit.source(), hit.score(), task.variant(), KNN
                ))
                .toList();
    }

    private List<SearchResult> executeBm25(
            ChannelTask task,
            SearchAccessResolver.SearchAccess access,
            int channelK
    ) throws Exception {
        return esClient.search(s -> s
                        .index("knowledge_base")
                        .query(q -> q.bool(b -> b
                                .must(must -> must.match(match -> match
                                        .field("textContent")
                                        .query(task.query())))
                                .filter(access.filter())
                        ))
                        .source(src -> src.filter(filter -> filter.excludes("vector")))
                        .size(channelK)
                        .trackTotalHits(track -> track.enabled(false)),
                EsDocument.class
        ).hits().hits().stream()
                .filter(hit -> hit.source() != null)
                .map(hit -> toSearchResult(
                        hit.source(), hit.score(), task.variant(), BM25
                ))
                .toList();
    }

    private SearchResult toSearchResult(
            EsDocument source,
            Double score,
            RagQueryPlanner.QueryVariant variant,
            String modality
    ) {
        SearchResult result = new SearchResult(
                source.getFileMd5(),
                source.getDocumentInstanceId(),
                source.getParentId(),
                source.getChunkId(),
                source.getTextContent(),
                score,
                source.getUserId(),
                source.getOrgTag(),
                source.isPublic(),
                null,
                source.getPageNumber(),
                source.getCharStart(),
                source.getCharEnd(),
                source.getSectionPath(),
                source.getAnchorText(),
                modality,
                source.getTextContent()
        );
        result.setRetrievalQuery(variant.query());
        result.setQueryVariantType(variant.type());
        result.getMatchedQueryVariants().add(variant.type());
        return result;
    }

    private List<Float> toFloatList(float[] raw) {
        List<Float> vector = new ArrayList<>(raw.length);
        for (float value : raw) {
            vector.add(value);
        }
        return vector;
    }

    private ChannelResult failed(ChannelTask task, long started, String error) {
        return new ChannelResult(
                channelId(task),
                task.variant().type(),
                task.modality(),
                task.variant().query(),
                List.of(),
                elapsedMs(started),
                true,
                error
        );
    }

    private String channelId(ChannelTask task) {
        return task.variant().type() + "_" + task.modality();
    }

    private long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }

    private record ChannelTask(
            RagQueryPlanner.QueryVariant variant,
            String modality,
            float[] vector,
            String query,
            String embeddingError
    ) {
    }

    public record ChannelResult(
            String id,
            String queryVariant,
            String modality,
            String query,
            @JsonIgnore List<SearchResult> hits,
            int returnedCount,
            long latencyMs,
            boolean failed,
            String error
    ) {
        public ChannelResult(
                String id,
                String queryVariant,
                String modality,
                String query,
                List<SearchResult> hits,
                long latencyMs,
                boolean failed,
                String error
        ) {
            this(
                    id, queryVariant, modality, query,
                    hits, hits == null ? 0 : hits.size(),
                    latencyMs, failed, error
            );
        }

        public ChannelResult {
            hits = hits == null ? List.of() : List.copyOf(hits);
        }
    }
}
