package pe.farmacia.erp.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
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

    public SupervisorAuditService(JdbcClient jdbc, ObjectMapper objectMapper, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * Valida el PIN de supervisor y devuelve el ID del usuario supervisor que autoriza.
     * Usa REQUIRES_NEW al registrar intentos fallidos para que el contador no se pierda en el rollback.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long verifySupervisorPin(String pinInput) {
        if (pinInput == null || pinInput.isBlank()) {
            throw new BusinessException("Esta operacion exige el PIN de autorizacion de un Supervisor o Quimico Farmaceutico.");
        }
        String cleanPin = pinInput.trim();

        List<Map<String, Object>> supervisors = jdbc.sql("""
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

        // Verificar si todos los supervisores estan bloqueados temporalmente
        boolean anyUnlocked = false;
        for (Map<String, Object> sup : supervisors) {
            Object lockedUntilObj = sup.get("pin_locked_until");
            if (lockedUntilObj instanceof java.sql.Timestamp ts) {
                if (ts.toInstant().isAfter(OffsetDateTime.now().toInstant())) {
                    continue;
                }
            }
            anyUnlocked = true;
            String storedPin = String.valueOf(sup.get("supervisor_pin_hash"));
            boolean pinMatches = storedPin.startsWith("$argon2")
                    ? passwordEncoder.matches(cleanPin, storedPin)
                    : storedPin.equals(cleanPin);
            if (pinMatches) {
                Long supId = ((Number) sup.get("id")).longValue();
                jdbc.sql("UPDATE users SET pin_failed_attempts = 0, pin_locked_until = NULL WHERE id = :id")
                        .param("id", supId)
                        .update();
                return supId;
            }
        }

        if (!anyUnlocked) {
            throw new BusinessException("PIN de supervisor bloqueado temporalmente por multiples intentos fallidos. Intente en 15 minutos.");
        }

        // Registrar intento fallido en el supervisor principal
        Long primarySupId = ((Number) supervisors.get(0).get("id")).longValue();
        int currentFails = ((Number) supervisors.get(0).get("pin_failed_attempts")).intValue() + 1;
        if (currentFails >= MAX_PIN_ATTEMPTS) {
            jdbc.sql("""
                UPDATE users
                SET pin_failed_attempts = :fails,
                    pin_locked_until = now() + INTERVAL '15 minutes'
                WHERE id = :id
                """)
                    .param("fails", currentFails)
                    .param("id", primarySupId)
                    .update();
            throw new BusinessException("PIN incorrecto. Se alcanzaron " + MAX_PIN_ATTEMPTS + " intentos fallidos: PIN bloqueado por 15 minutos.");
        } else {
            jdbc.sql("UPDATE users SET pin_failed_attempts = :fails WHERE id = :id")
                    .param("fails", currentFails)
                    .param("id", primarySupId)
                    .update();
            throw new BusinessException("PIN de supervisor incorrecto (Intento " + currentFails + " de " + MAX_PIN_ATTEMPTS + ").");
        }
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
