package com.cloudscaletrade;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;
import jakarta.validation.Valid;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api")
public class TradingController {
    private final AccountAccess access;
    private final OrderService orders;
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final TransactionTemplate tx;
    public TradingController(OrderService orders, JdbcTemplate db, StringRedisTemplate redis, TransactionTemplate tx, AccountAccess access) {
        this.access=access;this.orders=orders;this.db=db;this.redis=redis;this.tx=tx;
    }
    @PostMapping("/accounts/{account}/orders")
    public ResponseEntity<OrderView> submit(@PathVariable UUID account,@RequestHeader("Idempotency-Key") String key,@Valid @RequestBody OrderRequest request) {
        access.requireOwner(account);
        var o=orders.submit(account,key,request);
        return ResponseEntity.accepted().header("Location","/api/orders/"+o.id()).body(o);
    }
    @GetMapping("/orders/{id}")
    public OrderView get(@PathVariable UUID id) { var order=orders.get(id); access.requireOwner(order.accountId()); return order; }
    @GetMapping("/accounts/{id}/portfolio")
    public Map<String,Object> portfolio(@PathVariable UUID id) {
        access.requireOwner(id);
        // Account lock produces a consistent account/positions snapshot against settlement.
        return tx.execute(status->{
            var rows=db.queryForList("SELECT id,name,cash,reserved_cash,cash-reserved_cash AS available_cash FROM accounts WHERE id=? FOR SHARE",id);
            if(rows.isEmpty()) throw new TradingException(HttpStatus.NOT_FOUND,"Account not found");
            return Map.of("account",rows.get(0),"positions",db.queryForList("SELECT p.symbol,p.quantity,p.reserved_quantity,p.quantity-p.reserved_quantity AS available_quantity,p.cost_basis,q.price,p.quantity*q.price AS market_value,p.quantity*q.price-p.cost_basis AS unrealized_pnl FROM positions p JOIN quotes q ON p.symbol=q.symbol WHERE p.account_id=? ORDER BY p.symbol",id));
        });
    }
    @GetMapping("/quotes/{symbol}")
    public Map<String,Object> quote(@PathVariable String symbol) {
        if(!symbol.matches("[A-Z]{1,12}")) throw new TradingException(HttpStatus.BAD_REQUEST,"Invalid symbol");
        String cacheKey="quote:v1:"+symbol;
        try {
            String cached=redis.opsForValue().get(cacheKey);
            if(cached!=null) return Map.of("symbol",symbol,"price",new BigDecimal(cached),"source","cache","simulated",true);
        } catch(RuntimeException e) { LoggerFactory.getLogger(getClass()).debug("Quote cache unavailable",e); }
        var prices=db.queryForList("SELECT price FROM quotes WHERE symbol=?",BigDecimal.class,symbol);
        if(prices.isEmpty()) throw new TradingException(HttpStatus.NOT_FOUND,"Quote not found");
        try { redis.opsForValue().set(cacheKey,prices.get(0).toPlainString(),Duration.ofSeconds(10)); }
        catch(RuntimeException e) { LoggerFactory.getLogger(getClass()).debug("Quote cache write unavailable",e); }
        return Map.of("symbol",symbol,"price",prices.get(0),"source","database","simulated",true);
    }
}
