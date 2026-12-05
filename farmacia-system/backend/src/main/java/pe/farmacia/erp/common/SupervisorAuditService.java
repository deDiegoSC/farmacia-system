package pe.farmacia.erp.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Implementa las skills security-and-audit y sales-transaction-flow (#7):
 * - Validacion de PIN de supervisor con Argon2id y bloqueo temporal tras 5 intentos fallidos.
 * - Registro inmutable en audit_log con old_value y new_value en JSONB.
 */
@Service
public class SupervisorAuditService {

    private static final int MAX_PIN_ATTEMPTS = 5;
    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate requiresNewTx;

    public SupervisorAuditService(
            JdbcClient jdbc,
            ObjectMapper objectMapper,
            PasswordEncoder passwordEncoder,
            PlatformTransactionManager txManager
    ) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.passwordEncoder = passwordEncoder;
        this.requiresNewTx = new TransactionTemplate(txManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Long verifySupervisorPin(String pinInput) {
        return verifySupervisorPin(pinInput, null);
    }

    /**
     * Valida el PIN de supervisor y devuelve el ID del usuario supervisor que autoriza.
     * Persiste los intentos fallidos en REQUIRES_NEW ANTES de lanzar BusinessException para evitar rollback.
     */
    public Long verifySupervisorPin(String pinInput, String supervisorUsername) {
        if (pinInput == null || pinInput.isBlank()) {
            throw new BusinessException("Esta operacion exige el PIN de autorizacion de un Supervisor o Quimico Farmaceutico.");
        }
        String cleanPin = pinInput.trim();
        String targetUsername = (supervisorUsername != null && !supervisorUsername.isBlank())
                ? supervisorUsername.trim().toLowerCase()
                : null;

        List<Map<String, Object>> supervisors = (targetUsername != null)
                ? jdbc.sql("""
                    SELECT u.id, u.username, u.full_name, u.supervisor_pin_hash,
                           u.pin_failed_attempts, u.pin_locked_until
                    FROM users u
                    WHERE u.is_active = TRUE
                      AND u.supervisor_pin_hash IS NOT NULL
                      AND LOWER(u.username) = :uname
                    ORDER BY u.id ASC
                    """)
                        .param("uname", targetUsername)
                        .query()
                        .listOfRows()
                : jdbc.sql("""
                    SELECT u.id, u.username, u.full_name, u.supervisor_pin_hash,
                           u.pin_failed_attempts, u.pin_locked_until
                    FROM users u
                    WHERE u.is_active = TRUE
                      AND u.supervisor_pin_hash IS NOT NULL
                    ORDER BY u.id ASC
                    """)
                        .query()
                        .listOfRows();

        if (supervisors.isEmpty()) {
            throw new BusinessException("No hay supervisores con PIN configurado en el sistema.");
        }

        List<Long> unlockedIds = new ArrayList<>();
        for (Map<String, Object> sup : supervisors) {
            Object lockedUntilObj = sup.get("pin_locked_until");
            if (lockedUntilObj instanceof java.sql.Timestamp ts
                    && ts.toInstant().isAfter(OffsetDateTime.now().toInstant())) {
                continue;
            }
            Long supId = ((Number) sup.get("id")).longValue();
            unlockedIds.add(supId);

            String storedPin = String.valueOf(sup.get("supervisor_pin_hash"));
            boolean pinMatches = storedPin.startsWith("$argon2id$")
                    && passwordEncoder.matches(cleanPin, storedPin);
            if (pinMatches) {
                requiresNewTx.executeWithoutResult(status ->
                        jdbc.sql("UPDATE users SET pin_failed_attempts = 0, pin_locked_until = NULL WHERE id = :id")
                                .param("id", supId)
                                .update()
                );
                return supId;
            }
        }

        if (unlockedIds.isEmpty()) {
            throw new BusinessException("PIN de supervisor bloqueado temporalmente por multiples intentos fallidos. Intente en 15 minutos.");
        }

        final int[] maxRecordedFails = {0};
        requiresNewTx.executeWithoutResult(status -> {
            for (Long supId : unlockedIds) {
                Integer updatedFails = jdbc.sql("""
                    UPDATE users
                    SET pin_failed_attempts = pin_failed_attempts + 1,
                        pin_locked_until = CASE
                            WHEN pin_failed_attempts + 1 >= :maxAttempts THEN now() + INTERVAL '15 minutes'
                            ELSE pin_locked_until
                        END
                    WHERE id = :id
                      AND (pin_locked_until IS NULL OR pin_locked_until <= now())
                    RETURNING pin_failed_attempts
                    """)
                        .param("maxAttempts", MAX_PIN_ATTEMPTS)
                        .param("id", supId)
                        .query(Integer.class)
                        .optional()
                        .orElse(0);
                if (updatedFails > maxRecordedFails[0]) {
                    maxRecordedFails[0] = updatedFails;
                }
            }
        });

        int recorded = maxRecordedFails[0];
        if (recorded >= MAX_PIN_ATTEMPTS) {
            throw new BusinessException("PIN incorrecto. Se alcanzaron " + MAX_PIN_ATTEMPTS + " intentos fallidos: PIN bloqueado por 15 minutos.");
        }
        throw new BusinessException("PIN de supervisor incorrecto (Intento " + recorded + " de " + MAX_PIN_ATTEMPTS + ").");
    }

    public void recordAudit(
            Long userId,
            Long authorizedBy,
            String action,
            String entityTable,
            Long entityId,
            Map<String, Object> oldValue,
            Map<String, Object> newValue
    ) {
        String oldJson = toJson(oldValue);
        String newJson = toJson(newValue);

        jdbc.sql("""
            INSERT INTO audit_log (user_id, authorized_by, action, entity_table, entity_id, old_value, new_value)
            VALUES (:uId, :authBy, :action, :table, :eId, CAST(:oldVal AS jsonb), CAST(:newVal AS jsonb))
            """)
                .param("uId", userId)
                .param("authBy", authorizedBy)
                .param("action", action)
                .param("table", entityTable)
                .param("eId", entityId)
                .param("oldVal", oldJson)
                .param("newVal", newJson)
                .update();
    }

    private String toJson(Map<String, Object> map) {
        if (map == null) return null;
        try {
            return objectMapper.writeValueAsString(map);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }
}
