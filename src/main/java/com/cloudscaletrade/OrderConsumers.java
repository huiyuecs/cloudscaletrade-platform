package com.cloudscaletrade;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
@Component
@ConditionalOnProperty(name="app.workers-enabled",havingValue="true",matchIfMissing=true)
public class OrderConsumers {
    private final EventStore events;
    private final OrderLifecycle lifecycle;
    private final TradingPipeline pipeline;
    private final JdbcTemplate db;
    public OrderConsumers(TradingPipeline pipeline, JdbcTemplate db,EventStore events,OrderLifecycle lifecycle) { this.pipeline=pipeline; this.db=db;this.events=events;this.lifecycle=lifecycle; }
    @KafkaListener(topics="orders.submitted",groupId="order-validation",concurrency="3")
    public void validate(ConsumerRecord<String,String> r) { pipeline.process("validation",r.value(),r.key()); }
    @KafkaListener(topics="orders.validated",groupId="order-execution",concurrency="3")
    public void execute(ConsumerRecord<String,String> r) { pipeline.process("execution",r.value(),r.key()); }
    @KafkaListener(topics="orders.executed",groupId="portfolio-updates",concurrency="3")
    public void settle(ConsumerRecord<String,String> r) { pipeline.process("portfolio",r.value(),r.key()); }
    // Separate container: DLT persistence failures retry indefinitely, never create DLT.DLT loops.
    @KafkaListener(topics={"orders.submitted.DLT","orders.validated.DLT","orders.executed.DLT"},groupId="dead-letter-audit",containerFactory="dltFactory")
    @org.springframework.transaction.annotation.Transactional
    public void deadLetter(ConsumerRecord<String,String> r) {
        db.update("INSERT INTO dead_letters(topic,partition_id,offset_id,message_key,payload) VALUES (?,?,?,?,?) ON CONFLICT DO NOTHING",
            r.topic(),r.partition(),r.offset(),r.key(),r.value()==null?"null":r.value());
        try {
            var event=events.parse(r.value());
            if(!event.accountId().toString().equals(r.key())) return;
            String expected=switch(r.topic()) { case "orders.submitted.DLT" -> "SUBMITTED"; case "orders.validated.DLT" -> "VALIDATED"; default -> "EXECUTED"; };
            if(!expected.equals(event.type())) return;
            if(db.queryForObject("SELECT count(*) FROM orders WHERE id=? AND account_id=?",Long.class,event.orderId(),event.accountId())==0) return;
            lifecycle.fail(event.orderId(),expected,"DLT: "+r.topic()+" partition "+r.partition()+" offset "+r.offset());
        } catch(IllegalArgumentException ignored) { /* Poison envelopes stay available for manual diagnosis. */ }
    }
}
