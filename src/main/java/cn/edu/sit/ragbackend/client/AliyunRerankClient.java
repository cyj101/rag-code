package cn.edu.sit.ragbackend.client;

import cn.edu.sit.ragbackend.config.RerankProperties;
import cn.edu.sit.ragbackend.service.ModelProviderConfigService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 阿里云 DashScope text-rerank API 适配器。凭据默认复用当前激活的 Embedding provider。
 */
@Component
public class AliyunRerankClient {

    private static final Logger logger = LoggerFactory.getLogger(AliyunRerankClient.class);

    private final RerankProperties properties;
    private final ModelProviderConfigService modelProviderConfigService;
    private final ObjectMapper objectMapper;
    private final WebClient webClient;

    public AliyunRerankClient(RerankProperties properties,
                              ModelProviderConfigService modelProviderConfigService,
                              ObjectMapper objectMapper) {
        this.properties = properties;
        this.modelProviderConfigService = modelProviderConfigService;
        this.objectMapper = objectMapper;
        this.webClient = WebClient.builder().build();
    }

    public List<RerankScore> rerank(String query, List<String> documents) {
        if (query == null || query.isBlank() || documents == null || documents.isEmpty()) {
            throw new IllegalArgumentException("rerank 查询或文档为空");
        }
        String apiKey = resolveApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("未配置 rerank API Key");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", properties.getModel());
        payload.put("input", Map.of(
                "query", query,
                "documents", documents
        ));
        payload.put("parameters", Map.of(
                "return_documents", false,
                "top_n", documents.size()
        ));

        long started = System.nanoTime();
        String raw = webClient
                .post()
                .uri(properties.getApiUrl())
                .header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(payload)
                .retrieve()
                .bodyToMono(String.class)
                .block(Duration.ofMillis(Math.max(properties.getTimeoutMs(), 1)));
        logger.info("rerank API 完成: model={}, documents={}, latencyMs={}",
                properties.getModel(), documents.size(),
                (System.nanoTime() - started) / 1_000_000L);
        return parseResponse(raw, documents.size());
    }

    List<RerankScore> parseResponse(String raw, int documentCount) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("rerank API 返回空响应");
        }
        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode results = root.path("output").path("results");
            if (!results.isArray()) {
                results = root.path("results");
            }
            if (!results.isArray()) {
                throw new IllegalStateException("rerank API 响应缺少 output.results");
            }
            List<RerankScore> scores = new ArrayList<>();
            for (JsonNode item : results) {
                int index = item.path("index").asInt(-1);
                double score = item.path("relevance_score").asDouble(Double.NaN);
                if (index < 0 || index >= documentCount || Double.isNaN(score)) {
                    throw new IllegalStateException("rerank API 返回非法 index 或 score");
                }
                scores.add(new RerankScore(index, score));
            }
            if (scores.isEmpty()) {
                throw new IllegalStateException("rerank API 未返回结果");
            }
            return List.copyOf(scores);
        } catch (Exception exception) {
            throw new IllegalStateException("rerank API 响应解析失败: " + exception.getMessage(), exception);
        }
    }

    private String resolveApiKey() {
        if (properties.getApiKey() != null && !properties.getApiKey().isBlank()) {
            return properties.getApiKey().trim();
        }
        return modelProviderConfigService
                .getActiveProvider(ModelProviderConfigService.SCOPE_EMBEDDING)
                .apiKey();
    }

    public record RerankScore(int index, double score) {
    }
}
