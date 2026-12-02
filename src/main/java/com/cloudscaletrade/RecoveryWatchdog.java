package com.cloudscaletrade;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
@Component
@ConditionalOnProperty(name="app.workers-enabled",havingValue="true",matchIfMissing=true)
public class RecoveryWatchdog {
    private final JdbcTemplate db;
    private final OrderLifecycle lifecycle;
    private final int seconds;
    public RecoveryWatchdog(JdbcTemplate db,OrderLifecycle lifecycle,@Value("${app.stalled-after-seconds:300}") int seconds) {
        this.db=db;this.lifecycle=lifecycle;this.seconds=seconds;
    }
    @Scheduled(fixedDelayString="${app.recovery-delay-ms:30000}")
    public void scan() {
        var rows=db.queryForList("SELECT id,status FROM orders WHERE status IN ('SUBMITTED','VALIDATED','EXECUTED') AND updated_at < now()-(? * interval '1 second') ORDER BY updated_at LIMIT 100",seconds);
        for(var row:rows) lifecycle.failIfStalled((UUID)row.get("id"),(String)row.get("status"),seconds);
        db.update("DELETE FROM auth_throttle WHERE window_start<now()-interval '1 day'");
    }
}
