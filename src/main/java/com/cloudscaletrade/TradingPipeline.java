package com.cloudscaletrade;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
@Service
public class TradingPipeline {
    private final io.micrometer.core.instrument.MeterRegistry metrics;
    private final JdbcTemplate db;
    private final EventStore events;
    public TradingPipeline(JdbcTemplate db, EventStore events,io.micrometer.core.instrument.MeterRegistry metrics) { this.db=db; this.events=events;this.metrics=metrics; }
    @Transactional
    public void process(String stage, String raw, String key) {
        var e=events.parse(raw);
        if (!e.accountId().toString().equals(key)) throw new IllegalArgumentException("Account partition key mismatch");
        String expected=switch(stage) { case "validation" -> "SUBMITTED"; case "execution" -> "VALIDATED"; case "portfolio" -> "EXECUTED"; default -> throw new IllegalArgumentException("Unknown stage"); };
        if (!expected.equals(e.type())) throw new IllegalArgumentException("Unexpected event type");
        if (db.update("INSERT INTO inbox(consumer_name,event_id) VALUES (?,?) ON CONFLICT DO NOTHING",stage,e.eventId())==0) return;
        // Every balance/position mutation follows the same account -> order lock order.
        var accounts=db.queryForList("SELECT * FROM accounts WHERE id=? FOR UPDATE",e.accountId());
        if(accounts.isEmpty()) throw new IllegalArgumentException("Unknown account");
        var orders=db.query("SELECT * FROM orders WHERE id=? FOR UPDATE",OrderService::map,e.orderId());
        if(orders.isEmpty() || !orders.get(0).accountId().equals(e.accountId())) throw new IllegalArgumentException("Order/account mismatch");
        var o=orders.get(0);
        // An event with a fresh ID must never execute an already completed transition again.
        if (!o.status().equals(expected)) {
            if (Set.of("SETTLED","REJECTED","CANCELLED","COMPENSATED","FAILED").contains(o.status()) ||
                (stage.equals("validation") && Set.of("VALIDATED","EXECUTED").contains(o.status())) ||
                (stage.equals("execution") && o.status().equals("EXECUTED"))) return;
            throw new IllegalStateException("Order is not ready for " + stage);
        }
        switch(stage) {
            case "validation" -> validate(o,accounts.get(0));
            case "execution" -> execute(o);
            case "portfolio" -> settle(o);
        }
    }
    private void validate(OrderView o, Map<String,Object> account) {
        // Redis is never used for money decisions. Price is captured once from PostgreSQL.
        var prices=db.queryForList("SELECT price FROM quotes WHERE symbol=?",BigDecimal.class,o.symbol());
        if(prices.isEmpty()) { reject(o,"Unsupported symbol"); return; }
        BigDecimal price=prices.get(0), total=price.multiply(BigDecimal.valueOf(o.quantity()));
        if(o.side().equals("BUY")) {
            BigDecimal available=((BigDecimal)account.get("cash")).subtract((BigDecimal)account.get("reserved_cash"));
            if(available.compareTo(total)<0) { reject(o,"Insufficient available cash"); return; }
            db.update("UPDATE accounts SET reserved_cash=reserved_cash+? WHERE id=?",total,o.accountId());
        } else {
            int reserved=db.update("UPDATE positions SET reserved_quantity=reserved_quantity+? WHERE account_id=? AND symbol=? AND quantity-reserved_quantity>=?",
                o.quantity(),o.accountId(),o.symbol(),o.quantity());
            if(reserved==0) { reject(o,"Insufficient available shares"); return; }
        }
        db.update("UPDATE orders SET status='VALIDATED', execution_price=?, updated_at=now() WHERE id=?",price,o.id());
        events.append("orders.validated",o.accountId(),o.id(),"VALIDATED");
    }
    private void reject(OrderView o,String reason) {
        db.update("UPDATE orders SET status='REJECTED',rejection_reason=?,updated_at=now() WHERE id=?",reason,o.id());
    }
    private void execute(OrderView o) {
        // Deterministic paper fill at the price captured during validation.
        db.update("INSERT INTO trades(id,order_id,price,quantity) VALUES (?,?,?,?)",UUID.randomUUID(),o.id(),o.executionPrice(),o.quantity());
        db.update("UPDATE orders SET status='EXECUTED',updated_at=now() WHERE id=?",o.id());
        events.append("orders.executed",o.accountId(),o.id(),"EXECUTED");
    }
    private void settle(OrderView o) {
        BigDecimal total=o.executionPrice().multiply(BigDecimal.valueOf(o.quantity()));
        if(o.side().equals("BUY")) {
            db.update("UPDATE accounts SET cash=cash-?,reserved_cash=reserved_cash-? WHERE id=?",total,total,o.accountId());
            db.update("INSERT INTO positions(account_id,symbol,quantity) VALUES (?,?,?) ON CONFLICT(account_id,symbol) DO UPDATE SET quantity=positions.quantity+EXCLUDED.quantity",o.accountId(),o.symbol(),o.quantity());
        } else {
            db.update("UPDATE positions SET quantity=quantity-?,reserved_quantity=reserved_quantity-? WHERE account_id=? AND symbol=?",o.quantity(),o.quantity(),o.accountId(),o.symbol());
            db.update("UPDATE accounts SET cash=cash+? WHERE id=?",total,o.accountId());
        }
        BigDecimal realized=BigDecimal.ZERO;
        if(o.side().equals("BUY")) {
            db.update("UPDATE positions SET cost_basis=cost_basis+? WHERE account_id=? AND symbol=?",total,o.accountId(),o.symbol());
        } else {
            var position=db.queryForList("SELECT quantity,cost_basis FROM positions WHERE account_id=? AND symbol=?",o.accountId(),o.symbol()).get(0);
            long original=((Number)position.get("quantity")).longValue()+o.quantity();
            BigDecimal basis=(BigDecimal)position.get("cost_basis");
            BigDecimal released=original==o.quantity()?basis:basis.multiply(BigDecimal.valueOf(o.quantity())).divide(BigDecimal.valueOf(original),4,java.math.RoundingMode.HALF_UP);
            realized=total.subtract(released);
            db.update("UPDATE positions SET cost_basis=cost_basis-? WHERE account_id=? AND symbol=?",released,o.accountId(),o.symbol());
        }
        db.update("UPDATE trades SET realized_pnl=? WHERE order_id=?",realized,o.id());
        BigDecimal balance=db.queryForObject("SELECT cash FROM accounts WHERE id=?",BigDecimal.class,o.accountId());
        db.update("INSERT INTO cash_ledger(account_id,order_id,kind,cash_delta,balance_after,symbol,quantity_delta,realized_pnl) VALUES (?,?,'TRADE',?,?,?,?,?)",
            o.accountId(),o.id(),o.side().equals("BUY")?total.negate():total,balance,o.symbol(),o.side().equals("BUY")?o.quantity():-o.quantity(),realized);
        db.update("UPDATE orders SET status='SETTLED',updated_at=now() WHERE id=?",o.id());
        Double seconds=db.queryForObject("SELECT extract(epoch FROM now()-created_at) FROM orders WHERE id=?",Double.class,o.id());
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization() {
            @Override public void afterCommit() {
                io.micrometer.core.instrument.Timer.builder("trading.order.settlement").publishPercentileHistogram().register(metrics).record(java.time.Duration.ofMillis(Math.max(0,(long)(seconds*1000))));
            }
        });
    }
}
