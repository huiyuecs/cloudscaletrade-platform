package com.cloudscaletrade;
import java.util.*;
import io.micrometer.core.instrument.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
@Component
public class Observability {
    public Observability(JdbcTemplate db,MeterRegistry registry) {
        gauge(db,registry,"trading.outbox.pending","SELECT count(*) FROM outbox WHERE published_at IS NULL");
        gauge(db,registry,"trading.outbox.oldest.seconds","SELECT coalesce(extract(epoch FROM now()-min(created_at)),0) FROM outbox WHERE published_at IS NULL");
        gauge(db,registry,"trading.orders.failed","SELECT count(*) FROM orders WHERE status='FAILED'");
        gauge(db,registry,"trading.deadletters.total","SELECT count(*) FROM dead_letters");
        gauge(db,registry,"trading.orders.settled","SELECT count(*) FROM orders WHERE status='SETTLED'");
    }
    private void gauge(JdbcTemplate db,MeterRegistry registry,String name,String sql) {
        Gauge.builder(name,db,j->{try { return j.queryForObject(sql,Double.class); } catch(RuntimeException e) { return Double.NaN; } }).register(registry);
    }
}
