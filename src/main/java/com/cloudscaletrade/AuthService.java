package com.cloudscaletrade;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
@Service
public class AuthService {
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    public AuthService(JdbcTemplate db, PasswordEncoder passwords) { this.db=db; this.passwords=passwords; }
    @Transactional
    public Map<String,Object> register(String email,String name,String password) {
        if(password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72) throw new TradingException(HttpStatus.BAD_REQUEST,"Password must be at most 72 UTF-8 bytes");
        UUID user=UUID.randomUUID(),account=UUID.randomUUID();
        try {
            db.update("INSERT INTO app_users(id,email,display_name,password_hash) VALUES (?,?,?,?)",user,email.toLowerCase(Locale.ROOT),name,passwords.encode(password));
        } catch(DuplicateKeyException e) { throw new TradingException(HttpStatus.CONFLICT,"Email already registered"); }
        db.update("INSERT INTO accounts(id,name,cash,user_id) VALUES (?,?,100000,?)",account,name,user);
        db.update("INSERT INTO cash_ledger(account_id,kind,cash_delta,balance_after) VALUES (?,'OPENING',100000,100000)",account);
        return profile(user);
    }
    public Map<String,Object> login(String email,String password) {
        var users=db.queryForList("SELECT id,password_hash FROM app_users WHERE email=?",email.toLowerCase(Locale.ROOT));
        // Always perform a bcrypt check to avoid an obvious user-existence timing oracle.
        String hash=users.isEmpty()?"$2a$12$R9h/cIPz0gi.URNNX3kh2OPST9/PgBkqquzi.Ss7KIUgO2t0jWMUW":(String)users.get(0).get("password_hash");
        if(!passwords.matches(password,hash) || users.isEmpty()) throw new TradingException(HttpStatus.UNAUTHORIZED,"Invalid email or password");
        return profile((UUID)users.get(0).get("id"));
    }
    public Map<String,Object> profile(UUID user) {
        return db.queryForList("SELECT u.id,u.email,u.display_name,u.role,a.id AS account_id FROM app_users u JOIN accounts a ON a.user_id=u.id WHERE u.id=?",user)
            .stream().findFirst().orElseThrow(()->new TradingException(HttpStatus.UNAUTHORIZED,"User no longer exists"));
    }
}
