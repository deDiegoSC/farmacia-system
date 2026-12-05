package pe.farmacia.erp.modules.sales;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;
import pe.farmacia.erp.modules.billing.SunatBillingService;
import pe.farmacia.erp.modules.reports.InvariantCheckService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pruebas de integración contra PostgreSQL real (farmacia_erp_test):
 * 1. Validación estricta de pagos == total en backend.
 * 2. Series de Nota de Crédito FC01 (Factura) y BC01 (Boleta) + motivo Catálogo 09.
 * 3. Boleta consolidada en Resumen Diario sin envíos duplicados.
 */
@SpringBootTest(properties = {
        "sunat.worker.enabled=false"
})
@ActiveProfiles("test")
class SaleValidationIntegrationTest {

    @Autowired
    private SaleController saleController;

    @Autowired
    private SunatBillingService sunatBillingService;

    @Autowired
    private InvariantCheckService invariantCheckService;

    @Autowired
    private JdbcClient jdbc;

    private AuthenticatedUser adminUser;

    @BeforeEach
    void setupSecurity() {
        adminUser = new AuthenticatedUser(
                1L, "admin", "Administrador General", "40000001", 1L,
                List.of("ADMIN"), List.of("POS_SELL", "POS_VOID_SALE", "SUNAT_MANAGE", "REPORTS_VIEW")
        );
        var auth = new UsernamePasswordAuthenticationToken(
                adminUser, null,
                List.of(
                        new SimpleGrantedAuthority("POS_SELL"),
                        new SimpleGrantedAuthority("POS_VOID_SALE"),
                        new SimpleGrantedAuthority("SUNAT_MANAGE"),
                        new SimpleGrantedAuthority("REPORTS_VIEW")
                )
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldRejectMismatchedPaymentAmount() {
        // Producto 1 presentacion 1 vale S/ 0.30; intentar pagar S/ 0.10 debe fallar
        var req = new SaleController.CreateSaleReq(
                1L, 1L, null, null, "BOLETA", 1L,
                99L, 99L, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.10"), new BigDecimal("0.10"), BigDecimal.ZERO, null))
        );

        BusinessException ex = assertThrows(BusinessException.class, () ->
                saleController.processSale(adminUser, null, req)
        );
        assertTrue(ex.getMessage().contains("no coincide con el total"));
    }

    @Test
    void shouldUseFc01ForFacturaCreditNoteBc01ForBoletaAndConsolidateDailySummaryOnce() {
        // Asegurar cliente con RUC valido (doc_type='6', 11 digitos) para emitir FACTURA
        Long rucCustomerId = jdbc.sql("""
            INSERT INTO customers (doc_type, doc_number, full_name, credit_limit, is_active)
            VALUES ('6', '20555111222', 'BOTICA RUC TEST S.A.C.', 500.00, TRUE)
            ON CONFLICT (doc_type, doc_number)
            DO UPDATE SET is_active = TRUE
            RETURNING id
            """).query(Long.class).single();

        // Emitir FACTURA (S/ 0.30) usando identity falsificada en body (99L) -> backend debe guardar cashier_id = 1L del JWT
        var facturaReq = new SaleController.CreateSaleReq(
                1L, 1L, null, null, "FACTURA", rucCustomerId,
                99L, 99L, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.30"), new BigDecimal("1.00"), new BigDecimal("0.70"), null)),
                null
        );
        Map<String, Object> facturaRes = saleController.processSale(adminUser, null, facturaReq);
        Long facturaId = ((Number) facturaRes.get("id")).longValue();

        Long savedCashier = jdbc.sql("SELECT cashier_id FROM sales WHERE id = :id")
                .param("id", facturaId).query(Long.class).single();
        assertEquals(1L, savedCashier, "Debe usar el ID del JWT autenticado, no el del body");

        Map<String, Object> ncFactura = saleController.issueCreditNote(adminUser, facturaId, Map.of(
                "supervisorPin", "1234",
                "reasonCode", "06",
                "reason", "Devolucion total de prueba"
        ));
        String ncFacturaDoc = String.valueOf(ncFactura.get("creditNoteDocument"));
        assertTrue(ncFacturaDoc.startsWith("FC01-"), "NC de Factura debe usar serie FC01, obtuvo: " + ncFacturaDoc);

        Long ncFacturaId = ((Number) ncFactura.get("creditNoteId")).longValue();
        String savedReasonCode = jdbc.sql("SELECT credit_note_reason FROM sales WHERE id = :id")
                .param("id", ncFacturaId).query(String.class).single();
        assertEquals("06", savedReasonCode);

        // Emitir BOLETA: NO debe crear DAILY_SUMMARY individual inmediato al cobrar
        var boletaReq = new SaleController.CreateSaleReq(
                1L, 1L, null, null, "BOLETA", 1L,
                null, null, UUID.randomUUID().toString(),
                List.of(new SaleController.SaleItemReq(1L, 1L, 1, BigDecimal.ZERO, null, null, null, null)),
                List.of(new SaleController.PaymentReq("CASH", new BigDecimal("0.30"), new BigDecimal("0.30"), BigDecimal.ZERO, null))
        );
        Map<String, Object> boletaRes = saleController.processSale(adminUser, null, boletaReq);
        Long boletaId = ((Number) boletaRes.get("id")).longValue();

        Integer immediateSubs = jdbc.sql("SELECT COUNT(*) FROM sunat_submission_items WHERE sale_id = :sid")
                .param("sid", boletaId).query(Integer.class).single();
        assertEquals(0, immediateSubs, "BOLETA no debe crear envio individual al cobrar");

        // Consolidar en Resumen Diario -> incluye la Boleta y procesa sin duplicados
        Map<String, Object> rc = sunatBillingService.createDailySummary(LocalDate.now(), 1L);
        assertEquals("PENDING", rc.get("status"));
        assertTrue(((Number) rc.get("boletaCount")).intValue() >= 1);

        // Volver a generar Resumen Diario en el mismo día sin nuevas boletas debe lanzar BusinessException
        assertThrows(BusinessException.class, () -> sunatBillingService.createDailySummary(LocalDate.now(), 1L));

        // Emitir NC de BOLETA -> debe usar serie BC01
        Map<String, Object> ncBoleta = saleController.issueCreditNote(adminUser, boletaId, Map.of(
                "supervisorPin", "1234",
                "reasonCode", "01",
                "reason", "Anulacion de boleta"
        ));
        assertTrue(String.valueOf(ncBoleta.get("creditNoteDocument")).startsWith("BC01-"));

        assertEquals(Boolean.TRUE, invariantCheckService.verifyAllInvariants().get("allHealthy"));
    }
}
