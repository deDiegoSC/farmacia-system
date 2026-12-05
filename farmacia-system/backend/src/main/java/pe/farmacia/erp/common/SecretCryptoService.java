package pe.farmacia.erp.common;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * Cifrado autenticado AES-256-GCM en reposo para credenciales SOL y certificados PKCS#12.
 * En produccion exige una llave maestra dedicada APP_CRYPTO_KEY (>= 32 bytes).
 */
@Service
public class SecretCryptoService {

    private static final String AES_GCM = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey secretKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public SecretCryptoService(String rawMasterKey) {
        if (rawMasterKey == null || rawMasterKey.isBlank()) {
            throw new IllegalStateException("APP_CRYPTO_KEY no puede estar vacia.");
        }
        this.secretKey = deriveKey(rawMasterKey);
    }

    @Autowired
    public SecretCryptoService(
            @Value("${APP_CRYPTO_KEY:}") String appCryptoKey,
            @Value("${security.jwt.secret:}") String jwtSecret,
            Environment env
    ) {
        boolean isDevOrTest = env != null && Arrays.stream(env.getActiveProfiles())
                .anyMatch(p -> "dev".equalsIgnoreCase(p) || "test".equalsIgnoreCase(p));

        String resolved = (appCryptoKey != null && !appCryptoKey.isBlank()) ? appCryptoKey : null;
        if (!isDevOrTest) {
            if (resolved == null || resolved.getBytes(StandardCharsets.UTF_8).length < 32) {
                throw new IllegalStateException(
                        "APP_CRYPTO_KEY debe configurarse con al menos 32 bytes en produccion.");
            }
        } else if (resolved == null) {
            resolved = (jwtSecret != null && !jwtSecret.isBlank()) ? jwtSecret : null;
        }
        if (resolved == null) {
            throw new IllegalStateException("Debe configurar APP_CRYPTO_KEY (o JWT_SECRET en dev/test).");
        }
        this.secretKey = deriveKey(resolved);
    }

    private SecretKey deriveKey(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] keyBytes = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(keyBytes, "AES");
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo derivar la clave criptográfica AES-256", e);
        }
    }

    public byte[] encryptBytes(byte[] plaintext) {
        if (plaintext == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(AES_GCM);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext);
            return ByteBuffer.allocate(IV_LENGTH + encrypted.length)
                    .put(iv)
                    .put(encrypted)
                    .array();
        } catch (Exception e) {
            throw new IllegalStateException("Error cifrando secreto en reposo", e);
        }
    }

    public byte[] decryptBytes(byte[] payload) {
        if (payload == null || payload.length <= IV_LENGTH) {
            throw new BusinessException("Secreto cifrado inválido o corrupto.");
        }
        try {
            byte[] iv = Arrays.copyOfRange(payload, 0, IV_LENGTH);
            byte[] cipherBytes = Arrays.copyOfRange(payload, IV_LENGTH, payload.length);
            Cipher cipher = Cipher.getInstance(AES_GCM);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(TAG_BITS, iv));
            return cipher.doFinal(cipherBytes);
        } catch (Exception e) {
            throw new BusinessException("No se pudo descifrar el secreto configurado (verifique APP_CRYPTO_KEY).");
        }
    }

    public String encryptString(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        return Base64.getEncoder().encodeToString(encryptBytes(plaintext.getBytes(StandardCharsets.UTF_8)));
    }

    public String decryptString(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        byte[] decoded = Base64.getDecoder().decode(encoded);
        return new String(decryptBytes(decoded), StandardCharsets.UTF_8);
    }
}
