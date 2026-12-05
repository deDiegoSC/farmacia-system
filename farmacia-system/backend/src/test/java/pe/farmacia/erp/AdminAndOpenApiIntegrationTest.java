package pe.farmacia.erp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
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
}
