package com.cloudscaletrade;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
@Component
@ConditionalOnProperty(name="app.workers-enabled",havingValue="true",matchIfMissing=true)
public class OutboxRelay {
    private final JdbcTemplate db;
    private final KafkaTemplate<String,String> kafka;
    private final TransactionTemplate tx;
    public OutboxRelay(JdbcTemplate db, KafkaTemplate<String,String> kafka, TransactionTemplate tx) { this.db=db; this.kafka=kafka; this.tx=tx; }
    @Scheduled(fixedDelayString="${app.relay-delay-ms:300}")
    public void publish() {
        try {
            tx.executeWithoutResult(status->{
                // A single relay leader preserves per-account order across app instances.
                if(!Boolean.TRUE.equals(db.queryForObject("SELECT pg_try_advisory_xact_lock(7301123)",Boolean.class))) return;
                var rows=db.queryForList("SELECT * FROM outbox WHERE published_at IS NULL ORDER BY sequence LIMIT 10 FOR UPDATE");
                for(var row:rows) {
                    try {
                        kafka.send((String)row.get("topic"),row.get("account_id").toString(),(String)row.get("payload")).get(20,TimeUnit.SECONDS);
                    } catch(Exception e) {
                        if(e instanceof InterruptedException) Thread.currentThread().interrupt();
                        throw new IllegalStateException("Outbox send failed; batch will retry",e);
                    }
                    db.update("UPDATE outbox SET published_at=now() WHERE sequence=?",row.get("sequence"));
                }
            });
        } catch(RuntimeException e) { LoggerFactory.getLogger(getClass()).warn("Outbox batch rolled back: {}",e.toString()); }
    }
}
