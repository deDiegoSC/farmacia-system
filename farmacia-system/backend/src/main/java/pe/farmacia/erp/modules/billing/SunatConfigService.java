package pe.farmacia.erp.modules.billing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.SecretCryptoService;
import pe.farmacia.erp.common.SupervisorAuditService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class SunatConfigService {

    public static final String DEFAULT_BETA_URL = "https://e-beta.sunat.gob.pe/ol-ti-itcpfegem-beta/billService";
    public static final String DEFAULT_PROD_URL = "https://e-factura.sunat.gob.pe/ol-ti-itcpfegem/billService";
    private static final List<String> ALLOWED_MODES = List.of("SIMULATED", "SUNAT_BETA", "SUNAT_PROD", "OSE_PROD");
    private static final List<String> ALLOWED_CERT_SOURCES = List.of("DB_ENCRYPTED", "ENV_FILE");
    private static final int MAX_CERT_BYTES = 512 * 1024;

    private final JdbcClient jdbc;
    private final SecretCryptoService cryptoService;
    private final XmlDigitalSigner xmlSigner;
    private final SupervisorAuditService auditService;
    private final Environment environment;

    @Value("${SUNAT_CERT_PATH:}")
    private String envCertPath;

    @Value("${SUNAT_CERT_PASSWORD:}")
    private String envCertPassword;

    public SunatConfigService(
            JdbcClient jdbc,
            SecretCryptoService cryptoService,
            XmlDigitalSigner xmlSigner,
            SupervisorAuditService auditService,
            Environment environment
    ) {
        this.jdbc = jdbc;
        this.cryptoService = cryptoService;
        this.xmlSigner = xmlSigner;
        this.auditService = auditService;
        this.environment = environment;
    }

    public record RuntimeSunatSettings(
            Long branchId,
            String billingMode,
            String endpointUrl,
            String solUser,
            String solPassword,
            String certSource,
            byte[] certBytes,
            String certPassword
    ) {}

    public Map<String, Object> getMaskedConfig(Long branchId) {
        Long bId = branchId != null ? branchId : 1L;
        Map<String, Object> row = loadConfigRowOrDefault(bId);
        boolean envCertConfigured = isEnvCertAvailable();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("branchId", bId);
        out.put("billingMode", str(row.get("billing_mode"), "SIMULATED"));
        out.put("endpointUrl", str(row.get("endpoint_url"), DEFAULT_BETA_URL));
        out.put("solUser", str(row.get("sol_user"), ""));
        out.put("hasSolPassword", row.get("sol_password_enc") != null && !String.valueOf(row.get("sol_password_enc")).isBlank());
        out.put("certSource", str(row.get("cert_source"), "DB_ENCRYPTED"));
        out.put("hasCertificate", row.get("cert_p12_enc") != null);
        out.put("certFilename", row.get("cert_filename"));
        out.put("certSubject", row.get("cert_subject"));
        out.put("certSerial", row.get("cert_serial"));
        out.put("certValidFrom", row.get("cert_valid_from"));
        out.put("certValidTo", row.get("cert_valid_to"));
        out.put("certThumbprintSha256", row.get("cert_thumbprint_sha256"));
        out.put("envCertConfigured", envCertConfigured);
        out.put("defaultBetaUrl", DEFAULT_BETA_URL);
        out.put("defaultProdUrl", DEFAULT_PROD_URL);
        out.put("updatedAt", row.get("updated_at"));
        return out;
    }

    @Transactional
    public Map<String, Object> updateConfig(
            Long branchId,
            String billingModeInput,
            String endpointUrlInput,
            String solUserInput,
            String solPasswordInput,
            String certSourceInput,
            String supervisorPin,
            Long adminUserId
    ) {
        Long authorizedBy = auditService.verifySupervisorPin(supervisorPin);
        Long actorId = adminUserId != null ? adminUserId : authorizedBy;
        Long bId = branchId != null ? branchId : 1L;

        String billingMode = billingModeInput != null ? billingModeInput.trim().toUpperCase() : "SIMULATED";
        if (!ALLOWED_MODES.contains(billingMode)) {
            throw new BusinessException("Modo de facturación inválido: " + billingMode);
        }
        if ("SIMULATED".equals(billingMode) && isProdProfile()) {
            throw new BusinessException("El modo SIMULATED no está permitido en producción. Seleccione SUNAT_BETA, SUNAT_PROD u OSE_PROD.");
        }

        String certSource = certSourceInput != null ? certSourceInput.trim().toUpperCase() : "DB_ENCRYPTED";
        if (!ALLOWED_CERT_SOURCES.contains(certSource)) {
            throw new BusinessException("Origen de certificado inválido: " + certSource);
        }

        Map<String, Object> current = loadConfigRowOrDefault(bId);
        String oldMode = str(current.get("billing_mode"), "SIMULATED");
        String oldCertSource = str(current.get("cert_source"), "DB_ENCRYPTED");

        String endpointUrl = (endpointUrlInput != null && !endpointUrlInput.isBlank())
                ? endpointUrlInput.trim()
                : ("SUNAT_PROD".equals(billingMode) ? DEFAULT_PROD_URL : DEFAULT_BETA_URL);

        String solUser = solUserInput != null ? solUserInput.trim() : str(current.get("sol_user"), "");
        String encryptedSolPwd = current.get("sol_password_enc") != null
                ? String.valueOf(current.get("sol_password_enc"))
                : null;
        if (solPasswordInput != null && !solPasswordInput.isBlank()) {
            encryptedSolPwd = cryptoService.encryptString(solPasswordInput.trim());
        }

        if ("SUNAT_PROD".equals(billingMode) || "OSE_PROD".equals(billingMode)) {
            if (solUser.isBlank() || encryptedSolPwd == null || encryptedSolPwd.isBlank()) {
                throw new BusinessException("Para activar producción SUNAT/OSE debe configurar usuario y clave SOL.");
            }
            boolean hasCert = "ENV_FILE".equals(certSource)
                    ? isEnvCertAvailable()
                    : current.get("cert_p12_enc") != null;
            if (!hasCert) {
                throw new BusinessException("Para activar producción SUNAT/OSE debe tener un certificado digital válido cargado.");
            }
            Object validToObj = current.get("cert_valid_to");
            if ("DB_ENCRYPTED".equals(certSource) && validToObj instanceof Timestamp ts) {
                if (ts.toInstant().isBefore(java.time.Instant.now())) {
                    throw new BusinessException("El certificado digital almacenado está vencido. Cargue un certificado vigente antes de pasar a producción.");
                }
            }
        }

        jdbc.sql("""
            INSERT INTO sunat_billing_config (
                branch_id, billing_mode, endpoint_url, sol_user, sol_password_enc, cert_source, updated_by, updated_at
            ) VALUES (
                :bId, :mode, :url, :solUser, :solPwd, :certSrc, :uId, now()
            )
            ON CONFLICT (branch_id) DO UPDATE SET
                billing_mode = EXCLUDED.billing_mode,
                endpoint_url = EXCLUDED.endpoint_url,
                sol_user = EXCLUDED.sol_user,
                sol_password_enc = EXCLUDED.sol_password_enc,
                cert_source = EXCLUDED.cert_source,
                updated_by = EXCLUDED.updated_by,
                updated_at = now()
            """)
                .param("bId", bId)
                .param("mode", billingMode)
                .param("url", endpointUrl)
                .param("solUser", solUser.isBlank() ? null : solUser)
                .param("solPwd", encryptedSolPwd)
                .param("certSrc", certSource)
                .param("uId", actorId)
                .update();

        auditService.recordAudit(
                actorId,
                authorizedBy,
                "SUNAT_CONFIG_CHANGED",
                "sunat_billing_config",
                bId,
                Map.of("billingMode", oldMode, "certSource", oldCertSource),
                Map.of("billingMode", billingMode, "certSource", certSource, "endpointUrl", endpointUrl, "solUserSet", !solUser.isBlank())
        );

        return getMaskedConfig(bId);
    }

    @Transactional
    public Map<String, Object> uploadCertificate(
            Long branchId,
            String filename,
            byte[] rawP12Bytes,
            String certPassword,
            String supervisorPin,
            Long adminUserId
    ) {
        Long authorizedBy = auditService.verifySupervisorPin(supervisorPin);
        Long actorId = adminUserId != null ? adminUserId : authorizedBy;
        Long bId = branchId != null ? branchId : 1L;

        if (rawP12Bytes == null || rawP12Bytes.length == 0) {
            throw new BusinessException("Debe adjuntar un archivo de certificado .p12 o .pfx.");
        }
        if (rawP12Bytes.length > MAX_CERT_BYTES) {
            throw new BusinessException("El archivo de certificado excede el límite máximo permitido (512 KB).");
        }
        if (certPassword == null || certPassword.isBlank()) {
            throw new BusinessException("La contraseña del certificado PKCS#12 es obligatoria.");
        }

        XmlDigitalSigner.CertificateMetadata meta = xmlSigner.inspectPkcs12(rawP12Bytes, certPassword);
        byte[] encryptedP12 = cryptoService.encryptBytes(rawP12Bytes);
        String encryptedPwd = cryptoService.encryptString(certPassword);
        String cleanFilename = (filename != null && !filename.isBlank())
                ? Path.of(filename).getFileName().toString()
                : "certificado.p12";

        jdbc.sql("""
            INSERT INTO sunat_billing_config (
                branch_id, cert_source, cert_filename, cert_p12_enc, cert_password_enc,
                cert_subject, cert_serial, cert_valid_from, cert_valid_to, cert_thumbprint_sha256,
                updated_by, updated_at
            ) VALUES (
                :bId, 'DB_ENCRYPTED', :fname, :p12Enc, :pwdEnc,
                :subj, :serial, :vFrom, :vTo, :thumb, :uId, now()
            )
            ON CONFLICT (branch_id) DO UPDATE SET
                cert_source = 'DB_ENCRYPTED',
                cert_filename = EXCLUDED.cert_filename,
                cert_p12_enc = EXCLUDED.cert_p12_enc,
                cert_password_enc = EXCLUDED.cert_password_enc,
                cert_subject = EXCLUDED.cert_subject,
                cert_serial = EXCLUDED.cert_serial,
                cert_valid_from = EXCLUDED.cert_valid_from,
                cert_valid_to = EXCLUDED.cert_valid_to,
                cert_thumbprint_sha256 = EXCLUDED.cert_thumbprint_sha256,
                updated_by = EXCLUDED.updated_by,
                updated_at = now()
            """)
                .param("bId", bId)
                .param("fname", cleanFilename)
                .param("p12Enc", encryptedP12)
                .param("pwdEnc", encryptedPwd)
                .param("subj", meta.subject())
                .param("serial", meta.serialNumber())
                .param("vFrom", Timestamp.from(meta.validFrom().toInstant()))
                .param("vTo", Timestamp.from(meta.validTo().toInstant()))
                .param("thumb", meta.thumbprintSha256())
                .param("uId", actorId)
                .update();

        auditService.recordAudit(
                actorId,
                authorizedBy,
                "SUNAT_CERT_UPLOADED",
                "sunat_billing_config",
                bId,
                null,
                Map.of("filename", cleanFilename, "thumbprint", meta.thumbprintSha256(), "validTo", meta.validTo().toString())
        );

        return getMaskedConfig(bId);
    }

    @Transactional
    public Map<String, Object> deleteCertificate(Long branchId, String supervisorPin, Long adminUserId) {
        Long authorizedBy = auditService.verifySupervisorPin(supervisorPin);
        Long actorId = adminUserId != null ? adminUserId : authorizedBy;
        Long bId = branchId != null ? branchId : 1L;

        Map<String, Object> current = loadConfigRowOrDefault(bId);
        String oldThumb = str(current.get("cert_thumbprint_sha256"), "");

        jdbc.sql("""
            UPDATE sunat_billing_config
            SET cert_filename = NULL,
                cert_p12_enc = NULL,
                cert_password_enc = NULL,
                cert_subject = NULL,
                cert_serial = NULL,
                cert_valid_from = NULL,
                cert_valid_to = NULL,
                cert_thumbprint_sha256 = NULL,
                updated_by = :uId,
                updated_at = now()
            WHERE branch_id = :bId
            """)
                .param("uId", actorId)
                .param("bId", bId)
                .update();

        auditService.recordAudit(
                actorId,
                authorizedBy,
                "SUNAT_CERT_DELETED",
                "sunat_billing_config",
                bId,
                Map.of("thumbprint", oldThumb),
                Map.of("deleted", true)
        );

        return getMaskedConfig(bId);
    }

    public String resolveActiveBillingMode(Long submissionId, String branchRuc) {
        Long branchId = resolveBranchId(submissionId, branchRuc);
        Map<String, Object> row = loadConfigRowOrDefault(branchId);
        return str(row.get("billing_mode"), "SIMULATED");
    }

    public RuntimeSunatSettings loadRuntimeSettings(Long submissionId, String branchRuc) {
        Long branchId = resolveBranchId(submissionId, branchRuc);
        Map<String, Object> row = loadConfigRowOrDefault(branchId);
        String mode = str(row.get("billing_mode"), "SIMULATED");
        String endpoint = str(row.get("endpoint_url"), DEFAULT_BETA_URL);
        String solUser = str(row.get("sol_user"), "");
        String solPassword = cryptoService.decryptString(row.get("sol_password_enc") != null
                ? String.valueOf(row.get("sol_password_enc")) : null);
        String certSource = str(row.get("cert_source"), "DB_ENCRYPTED");

        byte[] certBytes = null;
        String certPassword = null;
        if ("ENV_FILE".equals(certSource)) {
            if (!isEnvCertAvailable()) {
                throw new BusinessException("El modo ENV_FILE está activo, pero SUNAT_CERT_PATH no apunta a un archivo legible en el servidor.");
            }
            try {
                certBytes = Files.readAllBytes(Path.of(envCertPath.trim()));
                certPassword = envCertPassword;
            } catch (Exception e) {
                throw new BusinessException("No se pudo leer el certificado desde SUNAT_CERT_PATH: " + e.getMessage());
            }
        } else if (row.get("cert_p12_enc") instanceof byte[] encBytes) {
            certBytes = cryptoService.decryptBytes(encBytes);
            certPassword = cryptoService.decryptString(row.get("cert_password_enc") != null
                    ? String.valueOf(row.get("cert_password_enc")) : null);
        }

        return new RuntimeSunatSettings(branchId, mode, endpoint, solUser, solPassword, certSource, certBytes, certPassword);
    }

    private Long resolveBranchId(Long submissionId, String branchRuc) {
        if (submissionId != null) {
            List<Long> ids = jdbc.sql("SELECT branch_id FROM sunat_submissions WHERE id = :id")
                    .param("id", submissionId)
                    .query(Long.class)
                    .list();
            if (!ids.isEmpty()) {
                return ids.get(0);
            }
        }
        if (branchRuc != null && !branchRuc.isBlank()) {
            List<Long> ids = jdbc.sql("SELECT id FROM branches WHERE ruc = :ruc ORDER BY id LIMIT 1")
                    .param("ruc", branchRuc.trim())
                    .query(Long.class)
                    .list();
            if (!ids.isEmpty()) {
                return ids.get(0);
            }
        }
        return 1L;
    }

    private Map<String, Object> loadConfigRowOrDefault(Long branchId) {
        List<Map<String, Object>> rows = jdbc.sql("""
            SELECT id, branch_id, billing_mode, endpoint_url, sol_user, sol_password_enc,
                   cert_source, cert_filename, cert_p12_enc, cert_password_enc,
                   cert_subject, cert_serial, cert_valid_from, cert_valid_to,
                   cert_thumbprint_sha256, updated_by, updated_at
            FROM sunat_billing_config
            WHERE branch_id = :bId
            """)
                .param("bId", branchId)
                .query()
                .listOfRows();
        if (rows.isEmpty()) {
            return Map.of(
                    "branch_id", branchId,
                    "billing_mode", "SIMULATED",
                    "endpoint_url", DEFAULT_BETA_URL,
                    "cert_source", "DB_ENCRYPTED"
            );
        }
        return rows.get(0);
    }

    private boolean isEnvCertAvailable() {
        if (envCertPath == null || envCertPath.isBlank()) {
            return false;
        }
        try {
            return Files.isRegularFile(Path.of(envCertPath.trim()));
        } catch (Exception ignored) {
            return false;
        }
    }

    public boolean isProdProfile() {
        if (environment == null) return false;
        for (String p : environment.getActiveProfiles()) {
            if ("prod".equalsIgnoreCase(p)) {
                return true;
            }
        }
        return false;
    }

    private static String str(Object val, String fallback) {
        return val == null ? fallback : String.valueOf(val);
    }
}
