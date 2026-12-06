package pe.farmacia.erp.modules.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.SupervisorAuditService;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class AuthService {

    private static final int MAX_FAILED_LOGIN_ATTEMPTS = 5;
    private static final int MAX_PREFS_JSON_BYTES = 2 * 1024 * 1024; // 2 MB max para fondo optimizado

    private final JdbcClient jdbc;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtService;
    private final SupervisorAuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate requiresNewTx;

    public AuthService(
            JdbcClient jdbc,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtService,
            SupervisorAuditService auditService,
            ObjectMapper objectMapper,
            PlatformTransactionManager txManager
    ) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.requiresNewTx = new TransactionTemplate(txManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Optional<AuthenticatedUser> loadActiveUserById(Long userId) {
        Optional<Map<String, Object>> rowOpt = jdbc.sql("""
            SELECT id, username, full_name, dni, COALESCE(default_branch_id, 1) AS branch_id, is_active
            FROM users
            WHERE id = :id
            """)
                .param("id", userId)
                .query()
                .listOfRows()
                .stream()
                .findFirst();

        if (rowOpt.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> row = rowOpt.get();
        if (!Boolean.TRUE.equals(row.get("is_active"))) {
            return Optional.empty();
        }

        List<String> roles = jdbc.sql("""
            SELECT r.code
            FROM user_roles ur
            JOIN roles r ON r.id = ur.role_id
            WHERE ur.user_id = :id
            ORDER BY r.id ASC
            """)
                .param("id", userId)
                .query(String.class)
                .list();

        List<String> permissions = jdbc.sql("""
            SELECT DISTINCT p.code
            FROM user_roles ur
            JOIN role_permissions rp ON rp.role_id = ur.role_id
            JOIN permissions p ON p.id = rp.permission_id
            WHERE ur.user_id = :id
            ORDER BY p.code ASC
            """)
                .param("id", userId)
                .query(String.class)
                .list();

        return Optional.of(new AuthenticatedUser(
                ((Number) row.get("id")).longValue(),
                String.valueOf(row.get("username")),
                String.valueOf(row.get("full_name")),
                row.get("dni") != null ? String.valueOf(row.get("dni")).trim() : null,
                ((Number) row.get("branch_id")).longValue(),
                roles,
                permissions
        ));
    }

    @Transactional
    public Map<String, Object> login(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new BusinessException("Ingrese usuario y contraseña.");
        }
        String cleanUser = username.trim().toLowerCase();

        Map<String, Object> userRow = jdbc.sql("""
            SELECT id, username, password_hash, full_name, is_active,
                   failed_login_attempts, login_locked_until
            FROM users
            WHERE LOWER(username) = :uname
            """)
                .param("uname", cleanUser)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Usuario o contraseña incorrectos."));

        Long userId = ((Number) userRow.get("id")).longValue();
        boolean isActive = Boolean.TRUE.equals(userRow.get("is_active"));
        Object lockedUntil = userRow.get("login_locked_until");
        boolean isLocked = lockedUntil instanceof java.sql.Timestamp ts
                && ts.toInstant().isAfter(OffsetDateTime.now().toInstant());

        String storedHash = userRow.get("password_hash") != null ? String.valueOf(userRow.get("password_hash")) : "";
        boolean matches = storedHash.startsWith("$argon2id$")
                && passwordEncoder.matches(password, storedHash);

        if (!isActive) {
            throw new BusinessException(matches
                    ? "Cuenta inactiva o restringida. Contacte al administrador."
                    : "Usuario o contraseña incorrectos.");
        }

        if (isLocked) {
            throw new BusinessException("Cuenta bloqueada temporalmente por múltiples intentos fallidos. Intente en 15 minutos.");
        }

        if (!matches) {
            Integer nextFailsObj = requiresNewTx.execute(status -> jdbc.sql("""
                UPDATE users
                SET failed_login_attempts = CASE
                        WHEN login_locked_until IS NOT NULL AND login_locked_until <= now() THEN 1
                        ELSE failed_login_attempts + 1
                    END,
                    login_locked_until = CASE
                        WHEN (CASE
                            WHEN login_locked_until IS NOT NULL AND login_locked_until <= now() THEN 1
                            ELSE failed_login_attempts + 1
                        END) >= :maxAttempts THEN now() + INTERVAL '15 minutes'
                        ELSE NULL
                    END
                WHERE id = :id
                RETURNING failed_login_attempts
                """)
                    .param("maxAttempts", MAX_FAILED_LOGIN_ATTEMPTS)
                    .param("id", userId)
                    .query(Integer.class)
                    .single());
            int nextFails = nextFailsObj != null ? nextFailsObj : 1;
            if (nextFails >= MAX_FAILED_LOGIN_ATTEMPTS) {
                throw new BusinessException("Demasiados intentos fallidos. Usuario bloqueado por 15 minutos.");
            }
            throw new BusinessException("Usuario o contraseña incorrectos.");
        }

        jdbc.sql("UPDATE users SET failed_login_attempts = 0, login_locked_until = NULL WHERE id = :id")
                .param("id", userId)
                .update();

        AuthenticatedUser authUser = loadActiveUserById(userId)
                .orElseThrow(() -> new BusinessException("Usuario inactivo."));

        String accessToken = jwtService.generateAccessToken(authUser);
        String rawRefresh = issueRefreshToken(userId);

        auditService.recordAudit(
                userId,
                null,
                "USER_LOGIN",
                "users",
                userId,
                null,
                Map.of("username", authUser.username(), "roles", authUser.roles())
        );

        return buildAuthResponse(accessToken, rawRefresh, authUser);
    }

    public Map<String, Object> refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new BusinessException("Refresh token requerido.");
        }
        String tokenHash = jwtService.sha256Hex(rawRefreshToken.trim());

        Map<String, Object> txResult = requiresNewTx.execute(status -> {
            Map<String, Object> tokenRow = jdbc.sql("""
                SELECT rt.id, rt.user_id, rt.expires_at, rt.revoked_at, u.is_active
                FROM refresh_tokens rt
                JOIN users u ON u.id = rt.user_id
                WHERE rt.token_hash = :hash
                FOR UPDATE OF rt
                """)
                    .param("hash", tokenHash)
                    .query()
                    .listOfRows()
                    .stream()
                    .findFirst()
                    .orElseThrow(() -> new BusinessException("Refresh token inválido."));

            Long tokenId = ((Number) tokenRow.get("id")).longValue();
            Long userId = ((Number) tokenRow.get("user_id")).longValue();

            if (tokenRow.get("revoked_at") != null) {
                jdbc.sql("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = :uId AND revoked_at IS NULL")
                        .param("uId", userId)
                        .update();
                auditService.recordAudit(
                        userId,
                        userId,
                        "REFRESH_TOKEN_REUSE_DETECTED",
                        "refresh_tokens",
                        tokenId,
                        null,
                        Map.of("action", "ALL_TOKENS_REVOKED")
                );
                return Map.of("_reuseError", "Refresh token ya revocado. Por seguridad se cerraron todas sus sesiones; inicie sesión nuevamente.");
            }
            java.sql.Timestamp expiresAt = (java.sql.Timestamp) tokenRow.get("expires_at");
            if (expiresAt.toInstant().isBefore(OffsetDateTime.now().toInstant())) {
                throw new BusinessException("Refresh token expirado. Inicie sesión nuevamente.");
            }
            if (!Boolean.TRUE.equals(tokenRow.get("is_active"))) {
                throw new BusinessException("Usuario desactivado. Sesión revocada.");
            }

            // Rotación segura: revocar token actual y emitir uno nuevo
            jdbc.sql("UPDATE refresh_tokens SET revoked_at = now() WHERE id = :id")
                    .param("id", tokenId)
                    .update();

            AuthenticatedUser authUser = loadActiveUserById(userId)
                    .orElseThrow(() -> new BusinessException("Usuario inactivo."));
            String newAccess = jwtService.generateAccessToken(authUser);
            String newRefresh = issueRefreshToken(userId);

            return buildAuthResponse(newAccess, newRefresh, authUser);
        });

        if (txResult != null && txResult.containsKey("_reuseError")) {
            throw new BusinessException(String.valueOf(txResult.get("_reuseError")));
        }
        return txResult;
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        String tokenHash = jwtService.sha256Hex(rawRefreshToken.trim());
        jdbc.sql("UPDATE refresh_tokens SET revoked_at = now() WHERE token_hash = :hash AND revoked_at IS NULL")
                .param("hash", tokenHash)
                .update();
    }

    public List<Map<String, Object>> listDemoAccounts() {
        return jdbc.sql("""
            SELECT u.id, u.username, u.full_name,
                   COALESCE((
                       SELECT STRING_AGG(r.code, ', ' ORDER BY r.id)
                       FROM user_roles ur JOIN roles r ON r.id = ur.role_id
                       WHERE ur.user_id = u.id
                   ), '') AS roles
            FROM users u
            WHERE u.is_active = TRUE
            ORDER BY u.id ASC
            """).query().listOfRows();
    }

    @Transactional
    public Map<String, Object> updateUserStatus(Long targetUserId, boolean active, Long adminUserId) {
        Map<String, Object> existing = jdbc.sql("SELECT id, username, is_active FROM users WHERE id = :id")
                .param("id", targetUserId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Usuario no encontrado: #" + targetUserId));

        boolean prevActive = Boolean.TRUE.equals(existing.get("is_active"));
        if (!active && prevActive) {
            ensureAnotherActiveAdminIfNeeded(targetUserId);
        }
        jdbc.sql("UPDATE users SET is_active = :active WHERE id = :id")
                .param("active", active)
                .param("id", targetUserId)
                .update();

        if (!active) {
            jdbc.sql("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = :uId AND revoked_at IS NULL")
                    .param("uId", targetUserId)
                    .update();
        }

        auditService.recordAudit(
                adminUserId,
                adminUserId,
                "USER_STATUS_CHANGE",
                "users",
                targetUserId,
                Map.of("isActive", prevActive),
                Map.of("isActive", active)
        );

        return Map.of("userId", targetUserId, "active", active, "status", "UPDATED");
    }

    @Transactional
    public Map<String, Object> updateUserRoles(Long targetUserId, List<String> roleCodes, Long adminUserId) {
        if (roleCodes == null || roleCodes.isEmpty()) {
            throw new BusinessException("Debe asignar al menos un rol al usuario.");
        }
        List<String> normalizedRoles = roleCodes.stream()
                .map(c -> c.trim().toUpperCase())
                .distinct()
                .toList();
        if (!normalizedRoles.contains("ADMIN")) {
            ensureAnotherActiveAdminIfNeeded(targetUserId);
        }
        List<String> oldRoles = jdbc.sql("""
            SELECT r.code FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = :id ORDER BY r.code
            """).param("id", targetUserId).query(String.class).list();

        jdbc.sql("DELETE FROM user_roles WHERE user_id = :id")
                .param("id", targetUserId)
                .update();

        for (String code : normalizedRoles) {
            Long roleId = jdbc.sql("SELECT id FROM roles WHERE code = :code")
                    .param("code", code)
                    .query(Long.class)
                    .optional()
                    .orElseThrow(() -> new BusinessException("Rol desconocido: " + code));

            jdbc.sql("INSERT INTO user_roles (user_id, role_id) VALUES (:uId, :rId) ON CONFLICT DO NOTHING")
                    .param("uId", targetUserId)
                    .param("rId", roleId)
                    .update();
        }
        if (!normalizedRoles.contains("ADMIN") && !normalizedRoles.contains("QF")) {
            jdbc.sql("UPDATE users SET supervisor_pin_hash = NULL, pin_failed_attempts = 0, pin_locked_until = NULL WHERE id = :id")
                    .param("id", targetUserId)
                    .update();
        }

        auditService.recordAudit(
                adminUserId,
                adminUserId,
                "USER_ROLES_CHANGE",
                "users",
                targetUserId,
                Map.of("roles", oldRoles),
                Map.of("roles", roleCodes)
        );

        return Map.of("userId", targetUserId, "roles", roleCodes, "status", "UPDATED");
    }

    public Map<String, Object> getMyProfile(Long userId) {
        Map<String, Object> row = jdbc.sql("""
            SELECT id, username, full_name, dni, email,
                   (supervisor_pin_hash IS NOT NULL) AS has_supervisor_pin
            FROM users
            WHERE id = :id
            """)
                .param("id", userId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Usuario no encontrado."));

        List<String> roles = jdbc.sql("""
            SELECT r.code
            FROM user_roles ur
            JOIN roles r ON r.id = ur.role_id
            WHERE ur.user_id = :id
            ORDER BY r.id ASC
            """)
                .param("id", userId)
                .query(String.class)
                .list();

        Map<String, Object> res = new LinkedHashMap<>(row);
        res.put("roles", roles);
        return res;
    }

    @Transactional
    public Map<String, Object> updateMyProfile(
            Long userId,
            String username,
            String fullName,
            String dni,
            String email,
            String currentPassword,
            String newPassword
    ) {
        Map<String, Object> cur = jdbc.sql("""
            SELECT id, username, full_name, dni, email, password_hash
            FROM users
            WHERE id = :id
            FOR UPDATE
            """)
                .param("id", userId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Usuario no encontrado."));

        String curUsername = String.valueOf(cur.get("username"));
        String nextUsername = curUsername;
        if (username != null && !username.isBlank()) {
            String candidate = username.trim().toLowerCase();
            if (!candidate.matches("^[a-z0-9._-]{3,50}$")) {
                throw new BusinessException("El username debe tener entre 3 y 50 caracteres (letras minúsculas, números, punto, guion o guion bajo).");
            }
            if (!candidate.equalsIgnoreCase(curUsername)) {
                Long dup = jdbc.sql("SELECT COUNT(*) FROM users WHERE LOWER(username) = :u AND id <> :id")
                        .param("u", candidate)
                        .param("id", userId)
                        .query(Long.class)
                        .single();
                if (dup > 0) {
                    throw new BusinessException("El username '" + candidate + "' ya está en uso.");
                }
            }
            nextUsername = candidate;
        }

        String nextName = (fullName != null && !fullName.isBlank())
                ? fullName.trim()
                : String.valueOf(cur.get("full_name"));
        String nextDni = (dni == null || dni.isBlank()) ? null : dni.trim();
        String nextEmail = (email == null || email.isBlank()) ? null : email.trim();

        jdbc.sql("""
            UPDATE users
            SET username = :u, full_name = :name, dni = :dni, email = :email
            WHERE id = :id
            """)
                .param("u", nextUsername)
                .param("name", nextName)
                .param("dni", nextDni)
                .param("email", nextEmail)
                .param("id", userId)
                .update();

        boolean passwordChanged = false;
        String newRefresh = null;
        if (newPassword != null && !newPassword.isBlank()) {
            if (currentPassword == null || currentPassword.isBlank()) {
                throw new BusinessException("Debe ingresar su contraseña actual para cambiarla.");
            }
            String curHash = String.valueOf(cur.get("password_hash"));
            if (!passwordEncoder.matches(currentPassword, curHash)) {
                throw new BusinessException("La contraseña actual es incorrecta.");
            }
            if (newPassword.length() < 8) {
                throw new BusinessException("La nueva contraseña debe tener al menos 8 caracteres.");
            }
            jdbc.sql("UPDATE users SET password_hash = :hash WHERE id = :id")
                    .param("hash", passwordEncoder.encode(newPassword))
                    .param("id", userId)
                    .update();
            // Revocar todos los refresh tokens previos al cambiar la contraseña
            jdbc.sql("UPDATE refresh_tokens SET revoked_at = now() WHERE user_id = :id AND revoked_at IS NULL")
                    .param("id", userId)
                    .update();
            newRefresh = issueRefreshToken(userId);
            passwordChanged = true;
        }

        auditService.recordAudit(
                userId,
                userId,
                "PROFILE_UPDATED",
                "users",
                userId,
                Map.of("username", curUsername, "fullName", String.valueOf(cur.get("full_name"))),
                Map.of("username", nextUsername, "fullName", nextName, "passwordChanged", passwordChanged)
        );

        AuthenticatedUser updatedUser = loadActiveUserById(userId)
                .orElseThrow(() -> new BusinessException("Usuario activo no encontrado."));
        String accessToken = jwtService.generateAccessToken(updatedUser);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("status", "UPDATED");
        res.put("passwordChanged", passwordChanged);
        res.put("user", updatedUser);
        res.put("accessToken", accessToken);
        if (newRefresh != null) {
            res.put("refreshToken", newRefresh);
        }
        return res;
    }

    private void ensureAnotherActiveAdminIfNeeded(Long targetUserId) {
        Long isTargetAdmin = jdbc.sql("""
            SELECT COUNT(*) FROM user_roles ur JOIN roles r ON r.id = ur.role_id
            WHERE ur.user_id = :id AND r.code = 'ADMIN'
            """).param("id", targetUserId).query(Long.class).single();
        if (isTargetAdmin == 0L) {
            return;
        }
        Long otherActiveAdmins = jdbc.sql("""
            SELECT COUNT(DISTINCT u.id)
            FROM users u
            JOIN user_roles ur ON ur.user_id = u.id
            JOIN roles r ON r.id = ur.role_id
            WHERE u.is_active = TRUE AND r.code = 'ADMIN' AND u.id <> :id
            """).param("id", targetUserId).query(Long.class).single();
        if (otherActiveAdmins == 0L) {
            throw new BusinessException("No puede desactivar ni quitar el rol ADMIN al último administrador activo del sistema.");
        }
    }

    public Map<String, Object> getUserUiPreferences(Long userId) {
        Optional<String> rawOpt = jdbc.sql("SELECT ui_preferences::text FROM users WHERE id = :id")
                .param("id", userId)
                .query(String.class)
                .optional();
        if (rawOpt.isEmpty() || rawOpt.get() == null || rawOpt.get().isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(rawOpt.get(), new TypeReference<>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    @Transactional
    public Map<String, Object> saveUserUiPreferences(Long userId, Map<String, Object> prefs) {
        try {
            String json = objectMapper.writeValueAsString(prefs != null ? prefs : Map.of());
            if (json.length() > MAX_PREFS_JSON_BYTES) {
                throw new BusinessException("La imagen o configuración excede el tamaño máximo permitido (2 MB).");
            }
            jdbc.sql("UPDATE users SET ui_preferences = CAST(:json AS jsonb) WHERE id = :id")
                    .param("json", json)
                    .param("id", userId)
                    .update();
            return prefs != null ? prefs : Map.of();
        } catch (BusinessException bex) {
            throw bex;
        } catch (Exception e) {
            throw new BusinessException("No se pudieron guardar las preferencias de apariencia.");
        }
    }

    private String issueRefreshToken(Long userId) {
        String raw = jwtService.generateOpaqueRefreshToken();
        String hash = jwtService.sha256Hex(raw);
        long hours = jwtService.getRefreshTokenTtlHours();

        jdbc.sql("""
            INSERT INTO refresh_tokens (user_id, token_hash, expires_at)
            VALUES (:uId, :hash, now() + (:hrs * INTERVAL '1 hour'))
            """)
                .param("uId", userId)
                .param("hash", hash)
                .param("hrs", hours)
                .update();
        return raw;
    }

    private Map<String, Object> buildAuthResponse(String accessToken, String refreshToken, AuthenticatedUser user) {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("accessToken", accessToken);
        res.put("refreshToken", refreshToken);
        res.put("expiresInSeconds", jwtService.getAccessTokenTtlSeconds());
        res.put("user", user);
        return res;
    }
}
