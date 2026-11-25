package cn.edu.sit.ragbackend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "ai.retrieval.rrf")
public class RrfProperties {

    private Integer k = 60;
    private Integer channelCandidateK = 40;
    private Integer fusionDepth = 3;
    private Double denseWeight = 1.0d;
    private Double bm25Weight = 1.0d;
    private Integer numCandidatesMultiplier = 5;
    private Double minScore = 0d;
}
