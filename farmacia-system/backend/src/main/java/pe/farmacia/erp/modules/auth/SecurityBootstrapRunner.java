package pe.farmacia.erp.modules.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Garantiza al arranque (solo en entornos dev/test, nunca en prod) que las contraseñas
 * y PINs de supervisores semilla queden almacenados con Argon2id real ($argon2id$).
 */
@Component
@Profile({"dev", "test"})
public class SecurityBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SecurityBootstrapRunner.class);

    private final JdbcClient jdbc;
    private final PasswordEncoder passwordEncoder;

    public SecurityBootstrapRunner(JdbcClient jdbc, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<Map<String, Object>> users = jdbc.sql("""
            SELECT id, username, password_hash, supervisor_pin_hash
            FROM users
            ORDER BY id ASC
            """).query().listOfRows();

        int migratedPasswords = 0;
        int migratedPins = 0;

        for (Map<String, Object> u : users) {
            Long id = ((Number) u.get("id")).longValue();
            String pwdHash = u.get("password_hash") != null ? String.valueOf(u.get("password_hash")) : "";
            Object pinObj = u.get("supervisor_pin_hash");

            if (!pwdHash.startsWith("$argon2id$")) {
                String encoded = passwordEncoder.encode("admin123");
                jdbc.sql("UPDATE users SET password_hash = :hash WHERE id = :id")
                        .param("hash", encoded)
                        .param("id", id)
                        .update();
                migratedPasswords++;
            }

            if (pinObj != null) {
                String pinStr = String.valueOf(pinObj);
                if (!pinStr.isBlank() && !pinStr.startsWith("$argon2id$")) {
                    String encodedPin = passwordEncoder.encode(pinStr.trim());
                    jdbc.sql("UPDATE users SET supervisor_pin_hash = :pin WHERE id = :id")
                            .param("pin", encodedPin)
                            .param("id", id)
                            .update();
                    migratedPins++;
                }
            }
        }

        if (migratedPasswords > 0 || migratedPins > 0) {
            log.info("Argon2id bootstrap completado: {} contraseña(s) y {} PIN(s) actualizados.",
                    migratedPasswords, migratedPins);
        }
    }
}
