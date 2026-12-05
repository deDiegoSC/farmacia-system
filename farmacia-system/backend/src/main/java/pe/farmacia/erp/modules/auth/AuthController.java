package pe.farmacia.erp.modules.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/auth", "/api/v1/auth"})
public class AuthController {

    private final AuthService authService;
    private final Environment env;

    public AuthController(AuthService authService, Environment env) {
        this.authService = authService;
        this.env = env;
    }

    public record LoginReq(
            @NotBlank(message = "El usuario es obligatorio.") String username,
            @NotBlank(message = "La contraseña es obligatoria.") String password
    ) {}

    public record RefreshReq(
            @NotBlank(message = "El refresh token es obligatorio.") String refreshToken
    ) {}

    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody LoginReq req) {
        return authService.login(req.username(), req.password());
    }

    @PostMapping("/refresh")
    public Map<String, Object> refresh(@Valid @RequestBody RefreshReq req) {
        return authService.refresh(req.refreshToken());
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(@RequestBody(required = false) RefreshReq req) {
        if (req != null) {
            authService.logout(req.refreshToken());
        }
        return Map.of("status", "LOGGED_OUT");
    }

    public record UpdateProfileReq(
            String username,
            String fullName,
            String dni,
            String email,
            String currentPassword,
            String newPassword
    ) {}

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public AuthenticatedUser me(@AuthenticationPrincipal AuthenticatedUser user) {
        return user;
    }

    @GetMapping("/profile")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> getMyProfile(@AuthenticationPrincipal AuthenticatedUser user) {
        return authService.getMyProfile(user.id());
    }

    @PutMapping("/profile")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> updateMyProfile(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestBody UpdateProfileReq req
    ) {
        return authService.updateMyProfile(
                user.id(), req.username(), req.fullName(), req.dni(), req.email(),
                req.currentPassword(), req.newPassword()
        );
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
    public ResponseEntity<List<Map<String, Object>>> demoAccounts() {
        boolean isDevOrTest = Arrays.stream(env.getActiveProfiles())
                .anyMatch(p -> "dev".equalsIgnoreCase(p) || "test".equalsIgnoreCase(p));
        if (!isDevOrTest) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(authService.listDemoAccounts());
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
