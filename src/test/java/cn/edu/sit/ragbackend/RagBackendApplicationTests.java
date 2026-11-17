package cn.edu.sit.ragbackend;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:rag_backend;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "elasticsearch.init.enabled=false",
        "spring.kafka.bootstrap-servers=127.0.0.1:9092",
        "jwt.secret-key=m9pvAMJwWq65K+5GAyIrjTLCZLD1OYPKBlo5b3Y7fII="
})
class RagBackendApplicationTests
{

    @Test
    void contextLoads()
    {
    }

}
