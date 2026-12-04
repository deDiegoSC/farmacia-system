package pe.farmacia.erp.modules.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pruebas unitarias puras (sin Spring) para Argon2id y tokens JWT HS256.
 */
class JwtAndArgon2SecurityTest {

    private final JwtTokenService jwtService = new JwtTokenService(
            new ObjectMapper(),
            "TestSecretKeyParaFarmaciaErpBloque4AlMenosSesentaYCuatroCaracteres123",
            30,
            12
    );

    @Test
    void shouldEncodeAndVerifyPasswordsWithArgon2id() {
        Argon2PasswordEncoder encoder = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
        String hash = encoder.encode("admin123");

        assertTrue(hash.startsWith("$argon2id$"));
        assertTrue(encoder.matches("admin123", hash));
        assertFalse(encoder.matches("claveIncorrecta", hash));
    }

    @Test
    void shouldGenerateValidateAndRejectTamperedOrExpiredJwt() {
        AuthenticatedUser user = new AuthenticatedUser(
                1L, "admin", "Administrador General", "40000001", 1L,
                List.of("ADMIN"), List.of("POS_SELL", "USERS_ADMIN")
        );

        String token = jwtService.generateAccessToken(user);
        Optional<Map<String, Object>> claimsOpt = jwtService.parseAndValidate(token);
        assertTrue(claimsOpt.isPresent());
        assertEquals("admin", claimsOpt.get().get("sub"));
        assertEquals(1, ((Number) claimsOpt.get().get("uid")).intValue());

        // Manipular firma
        String tampered = token.substring(0, token.length() - 3) + "xyz";
        assertTrue(jwtService.parseAndValidate(tampered).isEmpty());

        // Token expirado
        String expired = jwtService.generateAccessTokenWithTtl(user, -10);
        assertTrue(jwtService.parseAndValidate(expired).isEmpty());
    }

    @Test
    void shouldHashOpaqueRefreshTokensDeterministically() {
        String raw = jwtService.generateOpaqueRefreshToken();
        assertNotNull(raw);
        assertTrue(raw.length() >= 32);

        String hash1 = jwtService.sha256Hex(raw);
        String hash2 = jwtService.sha256Hex(raw);
        assertEquals(64, hash1.length());
        assertEquals(hash1, hash2);
    }
}
