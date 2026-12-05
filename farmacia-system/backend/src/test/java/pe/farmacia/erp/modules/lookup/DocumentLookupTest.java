package pe.farmacia.erp.modules.lookup;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.auth.JwtTokenService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "sunat.worker.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DocumentLookupTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void validatesPeruvianRucMod11AndParsesMultipleProviderSchemas() {
        assertTrue(DocumentLookupService.isValidPeruvianRuc("20100018625"));
        assertTrue(DocumentLookupService.isValidPeruvianRuc("20131312955"));
        assertFalse(DocumentLookupService.isValidPeruvianRuc("20100000000"));
        assertFalse(DocumentLookupService.isValidPeruvianRuc("12345678901"));
        assertFalse(DocumentLookupService.isValidPeruvianRuc("99100018625"));

        DocumentLookupService unit = new DocumentLookupService(
                jdbc, objectMapper, "apis_net_pe", "", "http://127.0.0.1:1/invalid/{numero}", "http://127.0.0.1:1/invalid/{numero}"
        );

        String apisNetDniJson = """
            {"nombres":"JUAN CARLOS","apellidoPaterno":"PEREZ","apellidoMaterno":"GOMEZ","nombreCompleto":"JUAN CARLOS PEREZ GOMEZ"}
            """;
        var d1 = unit.parseDniJson("41234567", apisNetDniJson, "apis_net_pe");
        assertEquals("JUAN CARLOS PEREZ GOMEZ", d1.fullName());
        assertEquals("JUAN CARLOS", d1.firstNames());

        String decolectaDniJson = """
            {"first_name":"MARIA ELENA","first_last_name":"TORRES","second_last_name":"QUISPE","full_name":"TORRES QUISPE MARIA ELENA"}
            """;
        var d2 = unit.parseDniJson("41234568", decolectaDniJson, "decolecta");
        assertEquals("TORRES QUISPE MARIA ELENA", d2.fullName());
        assertEquals("MARIA ELENA", d2.firstNames());

        String apisNetRucJson = """
            {"razonSocial":"DROGUERIA ALFARO S.A.C.","direccion":"AV. EJEMPLO 123","estado":"ACTIVO","condicion":"HABIDO","ubigeo":"150101"}
            """;
        var r1 = unit.parseRucJson("20100018625", apisNetRucJson, "apis_net_pe");
        assertEquals("DROGUERIA ALFARO S.A.C.", r1.businessName());
        assertEquals("AV. EJEMPLO 123", r1.address());
        assertEquals("ACTIVO", r1.status());

        assertThrows(BusinessException.class, () -> unit.lookupDni("1234"));
        assertThrows(BusinessException.class, () -> unit.lookupRuc("20100000000"));
    }

    @Test
    void lookupEndpointsValidateDocumentsAndFallbackToLocalDirectoryWhenExternalIsUnavailable() throws Exception {
        AuthenticatedUser admin = new AuthenticatedUser(
                1L, "admin", "Administrador General", "40000001", 1L,
                List.of("ADMIN"),
                List.of("USERS_ADMIN", "CATALOG_READ")
        );
        String token = jwtTokenService.generateAccessToken(admin);

        mockMvc.perform(get("/api/v1/lookup/dni/123")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/lookup/ruc/20100000000")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());

        // Local seed has supplier RUC 20100018625 and user DNI 40000001
        mockMvc.perform(get("/api/v1/lookup/dni/40000001")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentNumber").value("40000001"))
                .andExpect(jsonPath("$.fullName").isNotEmpty());

        mockMvc.perform(get("/api/v1/lookup/ruc/20100018625")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentNumber").value("20100018625"))
                .andExpect(jsonPath("$.businessName").isNotEmpty());
    }
}
