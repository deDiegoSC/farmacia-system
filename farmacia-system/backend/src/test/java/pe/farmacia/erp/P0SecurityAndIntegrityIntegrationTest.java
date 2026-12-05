package pe.farmacia.erp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.SupervisorAuditService;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.auth.JwtTokenService;
import pe.farmacia.erp.modules.billing.BillingGateway;
import pe.farmacia.erp.modules.billing.UblXmlGenerator;
import pe.farmacia.erp.modules.inventory.InventoryCountService;
import pe.farmacia.erp.modules.inventory.InventoryFefoService;
import pe.farmacia.erp.modules.orders.OrderController;
import pe.farmacia.erp.modules.purchases.PurchaseController;
import pe.farmacia.erp.modules.reports.InvariantCheckService;
import pe.farmacia.erp.modules.sales.SaleController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "sunat.worker.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class P0SecurityAndIntegrityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SupervisorAuditService supervisorAuditService;

    @Autowired
    private SaleController saleController;

    @Autowired
    private OrderController orderController;

    @Autowired
    private PurchaseController purchaseController;

    @Autowired
    private InventoryFefoService inventoryFefoService;

    @Autowired
    private InventoryCountService inventoryCountService;

    @Autowired
    private InvariantCheckService invariantCheckService;

    @Autowired
    private UblXmlGenerator ublXmlGenerator;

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
    void shouldPersistSupervisorPinLockoutAcrossFailedAttempts() {
        jdbc.sql("UPDATE users SET pin_failed_attempts = 0, pin_locked_until = NULL WHERE username = 'qf'")
                .update();
        try {
            for (int i = 1; i <= 5; i++) {
                BusinessException ex = assertThrows(BusinessException.class, () ->
                        supervisorAuditService.verifySupervisorPin("9999", "qf")
                );
                if (i < 5) {
                    assertTrue(ex.getMessage().contains("Intento " + i + " de 5"));
                } else {
                    assertTrue(ex.getMessage().contains("bloqueado por 15 minutos"));
                }
            }

            Map<String, Object> qfRow = jdbc.sql("""
                SELECT pin_failed_attempts, pin_locked_until
                FROM users
                WHERE username = 'qf'
                """).query().singleRow();
            assertEquals(5, ((Number) qfRow.get("pin_failed_attempts")).intValue());
            assertNotNull(qfRow.get("pin_locked_until"));

            // Incluso el PIN correcto debe rechazarse mientras dure el bloqueo
            BusinessException lockedEx = assertThrows(BusinessException.class, () ->
                    supervisorAuditService.verifySupervisorPin("1234", "qf")
            );
            assertTrue(lockedEx.getMessage().contains("bloqueado"));
        } finally {
            jdbc.sql("UPDATE users SET pin_failed_attempts = 0, pin_locked_until = NULL WHERE username = 'qf'")
                    .update();
        }
    }

    @Test
    void shouldEnforceFacturaRucCreditLimitDiscountPinOrderLockAndPerRegisterSeries() {
        // Asegurar stock disponible de PROD-0001 tras ejecuciones repetidas sobre la BD de test sin romper invariantes
        Integer currentStockBase = jdbc.sql("""
            SELECT COALESCE(stock_base, 0) FROM stock_balances WHERE warehouse_id = 1 AND product_id = 1
            """).query(Integer.class).optional().orElse(0);
        if (currentStockBase < 200) {
            purchaseController.registerPurchase(adminUser, new PurchaseController.CreatePurchaseReq(
                    1L, 1L, "FACTURA", "F098", String.valueOf(System.currentTimeMillis() % 1000000),
                    LocalDate.now(), "PEN", BigDecimal.ONE, 1L,
                    List.of(new PurchaseController.PurchaseItemReq(
                            1L, 3L, "P0-REP-" + System.currentTimeMillis(), LocalDate.now().plusYears(2),
                            5, 0, new BigDecimal("12.93"), BigDecimal.ZERO, BigDecimal.ZERO
                    ))
            ));
        }

        // 1. FACTURA con CLIENTE VARIOS (id=1, doc_type='0') debe rechazarse
        var facturaVariosReq = new SaleController.CreateSaleReq(
                1L, 1L, null, null, "FACTURA", 1L, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.30"), new BigDecimal("0.30"), BigDecimal.ZERO, null)),
                null
        );
        BusinessException rucEx = assertThrows(BusinessException.class, () ->
                saleController.processSale(adminUser, null, facturaVariosReq)
        );
        assertTrue(rucEx.getMessage().contains("RUC válido de 11 dígitos"));

        // 2. Pago CREDIT con CLIENTE VARIOS debe rechazarse
        var creditVariosReq = new SaleController.CreateSaleReq(
                1L, 1L, null, null, "BOLETA", 1L, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CREDIT", new BigDecimal("0.30"), null, null, null)),
                null
        );
        BusinessException credVariosEx = assertThrows(BusinessException.class, () ->
                saleController.processSale(adminUser, null, creditVariosReq)
        );
        assertTrue(credVariosEx.getMessage().contains("CLIENTE VARIOS"));

        // Cliente con linea de credito S/ 10.00
        Long creditCustomerId = jdbc.sql("""
            INSERT INTO customers (doc_type, doc_number, full_name, credit_limit, is_active)
            VALUES ('1', '44556677', 'CLIENTE CREDITO P0', 10.00, TRUE)
            ON CONFLICT (doc_type, doc_number)
            DO UPDATE SET credit_limit = 10.00, is_active = TRUE
            RETURNING id
            """).query(Long.class).single();

        // Exceso de linea de credito (caja x 100 = S/ 20.00 > S/ 10.00)
        var exceedCreditReq = new SaleController.CreateSaleReq(
                1L, 1L, null, null, "BOLETA", creditCustomerId, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 3L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CREDIT", new BigDecimal("20.00"), null, null, null)),
                null
        );
        BusinessException exceedEx = assertThrows(BusinessException.class, () ->
                saleController.processSale(adminUser, null, exceedCreditReq)
        );
        assertTrue(exceedEx.getMessage().contains("excede la línea disponible"));

        // 3. Descuento por encima de max_discount_pct (PROD-0001 max 10%) sin PIN debe fallar; con PIN aprueba y audita
        var discountNoPinReq = new SaleController.CreateSaleReq(
                1L, 1L, null, null, "BOLETA", 1L, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 2L, 1, new BigDecimal("1.00"), null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("1.50"), new BigDecimal("2.00"), new BigDecimal("0.50"), null)),
                null
        );
        BusinessException discEx = assertThrows(BusinessException.class, () ->
                saleController.processSale(adminUser, null, discountNoPinReq)
        );
        assertTrue(discEx.getMessage().contains("PIN"));

        var discountWithPinReq = new SaleController.CreateSaleReq(
                1L, 1L, null, null, "BOLETA", 1L, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 2L, 1, new BigDecimal("1.00"), null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("1.50"), new BigDecimal("2.00"), new BigDecimal("0.50"), null)),
                "1234"
        );
        Map<String, Object> discSaleRes = saleController.processSale(adminUser, null, discountWithPinReq);
        Long discSaleId = ((Number) discSaleRes.get("id")).longValue();
        Integer auditCount = jdbc.sql("""
            SELECT COUNT(*) FROM audit_log
            WHERE action = 'DISCOUNT_OVERRIDE' AND entity_table = 'sales' AND entity_id = :sid
            """).param("sid", discSaleId).query(Integer.class).single();
        assertEquals(1, auditCount);

        // 4. Doble cobro de una misma preventa debe rechazarse
        Map<String, Object> orderRes = orderController.createOrder(adminUser, new OrderController.CreateOrderReq(
                1L, 1L, 1L, 1L,
                List.of(new OrderController.OrderItemReq(1L, 1L, 1, BigDecimal.ZERO))
        ));
        Long orderId = ((Number) orderRes.get("id")).longValue();

        var billOrderReq = new SaleController.CreateSaleReq(
                1L, 1L, null, orderId, "BOLETA", 1L, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.30"), new BigDecimal("0.30"), BigDecimal.ZERO, null)),
                null
        );
        saleController.processSale(adminUser, null, billOrderReq);

        var doubleBillReq = new SaleController.CreateSaleReq(
                1L, 1L, null, orderId, "BOLETA", 1L, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.30"), new BigDecimal("0.30"), BigDecimal.ZERO, null)),
                null
        );
        BusinessException doubleBillEx = assertThrows(BusinessException.class, () ->
                saleController.processSale(adminUser, null, doubleBillReq)
        );
        assertTrue(doubleBillEx.getMessage().contains("ya fue cobrado"));

        // 5. Multi-serie por caja: B002 activa en CAJA-02 no debe incrementarse al cobrar en CAJA-01
        Long reg2Id = jdbc.sql("""
            INSERT INTO cash_registers (branch_id, code, name, is_active)
            VALUES (1, 'CAJA-02', 'Caja Secundaria 02', TRUE)
            ON CONFLICT (branch_id, code) DO UPDATE SET is_active = TRUE
            RETURNING id
            """).query(Long.class).single();
        jdbc.sql("""
            INSERT INTO document_series (branch_id, cash_register_id, doc_type, series, current_number, is_active)
            VALUES (1, :reg2, 'BOLETA', 'B002', 0, TRUE)
            ON CONFLICT (branch_id, doc_type, series)
            DO UPDATE SET cash_register_id = :reg2, is_active = TRUE
            """).param("reg2", reg2Id).update();
        Integer b002Before = jdbc.sql("SELECT current_number FROM document_series WHERE branch_id = 1 AND doc_type = 'BOLETA' AND series = 'B002'")
                .query(Integer.class).single();
        try {
            var reg1Sale = new SaleController.CreateSaleReq(
                    1L, 1L, null, null, "BOLETA", 1L, null, null, UUID.randomUUID().toString(),
                    List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                    List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.30"), new BigDecimal("0.30"), BigDecimal.ZERO, null)),
                    null
            );
            Map<String, Object> reg1Res = saleController.processSale(adminUser, null, reg1Sale);
            assertTrue(String.valueOf(reg1Res.get("documentNumber")).startsWith("B001-"));
            Integer b002After = jdbc.sql("SELECT current_number FROM document_series WHERE branch_id = 1 AND doc_type = 'BOLETA' AND series = 'B002'")
                    .query(Integer.class).single();
            assertEquals(b002Before, b002After, "B002 no debe incrementarse al cobrar en CAJA-01");
        } finally {
            jdbc.sql("UPDATE document_series SET is_active = FALSE WHERE branch_id = 1 AND doc_type = 'BOLETA' AND series = 'B002'")
                    .update();
        }
    }

    @Test
    void shouldCopySaleItemsAndVoidReceivablesOnCreditNoteAndRejectCreditNoteOnCreditNote() {
        Long creditCustomerId = jdbc.sql("""
            INSERT INTO customers (doc_type, doc_number, full_name, credit_limit, is_active)
            VALUES ('1', '44556688', 'CLIENTE NC CREDITO', 200.00, TRUE)
            ON CONFLICT (doc_type, doc_number)
            DO UPDATE SET credit_limit = 200.00, is_active = TRUE
            RETURNING id
            """).query(Long.class).single();

        var creditSaleReq = new SaleController.CreateSaleReq(
                1L, 1L, null, null, "BOLETA", creditCustomerId, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 2L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CREDIT", new BigDecimal("2.50"), null, null, null)),
                null
        );
        Map<String, Object> saleRes = saleController.processSale(adminUser, null, creditSaleReq);
        Long saleId = ((Number) saleRes.get("id")).longValue();

        Map<String, Object> ncRes = saleController.issueCreditNote(adminUser, saleId, Map.of(
                "supervisorPin", "1234",
                "reasonCode", "01",
                "reason", "Anulacion completa"
        ));
        Long ncId = ((Number) ncRes.get("creditNoteId")).longValue();

        Integer ncItemsCount = jdbc.sql("SELECT COUNT(*) FROM sale_items WHERE sale_id = :id")
                .param("id", ncId).query(Integer.class).single();
        assertEquals(1, ncItemsCount, "La Nota de Credito debe copiar sus lineas en sale_items");

        Map<String, Object> recRow = jdbc.sql("SELECT status, balance FROM receivables WHERE sale_id = :sid")
                .param("sid", saleId).query().singleRow();
        assertEquals("VOIDED", recRow.get("status"));
        assertEquals(0, ((BigDecimal) recRow.get("balance")).compareTo(BigDecimal.ZERO));

        // Verificar que UblXmlGenerator genera CreditNoteLine
        Map<String, Object> ncSaleRow = jdbc.sql("""
            SELECT s.*, TRIM(c.doc_type) AS customer_doc_type, c.doc_number AS customer_doc_number,
                   c.full_name AS customer_name,
                   (ref.series || '-' || LPAD(ref.number::text, 8, '0')) AS reference_full_document,
                   ref.doc_type AS reference_doc_type
            FROM sales s
            JOIN customers c ON c.id = s.customer_id
            JOIN sales ref ON ref.id = s.reference_sale_id
            WHERE s.id = :id
            """).param("id", ncId).query().singleRow();
        List<Map<String, Object>> ncItems = jdbc.sql("""
            SELECT si.*, p.sku, p.name AS product_name
            FROM sale_items si JOIN products p ON p.id = si.product_id
            WHERE si.sale_id = :id
            """).param("id", ncId).query().listOfRows();
        String ncXml = ublXmlGenerator.generateXml(new BillingGateway.SubmissionPayload(
                999L, "DOCUMENT", LocalDate.now(), "20600000001-07-BC01-00000001.xml",
                "20600000001", "FARMACIA CENTRAL",
                List.of(ncSaleRow), Map.of(ncId, ncItems)
        ));
        assertTrue(ncXml.contains("<cac:CreditNoteLine>"), "XML de Nota de Credito debe incluir CreditNoteLine");

        // No se puede emitir Nota de Credito sobre otra Nota de Credito
        BusinessException ncOnNcEx = assertThrows(BusinessException.class, () ->
                saleController.issueCreditNote(adminUser, ncId, Map.of("supervisorPin", "1234"))
        );
        assertTrue(ncOnNcEx.getMessage().contains("otra Nota de Crédito"));
    }

    @Test
    void shouldRejectMismatchedLotProductAndConvertUsdExoneradoPurchaseCost() {
        // Lote 3 pertenece a PROD-0002; intentar ajustarlo o contarlo como PROD-0001 debe fallar
        BusinessException adjEx = assertThrows(BusinessException.class, () ->
                inventoryFefoService.registerAdjustment(new InventoryFefoService.CreateAdjustmentRequest(
                        1L, "OUT_09", null, "Test cruce lote-producto", 1L, "1234",
                        List.of(new InventoryFefoService.AdjustmentItemRequest(1L, 3L, null, null, 1, null))
                ))
        );
        assertTrue(adjEx.getMessage().contains("no pertenece al producto"));

        BusinessException cntEx = assertThrows(BusinessException.class, () ->
                inventoryCountService.applyBlindCount(new InventoryCountService.ApplyInventoryCountRequest(
                        1L, null, true, "Test cruce conteo", 1L, "1234",
                        List.of(new InventoryCountService.CountItemReq(1L, 3L, 10))
                ))
        );
        assertTrue(cntEx.getMessage().contains("no pertenece al producto"));

        // Producto EXONERADO comprado en USD con tipo de cambio 3.80 -> IGV 0.00 y COSP en PEN = 10 * 3.80 = 38.0000
        String sku = "EXO-USD-" + System.currentTimeMillis();
        Long prodId = jdbc.sql("""
            INSERT INTO products (
                sku, name, base_unit_id, allow_fraction, tax_type_code,
                max_discount_pct, incentive_per_pack, min_stock, is_psychotropic, requires_prescription, is_active
            ) VALUES (
                :sku, :name, 1, TRUE, 'EXONERADO', 0.00, 0.00, 1, FALSE, FALSE, TRUE
            ) RETURNING id
            """)
                .param("sku", sku)
                .param("name", "TEST EXONERADO USD " + sku)
                .query(Long.class).single();
        Long presId = jdbc.sql("""
            INSERT INTO product_presentations (product_id, unit_id, factor_base, price_incl_igv, is_default_sale, is_active)
            VALUES (:pid, 1, 1, 50.00, TRUE, TRUE)
            RETURNING id
            """).param("pid", prodId).query(Long.class).single();

        try {
            Map<String, Object> purRes = purchaseController.registerPurchase(adminUser, new PurchaseController.CreatePurchaseReq(
                    1L, 1L, "FACTURA", "F099", String.valueOf(System.currentTimeMillis() % 1000000),
                    LocalDate.now(), "USD", new BigDecimal("3.80"), 1L,
                    List.of(new PurchaseController.PurchaseItemReq(
                            prodId, presId, "USD-LOT-1", LocalDate.now().plusYears(1),
                            2, 0, new BigDecimal("10.00"), BigDecimal.ZERO, BigDecimal.ZERO
                    ))
            ));
            assertEquals(0, ((BigDecimal) purRes.get("igv")).compareTo(BigDecimal.ZERO));

            BigDecimal avgCostPen = jdbc.sql("SELECT avg_cost FROM stock_balances WHERE warehouse_id = 1 AND product_id = :pid")
                    .param("pid", prodId).query(BigDecimal.class).single();
            assertEquals(0, avgCostPen.compareTo(new BigDecimal("38.0000")));

            assertEquals(Boolean.TRUE, invariantCheckService.verifyAllInvariants().get("allHealthy"));
        } finally {
            jdbc.sql("UPDATE products SET is_active = FALSE WHERE id = :pid").param("pid", prodId).update();
        }
    }

    @Test
    void shouldEnforceRbacOnUsersAndAuditLogAndExposeActuatorHealth() throws Exception {
        AuthenticatedUser cashierUser = new AuthenticatedUser(
                3L, "cajero1", "Cajero Turno Manana", "40000003", 1L,
                List.of("CAJERO"),
                List.of("POS_SELL", "POS_ORDER", "CASH_SESSION_MANAGE", "INVENTORY_READ", "CATALOG_READ", "REPORTS_VIEW")
        );
        String cashierToken = jwtTokenService.generateAccessToken(cashierUser);
        String adminToken = jwtTokenService.generateAccessToken(adminUser);

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/api/users").header("Authorization", "Bearer " + cashierToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/reports/audit-log").header("Authorization", "Bearer " + cashierToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/users").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/reports/audit-log").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    @Test
    void shouldBlockUpdateDeleteAndTruncateOnImmutableKardexViaTriggers() {
        Long anyMovementId = jdbc.sql("SELECT id FROM inventory_movements ORDER BY id ASC LIMIT 1")
                .query(Long.class).single();

        DataAccessException updEx = assertThrows(DataAccessException.class, () ->
                jdbc.sql("UPDATE inventory_movements SET quantity_base = quantity_base + 1 WHERE id = :id")
                        .param("id", anyMovementId)
                        .update()
        );
        assertTrue(updEx.getMessage() != null && updEx.getMessage().contains("append-only"),
                "Trigger debe bloquear UPDATE en inventory_movements");

        DataAccessException delEx = assertThrows(DataAccessException.class, () ->
                jdbc.sql("DELETE FROM inventory_movements WHERE id = :id")
                        .param("id", anyMovementId)
                        .update()
        );
        assertTrue(delEx.getMessage() != null && delEx.getMessage().contains("append-only"),
                "Trigger debe bloquear DELETE en inventory_movements");

        DataAccessException truncEx = assertThrows(DataAccessException.class, () ->
                jdbc.sql("TRUNCATE TABLE inventory_movements").update()
        );
        assertTrue(truncEx.getMessage() != null && truncEx.getMessage().contains("append-only"),
                "Trigger debe bloquear TRUNCATE en inventory_movements");
    }
}
