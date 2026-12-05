package pe.farmacia.erp.modules.sales;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.MoneyAndTaxCalculator;
import pe.farmacia.erp.common.SupervisorAuditService;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Service
public class CashSessionService {

    private final JdbcClient jdbc;
    private final SupervisorAuditService auditService;

    public CashSessionService(JdbcClient jdbc, SupervisorAuditService auditService) {
        this.jdbc = jdbc;
        this.auditService = auditService;
    }

    public Map<String, Object> getActiveCashSession() {
        Map<String, Object> session = jdbc.sql("""
            SELECT cs.id, cs.cash_register_id, cr.code AS register_code, cr.name AS register_name,
                   cs.user_id, u.full_name AS cashier_name, cs.opened_at, cs.opening_balance, cs.status
            FROM cash_sessions cs
            JOIN cash_registers cr ON cr.id = cs.cash_register_id
            JOIN users u ON u.id = cs.user_id
            WHERE cs.status = 'OPEN'
            ORDER BY cs.id DESC
            LIMIT 1
            """).query().listOfRows().stream().findFirst().orElse(Map.of());

        boolean hasOpen = !session.isEmpty();
        List<Map<String, Object>> breakdown = List.of();
        BigDecimal receivableCashCollected = BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        BigDecimal expectedCash = BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);

        if (hasOpen) {
            Long sessionId = ((Number) session.get("id")).longValue();
            BigDecimal opening = (BigDecimal) session.get("opening_balance");

            breakdown = jdbc.sql("""
                SELECT sp.payment_method, COUNT(*) AS tx_count, COALESCE(SUM(sp.amount), 0.00) AS total_amount
                FROM sale_payments sp
                JOIN sales s ON s.id = sp.sale_id
                WHERE s.cash_session_id = :sid
                  AND s.status = 'CONFIRMED'
                  AND s.doc_type <> 'NOTA_CREDITO'
                GROUP BY sp.payment_method
                ORDER BY total_amount DESC
                """)
                    .param("sid", sessionId)
                    .query()
                    .listOfRows();

            BigDecimal cashSales = breakdown.stream()
                    .filter(r -> "CASH".equals(r.get("payment_method")))
                    .map(r -> (BigDecimal) r.get("total_amount"))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            receivableCashCollected = jdbc.sql("""
                SELECT COALESCE(SUM(rp.amount), 0.00)
                FROM receivable_payments rp
                WHERE rp.cash_session_id = :sid AND rp.payment_method = 'CASH'
                """)
                    .param("sid", sessionId)
                    .query(BigDecimal.class)
                    .single()
                    .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);

