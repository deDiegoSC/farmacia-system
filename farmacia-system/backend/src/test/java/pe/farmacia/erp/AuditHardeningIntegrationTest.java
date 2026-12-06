package pe.farmacia.erp;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.SecretCryptoService;
import pe.farmacia.erp.common.SupervisorAuditService;
import pe.farmacia.erp.modules.admin.AdminMasterService;
import pe.farmacia.erp.modules.auth.AuthService;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.auth.JwtTokenService;
import pe.farmacia.erp.modules.billing.SunatBillingService;
import pe.farmacia.erp.modules.billing.SunatConfigService;
import pe.farmacia.erp.modules.billing.XmlDigitalSigner;
import pe.farmacia.erp.modules.catalog.CatalogService;
import pe.farmacia.erp.modules.customers.ReceivableService;
import pe.farmacia.erp.modules.purchases.PurchaseController;
import pe.farmacia.erp.modules.purchases.PurchaseService;
import pe.farmacia.erp.modules.reports.InvariantCheckService;
import pe.farmacia.erp.modules.sales.CashSessionController;
import pe.farmacia.erp.modules.sales.CashSessionService;
import pe.farmacia.erp.modules.sales.SaleController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "sunat.worker.enabled=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuditHardeningIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private AuthService authService;

    @Autowired
    private AdminMasterService adminMasterService;

    @Autowired
    private SupervisorAuditService supervisorAuditService;

    @Autowired
    private CashSessionService cashSessionService;

    @Autowired
    private SaleController saleController;

    @Autowired
    private ReceivableService receivableService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private CatalogService catalogService;

    @Autowired
    private SunatBillingService sunatBillingService;

    @Autowired
    private InvariantCheckService invariantCheckService;

    @Autowired
    private SecretCryptoService cryptoService;

    @Autowired
    private XmlDigitalSigner xmlSigner;

    @Autowired
    private ObjectMapper objectMapper;

    private AuthenticatedUser adminUser;
    private AuthenticatedUser cajeroUser;

    @BeforeEach
    void setupSecurity() {
        adminUser = new AuthenticatedUser(
                1L, "admin", "Administrador General", "40000001", 1L,
                List.of("ADMIN"),
                List.of("CATALOG_READ", "CATALOG_WRITE", "POS_SELL", "POS_ORDER", "POS_VOID_SALE",
                        "PURCHASES_MANAGE", "CASH_SESSION_MANAGE", "INVENTORY_ADJUST",
                        "INVENTORY_READ", "REPORTS_VIEW", "SUNAT_MANAGE", "USERS_ADMIN")
        );
        cajeroUser = new AuthenticatedUser(
                3L, "cajero1", "Cajero Turno Manana", "40000003", 1L,
                List.of("CAJERO"),
                List.of("POS_SELL", "POS_ORDER", "CASH_SESSION_MANAGE", "CATALOG_READ")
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
    @SuppressWarnings("unchecked")
    void shouldIsolateCashSessionsPerCashierAndRequireSupervisorToCloseOtherShift() {
        String code = "C" + ThreadLocalRandom.current().nextInt(700, 999);
        Long regId = jdbc.sql("""
            INSERT INTO cash_registers (branch_id, code, name, is_active)
            VALUES (1, :code, :name, TRUE)
            RETURNING id
            """)
                .param("code", code)
                .param("name", "Caja Aislamiento " + code)
                .query(Long.class)
                .single();

        // Asegurar que cajero1 no tenga sesiones abiertas previas
        jdbc.sql("UPDATE cash_sessions SET status = 'CLOSED', closed_at = now() WHERE user_id = 3 AND status = 'OPEN'").update();

        Map<String, Object> opened = cashSessionService.openCashSession(
                cajeroUser,
                new CashSessionController.OpenCashSessionReq(regId, 999L, new BigDecimal("50.00"))
        );
        Long cajeroSessionId = ((Number) opened.get("id")).longValue();

        try {
            Map<String, Object> cajeroActive = cashSessionService.getActiveCashSession(cajeroUser);
            Map<String, Object> adminActive = cashSessionService.getActiveCashSession(adminUser);
            assertTrue(Boolean.TRUE.equals(cajeroActive.get("hasOpenSession")));
            assertTrue(Boolean.TRUE.equals(adminActive.get("hasOpenSession")));
            Map<String, Object> cajeroSessionMap = (Map<String, Object>) cajeroActive.get("session");
            Map<String, Object> adminSessionMap = (Map<String, Object>) adminActive.get("session");
            assertEquals(cajeroSessionId, ((Number) cajeroSessionMap.get("id")).longValue());
            assertNotEquals(cajeroSessionId, ((Number) adminSessionMap.get("id")).longValue());

            // Admin intentando facturar en la sesion de cajero1 -> rechazado
            var hijackReq = new SaleController.CreateSaleReq(
                    1L, 1L, cajeroSessionId, null, "BOLETA", 1L, null, null, UUID.randomUUID().toString(),
                    List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                    List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.30"), new BigDecimal("0.30"), BigDecimal.ZERO, null))
            );
            BusinessException hijackEx = assertThrows(BusinessException.class, () ->
                    saleController.processSale(adminUser, null, hijackReq)
            );
            assertTrue(hijackEx.getMessage().contains("otro cajero"));

            // Admin intentando cerrar caja de cajero1 SIN PIN aunque counted == expected -> rechazado
            BusinessException closeNoPinEx = assertThrows(BusinessException.class, () ->
                    cashSessionService.closeCashSession(
                            adminUser,
                            cajeroSessionId,
                            new CashSessionController.CloseCashSessionReq(new BigDecimal("50.00"), null, null)
                    )
            );
            assertTrue(closeNoPinEx.getMessage().contains("PIN"));

            // Con PIN valido cierra correctamente
            Map<String, Object> closed = cashSessionService.closeCashSession(
                    adminUser,
                    cajeroSessionId,
                    new CashSessionController.CloseCashSessionReq(new BigDecimal("50.00"), null, "1234", "qf")
            );
            assertEquals("CLOSED", closed.get("status"));
        } finally {
            jdbc.sql("UPDATE cash_sessions SET status = 'CLOSED', closed_at = COALESCE(closed_at, now()) WHERE id = :id")
                    .param("id", cajeroSessionId).update();
        }
    }

    @Test
    void shouldRejectPsychotropicWithoutPatientDataAndEnforceServerCashChange() {
        Map<String, Object> psycho = jdbc.sql("""
            SELECT p.id AS product_id, pp.id AS presentation_id, pp.price_incl_igv
            FROM products p
            JOIN product_presentations pp ON pp.product_id = p.id
            WHERE p.is_psychotropic = TRUE AND p.is_active = TRUE AND pp.is_active = TRUE
            ORDER BY pp.factor_base ASC
            LIMIT 1
            """).query().singleRow();
        Long psychoProdId = ((Number) psycho.get("product_id")).longValue();
        Long psychoPresId = ((Number) psycho.get("presentation_id")).longValue();
        BigDecimal psychoPrice = (BigDecimal) psycho.get("price_incl_igv");

        var missingPatientReq = new SaleController.CreateSaleReq(
                1L, 1L, null, null, "BOLETA", 1L, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(psychoProdId, psychoPresId, 1, BigDecimal.ZERO, 1L, "REC-AUDIT-01", "", "")),
                List.of(new SaleController.PaymentReq("CASH", psychoPrice, psychoPrice, BigDecimal.ZERO, null))
        );
        BusinessException psyEx = assertThrows(BusinessException.class, () ->
                saleController.processSale(adminUser, null, missingPatientReq)
        );
        assertTrue(psyEx.getMessage().contains("paciente"));

        // Validar cashReceived < amount rechazado y cashChange adulterado recalculado en servidor
        var lowCashReq = new SaleController.CreateSaleReq(
                1L, 1L, null, null, "NOTA_VENTA", 1L, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.30"), new BigDecimal("0.10"), BigDecimal.ZERO, null))
        );
        BusinessException lowCashEx = assertThrows(BusinessException.class, () ->
                saleController.processSale(adminUser, null, lowCashReq)
        );
        assertTrue(lowCashEx.getMessage().contains("menor"));

        // NOTA_VENTA con cashChange falsificado (99.00) -> servidor guarda 0.70 y al anular no consume serie NOTA_CREDITO
        Integer ncBefore = jdbc.sql("""
            SELECT COALESCE(MAX(current_number), 0)
            FROM document_series
            WHERE branch_id = 1 AND doc_type = 'NOTA_CREDITO'
            """).query(Integer.class).single();

        Map<String, Object> nvRes = saleController.processSale(adminUser, null, new SaleController.CreateSaleReq(
                1L, 1L, null, null, "NOTA_VENTA", 1L, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.30"), new BigDecimal("1.00"), new BigDecimal("99.00"), null))
        ));
        Long nvId = ((Number) nvRes.get("id")).longValue();

        BigDecimal savedChange = jdbc.sql("SELECT cash_change FROM sale_payments WHERE sale_id = :sid LIMIT 1")
                .param("sid", nvId).query(BigDecimal.class).single();
        assertEquals(0, new BigDecimal("0.70").compareTo(savedChange));

        Map<String, Object> voidRes = saleController.issueCreditNote(adminUser, nvId, Map.of(
                "supervisorPin", "1234",
                "supervisorUsername", "qf",
                "reason", "Prueba anulacion interna NOTA_VENTA"
        ));
        assertEquals("VOIDED", voidRes.get("status"));
        assertEquals(Boolean.TRUE, voidRes.get("internalVoid"));

        Integer ncAfter = jdbc.sql("""
            SELECT COALESCE(MAX(current_number), 0)
            FROM document_series
            WHERE branch_id = 1 AND doc_type = 'NOTA_CREDITO'
            """).query(Integer.class).single();
        assertEquals(ncBefore, ncAfter, "Anular NOTA_VENTA no debe consumir correlativo fiscal NOTA_CREDITO");
    }

    @Test
    void shouldBlockVoidingCreditSaleOrPurchaseThatAlreadyHasPayments() {
        String dni = String.valueOf(60000000 + ThreadLocalRandom.current().nextInt(9999999));
        Long custId = jdbc.sql("""
            INSERT INTO customers (doc_type, doc_number, full_name, credit_limit, is_active)
            VALUES ('1', :dni, 'CLIENTE ABONO TEST', 200.00, TRUE)
            RETURNING id
            """).param("dni", dni).query(Long.class).single();

        Map<String, Object> saleRes = saleController.processSale(adminUser, null, new SaleController.CreateSaleReq(
                1L, 1L, null, null, "BOLETA", custId, null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CREDIT", new BigDecimal("0.30"), null, null, null))
        ));
        Long saleId = ((Number) saleRes.get("id")).longValue();
        Long recId = jdbc.sql("SELECT id FROM receivables WHERE sale_id = :sid").param("sid", saleId).query(Long.class).single();
        receivableService.registerPayment(recId, new BigDecimal("0.10"), "CASH", adminUser.id(), 1L);

        BusinessException voidSaleEx = assertThrows(BusinessException.class, () ->
                saleController.issueCreditNote(adminUser, saleId, Map.of("supervisorPin", "1234", "supervisorUsername", "qf"))
        );
        assertTrue(voidSaleEx.getMessage().contains("abonos"));

        // Compra a credito con abono realizado no debe anularse
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Long prodId = catalogService.createProduct(new CatalogService.CreateProductRequest(
                "AUD-PUR-" + suffix, "PRODUCTO COMPRA ABONO " + suffix,
                1L, 1L, 1L, 1L, false, "GRAVADO", BigDecimal.ZERO, BigDecimal.ZERO,
                1, "A-01", "RS-AUD-" + suffix, false, false,
                List.of(new CatalogService.CreatePresentationReq(1L, 1, new BigDecimal("20.00"), true, null)),
                List.of()
        ), 1L);
        Long presId = jdbc.sql("SELECT id FROM product_presentations WHERE product_id = :pid LIMIT 1")
                .param("pid", prodId).query(Long.class).single();

        Map<String, Object> purRes = purchaseService.registerPurchase(adminUser, new PurchaseController.CreatePurchaseReq(
                1L, 1L, "FACTURA", "F097", String.valueOf(ThreadLocalRandom.current().nextInt(100000, 999999)),
                LocalDate.now(), "PEN", BigDecimal.ONE, 1L,
                List.of(new PurchaseController.PurchaseItemReq(
                        prodId, presId, "L-AUD-" + suffix, LocalDate.now().plusYears(1),
                        5, 0, new BigDecimal("10.00"), BigDecimal.ZERO, BigDecimal.ZERO
                )),
                true
        ));
        Long purId = ((Number) purRes.get("id")).longValue();
        Long payableId = jdbc.sql("SELECT id FROM payables WHERE purchase_id = :pid").param("pid", purId).query(Long.class).single();
        purchaseService.registerPayablePayment(payableId, new BigDecimal("5.00"), "TRANSFER", "OP-AUD-1", 1L, 1L);

        BusinessException voidPurEx = assertThrows(BusinessException.class, () ->
                purchaseService.voidPurchase(purId, 1L, 1L, "1234", "qf")
        );
        assertTrue(voidPurEx.getMessage().contains("abonos"));
    }

    @Test
    void shouldIsolateSupervisorPinLockoutResetCounterAfterExpiryAndProtectLastAdmin() {
        jdbc.sql("UPDATE users SET pin_failed_attempts = 0, pin_locked_until = NULL WHERE username IN ('admin', 'qf')").update();
        try {
            // 5 intentos fallidos contra 'qf' solo bloquean a 'qf', no a 'admin'
            for (int i = 0; i < 5; i++) {
                assertThrows(BusinessException.class, () -> supervisorAuditService.verifySupervisorPin("9999", "qf", 1L));
            }
            Integer adminFails = jdbc.sql("SELECT pin_failed_attempts FROM users WHERE username = 'admin'").query(Integer.class).single();
            assertEquals(0, adminFails);

            // Simular expiracion de bloqueo -> el siguiente fallo debe reiniciar contador en 1 (no re-bloquear en 6)
            jdbc.sql("UPDATE users SET pin_locked_until = now() - INTERVAL '1 minute' WHERE username = 'qf'").update();
            BusinessException resetEx = assertThrows(BusinessException.class, () ->
                    supervisorAuditService.verifySupervisorPin("9999", "qf", 1L)
            );
            assertTrue(resetEx.getMessage().contains("Intento 1 de 5"));

            // Unscoped PIN fallido no incrementa contadores globales
            assertThrows(BusinessException.class, () -> supervisorAuditService.verifySupervisorPin("8888", null, 1L));
            Integer adminFailsAfterUnscoped = jdbc.sql("SELECT pin_failed_attempts FROM users WHERE username = 'admin'").query(Integer.class).single();
            assertEquals(0, adminFailsAfterUnscoped);

            // Usuario QF (id=2, no ADMIN) no puede auto-aprobarse su propia operacion
            jdbc.sql("UPDATE users SET pin_failed_attempts = 0, pin_locked_until = NULL WHERE username = 'qf'").update();
            BusinessException selfEx = assertThrows(BusinessException.class, () ->
                    supervisorAuditService.verifySupervisorPin("1234", "qf", 2L)
            );
            assertTrue(selfEx.getMessage().contains("auto-aprobar"));

            // VENDEDOR no puede recibir PIN de supervisor
            String vendUser = "vend_pin_" + UUID.randomUUID().toString().substring(0, 6).toLowerCase();
            BusinessException pinRoleEx = assertThrows(BusinessException.class, () ->
                    adminMasterService.createUser(vendUser, "Vendedor Sin Pin", "49999999", null, "ClaveSegura#123", "5678", List.of("VENDEDOR"), 1L)
            );
            assertTrue(pinRoleEx.getMessage().contains("ADMIN o QF"));

            // Proteccion del ultimo ADMIN activo
            Long activeAdmins = jdbc.sql("""
                SELECT COUNT(DISTINCT u.id)
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.id
                JOIN roles r ON r.id = ur.role_id
                WHERE u.is_active = TRUE AND r.code = 'ADMIN'
                """).query(Long.class).single();
            if (activeAdmins == 1L) {
                assertThrows(BusinessException.class, () -> authService.updateUserStatus(1L, false, 1L));
                assertThrows(BusinessException.class, () -> authService.updateUserRoles(1L, List.of("CAJERO"), 1L));
            }
        } finally {
            jdbc.sql("UPDATE users SET pin_failed_attempts = 0, pin_locked_until = NULL WHERE username IN ('admin', 'qf')").update();
        }
    }

    @Test
    void shouldValidateCustomersBlockSellerCreditLimitDetectRefreshReuseAndRecoverSunatSent() throws Exception {
        String vendorToken = jwtTokenService.generateAccessToken(new AuthenticatedUser(
                4L, "vendedor1", "Vendedor 01", "40000004", 1L,
                List.of("VENDEDOR"), List.of("POS_SELL", "POS_ORDER", "CATALOG_READ")
        ));
        String adminToken = jwtTokenService.generateAccessToken(adminUser);

        // DNI invalido -> 400
        mockMvc.perform(post("/api/v1/customers")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"docType\":\"1\",\"docNumber\":\"123\",\"fullName\":\"TEST\"}"))
                .andExpect(status().isBadRequest());

        // VENDEDOR no puede crear cliente con creditLimit > 0 -> 400
        String dni = String.valueOf(50000000 + ThreadLocalRandom.current().nextInt(9999999));
        mockMvc.perform(post("/api/v1/customers")
                        .header("Authorization", "Bearer " + vendorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "docType", "1",
                                "docNumber", dni,
                                "fullName", "CLIENTE CREDITO VENDEDOR",
                                "creditLimit", 500
                        ))))
                .andExpect(status().isBadRequest());

        // Crear valido + rechazar duplicado sin sobrescribir
        mockMvc.perform(post("/api/v1/customers")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "docType", "1",
                                "docNumber", dni,
                                "fullName", "CLIENTE ORIGINAL AUDIT",
                                "creditLimit", 100
                        ))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/customers")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "docType", "1",
                                "docNumber", dni,
                                "fullName", "INTENTO SOBRESCRIBIR",
                                "creditLimit", 0
                        ))))
                .andExpect(status().isBadRequest());

        String savedName = jdbc.sql("SELECT full_name FROM customers WHERE doc_type = '1' AND doc_number = :dn")
                .param("dn", dni).query(String.class).single();
        assertEquals("CLIENTE ORIGINAL AUDIT", savedName);

        // Reutilizacion de refresh token revocado -> revoca toda la familia de tokens del usuario
        String tempUser = "rf_reuse_" + UUID.randomUUID().toString().substring(0, 6).toLowerCase();
        Map<String, Object> createdUser = adminMasterService.createUser(
                tempUser, "Test Reuse Refresh", "48888888", null, "ClaveSegura#2026", null, List.of("VENDEDOR"), 1L
        );
        Long tempUid = ((Number) createdUser.get("id")).longValue();

        Map<String, Object> loginRes = authService.login(tempUser, "ClaveSegura#2026");
        String refresh1 = String.valueOf(loginRes.get("refreshToken"));
        Map<String, Object> refreshRes = authService.refresh(refresh1);
        String refresh2 = String.valueOf(refreshRes.get("refreshToken"));

        // Reutilizar refresh1 ya revocado
        BusinessException reuseEx = assertThrows(BusinessException.class, () -> authService.refresh(refresh1));
        assertTrue(reuseEx.getMessage().contains("cerraron todas sus sesiones"));

        // refresh2 tambien debio quedar revocado por seguridad
        assertThrows(BusinessException.class, () -> authService.refresh(refresh2));

        // Cambio de contraseña < 8 chars rechazado; >= 8 chars exitoso
        assertThrows(BusinessException.class, () ->
                authService.updateMyProfile(tempUid, null, null, null, null, "ClaveSegura#2026", "123456")
        );
        Map<String, Object> profRes = authService.updateMyProfile(
                tempUid, null, null, null, null, "ClaveSegura#2026", "NuevaClave#2026"
        );
        assertEquals(Boolean.TRUE, profRes.get("passwordChanged"));
        assertNotNull(profRes.get("refreshToken"));

        // Recuperacion SUNAT SENT > 5 minutos
        Long staleSubId = jdbc.sql("""
            INSERT INTO sunat_submissions (branch_id, kind, reference_date, xml_filename, status, last_sent_at)
            VALUES (1, 'DOCUMENT', CURRENT_DATE, :fn, 'SENT', now() - INTERVAL '10 minutes')
            RETURNING id
            """)
                .param("fn", "20600000001-01-F001-STALE-" + UUID.randomUUID().toString().substring(0, 6) + ".xml")
                .query(Long.class)
                .single();
        int recovered = sunatBillingService.requeueStaleSentSubmissions();
        assertTrue(recovered >= 1);
        String staleStatus = jdbc.sql("SELECT status FROM sunat_submissions WHERE id = :id")
                .param("id", staleSubId).query(String.class).single();
        assertEquals("PENDING", staleStatus);
        assertNotNull(sunatBillingService.getSummary().get("stalledCount"));

        // En perfil 'prod', SunatConfigService rechaza SIMULATED
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        SunatConfigService prodSunatConfig = new SunatConfigService(jdbc, cryptoService, xmlSigner, supervisorAuditService, prodEnv);
        assertThrows(BusinessException.class, () ->
                prodSunatConfig.updateConfig(1L, "SIMULATED", null, null, null, "DB_ENCRYPTED", "1234", 1L)
        );

        assertEquals(Boolean.TRUE, invariantCheckService.verifyAllInvariants().get("allHealthy"));
    }
}
