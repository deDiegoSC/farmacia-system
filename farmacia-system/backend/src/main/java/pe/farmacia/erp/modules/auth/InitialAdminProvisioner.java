package pe.farmacia.erp.modules.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;

/**
 * Aprovisiona el primer usuario ADMIN unicamente cuando la tabla users esta vacia (0 registros)
 * y el operador define explicitamente BOOTSTRAP_ADMIN_PASSWORD por variable de entorno.
 * Nunca sobrescribe usuarios ni contraseñas existentes ni usa claves fijas en codigo.
 */
@Component
public class InitialAdminProvisioner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(InitialAdminProvisioner.class);

    private final JdbcClient jdbc;
    private final PasswordEncoder passwordEncoder;
    private final Environment env;
    private final String adminUsername;
    private final String adminPassword;
    private final String adminPin;

    public InitialAdminProvisioner(
            JdbcClient jdbc,
            PasswordEncoder passwordEncoder,
            Environment env,
            @Value("${app.bootstrap.admin-username:admin}") String adminUsername,
            @Value("${app.bootstrap.admin-password:}") String adminPassword,
            @Value("${app.bootstrap.admin-pin:}") String adminPin
    ) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.env = env;
        this.adminUsername = adminUsername;
        this.adminPassword = adminPassword;
        this.adminPin = adminPin;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Long userCount = jdbc.sql("SELECT COUNT(*) FROM users").query(Long.class).single();
        if (userCount > 0) {
            return;
        }

        if (adminPassword == null || adminPassword.isBlank()) {
            log.warn("La tabla users esta vacia y no se definio BOOTSTRAP_ADMIN_PASSWORD. Definalo una vez para crear el administrador inicial.");
            return;
        }

        boolean isDevOrTest = Arrays.stream(env.getActiveProfiles())
                .anyMatch(p -> "dev".equalsIgnoreCase(p) || "test".equalsIgnoreCase(p));
        int minLen = isDevOrTest ? 8 : 12;
        if (adminPassword.length() < minLen) {
            throw new IllegalStateException("BOOTSTRAP_ADMIN_PASSWORD debe tener al menos " + minLen + " caracteres.");
        }

        String uname = (adminUsername == null || adminUsername.isBlank())
                ? "admin"
                : adminUsername.trim().toLowerCase();

        String pwdHash = passwordEncoder.encode(adminPassword);
        String pinHash = (adminPin != null && !adminPin.isBlank())
                ? passwordEncoder.encode(adminPin.trim())
                : null;

        Long adminId = jdbc.sql("""
            INSERT INTO users (username, password_hash, supervisor_pin_hash, full_name, default_branch_id, is_active)
            VALUES (:u, :pwd, :pin, 'Administrador Principal', 1, TRUE)
            RETURNING id
            """)
                .param("u", uname)
                .param("pwd", pwdHash)
                .param("pin", pinHash)
                .query(Long.class)
                .single();

        jdbc.sql("""
            INSERT INTO user_roles (user_id, role_id)
            SELECT :uId, id FROM roles WHERE code = 'ADMIN'
            ON CONFLICT DO NOTHING
            """)
                .param("uId", adminId)
                .update();

        log.info("Administrador inicial '{}' aprovisionado con Argon2id. Puede retirar BOOTSTRAP_ADMIN_PASSWORD en futuros reinicios.", uname);
    }
}
