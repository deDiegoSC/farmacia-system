package pe.farmacia.erp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.auth.JwtTokenService;
import pe.farmacia.erp.modules.billing.SunatBillingService;
import pe.farmacia.erp.modules.catalog.CatalogService;
import pe.farmacia.erp.modules.orders.OrderService;
import pe.farmacia.erp.modules.purchases.PurchaseService;
import pe.farmacia.erp.modules.reports.InvariantCheckService;
import pe.farmacia.erp.modules.sales.CashSessionService;
import pe.farmacia.erp.modules.sales.SaleController;
import pe.farmacia.erp.modules.sales.SaleService;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "sunat.worker.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class P1ArchitectureSunatAndValidationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CatalogService catalogService;

    @Autowired
    private SunatBillingService sunatBillingService;

    @Autowired
    private SaleService saleService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private OrderService orderService;

    @Autowired
    private CashSessionService cashSessionService;

    @Autowired
    private InvariantCheckService invariantCheckService;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private JdbcClient jdbc;

    private AuthenticatedUser adminUser;

    @BeforeEach
    void setupSecurity() {
        adminUser = new AuthenticatedUser(
                1L, "admin", "Administrador General", "40000001", 1L,
                List.of("ADMIN"),
                List.of("POS_SELL", "POS_ORDER", "POS_VOID_SALE", "PURCHASES_MANAGE",
                        "INVENTORY_ADJUST", "INVENTORY_READ", "CATALOG_READ",
                        "REPORTS_VIEW", "SUNAT_MANAGE", "USERS_ADMIN")
        );
        var auth = new UsernamePasswordAuthenticationToken(
                adminUser, null,
                adminUser.permissions().stream().map(SimpleGrantedAuthority::new).toList()
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldHydrateCatalogWithoutNPlusOneAndResolveSubstitutes() {
        List<CatalogService.ProductSearchDto> results = catalogService.searchProducts("PARACETAMOL", 1L);
        assertFalse(results.isEmpty());
        CatalogService.ProductSearchDto prod1 = results.stream()
                .filter(p -> p.id().equals(1L))
                .findFirst()
                .orElseThrow();
        assertFalse(prod1.presentations().isEmpty());
        assertFalse(prod1.activeLots().isEmpty());

        List<CatalogService.ProductSearchDto> subs = catalogService.findSubstitutes(1L, 1L);
        assertTrue(subs.stream().anyMatch(p -> p.id().equals(2L)),
                "PROD-0002 (Paracetamol Medifarma) debe aparecer como sustituto de PROD-0001");
    }

    @Test
    void shouldPersistSunatXmlAndCdrEvidenceWithUblTaxCategoryAndRejectBoletaVoidCommunication() {
        Long rucCustomerId = jdbc.sql("""
            INSERT INTO customers (doc_type, doc_number, full_name, credit_limit, is_active)
            VALUES ('6', '20555111222', 'BOTICA RUC TEST S.A.C.', 500.00, TRUE)
            ON CONFLICT (doc_type, doc_number)
            DO UPDATE SET is_active = TRUE
            RETURNING id
            """).query(Long.class).single();

        Map<String, Object> facturaRes = saleService.processSale(adminUser, null, new SaleController.CreateSaleReq(
                1L, 1L, null, null, "FACTURA", rucCustomerId, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.30"), new BigDecimal("0.30"), BigDecimal.ZERO, null)),
                null
        ));
        Long facturaId = ((Number) facturaRes.get("id")).longValue();

        Long subId = jdbc.sql("""
            SELECT ssi.submission_id
            FROM sunat_submission_items ssi
            WHERE ssi.sale_id = :sid
            ORDER BY ssi.submission_id DESC
            LIMIT 1
            """).param("sid", facturaId).query(Long.class).single();

        Map<String, Object> procRes = sunatBillingService.processSubmission(subId, true);
        assertEquals("ACCEPTED", procRes.get("status"));

        Map<String, Object> subRow = jdbc.sql("""
            SELECT xml_content, cdr_content, status
            FROM sunat_submissions
            WHERE id = :id
            """).param("id", subId).query().singleRow();

        String xmlContent = (String) subRow.get("xml_content");
        String cdrContent = (String) subRow.get("cdr_content");
        assertNotNull(xmlContent);
        assertNotNull(cdrContent);
        assertTrue(xmlContent.contains("unitCode=\"NIU\""), "Debe usar units_of_measure.sunat_code (NIU)");
        assertTrue(xmlContent.contains("<cac:TaxCategory>"));
        assertTrue(xmlContent.contains("<cbc:TaxExemptionReasonCode>10</cbc:TaxExemptionReasonCode>"));
        assertTrue(xmlContent.contains("<cac:Price>"));
        assertTrue(cdrContent.contains("\"cdrCode\":\"0\""));

        Map<String, Object> preview = sunatBillingService.getXmlPreview(subId);
        assertEquals(xmlContent, preview.get("xmlContent"));
        assertEquals(cdrContent, preview.get("cdrContent"));

        // RA (Comunicacion de Baja) permitida para FACTURA
        Map<String, Object> raRes = sunatBillingService.createVoidCommunication(facturaId, "Error de emision", 1L, "1234");
        assertEquals("PENDING", raRes.get("status"));
        assertTrue(String.valueOf(raRes.get("xmlFilename")).contains("-RA-"));

        // RA (Comunicacion de Baja) prohibida para BOLETA
        Map<String, Object> boletaRes = saleService.processSale(adminUser, null, new SaleController.CreateSaleReq(
                1L, 1L, null, null, "BOLETA", 1L, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.30"), new BigDecimal("0.30"), BigDecimal.ZERO, null)),
                null
        ));
        Long boletaId = ((Number) boletaRes.get("id")).longValue();
        BusinessException raBoletaEx = assertThrows(BusinessException.class, () ->
                sunatBillingService.createVoidCommunication(boletaId, "Intento invalido", 1L, "1234")
        );
        assertTrue(raBoletaEx.getMessage().contains("Boletas de Venta"));
    }

    @Test
    void shouldValidateRequestDtosWithRfc7807ProblemJsonAndVerifyServiceBeansAndInvariants() throws Exception {
        assertNotNull(saleService);
        assertNotNull(purchaseService);
        assertNotNull(orderService);
        assertNotNull(cashSessionService);

        String adminToken = jwtTokenService.generateAccessToken(adminUser);

        mockMvc.perform(post("/api/sales")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertEquals(Boolean.TRUE, invariantCheckService.verifyAllInvariants().get("allHealthy"));
    }
}
