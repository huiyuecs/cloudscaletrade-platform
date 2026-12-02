package com.cloudscaletrade;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.junit.jupiter.*;
@Testcontainers
class TradingIntegrationTest extends TradingScenarios {
    @Container static PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:17-alpine");
    @Container static KafkaContainer kafka=new KafkaContainer("apache/kafka:4.0.2");
    // Stop consumers and the relay before Testcontainers removes their dependencies.
    @org.junit.jupiter.api.AfterAll
    static void stopWorkers(@org.springframework.beans.factory.annotation.Autowired
            org.springframework.kafka.config.KafkaListenerEndpointRegistry listeners,
            @org.springframework.beans.factory.annotation.Autowired
            org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler scheduler) {
        listeners.stop();
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(20);
        scheduler.shutdown();
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",postgres::getJdbcUrl);
        r.add("spring.datasource.username",postgres::getUsername);
        r.add("spring.datasource.password",postgres::getPassword);
        r.add("spring.kafka.bootstrap-servers",kafka::getBootstrapServers);
    }
}
