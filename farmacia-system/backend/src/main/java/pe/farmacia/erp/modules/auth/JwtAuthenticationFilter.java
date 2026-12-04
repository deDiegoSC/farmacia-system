package pe.farmacia.erp.modules.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Valida JWT Bearer en cada petición /api y verifica en BD que el usuario siga activo,
 * garantizando revocación inmediata al desactivar cuentas (skill security-and-audit #3).
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtTokenService jwtService;
    private final AuthService authService;

    public JwtAuthenticationFilter(JwtTokenService jwtService, AuthService authService) {
        this.jwtService = jwtService;
        this.authService = authService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7).trim();
            Optional<Map<String, Object>> claimsOpt = jwtService.parseAndValidate(token);
            if (claimsOpt.isPresent()) {
                Object uidObj = claimsOpt.get().get("uid");
                if (uidObj instanceof Number n) {
                    Long userId = n.longValue();
                    authService.loadActiveUserById(userId).ifPresent(authUser -> {
                        List<GrantedAuthority> authorities = new ArrayList<>();
                        for (String perm : authUser.permissions()) {
                            authorities.add(new SimpleGrantedAuthority(perm));
                        }
                        for (String role : authUser.roles()) {
                            authorities.add(new SimpleGrantedAuthority("ROLE_" + role));
                        }
                        UsernamePasswordAuthenticationToken authentication =
                                new UsernamePasswordAuthenticationToken(authUser, null, authorities);
                        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    });
                }
            }
        }
        filterChain.doFilter(request, response);
    }
}
