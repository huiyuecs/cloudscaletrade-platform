package com.cloudscaletrade;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
@Component
public class AuthThrottle {
    private final JdbcTemplate db;
    public AuthThrottle(JdbcTemplate db) { this.db=db; }
    public void attempt(String remote,String operation) {
        try {
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((remote+":"+operation).getBytes(StandardCharsets.UTF_8)));
            Integer attempts=db.queryForObject("INSERT INTO auth_throttle(identity_hash,failures) VALUES (?,1) ON CONFLICT(identity_hash) DO UPDATE SET failures=CASE WHEN auth_throttle.window_start<now()-interval '1 minute' THEN 1 ELSE auth_throttle.failures+1 END,window_start=CASE WHEN auth_throttle.window_start<now()-interval '1 minute' THEN now() ELSE auth_throttle.window_start END RETURNING failures",Integer.class,hash);
            if(attempts!=null && attempts>30) throw new TradingException(HttpStatus.TOO_MANY_REQUESTS,"Too many attempts; try again in a minute");
        } catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
