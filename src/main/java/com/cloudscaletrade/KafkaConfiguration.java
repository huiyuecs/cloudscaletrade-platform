package com.cloudscaletrade;
import java.util.*;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.*;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.*;
import org.springframework.util.backoff.FixedBackOff;
@Configuration
public class KafkaConfiguration {
    @Bean
    public org.springframework.kafka.core.KafkaAdmin.NewTopics topics() {
        List<NewTopic> topics=new ArrayList<>();
        for(String name:List.of("orders.submitted","orders.validated","orders.executed")) {
            topics.add(TopicBuilder.name(name).partitions(6).replicas(1).build());
            topics.add(TopicBuilder.name(name+".DLT").partitions(6).replicas(1).build());
        }
        return new org.springframework.kafka.core.KafkaAdmin.NewTopics(topics.toArray(NewTopic[]::new));
    }
    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String,String> kafka) {
        var recoverer=new DeadLetterPublishingRecoverer(kafka,(record,ex)->new TopicPartition(record.topic()+".DLT",record.partition()));
        recoverer.setFailIfSendResultIsError(true);
        // Blocking retries retain partition order until the record is recovered to DLT.
        return new DefaultErrorHandler(recoverer,new FixedBackOff(1000L,3L));
    }
}
