package com.cloudscaletrade;
import java.io.IOException;
import java.util.List;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
// Cookie authentication stays distinct from bearer-header authentication so Spring's
// bearer-specific CSRF exemption never applies to browser cookies.
public class CookieJwtFilter extends OncePerRequestFilter {
    private final JwtDecoder decoder;
    public CookieJwtFilter(JwtDecoder decoder) { this.decoder=decoder; }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        if(request.getHeader("Authorization")==null && request.getCookies()!=null) {
            for(var cookie:request.getCookies()) if(cookie.getName().equals("CST_AUTH") && !cookie.getValue().isBlank()) {
                try {
                    var jwt=decoder.decode(cookie.getValue());
                    List<String> roles=jwt.getClaimAsStringList("roles");
                    var authorities=(roles==null?List.<String>of():roles).stream().map(r->new SimpleGrantedAuthority("ROLE_"+r)).toList();
                    var context=SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(new JwtAuthenticationToken(jwt,authorities));
                    SecurityContextHolder.setContext(context);
                } catch(JwtException e) {
                    // Invalid cookies must not prevent obtaining a new CSRF token or signing in.
                    if(!request.getRequestURI().startsWith("/api/auth/") && request.getRequestURI().startsWith("/api/")) {
                        response.sendError(401,"Session expired");return;
                    }
                }
                break;
            }
        }
        chain.doFilter(request,response);
    }
}
