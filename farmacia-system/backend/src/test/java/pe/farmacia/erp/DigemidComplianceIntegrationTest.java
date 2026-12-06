package pe.farmacia.erp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.auth.JwtTokenService;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "sunat.worker.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DigemidComplianceIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    private String qfToken() {
        AuthenticatedUser qf = new AuthenticatedUser(
                2L, "qf", "Q.F. Director Tecnico", "40000002", 1L,
                List.of("QF"),
                List.of("CATALOG_READ", "CATALOG_WRITE", "POS_VOID_SALE", "INVENTORY_ADJUST", "REPORTS_VIEW")
        );
        return jwtTokenService.generateAccessToken(qf);
    }

    private String cashierToken() {
        AuthenticatedUser cashier = new AuthenticatedUser(
                3L, "cajero1", "Cajero Demo", "40000003", 1L,
                List.of("CAJERO"),
                List.of("POS_SELL", "CATALOG_READ", "REPORTS_VIEW")
        );
        return jwtTokenService.generateAccessToken(cashier);
    }

    @Test
    void oppgPriceReportSupportsDigemidCodeAndExcelExport() throws Exception {
        String qf = qfToken();
        String digCode = "DIG-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();

        mockMvc.perform(put("/api/v1/catalog/products/1")
                        .header("Authorization", "Bearer " + qf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "digemidCode", digCode
                        ))))
                .andExpect(status().isOk());

        String json = mockMvc.perform(get("/api/v1/reports/digemid/oppf-prices")
                        .param("warehouseId", "1")
                        .param("onlyWithDigemidCode", "true")
                        .header("Authorization", "Bearer " + qf))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andReturn().getResponse().getContentAsString();
        assertTrue(json.contains(digCode));

        byte[] xlsx = mockMvc.perform(get("/api/v1/reports/digemid/oppf-prices/excel")
                        .param("warehouseId", "1")
                        .param("onlyWithDigemidCode", "true")
                        .header("Authorization", "Bearer " + qf))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("spreadsheetml")))
                .andReturn().getResponse().getContentAsByteArray();
        assertTrue(xlsx.length > 500);
    }

    @Test
    void psychotropicBalanceAndComplianceModulesEnforceRbacAndWorkEndToEnd() throws Exception {
        String qf = qfToken();
        String cashier = cashierToken();
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();

        // 1. Balance trimestral psicotropicos: CAJERO bloqueado (403), QF permitido
        mockMvc.perform(get("/api/v1/reports/digemid/psychotropic-balance")
                        .header("Authorization", "Bearer " + cashier))
                .andExpect(status().isForbidden());

        int year = LocalDate.now().getYear();
        int quarter = ((LocalDate.now().getMonthValue() - 1) / 3) + 1;

        mockMvc.perform(get("/api/v1/reports/digemid/psychotropic-balance")
                        .param("warehouseId", "1")
                        .param("year", String.valueOf(year))
                        .param("quarter", String.valueOf(quarter))
                        .header("Authorization", "Bearer " + qf))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceRows").isArray())
                .andExpect(jsonPath("$.prescriptions").isArray());

        byte[] psyXlsx = mockMvc.perform(get("/api/v1/reports/digemid/psychotropic-balance/excel")
                        .param("warehouseId", "1")
                        .param("year", String.valueOf(year))
                        .param("quarter", String.valueOf(quarter))
                        .header("Authorization", "Bearer " + qf))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertTrue(psyXlsx.length > 500);

        // 2. Farmacovigilancia (SRAM / eReporting)
        String pvJson = mockMvc.perform(post("/api/v1/reports/digemid/pharmacovigilance")
                        .header("Authorization", "Bearer " + qf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "reportType", "SRAM",
                                "eventDate", LocalDate.now().toString(),
                                "patientInitials", "J.P." + suffix.substring(0, 2),
                                "patientAge", 34,
                                "patientSex", "M",
                                "productId", 1,
                                "severity", "LEVE",
                                "adverseEventDescription", "Erupcion cutanea leve tras toma",
                                "status", "BORRADOR"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andReturn().getResponse().getContentAsString();
        Long pvId = ((Number) objectMapper.readValue(pvJson, Map.class).get("id")).longValue();

        mockMvc.perform(put("/api/v1/reports/digemid/pharmacovigilance/" + pvId)
                        .header("Authorization", "Bearer " + qf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "ereportingCode", "CENAFYT-" + suffix,
                                "status", "NOTIFICADO"
                        ))))
                .andExpect(status().isOk());

        byte[] pvXlsx = mockMvc.perform(get("/api/v1/reports/digemid/pharmacovigilance/excel")
                        .header("Authorization", "Bearer " + qf))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertTrue(pvXlsx.length > 500);

        // 3. Saldos descartables y bajas (documental sin afectar stock en este test)
        String dispJson = mockMvc.perform(post("/api/v1/reports/digemid/disposals")
                        .header("Authorization", "Bearer " + qf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "warehouseId", 1,
                                "disposalType", "DESTRUCCION_VENCIDO",
                                "productId", 1,
                                "quantityBase", 2,
                                "reason", "Blister danado en exhibicion " + suffix,
                                "actNumber", "ACTA-" + suffix,
                                "entityName", "DIRIS LIMA CENTRO",
                                "deductStock", false
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andReturn().getResponse().getContentAsString();
        Long dispId = ((Number) objectMapper.readValue(dispJson, Map.class).get("id")).longValue();

        mockMvc.perform(put("/api/v1/reports/digemid/disposals/" + dispId)
                        .header("Authorization", "Bearer " + qf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "status", "DESTRUIDO"
                        ))))
                .andExpect(status().isOk());

        byte[] dispXlsx = mockMvc.perform(get("/api/v1/reports/digemid/disposals/excel")
                        .param("warehouseId", "1")
                        .header("Authorization", "Bearer " + qf))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertTrue(dispXlsx.length > 500);

        // 4. Cambios administrativos DIRIS/DIRESA
        mockMvc.perform(get("/api/v1/reports/digemid/admin-changes")
                        .header("Authorization", "Bearer " + cashier))
                .andExpect(status().isForbidden());

        String chJson = mockMvc.perform(post("/api/v1/reports/digemid/admin-changes")
                        .header("Authorization", "Bearer " + qf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "changeType", "CAMBIO_DIRECTOR_TECNICO",
                                "effectiveDate", LocalDate.now().toString(),
                                "entityName", "DIRIS LIMA CENTRO",
                                "expedientNumber", "EXP-" + suffix,
                                "qfName", "Q.F. NUEVO DIRECTOR",
                                "qfCqfp", "19842",
                                "summary", "Comunicacion de nuevo Director Tecnico " + suffix,
                                "status", "PRESENTADO"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andReturn().getResponse().getContentAsString();
        Long chId = ((Number) objectMapper.readValue(chJson, Map.class).get("id")).longValue();

        mockMvc.perform(put("/api/v1/reports/digemid/admin-changes/" + chId)
                        .header("Authorization", "Bearer " + qf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "status", "APROBADO"
                        ))))
                .andExpect(status().isOk());

        byte[] chXlsx = mockMvc.perform(get("/api/v1/reports/digemid/admin-changes/excel")
                        .header("Authorization", "Bearer " + qf))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertTrue(chXlsx.length > 500);

        Long auditCount = jdbc.sql("""
            SELECT COUNT(*) FROM audit_log
            WHERE action IN ('PHARMACOVIGILANCE_CREATED', 'DISPOSAL_CREATED', 'ADMIN_REG_CHANGE_CREATED')
              AND entity_id IN (:pvId, :dispId, :chId)
            """)
                .param("pvId", pvId)
                .param("dispId", dispId)
                .param("chId", chId)
                .query(Long.class)
                .single();
        assertEquals(3L, auditCount);
    }
}
