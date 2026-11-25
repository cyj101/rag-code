package cn.edu.sit.ragbackend.service;

import cn.edu.sit.ragbackend.config.RrfProperties;
import cn.edu.sit.ragbackend.config.RerankProperties;
import cn.edu.sit.ragbackend.entity.SearchResult;
import cn.edu.sit.ragbackend.model.FileUpload;
import cn.edu.sit.ragbackend.repository.FileUploadRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 阶段 3 检索编排：查询规划 → 批量 Embedding → 独立 KNN/BM25 通道 → Java RRF。
 */
@Service
public class RagRetrievalService {

    private static final Logger logger = LoggerFactory.getLogger(RagRetrievalService.class);

    private final RagQueryPlanner queryPlanner;
    private final ElasticsearchChannelSearchService channelSearchService;
    private final RrfFusionService fusionService;
    private final SearchAccessResolver accessResolver;
    private final FileUploadRepository fileUploadRepository;
    private final RrfProperties rrfProperties;
    private final RerankService rerankService;
    private final RerankProperties rerankProperties;

    public RagRetrievalService(
            RagQueryPlanner queryPlanner,
            ElasticsearchChannelSearchService channelSearchService,
            RrfFusionService fusionService,
            SearchAccessResolver accessResolver,
            FileUploadRepository fileUploadRepository,
            RrfProperties rrfProperties,
            RerankService rerankService,
            RerankProperties rerankProperties
    ) {
        this.queryPlanner = queryPlanner;
        this.channelSearchService = channelSearchService;
        this.fusionService = fusionService;
        this.accessResolver = accessResolver;
        this.fileUploadRepository = fileUploadRepository;
        this.rrfProperties = rrfProperties;
        this.rerankService = rerankService;
        this.rerankProperties = rerankProperties;
    }

    public RetrievalOutcome retrieve(String originalQuestion,
                                     List<Map<String, String>> history,
                                     String userId,
                                     String requesterId,
                                     int topK) {
        RagQueryPlanner.QueryPlan queryPlan = queryPlanner.plan(originalQuestion, history, requesterId);
        List<RagQueryPlanner.QueryVariant> activeVariants = activeVariants(queryPlan, history);
        if (activeVariants.isEmpty()) {
            return emptyOutcome(queryPlan, "EMPTY_QUERY_PLAN");
        }

        SearchAccessResolver.SearchAccess access;
        try {
            access = userId == null || userId.isBlank()
                    ? accessResolver.publicOnly()
                    : accessResolver.resolve(userId);
        } catch (Exception exception) {
            logger.error("解析检索权限失败，拒绝召回: userId={}, error={}", userId, exception.getMessage());
            return emptyOutcome(queryPlan, "PERMISSION_RESOLUTION_FAILED");
        }

        int channelCandidateK = rrfProperties.getChannelCandidateK() == null
                ? 40
                : Math.max(rrfProperties.getChannelCandidateK(), 1);
        List<ElasticsearchChannelSearchService.ChannelResult> channels =
                channelSearchService.search(activeVariants, access, requesterId, channelCandidateK);
        RrfFusionService.RrfOutcome fused;
        RerankService.RerankOutcome reranked = null;
        if (Boolean.TRUE.equals(rerankProperties.getEnabled())) {
            int candidateCount = Math.max(
                    rerankProperties.getCandidateCount() == null ? 20 : rerankProperties.getCandidateCount(),
                    topK
            );
            int candidateDepth = Math.max(
                    rerankProperties.getCandidateFusionDepth() == null
                            ? 20
                            : rerankProperties.getCandidateFusionDepth(),
                    rrfProperties.getFusionDepth() == null ? 3 : rrfProperties.getFusionDepth()
            );
            fused = fusionService.fuse(channels, candidateCount, candidateDepth);
            reranked = rerankService.rerank(
                    rerankQuery(originalQuestion, queryPlan),
                    fused.results(),
                    Math.max(topK, 0)
            );
        } else {
            fused = fusionService.fuse(channels, Math.max(topK, 0));
        }
        List<SearchResult> finalResults = reranked == null ? fused.results() : reranked.results();
        attachFileNames(finalResults);

        logger.info("RRF 检索完成: variants={}, channels={}, union={}, returned={}, mode={}, strategy={}",
                activeVariants.stream().map(RagQueryPlanner.QueryVariant::type).toList(),
                channels.size(),
                fused.stats().unionCandidateCount(),
                finalResults.size(),
                finalResults.isEmpty() ? "EMPTY_RRF" : finalResults.get(0).getRetrievalMode(),
                finalResults.isEmpty() ? "NONE" : finalResults.get(0).getRetrievalStrategy());
        return new RetrievalOutcome(
                finalResults,
                queryPlan,
                channels,
                fused.stats(),
                reranked == null ? null : reranked.trace(),
                null
        );
    }

    private RetrievalOutcome emptyOutcome(RagQueryPlanner.QueryPlan queryPlan, String error) {
        return new RetrievalOutcome(
                List.of(),
                queryPlan,
                List.of(),
                new RrfFusionService.RrfStats(0, 0, 0, 0, 0, 0, 0, Map.of()),
                null,
                error
        );
    }

    private String rerankQuery(String originalQuestion, RagQueryPlanner.QueryPlan queryPlan) {
        if (queryPlan != null) {
            for (RagQueryPlanner.QueryVariant variant : queryPlan.variants()) {
                if (RagQueryPlanner.REWRITE.equals(variant.type()) && !variant.query().isBlank()) {
                    return variant.query();
                }
            }
        }
        return originalQuestion;
    }

    private List<RagQueryPlanner.QueryVariant> activeVariants(
            RagQueryPlanner.QueryPlan plan,
            List<Map<String, String>> history
    ) {
        if (plan == null || plan.variants().isEmpty()) {
            return List.of();
        }
        if (history != null && !history.isEmpty()) {
            return plan.variants().stream().limit(3).toList();
        }
        return plan.variants().stream()
                .filter(variant -> RagQueryPlanner.ORIGINAL.equals(variant.type()))
                .limit(1)
                .toList();
    }

    private void attachFileNames(List<SearchResult> results) {
        if (results == null || results.isEmpty()) {
            return;
        }
        Map<String, String> instanceNames = new HashMap<>();
        List<Long> instanceIds = new ArrayList<>();
        for (SearchResult result : results) {
            try {
                if (result.getDocumentInstanceId() != null && !result.getDocumentInstanceId().isBlank()) {
                    instanceIds.add(Long.parseLong(result.getDocumentInstanceId()));
                }
            } catch (NumberFormatException ignored) {
                // Older records may use fileMd5 as instance identity.
            }
        }
        if (!instanceIds.isEmpty()) {
            for (FileUpload upload : fileUploadRepository.findAllById(instanceIds)) {
                instanceNames.put(String.valueOf(upload.getId()), upload.getFileName());
            }
        }
        results.forEach(result -> {
            String name = instanceNames.get(result.getDocumentInstanceId());
            if (name != null) {
                result.setFileName(name);
            }
        });
    }

    public record RetrievalOutcome(
            List<SearchResult> results,
            RagQueryPlanner.QueryPlan queryPlan,
            List<ElasticsearchChannelSearchService.ChannelResult> channels,
            RrfFusionService.RrfStats rrfStats,
            RerankService.RerankTrace rerankTrace,
            String error
    ) {
        public RetrievalOutcome {
            results = results == null ? List.of() : List.copyOf(results);
            channels = channels == null ? List.of() : List.copyOf(channels);
        }
    }
}
