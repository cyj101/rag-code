package cn.edu.sit.ragbackend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "ai.rerank")
public class RerankProperties {

    private Boolean enabled = false;
    private String apiUrl = "https://dashscope.aliyuncs.com/api/v1/services/rerank/text-rerank/text-rerank";
    private String apiKey;
    private String model = "qwen3.7-text-rerank";
    private Integer candidateCount = 5;
    private Integer candidateFusionDepth = 3;
    private Integer timeoutMs = 1500;
    private Integer maxDocumentChars = 1600;
}
