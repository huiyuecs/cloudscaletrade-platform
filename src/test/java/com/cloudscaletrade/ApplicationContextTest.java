package com.cloudscaletrade;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
@SpringBootTest(properties={"app.workers-enabled=false","spring.flyway.enabled=false","spring.kafka.admin.auto-create=false"})
class ApplicationContextTest {
    @Autowired ApplicationContext context;
    @Test void defaultAndDltFactoriesBothExist() {
        assertThat(context.getBean("kafkaListenerContainerFactory")).isInstanceOf(ConcurrentKafkaListenerContainerFactory.class);
        assertThat(context.getBean("dltFactory")).isInstanceOf(ConcurrentKafkaListenerContainerFactory.class);
        assertThat(context.containsBean("orderConsumers")).isFalse();
        assertThat(context.containsBean("outboxRelay")).isFalse();
    }
}
