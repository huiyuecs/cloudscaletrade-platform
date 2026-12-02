package com.cloudscaletrade;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import jakarta.annotation.PreDestroy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
@RestController
public class AccountEvents {
    private final ScheduledExecutorService executor=Executors.newScheduledThreadPool(2);
    private final JdbcTemplate db;
    private final AccountAccess access;
    public AccountEvents(JdbcTemplate db,AccountAccess access) { this.db=db;this.access=access; }
    @GetMapping(value="/api/accounts/{id}/events",produces="text/event-stream")
    public SseEmitter events(@PathVariable UUID id) {
        access.requireOwner(id);
        var emitter=new SseEmitter(120000L);
        var handle=new AtomicReference<ScheduledFuture<?>>();
        Runnable cleanup=()->{ var task=handle.get(); if(task!=null) task.cancel(false); };
        emitter.onCompletion(cleanup); emitter.onTimeout(()->{cleanup.run();emitter.complete();}); emitter.onError(e->cleanup.run());
        handle.set(executor.scheduleWithFixedDelay(()->{
            try {
                var rows=db.queryForList("SELECT id,status,updated_at FROM orders WHERE account_id=? ORDER BY created_at DESC LIMIT 30",id);
                emitter.send(SseEmitter.event().name("orders").data(rows).reconnectTime(3000));
            } catch(Exception e) { cleanup.run(); emitter.completeWithError(e); }
        },1,2,TimeUnit.SECONDS));
        return emitter;
    }
    @PreDestroy void close() { executor.shutdownNow(); }
}