            expectedCash = opening.add(cashSales).add(receivableCashCollected)
                    .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        }

        List<Map<String, Object>> recentSessions = jdbc.sql("""
            SELECT cs.id, cr.code AS register_code, cr.name AS register_name,
                   u.full_name AS cashier_name, cs.opened_at, cs.closed_at,
                   cs.opening_balance, cs.expected_cash, cs.counted_cash, cs.difference, cs.status
            FROM cash_sessions cs
            JOIN cash_registers cr ON cr.id = cs.cash_register_id
            JOIN users u ON u.id = cs.user_id
            ORDER BY cs.id DESC
            LIMIT 15
            """).query().listOfRows();

        List<Map<String, Object>> cashRegisters = jdbc.sql("""
            SELECT id, branch_id, code, name, printer_name
            FROM cash_registers
            WHERE is_active = TRUE
            ORDER BY id
            """).query().listOfRows();

        return Map.of(
                "hasOpenSession", hasOpen,
                "session", session,
                "todayPayments", breakdown,
                "receivableCashCollected", receivableCashCollected,
                "expectedCash", expectedCash,
                "recentSessions", recentSessions,
                "cashRegisters", cashRegisters
        );
    }

    @Transactional
    public Map<String, Object> openCashSession(
            AuthenticatedUser authUser,
            CashSessionController.OpenCashSessionReq req
    ) {
        Long registerId = req.cashRegisterId() != null ? req.cashRegisterId() : 1L;
        Long userId = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        BigDecimal opening = (req.openingBalance() != null ? req.openingBalance() : BigDecimal.ZERO)
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);

        if (opening.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("El saldo inicial de caja no puede ser negativo.");
        }

        Integer openInRegister = jdbc.sql("SELECT COUNT(*) FROM cash_sessions WHERE cash_register_id = :regId AND status = 'OPEN'")
                .param("regId", registerId)
                .query(Integer.class)
                .single();
        if (openInRegister > 0) {
            throw new BusinessException("La caja seleccionada ya tiene un turno abierto.");
        }

        Integer openForUser = jdbc.sql("SELECT COUNT(*) FROM cash_sessions WHERE user_id = :uId AND status = 'OPEN'")
                .param("uId", userId)
                .query(Integer.class)
                .single();
        if (openForUser > 0) {
            throw new BusinessException("El cajero seleccionado ya tiene otro turno de caja abierto.");
        }

        Long sessionId = jdbc.sql("""
            INSERT INTO cash_sessions (cash_register_id, user_id, opening_balance, status)
            VALUES (:regId, :uId, :opening, 'OPEN')
            RETURNING id
            """)
                .param("regId", registerId)
                .param("uId", userId)
                .param("opening", opening)
                .query(Long.class)
                .single();

        auditService.recordAudit(
                userId,
                userId,
                "CASH_SESSION_OPENED",
                "cash_sessions",
                sessionId,
                null,
                Map.of("cashRegisterId", registerId, "openingBalance", opening, "status", "OPEN")
        );

        return Map.of("id", sessionId, "status", "OPEN", "openingBalance", opening);
    }

    @Transactional
    public Map<String, Object> closeCashSession(
            AuthenticatedUser authUser,
            Long sessionId,
            CashSessionController.CloseCashSessionReq req
    ) {
        if (req.countedCash() == null || req.countedCash().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("Debe ingresar el monto de efectivo contado en gaveta.");
        }

        Map<String, Object> session = jdbc.sql("SELECT * FROM cash_sessions WHERE id = :id FOR UPDATE")
                .param("id", sessionId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Turno de caja no encontrado: #" + sessionId));

        if (!"OPEN".equals(session.get("status"))) {
            throw new BusinessException("El turno de caja #" + sessionId + " ya fue cerrado.");
        }

        BigDecimal opening = (BigDecimal) session.get("opening_balance");
        BigDecimal cashSales = jdbc.sql("""
            SELECT COALESCE(SUM(sp.amount), 0.00)
            FROM sale_payments sp
            JOIN sales s ON s.id = sp.sale_id
            WHERE s.cash_session_id = :sid
              AND sp.payment_method = 'CASH'
              AND s.status = 'CONFIRMED'
              AND s.doc_type <> 'NOTA_CREDITO'
            """)
                .param("sid", sessionId)
                .query(BigDecimal.class)
                .single();

        BigDecimal receivableCash = jdbc.sql("""
            SELECT COALESCE(SUM(rp.amount), 0.00)
            FROM receivable_payments rp
            WHERE rp.cash_session_id = :sid AND rp.payment_method = 'CASH'
            """)
                .param("sid", sessionId)
                .query(BigDecimal.class)
                .single();

        BigDecimal expectedCash = opening.add(cashSales).add(receivableCash)
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        BigDecimal countedCash = req.countedCash()
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        BigDecimal difference = countedCash.subtract(expectedCash)
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);

        Long userId = (authUser != null && authUser.id() != null)
                ? authUser.id()
                : ((Number) session.get("user_id")).longValue();
        Long authorizedBy = userId;
        if (difference.compareTo(BigDecimal.ZERO) != 0) {
            authorizedBy = auditService.verifySupervisorPin(req.supervisorPin());
        }

        jdbc.sql("""
            UPDATE cash_sessions
            SET closed_at = now(),
                expected_cash = :expected,
                counted_cash = :counted,
                difference = :diff,
                status = 'CLOSED'
            WHERE id = :id
            """)
                .param("expected", expectedCash)
                .param("counted", countedCash)
                .param("diff", difference)
                .param("id", sessionId)
                .update();

        auditService.recordAudit(
                userId,
                authorizedBy,
                "CASH_SESSION_CLOSED",
                "cash_sessions",
                sessionId,
                Map.of("status", "OPEN", "openingBalance", opening),
                Map.of("status", "CLOSED", "expectedCash", expectedCash, "countedCash", countedCash, "difference", difference)
        );

        return Map.of(
                "id", sessionId,
                "status", "CLOSED",
                "expectedCash", expectedCash,
                "countedCash", countedCash,
                "difference", difference
        );
    }
}
