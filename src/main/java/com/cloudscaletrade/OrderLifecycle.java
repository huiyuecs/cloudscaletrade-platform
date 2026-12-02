package com.cloudscaletrade;
import java.util.*;
import java.math.BigDecimal;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
@Service
public class OrderLifecycle {
    private final JdbcTemplate db;
    private final OrderService orders;
    private final EventStore events;
    public OrderLifecycle(JdbcTemplate db,OrderService orders,EventStore events) { this.db=db;this.orders=orders;this.events=events; }
    private OrderView lock(UUID id) {
        var snapshot=orders.get(id);
        db.queryForList("SELECT id FROM accounts WHERE id=? FOR UPDATE",snapshot.accountId());
        return db.query("SELECT * FROM orders WHERE id=? FOR UPDATE",OrderService::map,id).get(0);
    }
    @Transactional public OrderView cancel(UUID id,UUID actor) {
        var o=lock(id);
        if(o.status().equals("CANCELLED")) return o;
        if(!Set.of("SUBMITTED","VALIDATED").contains(o.status())) throw conflict("Only unexecuted active orders can be cancelled");
        release(o,o.status());
        db.update("UPDATE orders SET status='CANCELLED',updated_at=now() WHERE id=?",id);
        audit(id,actor,"CANCEL","User cancellation",o.status(),"CANCELLED");
        return orders.get(id);
    }
    @Transactional public void failIfStalled(UUID id,String expected,int seconds) {
        var order=lock(id);
        if(!order.status().equals(expected)) return;
        Boolean stale=db.queryForObject("SELECT updated_at<now()-(? * interval '1 second') FROM orders WHERE id=?",Boolean.class,seconds,id);
        if(Boolean.TRUE.equals(stale)) fail(id,expected,"TIMEOUT: no progress for "+seconds+" seconds; inspect dependencies before replay");
    }
    @Transactional public void fail(UUID id,String expected,String reason) {
        var o=lock(id);
        if(!o.status().equals(expected) || !Set.of("SUBMITTED","VALIDATED","EXECUTED").contains(expected)) return;
        db.update("UPDATE orders SET recovery_status=status,status='FAILED',failure_reason=?,failed_at=now(),updated_at=now() WHERE id=?",reason.substring(0,Math.min(500,reason.length())),id);
        audit(id,null,"FAIL",reason.substring(0,Math.min(500,reason.length())),expected,"FAILED");
    }
    @Transactional public OrderView recover(UUID id,UUID actor,String action,String reason) {
        var o=lock(id);
        if(!o.status().equals("FAILED")) throw conflict("Order must be FAILED before recovery");
        String resume=db.queryForObject("SELECT recovery_status FROM orders WHERE id=?",String.class,id);
        if(action.equals("REPLAY")) {
            if(!Set.of("SUBMITTED","VALIDATED","EXECUTED").contains(resume)) throw conflict("No valid recovery stage");
            db.update("UPDATE orders SET status=?,failure_reason=NULL,failed_at=NULL,updated_at=now() WHERE id=?",resume,id);
            String topic=switch(resume) { case "SUBMITTED" -> "orders.submitted"; case "VALIDATED" -> "orders.validated"; default -> "orders.executed"; };
            events.append(topic,o.accountId(),id,resume);
            audit(id,actor,action,reason,"FAILED",resume);
        } else if(action.equals("COMPENSATE")) {
            if(resume.equals("EXECUTED") || db.queryForObject("SELECT count(*) FROM trades WHERE order_id=?",Long.class,id)>0)
                throw conflict("Executed trades must be settled; replay portfolio instead");
            release(o,resume);
            db.update("UPDATE orders SET status='COMPENSATED',updated_at=now() WHERE id=?",id);
            audit(id,actor,action,reason,"FAILED","COMPENSATED");
        } else throw new TradingException(HttpStatus.BAD_REQUEST,"Action must be REPLAY or COMPENSATE");
        return orders.get(id);
    }
    private void release(OrderView o,String stage) {
        if(!stage.equals("VALIDATED")) return;
        if(o.side().equals("BUY")) {
            BigDecimal amount=o.executionPrice().multiply(BigDecimal.valueOf(o.quantity()));
            db.update("UPDATE accounts SET reserved_cash=reserved_cash-? WHERE id=?",amount,o.accountId());
        } else db.update("UPDATE positions SET reserved_quantity=reserved_quantity-? WHERE account_id=? AND symbol=?",o.quantity(),o.accountId(),o.symbol());
    }
    private void audit(UUID id,UUID actor,String action,String reason,String from,String to) {
        db.update("INSERT INTO recovery_audit(order_id,actor_id,action,reason,from_status,to_status) VALUES (?,?,?,?,?,?)",id,actor,action,reason,from,to);
    }
    private TradingException conflict(String message) { return new TradingException(HttpStatus.CONFLICT,message); }
}
