package pe.farmacia.erp.modules.inventory;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.modules.reports.InvariantCheckService;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Prueba obligatoria de concurrencia FEFO (skill testing-strategy #2):
 * 12 hilos simultáneos compiten contra PostgreSQL real por 25 unidades repartidas en 2 lotes FEFO.
 * Debe aprobar exactamente 8 operaciones (24u), rechazar 4 por stock insuficiente,
 * mantener stock_base >= 0, agotar primero el lote más próximo a vencer y preservar las 4 invariantes.
 */
@SpringBootTest(properties = {
        "sunat.worker.enabled=false"
})
@ActiveProfiles("test")
class FefoConcurrencyIntegrationTest {

    @Autowired
    private InventoryFefoService inventoryService;

    @Autowired
    private InvariantCheckService invariantCheckService;

    @Autowired
    private JdbcClient jdbc;

    @Test
    void shouldPreventOversellingAndDeadlocksUnder12ConcurrentThreads() throws InterruptedException {
        String sku = "CONC-" + System.currentTimeMillis();
        Long productId = jdbc.sql("""
            INSERT INTO products (
                sku, name, base_unit_id, allow_fraction, tax_type_code,
                max_discount_pct, incentive_per_pack, min_stock, is_psychotropic, requires_prescription, is_active
            ) VALUES (
                :sku, :name, 1, TRUE, 'GRAVADO', 0.00, 0.00, 1, FALSE, FALSE, TRUE
            ) RETURNING id
            """)
                .param("sku", sku)
                .param("name", "TEST CONCURRENCIA FEFO " + sku)
                .query(Long.class)
                .single();

        try {
            LocalDate nearExp = LocalDate.now().plusDays(30);
            LocalDate farExp = LocalDate.now().plusDays(180);

            Long lotNearId = inventoryService.addStockToLot(
                    1L, productId, "LOT-NEAR", nearExp, 15,
                    new BigDecimal("1.0000"), new BigDecimal("1.0000"),
                    "OPENING", "test", productId, "CONC-OPEN-1", 1L
            );
            Long lotFarId = inventoryService.addStockToLot(
                    1L, productId, "LOT-FAR", farExp, 10,
                    new BigDecimal("1.0000"), new BigDecimal("1.0000"),
                    "OPENING", "test", productId, "CONC-OPEN-2", 1L
            );

            int threads = 12;
            int qtyPerThread = 3; // 12 * 3 = 36 > 25 disponibles -> 8 exitos (24u) y 4 rechazos
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch readyLatch = new CountDownLatch(threads);
            CountDownLatch startLatch = new CountDownLatch(1);
            CountDownLatch doneLatch = new CountDownLatch(threads);

            AtomicInteger successCount = new AtomicInteger(0);
            AtomicInteger businessRejectCount = new AtomicInteger(0);
            List<Throwable> unexpectedErrors = new CopyOnWriteArrayList<>();

            for (int i = 0; i < threads; i++) {
                final int idx = i + 1;
                pool.submit(() -> {
                    readyLatch.countDown();
                    try {
                        startLatch.await();
                        inventoryService.consumeFefoStock(
                                1L, productId, qtyPerThread,
                                "SALE", "concurrency_test", (long) idx, "TEST-CONC-" + idx, 1L
                        );
                        successCount.incrementAndGet();
                    } catch (BusinessException bex) {
                        businessRejectCount.incrementAndGet();
                    } catch (Throwable t) {
                        unexpectedErrors.add(t);
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }

            readyLatch.await();
            startLatch.countDown();
            doneLatch.await();
            pool.shutdownNow();

            assertTrue(unexpectedErrors.isEmpty(), () -> "Errores inesperados / deadlocks: " + unexpectedErrors);
            assertEquals(8, successCount.get(), "Exactamente 8 hilos debieron descontar 3u (24u de 25u)");
            assertEquals(4, businessRejectCount.get(), "Exactamente 4 hilos debieron ser rechazados por stock insuficiente");

            Integer finalProductStock = jdbc.sql("""
                SELECT stock_base FROM stock_balances WHERE warehouse_id = 1 AND product_id = :pid
                """).param("pid", productId).query(Integer.class).single();
            assertEquals(1, finalProductStock);

            Integer nearLotStock = jdbc.sql("""
                SELECT stock_base FROM lot_stock WHERE warehouse_id = 1 AND lot_id = :lid
                """).param("lid", lotNearId).query(Integer.class).single();
            Integer farLotStock = jdbc.sql("""
                SELECT stock_base FROM lot_stock WHERE warehouse_id = 1 AND lot_id = :lid
                """).param("lid", lotFarId).query(Integer.class).single();

            // FEFO estricto: el lote próximo a vencer (15u) debe haberse agotado antes que el lejano (10u -> 1u)
            assertEquals(0, nearLotStock);
            assertEquals(1, farLotStock);

            Map<String, Object> invariants = invariantCheckService.verifyAllInvariants();
            assertEquals(Boolean.TRUE, invariants.get("allHealthy"), "Las 4 invariantes deben seguir íntegras");
        } finally {
            // Ocultar producto sintético sin violar inmutabilidad de inventory_movements
            jdbc.sql("UPDATE products SET is_active = FALSE WHERE id = :pid")
                    .param("pid", productId)
                    .update();
        }
    }

    @Test
    void shouldNeverSellExpiredLotsEvenIfStockBalanceHasExpiredUnits() {
        String sku = "EXP-" + System.currentTimeMillis();
        Long productId = jdbc.sql("""
            INSERT INTO products (
                sku, name, base_unit_id, allow_fraction, tax_type_code,
                max_discount_pct, incentive_per_pack, min_stock, is_psychotropic, requires_prescription, is_active
            ) VALUES (
                :sku, :name, 1, TRUE, 'GRAVADO', 0.00, 0.00, 1, FALSE, FALSE, TRUE
            ) RETURNING id
            """)
                .param("sku", sku)
                .param("name", "TEST VENCIDOS " + sku)
                .query(Long.class)
                .single();

        try {
            // Lote vencido ayer con 50 unidades + lote vigente (+60 días) con 5 unidades
            Long expiredLotId = inventoryService.addStockToLot(
                    1L, productId, "LOT-EXPIRED", LocalDate.now().minusDays(2), 50,
                    new BigDecimal("1.0000"), new BigDecimal("1.0000"),
                    "OPENING", "test", productId, "EXP-OPEN-1", 1L
            );
            Long validLotId = inventoryService.addStockToLot(
                    1L, productId, "LOT-VALID", LocalDate.now().plusDays(60), 5,
                    new BigDecimal("1.0000"), new BigDecimal("1.0000"),
                    "OPENING", "test", productId, "EXP-OPEN-2", 1L
            );

            // Intentar vender 6 unidades debe fallar porque solo hay 5 vigentes (aunque stock_balances sume 55)
            BusinessException ex = assertThrows(BusinessException.class, () ->
                    inventoryService.consumeFefoStock(1L, productId, 6, "SALE", "test", 1L, "EXP-SALE-FAIL", 1L)
            );
            assertTrue(ex.getMessage().contains("Stock vigente (no vencido) insuficiente"));

            // Vender 5 unidades debe consumir exclusivamente el lote vigente y dejar intacto el vencido
            List<InventoryFefoService.FefoLotAllocation> allocs = inventoryService.consumeFefoStock(
                    1L, productId, 5, "SALE", "test", 2L, "EXP-SALE-OK", 1L
            );
            assertEquals(1, allocs.size());
            assertEquals(validLotId, allocs.get(0).lotId());
            assertEquals(5, allocs.get(0).allocatedBase());

            Integer expiredRemaining = jdbc.sql("SELECT stock_base FROM lot_stock WHERE warehouse_id = 1 AND lot_id = :lid")
                    .param("lid", expiredLotId).query(Integer.class).single();
            Integer validRemaining = jdbc.sql("SELECT stock_base FROM lot_stock WHERE warehouse_id = 1 AND lot_id = :lid")
                    .param("lid", validLotId).query(Integer.class).single();

            assertEquals(50, expiredRemaining);
            assertEquals(0, validRemaining);

            Map<String, Object> invariants = invariantCheckService.verifyAllInvariants();
            assertEquals(Boolean.TRUE, invariants.get("allHealthy"));
        } finally {
            jdbc.sql("UPDATE products SET is_active = FALSE WHERE id = :pid")
                    .param("pid", productId)
                    .update();
        }
    }
}
