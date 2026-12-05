package pe.farmacia.erp.modules.auth;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Servicio JWT HS256 (RFC 7519) + Refresh Tokens opacos con hash SHA-256.
 */
@Service
public class JwtTokenService {

    private static final String DEFAULT_DEV_SECRET = "SosfarFarmaciaErpJwtSecretKey2026UltraSeguraMinimo64Caracteres123456";
    private static final String HMAC_ALG = "HmacSHA256";
    private static final Base64.Encoder B64_URL_ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64_URL_DEC = Base64.getUrlDecoder();
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final ObjectMapper objectMapper;
    private final byte[] secretBytes;
    private final long accessTokenMinutes;
    private final long refreshTokenHours;

    public JwtTokenService(
            ObjectMapper objectMapper,
            String secret,
            long accessTokenMinutes,
            long refreshTokenHours
    ) {
        this(objectMapper, secret, accessTokenMinutes, refreshTokenHours, null);
    }

    @Autowired
    public JwtTokenService(
            ObjectMapper objectMapper,
            @Value("${security.jwt.secret:SosfarFarmaciaErpJwtSecretKey2026UltraSeguraMinimo64Caracteres123456}") String secret,
            @Value("${security.jwt.access-token-minutes:30}") long accessTokenMinutes,
            @Value("${security.jwt.refresh-token-hours:12}") long refreshTokenHours,
            Environment env
    ) {
        if (env != null) {
            boolean nonProdProfile = Arrays.stream(env.getActiveProfiles())
                    .anyMatch(p -> "dev".equalsIgnoreCase(p) || "test".equalsIgnoreCase(p));
            if (!nonProdProfile) {
                if (secret == null || secret.isBlank()
                        || DEFAULT_DEV_SECRET.equals(secret)
                        || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
                    throw new IllegalStateException(
                            "JWT_SECRET debe configurarse con al menos 32 bytes y no usar la clave demo fuera de dev/test.");
                }
            }
        }
        this.objectMapper = objectMapper;
        this.secretBytes = (secret != null ? secret : "").getBytes(StandardCharsets.UTF_8);
        this.accessTokenMinutes = accessTokenMinutes;
        this.refreshTokenHours = refreshTokenHours;
    }

    public long getAccessTokenTtlSeconds() {
        return accessTokenMinutes * 60L;
    }

    public long getRefreshTokenTtlHours() {
        return refreshTokenHours;
    }

    public String generateAccessToken(AuthenticatedUser user) {
        return generateAccessTokenWithTtl(user, getAccessTokenTtlSeconds());
    }

    public String generateAccessTokenWithTtl(AuthenticatedUser user, long ttlSeconds) {
        try {
            long now = Instant.now().getEpochSecond();
            long exp = now + ttlSeconds;

            Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT");
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("sub", user.username());
            claims.put("uid", user.id());
            claims.put("name", user.fullName());
            claims.put("branchId", user.branchId());
            claims.put("roles", user.roles());
            claims.put("perms", user.permissions());
            claims.put("iat", now);
            claims.put("exp", exp);
            claims.put("jti", UUID.randomUUID().toString());

            String headerB64 = B64_URL_ENC.encodeToString(objectMapper.writeValueAsBytes(header));
            String claimsB64 = B64_URL_ENC.encodeToString(objectMapper.writeValueAsBytes(claims));
            String signingInput = headerB64 + "." + claimsB64;
            String sigB64 = signHmac(signingInput);
            return signingInput + "." + sigB64;
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo emitir el token JWT", e);
        }
    }

    public Optional<Map<String, Object>> parseAndValidate(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String[] parts = token.trim().split("\\.");
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            byte[] headerBytes = B64_URL_DEC.decode(parts[0]);
            Map<String, Object> header = objectMapper.readValue(headerBytes, new TypeReference<>() {});
            if (!"HS256".equals(header.get("alg"))) {
                return Optional.empty();
            }

            String signingInput = parts[0] + "." + parts[1];
            String expectedSig = signHmac(signingInput);
            if (!MessageDigest.isEqual(
                    expectedSig.getBytes(StandardCharsets.UTF_8),
                    parts[2].getBytes(StandardCharsets.UTF_8))) {
                return Optional.empty();
            }

            byte[] payloadBytes = B64_URL_DEC.decode(parts[1]);
            Map<String, Object> claims = objectMapper.readValue(payloadBytes, new TypeReference<>() {});
            Object expObj = claims.get("exp");
            if (!(expObj instanceof Number n)) {
                return Optional.empty();
            }
            long now = Instant.now().getEpochSecond();
            if (n.longValue() <= now) {
                return Optional.empty();
            }
            return Optional.of(claims);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public String generateOpaqueRefreshToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return B64_URL_ENC.encodeToString(bytes);
    }

    public String sha256Hex(String rawToken) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((rawToken != null ? rawToken : "").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }

    private String signHmac(String data) throws Exception {
        Mac mac = Mac.getInstance(HMAC_ALG);
        mac.init(new SecretKeySpec(secretBytes, HMAC_ALG));
        byte[] sig = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        return B64_URL_ENC.encodeToString(sig);
    }
}
