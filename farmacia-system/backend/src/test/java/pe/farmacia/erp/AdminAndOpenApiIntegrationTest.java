package pe.farmacia.erp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import pe.farmacia.erp.common.SecretCryptoService;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.auth.JwtTokenService;
import pe.farmacia.erp.modules.billing.SunatCryptoAndSignerTest;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "sunat.worker.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdminAndOpenApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    private String adminToken() {
        AuthenticatedUser admin = new AuthenticatedUser(
                1L, "admin", "Administrador General", "40000001", 1L,
                List.of("ADMIN"),
                List.of("USERS_ADMIN", "CATALOG_READ", "CATALOG_WRITE", "POS_SELL", "REPORTS_VIEW")
        );
        return jwtTokenService.generateAccessToken(admin);
    }

    private String cashierToken() {
        AuthenticatedUser cashier = new AuthenticatedUser(
                3L, "cajero1", "Cajero Demo", "40000003", 1L,
                List.of("CAJERO"),
                List.of("POS_SELL", "CASH_SESSION_MANAGE", "CATALOG_READ")
        );
        return jwtTokenService.generateAccessToken(cashier);
    }

    private String qfToken() {
        AuthenticatedUser qf = new AuthenticatedUser(
                2L, "qf", "Q.F. Director Tecnico", "40000002", 1L,
                List.of("QF"),
                List.of("CATALOG_READ", "CATALOG_WRITE", "POS_SELL", "REPORTS_VIEW")
        );
        return jwtTokenService.generateAccessToken(qf);
    }

    @Test
    void openApiDocsAndV1CatalogEndpointsAreAccessible() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("SOSFAR ERP Farmacia API")));

        mockMvc.perform(get("/api/v1/catalog/masters")
                        .header("Authorization", "Bearer " + cashierToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.warehouses").isArray());
    }

    @Test
    void sunatConfigRequiresAdminAndSupervisorPinStoresEncryptedCertAndMasksSecrets() throws Exception {
        mockMvc.perform(get("/api/v1/admin/sunat-config")
                        .header("Authorization", "Bearer " + cashierToken()))
                .andExpect(status().isForbidden());

        String token = adminToken();
        jdbc.sql("UPDATE sunat_billing_config SET sol_user = NULL, sol_password_enc = NULL WHERE branch_id = 1").update();
        try {
            byte[] p12Bytes = SunatCryptoAndSignerTest.generateTestPkcs12("TestCertPwd#2026");
            MockMultipartFile certFile = new MockMultipartFile(
                    "file", "botica-test.p12", "application/x-pkcs12", p12Bytes
            );

            mockMvc.perform(multipart("/api/v1/admin/sunat-config/certificate")
                            .file(certFile)
                            .param("branchId", "1")
                            .param("certPassword", "TestCertPwd#2026")
                            .param("supervisorPin", "1234")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.hasCertificate").value(true))
                    .andExpect(jsonPath("$.certFilename").value("botica-test.p12"))
                    .andExpect(jsonPath("$.certPassword").doesNotExist())
                    .andExpect(jsonPath("$.certP12Enc").doesNotExist());

            // Reject SUNAT_PROD when SOL credentials are missing
            mockMvc.perform(put("/api/v1/admin/sunat-config")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "branchId", 1,
                                    "billingMode", "SUNAT_PROD",
                                    "certSource", "DB_ENCRYPTED",
                                    "supervisorPin", "1234"
                            ))))
                    .andExpect(status().isBadRequest());

            // Switch to SUNAT_BETA, then safely revert to SIMULATED
            mockMvc.perform(put("/api/v1/admin/sunat-config")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "branchId", 1,
                                    "billingMode", "SUNAT_BETA",
                                    "solUser", "MODDATOS",
                                    "solPassword", "MODDATOS",
                                    "certSource", "DB_ENCRYPTED",
                                    "supervisorPin", "1234"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.billingMode").value("SUNAT_BETA"))
                    .andExpect(jsonPath("$.hasSolPassword").value(true))
                    .andExpect(jsonPath("$.solPassword").doesNotExist());
        } finally {
            mockMvc.perform(put("/api/v1/admin/sunat-config")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "branchId", 1,
                                    "billingMode", "SIMULATED",
                                    "certSource", "DB_ENCRYPTED",
                                    "supervisorPin", "1234"
                            ))))
                    .andExpect(status().isOk());

            mockMvc.perform(delete("/api/v1/admin/sunat-config/certificate")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"branchId\":1,\"supervisorPin\":\"1234\"}"))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void adminCrudCreatesUpdatesSuppliersCashRegistersSeriesAndUsers() throws Exception {
        String token = adminToken();
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        String ruc = "20" + (100000000L + ThreadLocalRandom.current().nextLong(899999999L));

        String supJson = mockMvc.perform(post("/api/v1/admin/suppliers")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "ruc", ruc,
                                "businessName", "DROGUERIA ADMIN " + suffix,
                                "paymentTermsDays", 30
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Long supplierId = ((Number) objectMapper.readValue(supJson, Map.class).get("id")).longValue();

        mockMvc.perform(put("/api/v1/admin/suppliers/" + supplierId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "DROGUERIA ADMIN EDITADA " + suffix,
                                "paymentTermsDays", 45,
                                "isActive", true
                        ))))
                .andExpect(status().isOk());

        String crCode = "C" + ThreadLocalRandom.current().nextInt(100, 999);
        String crJson = mockMvc.perform(post("/api/v1/admin/cash-registers")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "branchId", 1,
                                "code", crCode,
                                "name", "Caja Test " + suffix
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Long crId = ((Number) objectMapper.readValue(crJson, Map.class).get("id")).longValue();

        String serCode = "B" + ThreadLocalRandom.current().nextInt(100, 999);
        String serJson = mockMvc.perform(post("/api/v1/admin/document-series")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "branchId", 1,
                                "cashRegisterId", crId,
                                "docType", "BOLETA",
                                "series", serCode,
                                "currentNumber", 10
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Long serId = ((Number) objectMapper.readValue(serJson, Map.class).get("id")).longValue();

        // Block decreasing correlative
        mockMvc.perform(put("/api/v1/admin/document-series/" + serId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "cashRegisterId", crId,
                                "currentNumber", 5,
                                "isActive", true
                        ))))
                .andExpect(status().isBadRequest());

        String uname = "usr_" + suffix.toLowerCase();
        String uJson = mockMvc.perform(post("/api/v1/admin/users")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", uname,
                                "fullName", "Usuario Prueba " + suffix,
                                "dni", "41234567",
                                "password", "ClaveDemo#2026",
                                "roles", List.of("VENDEDOR")
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Long userId = ((Number) objectMapper.readValue(uJson, Map.class).get("id")).longValue();

        mockMvc.perform(put("/api/v1/admin/users/" + userId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fullName", "Usuario Prueba Actualizado",
                                "unlockAccount", true,
                                "roles", List.of("CAJERO", "VENDEDOR"),
                                "isActive", true
                        ))))
                .andExpect(status().isOk());

        Long roleCount = jdbc.sql("SELECT COUNT(*) FROM user_roles WHERE user_id = :uId")
                .param("uId", userId).query(Long.class).single();
        assertEquals(2L, roleCount);
    }

    @Test
    void usersCanUpdateOwnProfileAndPasswordAndAdminCanRenameUsers() throws Exception {
        String token = adminToken();
        String suffix = UUID.randomUUID().toString().substring(0, 6).toLowerCase();
        String initialUname = "self_" + suffix;

        String createdJson = mockMvc.perform(post("/api/v1/admin/users")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", initialUname,
                                "fullName", "Usuario Autogestion",
                                "dni", "42223344",
                                "password", "ClaveInicial#1",
                                "roles", List.of("VENDEDOR")
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Long uid = ((Number) objectMapper.readValue(createdJson, Map.class).get("id")).longValue();

        String loginJson = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", initialUname,
                                "password", "ClaveInicial#1"
                        ))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String userToken = String.valueOf(objectMapper.readValue(loginJson, Map.class).get("accessToken"));

        mockMvc.perform(get("/api/v1/auth/profile")
                        .header("Authorization", "Bearer " + userToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(initialUname));

        // Reject wrong current password
        mockMvc.perform(put("/api/v1/auth/profile")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "renamed_" + suffix,
                                "fullName", "Usuario Editado Propio",
                                "currentPassword", "WrongPass",
                                "newPassword", "ClaveNueva#2"
                        ))))
                .andExpect(status().isBadRequest());

        // Succeed with valid currentPassword
        String selfUname = "renamed_" + suffix;
        mockMvc.perform(put("/api/v1/auth/profile")
                        .header("Authorization", "Bearer " + userToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", selfUname,
                                "fullName", "Usuario Editado Propio",
                                "dni", "42223345",
                                "email", "self." + suffix + "@sosfar.pe",
                                "currentPassword", "ClaveInicial#1",
                                "newPassword", "ClaveNueva#2"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UPDATED"))
                .andExpect(jsonPath("$.passwordChanged").value(true))
                .andExpect(jsonPath("$.user.username").value(selfUname))
                .andExpect(jsonPath("$.accessToken").isNotEmpty());

        // Login with new self-updated username & password
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", selfUname,
                                "password", "ClaveNueva#2"
                        ))))
                .andExpect(status().isOk());

        // Admin edits username and password for that user
        String adminUname = "adm_ren_" + suffix;
        mockMvc.perform(put("/api/v1/admin/users/" + uid)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", adminUname,
                                "fullName", "Renombrado Por Admin",
                                "newPassword", "AdminReset#3",
                                "isActive", true,
                                "roles", List.of("CAJERO")
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(adminUname));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", adminUname,
                                "password", "AdminReset#3"
                        ))))
                .andExpect(status().isOk());
    }

    @Test
    void prodProfileRejectsMissingOrWeakSecretsFailFast() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        assertThrows(IllegalStateException.class, () ->
                new JwtTokenService(objectMapper, "", 30, 12, prodEnv)
        );
        assertThrows(IllegalStateException.class, () ->
                new JwtTokenService(objectMapper, "too-short", 30, 12, prodEnv)
        );
        assertThrows(IllegalStateException.class, () ->
                new JwtTokenService(objectMapper,
                        "SosfarFarmaciaErpJwtSecretKey2026UltraSeguraMinimo64Caracteres123456",
                        30, 12, prodEnv)
        );
        assertThrows(IllegalStateException.class, () ->
                new SecretCryptoService("", "ValidJwtSecretWithMoreThan32CharactersLength2026!", prodEnv)
        );
        assertThrows(IllegalStateException.class, () ->
                new SecretCryptoService("short-crypto-key", "ValidJwtSecretWithMoreThan32CharactersLength2026!", prodEnv)
        );

        assertDoesNotThrow(() ->
                new JwtTokenService(objectMapper,
                        "ProdUniqueJwtSecretKeyGeneratedExternally2026!@#$%",
                        30, 12, prodEnv)
        );
        assertDoesNotThrow(() ->
                new SecretCryptoService(
                        "ProdUniqueAesMasterCryptoKeyGeneratedExternally2026!",
                        "ProdUniqueJwtSecretKeyGeneratedExternally2026!@#$%",
                        prodEnv)
        );
    }

    @Test
    void pharmaMastersCrudSupportsCreateListUpdateRbacAndAudit() throws Exception {
        String cashier = cashierToken();
        String qf = qfToken();
        String admin = adminToken();
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();

        // 1. CAJERO sin CATALOG_WRITE ni USERS_ADMIN recibe 403 Forbidden
        mockMvc.perform(post("/api/v1/catalog/laboratories")
                        .header("Authorization", "Bearer " + cashier)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", "LAB" + suffix,
                                "name", "LABORATORIO BLOQUEADO " + suffix
                        ))))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/catalog/therapeutic-actions")
                        .header("Authorization", "Bearer " + cashier)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "ACCION BLOQUEADA " + suffix
                        ))))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/catalog/active-ingredients")
                        .header("Authorization", "Bearer " + cashier)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "DCI BLOQUEADO " + suffix
                        ))))
                .andExpect(status().isForbidden());

        // 2. QF puede crear, listar y editar Laboratorios, Acciones Terapeuticas y Principios Activos
        String labCode = "LB" + suffix;
        String labName = "LAB PRUEBA " + suffix;
        String labJson = mockMvc.perform(post("/api/v1/catalog/laboratories")
                        .header("Authorization", "Bearer " + qf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", labCode.toLowerCase(),
                                "name", labName.toLowerCase(),
                                "shortName", "LBP " + suffix
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(labCode))
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andReturn().getResponse().getContentAsString();
        Long labId = ((Number) objectMapper.readValue(labJson, Map.class).get("id")).longValue();

        // Duplicado de codigo de laboratorio -> 400 Bad Request
        mockMvc.perform(post("/api/v1/catalog/laboratories")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", labCode,
                                "name", "OTRO NOMBRE " + suffix
                        ))))
                .andExpect(status().isBadRequest());

        // Desactivar laboratorio: desaparece de /masters pero sigue visible en /laboratories
        String editedLabName = "LAB EDITADO " + suffix;
        mockMvc.perform(put("/api/v1/catalog/laboratories/" + labId)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", labCode,
                                "name", editedLabName,
                                "shortName", "LEDIT",
                                "isActive", false
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false))
                .andExpect(jsonPath("$.status").value("UPDATED"));

        String mastersInactive = mockMvc.perform(get("/api/v1/catalog/masters")
                        .header("Authorization", "Bearer " + cashier))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(mastersInactive.contains(editedLabName));

        String listLabsJson = mockMvc.perform(get("/api/v1/catalog/laboratories")
                        .header("Authorization", "Bearer " + qf))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(listLabsJson.contains(editedLabName));

        // Reactivar laboratorio
        mockMvc.perform(put("/api/v1/catalog/laboratories/" + labId)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", labCode,
                                "name", editedLabName,
                                "shortName", "LEDIT",
                                "isActive", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(true));

        String mastersActive = mockMvc.perform(get("/api/v1/catalog/masters")
                        .header("Authorization", "Bearer " + cashier))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(mastersActive.contains(editedLabName));

        // Accion Terapeutica
        String taName = "ACCION TEST " + suffix;
        String taJson = mockMvc.perform(post("/api/v1/catalog/therapeutic-actions")
                        .header("Authorization", "Bearer " + qf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", taName,
                                "description", "Uso clinico de prueba"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andReturn().getResponse().getContentAsString();
        Long taId = ((Number) objectMapper.readValue(taJson, Map.class).get("id")).longValue();

        mockMvc.perform(post("/api/v1/catalog/therapeutic-actions")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", taName.toLowerCase(),
                                "description", "Duplicado"
                        ))))
                .andExpect(status().isBadRequest());

        String taEdited = "ACCION EDITADA " + suffix;
        mockMvc.perform(put("/api/v1/catalog/therapeutic-actions/" + taId)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", taEdited,
                                "description", "Descripcion actualizada"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(taEdited));

        String listTa = mockMvc.perform(get("/api/v1/catalog/therapeutic-actions")
                        .header("Authorization", "Bearer " + qf))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(listTa.contains(taEdited));

        // Principio Activo / DCI
        String dciName = "DCI TEST " + suffix;
        String dciJson = mockMvc.perform(post("/api/v1/catalog/active-ingredients")
                        .header("Authorization", "Bearer " + qf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", dciName,
                                "description", "Molecula de prueba"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andReturn().getResponse().getContentAsString();
        Long dciId = ((Number) objectMapper.readValue(dciJson, Map.class).get("id")).longValue();

        mockMvc.perform(post("/api/v1/catalog/active-ingredients")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", dciName.toLowerCase(),
                                "description", "Duplicado"
                        ))))
                .andExpect(status().isBadRequest());

        String dciEdited = "DCI EDITADO " + suffix;
        mockMvc.perform(put("/api/v1/catalog/active-ingredients/" + dciId)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", dciEdited,
                                "description", "Descripcion DCI actualizada"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(dciEdited));

        String listDci = mockMvc.perform(get("/api/v1/catalog/active-ingredients")
                        .header("Authorization", "Bearer " + qf))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(listDci.contains(dciEdited));

        // 3. Producto sin laboratorio ni accion terapeutica (produccion sin seed previo)
        mockMvc.perform(post("/api/v1/catalog/products")
                        .header("Authorization", "Bearer " + qf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "sku", "PROD-NULL-" + suffix,
                                "name", "PRODUCTO SIN MAESTROS " + suffix,
                                "baseUnitId", 1,
                                "taxTypeCode", "GRAVADO",
                                "presentations", List.of(Map.of(
                                        "unitId", 1,
                                        "factorBase", 1,
                                        "priceInclIgv", 5.50,
                                        "isDefaultSale", true
                                ))
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CREATED"));

        // 4. Auditoria en BD
        Long auditCount = jdbc.sql("""
            SELECT COUNT(*) FROM audit_log
            WHERE action IN ('LABORATORY_CREATED', 'LABORATORY_UPDATED', 'THERAPEUTIC_ACTION_CREATED', 'ACTIVE_INGREDIENT_CREATED')
              AND entity_id IN (:labId, :taId, :dciId)
            """)
                .param("labId", labId)
                .param("taId", taId)
                .param("dciId", dciId)
                .query(Long.class)
                .single();
        assertTrue(auditCount >= 4L);
    }

    @Test
    void adminCanUpdateCompanyBranchAndThermalTicketIncludesPaymentMethod() throws Exception {
        String cashier = cashierToken();
        String admin = adminToken();

        mockMvc.perform(get("/api/v1/admin/branch")
                        .header("Authorization", "Bearer " + cashier))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/v1/admin/branch")
                        .header("Authorization", "Bearer " + cashier)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "NO AUTORIZADO",
                                "ruc", "20600000001"
                        ))))
                .andExpect(status().isForbidden());

        Map<String, Object> originalBranch = jdbc.sql("""
            SELECT name, TRIM(ruc) AS ruc, address, TRIM(ubigeo) AS ubigeo,
                   phone, TRIM(sunat_establishment_code) AS sunat_establishment_code
            FROM branches
            WHERE id = 1
            """).query().singleRow();

        try {
            // RUC invalido -> 400 Bad Request
            mockMvc.perform(put("/api/v1/admin/branch")
                            .header("Authorization", "Bearer " + admin)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "name", "BOTICA TEST",
                                    "ruc", "123"
                            ))))
                    .andExpect(status().isBadRequest());

            // Actualizacion valida de Datos de Empresa
            mockMvc.perform(put("/api/v1/admin/branch")
                            .header("Authorization", "Bearer " + admin)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "name", "BOTICA SALUD INTEGRAL S.A.C.",
                                    "ruc", "20601234567",
                                    "address", "JR. UNION 456 - LIMA",
                                    "ubigeo", "150101",
                                    "phone", "01-4801122",
                                    "sunatEstablishmentCode", "0000"
                            ))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.name").value("BOTICA SALUD INTEGRAL S.A.C."))
                    .andExpect(jsonPath("$.ruc").value("20601234567"))
                    .andExpect(jsonPath("$.status").value("UPDATED"));

            mockMvc.perform(get("/api/v1/admin/branch")
                            .header("Authorization", "Bearer " + admin))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.name").value("BOTICA SALUD INTEGRAL S.A.C."))
                    .andExpect(jsonPath("$.ruc").value("20601234567"))
                    .andExpect(jsonPath("$.address").value("JR. UNION 456 - LIMA"));

            Long branchAuditCount = jdbc.sql("""
                SELECT COUNT(*) FROM audit_log
                WHERE action = 'BRANCH_UPDATED' AND entity_table = 'branches' AND entity_id = 1
                """).query(Long.class).single();
            assertTrue(branchAuditCount >= 1L);

            List<Long> saleIds = jdbc.sql("""
                SELECT s.id
                FROM sales s
                WHERE EXISTS (SELECT 1 FROM sale_payments sp WHERE sp.sale_id = s.id)
                ORDER BY s.id DESC
                LIMIT 1
                """).query(Long.class).list();

            if (!saleIds.isEmpty()) {
                Long saleId = saleIds.get(0);
                mockMvc.perform(get("/api/v1/sales/" + saleId + "/ticket")
                                .header("Authorization", "Bearer " + cashier))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.branch.name").value("BOTICA SALUD INTEGRAL S.A.C."))
                        .andExpect(jsonPath("$.branch.ruc").value("20601234567"))
                        .andExpect(jsonPath("$.payments[0].paymentMethod").isNotEmpty());
            }
        } finally {
            jdbc.sql("""
                UPDATE branches
                SET name = :name,
                    ruc = :ruc,
                    address = :address,
                    ubigeo = :ubigeo,
                    phone = :phone,
                    sunat_establishment_code = :estCode
                WHERE id = 1
                """)
                    .param("name", originalBranch.get("name"))
                    .param("ruc", originalBranch.get("ruc"))
                    .param("address", originalBranch.get("address"))
                    .param("ubigeo", originalBranch.get("ubigeo"))
                    .param("phone", originalBranch.get("phone"))
                    .param("estCode", originalBranch.get("sunat_establishment_code"))
                    .update();
        }
    }
}
