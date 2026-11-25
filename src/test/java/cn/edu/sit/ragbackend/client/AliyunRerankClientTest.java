package cn.edu.sit.ragbackend.client;

import cn.edu.sit.ragbackend.config.RerankProperties;
import cn.edu.sit.ragbackend.service.ModelProviderConfigService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class AliyunRerankClientTest {

    @Test
    void parsesDashScopeRerankResponse() {
        AliyunRerankClient client = new AliyunRerankClient(
                new RerankProperties(),
                mock(ModelProviderConfigService.class),
                new ObjectMapper()
        );

        List<AliyunRerankClient.RerankScore> scores = client.parseResponse("""
                {
                  "output": {
                    "results": [
                      {"index": 1, "relevance_score": 0.91},
                      {"index": 0, "relevance_score": 0.42}
                    ]
                  },
                  "usage": {"total_tokens": 21}
                }
                """, 2);

        assertEquals(new AliyunRerankClient.RerankScore(1, 0.91), scores.get(0));
        assertEquals(new AliyunRerankClient.RerankScore(0, 0.42), scores.get(1));
    }
}
