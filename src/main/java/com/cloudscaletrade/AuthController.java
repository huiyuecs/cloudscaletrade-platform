package com.cloudscaletrade;
import java.time.*;
import java.util.*;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/auth")
public class AuthController {
    public record Register(@Email @NotBlank @Size(max=254) String email,@NotBlank @Size(max=80) String name,@Size(min=12,max=64) @NotNull String password) {}
    public record Login(@Email @NotBlank @Size(max=254) String email,@NotNull @Size(max=64) String password) {}
    private final AuthService auth;
    private final AuthThrottle throttle;
    private final AccountAccess access;
    private final JwtEncoder encoder;
    private final boolean secure;
    public AuthController(AuthService auth,AuthThrottle throttle,AccountAccess access,JwtEncoder encoder,@Value("${app.secure-cookies:false}") boolean secure) {
        this.auth=auth;this.throttle=throttle;this.access=access;this.encoder=encoder;this.secure=secure;
    }
    @GetMapping("/csrf") public Map<String,String> csrf(CsrfToken token) { return Map.of("token",token.getToken(),"headerName",token.getHeaderName()); }
    @PostMapping("/register") public ResponseEntity<Map<String,Object>> register(@Valid @RequestBody Register r,HttpServletRequest request) {
        throttle.attempt(request.getRemoteAddr(),"register"); return signed(auth.register(r.email(),r.name(),r.password()),HttpStatus.CREATED);
    }
    @PostMapping("/login") public ResponseEntity<Map<String,Object>> login(@Valid @RequestBody Login r,HttpServletRequest request) {
        throttle.attempt(request.getRemoteAddr(),"login"); return signed(auth.login(r.email(),r.password()),HttpStatus.OK);
    }
    @GetMapping("/me") public Map<String,Object> me() { return auth.profile(access.userId()); }
    @PostMapping("/logout") public ResponseEntity<Void> logout() {
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE,cookie("",Duration.ZERO)).build();
    }
    private ResponseEntity<Map<String,Object>> signed(Map<String,Object> user,HttpStatus status) {
        var now=Instant.now();
        var claims=JwtClaimsSet.builder().issuer("cloudscaletrade").subject(user.get("id").toString()).issuedAt(now).expiresAt(now.plusSeconds(3600))
            .claim("roles",List.of(user.get("role"))).build();
        String token=encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),claims)).getTokenValue();
        return ResponseEntity.status(status).header(HttpHeaders.SET_COOKIE,cookie(token,Duration.ofHours(1))).body(user);
    }
    private String cookie(String value,Duration age) {
        return ResponseCookie.from("CST_AUTH",value).path("/").httpOnly(true).secure(secure).sameSite("Strict").maxAge(age).build().toString();
    }
}
