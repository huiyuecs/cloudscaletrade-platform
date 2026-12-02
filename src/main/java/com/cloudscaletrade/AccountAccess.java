package com.cloudscaletrade;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
@Component
public class AccountAccess {
    private final JdbcTemplate db;
    public AccountAccess(JdbcTemplate db) { this.db=db; }
    public UUID userId() {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !(auth.getPrincipal() instanceof Jwt jwt)) throw new TradingException(HttpStatus.UNAUTHORIZED,"Sign in required");
        return UUID.fromString(jwt.getSubject());
    }
    public void requireOwner(UUID account) {
        Integer count=db.queryForObject("SELECT count(*) FROM accounts WHERE id=? AND user_id=?",Integer.class,account,userId());
        if(count==null || count==0) throw new TradingException(HttpStatus.NOT_FOUND,"Account not found");
    }
}
