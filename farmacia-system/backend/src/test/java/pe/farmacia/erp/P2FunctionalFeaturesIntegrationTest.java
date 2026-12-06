package pe.farmacia.erp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.auth.JwtTokenService;
import pe.farmacia.erp.modules.catalog.CatalogService;
import pe.farmacia.erp.modules.customers.ReceivableService;
import pe.farmacia.erp.modules.purchases.PurchaseController;
import pe.farmacia.erp.modules.purchases.PurchaseService;
import pe.farmacia.erp.modules.reports.InvariantCheckService;
import pe.farmacia.erp.modules.sales.CashSessionService;
import pe.farmacia.erp.modules.sales.SaleController;
import pe.farmacia.erp.modules.sales.SaleService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "sunat.worker.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class P2FunctionalFeaturesIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private CatalogService catalogService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private SaleService saleService;

    @Autowired
    private ReceivableService receivableService;

    @Autowired
    private CashSessionService cashSessionService;

    @Autowired
    private InvariantCheckService invariantCheckService;

    @Autowired
    private ObjectMapper objectMapper;

    private AuthenticatedUser adminUser;

    @BeforeEach
    void setupSecurity() {
        adminUser = new AuthenticatedUser(
                1L, "admin", "Administrador General", "40000001", 1L,
                List.of("ADMIN"),
                List.of("CATALOG_READ", "CATALOG_WRITE", "POS_SELL", "POS_ORDER",
                        "POS_VOID_SALE", "PURCHASES_MANAGE", "CASH_SESSION_MANAGE",
                        "INVENTORY_ADJUST", "INVENTORY_READ", "REPORTS_VIEW",
                        "SUNAT_MANAGE", "USERS_ADMIN")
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
    @Order(1)
    void updatePresentationPriceRecordsPriceHistoryAndAudit() {
        Map<String, Object> pres = jdbc.sql("""
            SELECT id, price_incl_igv
            FROM product_presentations
            WHERE product_id = 1
            ORDER BY factor_base ASC
            LIMIT 1
            """).query().singleRow();

        Long presId = ((Number) pres.get("id")).longValue();
        BigDecimal origPrice = (BigDecimal) pres.get("price_incl_igv");
        BigDecimal updatedPrice = origPrice.add(new BigDecimal("1.50"));

        try {
            Map<String, Object> res = catalogService.updatePresentationPrice(presId, updatedPrice, 1L);
            assertEquals("UPDATED", res.get("status"));
            assertEquals(0, updatedPrice.compareTo((BigDecimal) res.get("newPrice")));

            List<Map<String, Object>> history = catalogService.getProductPriceHistory(1L);
            assertFalse(history.isEmpty());
            Map<String, Object> latest = history.get(0);
            assertEquals(presId, ((Number) latest.get("presentation_id")).longValue());
            assertEquals(0, origPrice.compareTo((BigDecimal) latest.get("old_price")));
            assertEquals(0, updatedPrice.compareTo((BigDecimal) latest.get("new_price")));

            Long auditCount = jdbc.sql("""
                SELECT COUNT(*) FROM audit_log
                WHERE action = 'PRICE_CHANGE' AND entity_table = 'product_presentations' AND entity_id = :id
                """).param("id", presId).query(Long.class).single();
            assertTrue(auditCount >= 1L);
        } finally {
            catalogService.updatePresentationPrice(presId, origPrice, 1L);
        }
    }

    @Test
    @Order(2)
    void creditPurchaseCreatesPayableAndVoidRecalculatesCospFromKardex() {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Long productId = catalogService.createProduct(new CatalogService.CreateProductRequest(
                "P2-COSP-" + suffix,
                "PRODUCTO TEST COSP " + suffix,
                1L, 1L, 1L, 1L,
                false, "GRAVADO", new BigDecimal("5.00"), BigDecimal.ZERO,
                5, "T-01", "RS-" + suffix, false, false,
                List.of(new CatalogService.CreatePresentationReq(1L, 1, new BigDecimal("35.00"), true, null)),
                List.of()
        ), 1L);

        Long presId = jdbc.sql("SELECT id FROM product_presentations WHERE product_id = :pid LIMIT 1")
                .param("pid", productId)
                .query(Long.class)
                .single();

        String num1 = String.valueOf(800000 + ThreadLocalRandom.current().nextInt(99999));
        purchaseService.registerPurchase(adminUser, new PurchaseController.CreatePurchaseReq(
                1L, 1L, "FACTURA", "F099", num1, LocalDate.now(), "PEN", BigDecimal.ONE, 1L,
                List.of(new PurchaseController.PurchaseItemReq(
                        productId, presId, "L1-" + suffix, LocalDate.now().plusYears(1),
                        10, 0, new BigDecimal("10.00"), BigDecimal.ZERO, BigDecimal.ZERO
                )),
                false
        ));

        BigDecimal avgCostAfterBatch1 = jdbc.sql("""
            SELECT avg_cost FROM stock_balances WHERE warehouse_id = 1 AND product_id = :pid
            """).param("pid", productId).query(BigDecimal.class).single();
        assertEquals(0, new BigDecimal("10.0000").compareTo(avgCostAfterBatch1));

        String num2 = String.valueOf(900000 + ThreadLocalRandom.current().nextInt(99999));
        Map<String, Object> pur2 = purchaseService.registerPurchase(adminUser, new PurchaseController.CreatePurchaseReq(
                1L, 1L, "FACTURA", "F099", num2, LocalDate.now(), "PEN", BigDecimal.ONE, 1L,
                List.of(new PurchaseController.PurchaseItemReq(
                        productId, presId, "L2-" + suffix, LocalDate.now().plusYears(1),
                        10, 0, new BigDecimal("20.00"), BigDecimal.ZERO, BigDecimal.ZERO
                )),
                true
        ));
        Long pur2Id = ((Number) pur2.get("id")).longValue();

        BigDecimal avgCostAfterBatch2 = jdbc.sql("""
            SELECT avg_cost FROM stock_balances WHERE warehouse_id = 1 AND product_id = :pid
            """).param("pid", productId).query(BigDecimal.class).single();
        assertEquals(0, new BigDecimal("15.0000").compareTo(avgCostAfterBatch2));

        Map<String, Object> payable = jdbc.sql("""
            SELECT id, status, balance FROM payables WHERE purchase_id = :pid
            """).param("pid", pur2Id).query().singleRow();
        assertEquals("OPEN", payable.get("status"));
        assertEquals(0, new BigDecimal("200.00").compareTo((BigDecimal) payable.get("balance")));

        Map<String, Object> voidRes = purchaseService.voidPurchase(pur2Id, 1L, "1234");
        assertEquals("VOIDED", voidRes.get("status"));

        String pur2Status = jdbc.sql("SELECT status FROM purchases WHERE id = :id")
                .param("id", pur2Id).query(String.class).single();
        assertEquals("VOIDED", pur2Status);

        Map<String, Object> voidedPayable = jdbc.sql("SELECT status, balance FROM payables WHERE purchase_id = :pid")
                .param("pid", pur2Id).query().singleRow();
        assertEquals("VOIDED", voidedPayable.get("status"));
        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) voidedPayable.get("balance")));

        Map<String, Object> balAfterVoid = jdbc.sql("""
            SELECT stock_base, avg_cost FROM stock_balances WHERE warehouse_id = 1 AND product_id = :pid
            """).param("pid", productId).query().singleRow();
        assertEquals(10, ((Number) balAfterVoid.get("stock_base")).intValue());
        assertEquals(0, new BigDecimal("10.0000").compareTo((BigDecimal) balAfterVoid.get("avg_cost")));
    }

    @Test
    @Order(3)
    @SuppressWarnings("unchecked")
    void creditSaleAndCashReceivablePaymentUpdateCashSessionExpectedCash() {
        String dni = String.valueOf(70000000 + ThreadLocalRandom.current().nextInt(9999999));
        Long custId = jdbc.sql("""
            INSERT INTO customers (doc_type, doc_number, full_name, credit_limit, is_active)
            VALUES ('1', :dni, 'CLIENTE CREDITO P2 TEST', 500.00, TRUE)
            RETURNING id
            """).param("dni", dni).query(Long.class).single();

        Map<String, Object> activeBefore = cashSessionService.getActiveCashSession(adminUser);
        assertTrue(Boolean.TRUE.equals(activeBefore.get("hasOpenSession")));
        Map<String, Object> sessionMap = (Map<String, Object>) activeBefore.get("session");
        Long cashSessionId = ((Number) sessionMap.get("id")).longValue();
        Long cashierUserId = ((Number) sessionMap.get("user_id")).longValue();
        BigDecimal expectedBefore = (BigDecimal) activeBefore.get("expectedCash");
        BigDecimal recCashBefore = (BigDecimal) activeBefore.get("receivableCashCollected");

        Map<String, Object> pres = jdbc.sql("""
            SELECT id, price_incl_igv FROM product_presentations WHERE product_id = 1 ORDER BY factor_base ASC LIMIT 1
            """).query().singleRow();
        Long presId = ((Number) pres.get("id")).longValue();
        BigDecimal unitPrice = (BigDecimal) pres.get("price_incl_igv");

        String idemKey = "p2-cxc-" + UUID.randomUUID();
        Map<String, Object> saleRes = saleService.processSale(adminUser, idemKey, new SaleController.CreateSaleReq(
                1L, 1L, cashSessionId, null, "BOLETA", custId, 1L, cashierUserId, idemKey,
                List.of(new SaleController.SaleItemReq(1L, presId, 2, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq(
                        "CREDIT",
                        unitPrice.multiply(BigDecimal.valueOf(2)),
                        unitPrice.multiply(BigDecimal.valueOf(2)),
                        BigDecimal.ZERO,
                        null
                ))
        ));
        Long saleId = ((Number) saleRes.get("id")).longValue();
        BigDecimal saleTotal = (BigDecimal) saleRes.get("total");

        Map<String, Object> receivable = jdbc.sql("""
            SELECT id, balance, status FROM receivables WHERE sale_id = :sid
            """).param("sid", saleId).query().singleRow();
        assertEquals("OPEN", receivable.get("status"));
        assertEquals(0, saleTotal.compareTo((BigDecimal) receivable.get("balance")));
        Long receivableId = ((Number) receivable.get("id")).longValue();

        Map<String, Object> payRes = receivableService.registerPayment(receivableId, saleTotal, "CASH", cashierUserId);
        assertEquals("PAID", payRes.get("status"));
        assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) payRes.get("newBalance")));

        Map<String, Object> activeAfter = cashSessionService.getActiveCashSession(adminUser);
        BigDecimal expectedAfter = (BigDecimal) activeAfter.get("expectedCash");
        BigDecimal recCashAfter = (BigDecimal) activeAfter.get("receivableCashCollected");

        assertEquals(0, recCashBefore.add(saleTotal).compareTo(recCashAfter));
        assertEquals(0, expectedBefore.add(saleTotal).compareTo(expectedAfter));
    }

    @Test
    @Order(4)
    void profitabilityReportReturnsSummaryByProductAndBySeller() throws Exception {
        String token = jwtTokenService.generateAccessToken(adminUser);

        mockMvc.perform(get("/api/reports/profitability")
                        .param("warehouseId", "1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.salesCount").exists())
                .andExpect(jsonPath("$.summary.netSales").exists())
                .andExpect(jsonPath("$.summary.costOfSales").exists())
                .andExpect(jsonPath("$.summary.grossProfit").exists())
                .andExpect(jsonPath("$.byProduct").isArray())
                .andExpect(jsonPath("$.bySeller").isArray());
    }

    @Test
    @Order(6)
    void shouldUpdateProductAndAddNewPresentationWithDefaultSwitch() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Long productId = catalogService.createProduct(new CatalogService.CreateProductRequest(
                "P2-EDIT-" + suffix,
                "PRODUCTO ORIGINAL " + suffix,
                1L, 1L, 1L, 1L,
                true, "GRAVADO", new BigDecimal("5.00"), BigDecimal.ZERO,
                10, "A-01", "RS-ORIG-" + suffix, false, false,
                List.of(new CatalogService.CreatePresentationReq(1L, 1, new BigDecimal("2.00"), true, null)),
                List.of()
        ), 1L);

        String token = jwtTokenService.generateAccessToken(adminUser);

        mockMvc.perform(put("/api/v1/catalog/products/" + productId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "PRODUCTO EDITADO " + suffix,
                                "shelfLocation", "Z-99",
                                "maxDiscountPct", new BigDecimal("12.00"),
                                "minStock", 25
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UPDATED"));

        String barcode = "77599" + ThreadLocalRandom.current().nextInt(100000, 999999);
        mockMvc.perform(post("/api/v1/catalog/products/" + productId + "/presentations")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "unitId", 2,
                                "factorBase", 10,
                                "priceInclIgv", new BigDecimal("18.50"),
                                "isDefaultSale", true,
                                "barcode", barcode
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CREATED"));

        Map<String, Object> updatedProd = jdbc.sql("""
            SELECT name, shelf_location, max_discount_pct, min_stock FROM products WHERE id = :id
            """).param("id", productId).query().singleRow();
        assertEquals("PRODUCTO EDITADO " + suffix, updatedProd.get("name"));
        assertEquals("Z-99", updatedProd.get("shelf_location"));
        assertEquals(25, ((Number) updatedProd.get("min_stock")).intValue());

        List<Map<String, Object>> presRows = jdbc.sql("""
            SELECT id, unit_id, factor_base, price_incl_igv, is_default_sale
            FROM product_presentations WHERE product_id = :pid ORDER BY factor_base ASC
            """).param("pid", productId).query().listOfRows();
        assertEquals(2, presRows.size());
        assertFalse(Boolean.TRUE.equals(presRows.get(0).get("is_default_sale")));
        assertTrue(Boolean.TRUE.equals(presRows.get(1).get("is_default_sale")));
        assertEquals(0, new BigDecimal("18.50").compareTo((BigDecimal) presRows.get(1).get("price_incl_igv")));

        Long bcCount = jdbc.sql("SELECT COUNT(*) FROM product_barcodes WHERE barcode = :bc")
                .param("bc", barcode).query(Long.class).single();
        assertEquals(1L, bcCount);
    }

    @Test
    @Order(7)
    void reportEndpointsWorkWithOptionalNullFilters() throws Exception {
        String token = jwtTokenService.generateAccessToken(adminUser);

        mockMvc.perform(get("/api/v1/reports/kardex-lots")
                        .param("warehouseId", "1")
                        .param("orderMode", "FEFO")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].kardex_label").exists());

        mockMvc.perform(get("/api/v1/reports/kardex-lots")
                        .param("warehouseId", "1")
                        .param("orderMode", "FIFO")
                        .param("productId", "1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].product_id").value(1));

        mockMvc.perform(get("/api/v1/reports/expiration-semaphore")
                        .param("warehouseId", "1")
                        .param("includeZeroStock", "false")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[0].semaphore").exists());

        mockMvc.perform(get("/api/v1/reports/expiration-semaphore/excel")
                        .param("warehouseId", "1")
                        .param("includeZeroStock", "false")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/inventory/counts")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }

    @Test
    @Order(8)
    void allFourAccountingInvariantsRemainHealthyAfterP2Operations() {
        Map<String, Object> result = invariantCheckService.verifyAllInvariants();
        assertTrue(Boolean.TRUE.equals(result.get("allHealthy")),
                "All 4 invariants should remain healthy after P2 operations: " + result);
    }
}
