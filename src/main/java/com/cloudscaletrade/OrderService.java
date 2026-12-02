package com.cloudscaletrade;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
@Service
public class OrderService {
    private final JdbcTemplate db;
    private final EventStore events;
    public OrderService(JdbcTemplate db, EventStore events) { this.db=db; this.events=events; }
    @Transactional
    public OrderView submit(UUID account, String key, OrderRequest request) {
        if (key == null || !key.matches("[A-Za-z0-9_.:-]{1,100}"))
            throw new TradingException(HttpStatus.BAD_REQUEST,"Idempotency-Key must contain 1–100 letters, digits, _, ., :, or -");
        // Serialize submissions per account: concurrent identical keys return the same order.
        if (db.queryForList("SELECT id FROM accounts WHERE id=? FOR UPDATE",account).isEmpty())
            throw new TradingException(HttpStatus.NOT_FOUND,"Account not found");
        var existing=db.query("SELECT * FROM orders WHERE account_id=? AND idempotency_key=?",OrderService::map,account,key);
        if (!existing.isEmpty()) {
            var order=existing.get(0);
            if (!order.symbol().equals(request.symbol()) || !order.side().equals(request.side().name()) || order.quantity()!=request.quantity())
                throw new TradingException(HttpStatus.CONFLICT,"Idempotency key already used for a different request");
            return order;
        }
        UUID id=UUID.randomUUID();
        db.update("INSERT INTO orders(id,account_id,idempotency_key,symbol,side,quantity,status) VALUES (?,?,?,?,?,?,'SUBMITTED')",
                id,account,key,request.symbol(),request.side().name(),request.quantity());
        events.append("orders.submitted",account,id,"SUBMITTED");
        return get(id);
    }
    public OrderView get(UUID id) {
        return db.query("SELECT * FROM orders WHERE id=?",OrderService::map,id).stream().findFirst()
            .orElseThrow(()->new TradingException(HttpStatus.NOT_FOUND,"Order not found"));
    }
    static OrderView map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new OrderView(rs.getObject("id",UUID.class),rs.getObject("account_id",UUID.class),rs.getString("symbol"),
            rs.getString("side"),rs.getLong("quantity"),rs.getString("status"),rs.getBigDecimal("execution_price"),rs.getString("rejection_reason"));
    }
}
