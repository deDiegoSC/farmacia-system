package pe.farmacia.erp.modules.auth;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    public record LoginReq(String username, String password) {}
    public record RefreshReq(String refreshToken) {}

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody LoginReq req) {
        return authService.login(req.username(), req.password());
    }

    @PostMapping("/refresh")
    public Map<String, Object> refresh(@RequestBody RefreshReq req) {
        return authService.refresh(req.refreshToken());
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(@RequestBody(required = false) RefreshReq req) {
        if (req != null) {
            authService.logout(req.refreshToken());
        }
        return Map.of("status", "LOGGED_OUT");
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public AuthenticatedUser me(@AuthenticationPrincipal AuthenticatedUser user) {
        return user;
    }

    @GetMapping("/preferences")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> getMyPreferences(@AuthenticationPrincipal AuthenticatedUser user) {
        return authService.getUserUiPreferences(user.id());
    }

    @PutMapping("/preferences")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> saveMyPreferences(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestBody Map<String, Object> preferences
    ) {
        return authService.saveUserUiPreferences(user.id(), preferences);
    }

    @GetMapping("/demo-accounts")
    public List<Map<String, Object>> demoAccounts() {
        return authService.listDemoAccounts();
    }

    @PostMapping("/users/{userId}/status")
    @PreAuthorize("hasAuthority('USERS_ADMIN')")
    public Map<String, Object> updateUserStatus(
            @PathVariable Long userId,
            @RequestBody Map<String, Object> body,
            @AuthenticationPrincipal AuthenticatedUser admin
    ) {
        boolean active = Boolean.TRUE.equals(body.get("active"));
        return authService.updateUserStatus(userId, active, admin != null ? admin.id() : 1L);
    }

    @SuppressWarnings("unchecked")
    @PostMapping("/users/{userId}/roles")
    @PreAuthorize("hasAuthority('USERS_ADMIN')")
    public Map<String, Object> updateUserRoles(
            @PathVariable Long userId,
            @RequestBody Map<String, Object> body,
            @AuthenticationPrincipal AuthenticatedUser admin
    ) {
        List<String> roles = body.get("roles") instanceof List<?> list
                ? list.stream().map(String::valueOf).toList()
                : List.of();
        return authService.updateUserRoles(userId, roles, admin != null ? admin.id() : 1L);
    }
}
