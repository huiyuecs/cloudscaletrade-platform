package com.cloudscaletrade;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api")
public class HistoryController {
    private final JdbcTemplate db;
    private final AccountAccess access;
    private final OrderService orders;
    private final OrderLifecycle lifecycle;
    public HistoryController(JdbcTemplate db,AccountAccess access,OrderService orders,OrderLifecycle lifecycle) { this.db=db;this.access=access;this.orders=orders;this.lifecycle=lifecycle; }
    @GetMapping("/accounts/{id}/orders") public Map<String,Object> orders(@PathVariable UUID id,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        access.requireOwner(id); return page("SELECT * FROM orders WHERE account_id=? ORDER BY created_at DESC,id DESC","SELECT count(*) FROM orders WHERE account_id=?",id,page,size);
    }
    @GetMapping("/accounts/{id}/trades") public Map<String,Object> trades(@PathVariable UUID id,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        access.requireOwner(id);
        return page("SELECT t.*,o.symbol,o.side FROM trades t JOIN orders o ON o.id=t.order_id WHERE o.account_id=? ORDER BY t.created_at DESC,t.id DESC","SELECT count(*) FROM trades t JOIN orders o ON o.id=t.order_id WHERE o.account_id=?",id,page,size);
    }
    @GetMapping("/accounts/{id}/ledger") public Map<String,Object> ledger(@PathVariable UUID id,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        access.requireOwner(id); return page("SELECT * FROM cash_ledger WHERE account_id=? ORDER BY id DESC","SELECT count(*) FROM cash_ledger WHERE account_id=?",id,page,size);
    }
    @GetMapping("/quotes") public List<Map<String,Object>> quotes() { return db.queryForList("SELECT symbol,price FROM quotes ORDER BY symbol"); }
    @PostMapping("/orders/{id}/cancel") public OrderView cancel(@PathVariable UUID id) {
        access.requireOwner(orders.get(id).accountId()); return lifecycle.cancel(id,access.userId());
    }
    @GetMapping("/admin/failed-orders") public List<Map<String,Object>> failed() {
        return db.queryForList("SELECT * FROM orders WHERE status='FAILED' ORDER BY failed_at LIMIT 100");
    }
    @GetMapping("/admin/dead-letters") public List<Map<String,Object>> deadLetters() {
        return db.queryForList("SELECT * FROM dead_letters ORDER BY id DESC LIMIT 100");
    }
    @GetMapping("/admin/recovery-audit") public List<Map<String,Object>> audit() {
        return db.queryForList("SELECT * FROM recovery_audit ORDER BY id DESC LIMIT 100");
    }
    public record Recovery(@Pattern(regexp="REPLAY|COMPENSATE") @NotNull String action,@NotBlank @Size(min=5,max=500) String reason) {}
    @PostMapping("/admin/orders/{id}/recover") public OrderView recover(@PathVariable UUID id,@Valid @RequestBody Recovery body) {
        return lifecycle.recover(id,access.userId(),body.action(),body.reason());
    }
    private Map<String,Object> page(String sql,String count,UUID account,int page,int size) {
        if(page<0 || page>1000000 || size<1 || size>100) throw new TradingException(HttpStatus.BAD_REQUEST,"page must be 0–1000000 and size 1–100");
        return Map.of("items",db.queryForList(sql+" LIMIT ? OFFSET ?",account,size,(long)page*size),"total",db.queryForObject(count,Long.class,account),"page",page,"size",size);
    }
}
