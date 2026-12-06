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

    public Map<String, Object> getActiveCashSession(AuthenticatedUser authUser) {
        Long userId = (authUser != null && authUser.id() != null) ? authUser.id() : null;
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        return getActiveCashSession(userId, branchId);
    }

    public Map<String, Object> getActiveCashSession(Long userId, Long branchId) {
        Long bId = branchId != null ? branchId : 1L;
        Map<String, Object> session = (userId == null) ? Map.of() : jdbc.sql("""
            SELECT cs.id, cs.cash_register_id, cr.code AS register_code, cr.name AS register_name,
                   cr.branch_id, cs.user_id, u.full_name AS cashier_name, cs.opened_at, cs.opening_balance, cs.status
            FROM cash_sessions cs
            JOIN cash_registers cr ON cr.id = cs.cash_register_id
            JOIN users u ON u.id = cs.user_id
            WHERE cs.status = 'OPEN'
              AND cs.user_id = :uId
              AND cr.branch_id = :bId
            ORDER BY cs.id DESC
            LIMIT 1
            """)
                .param("uId", userId)
                .param("bId", bId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElse(Map.of());

        boolean hasOpen = !session.isEmpty();
        List<Map<String, Object>> breakdown = List.of();
        BigDecimal receivableCashCollected = BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        BigDecimal creditNoteCashRefunds = BigDecimal.ZERO.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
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

            creditNoteCashRefunds = jdbc.sql("""
                SELECT (
                    COALESCE((
                        SELECT SUM(sp.amount)
                        FROM sales nc
                        JOIN sales orig ON orig.id = nc.reference_sale_id
                        JOIN sale_payments sp ON sp.sale_id = orig.id
                        WHERE nc.cash_session_id = :sid
                          AND nc.doc_type = 'NOTA_CREDITO'
                          AND nc.status = 'CONFIRMED'
                          AND sp.payment_method = 'CASH'
                          AND orig.cash_session_id IS DISTINCT FROM nc.cash_session_id
                    ), 0.00)
                    +
                    COALESCE((
                        SELECT SUM(sp.amount)
                        FROM sales orig
                        JOIN sale_payments sp ON sp.sale_id = orig.id
                        WHERE orig.voided_cash_session_id = :sid
                          AND orig.doc_type = 'NOTA_VENTA'
                          AND orig.status = 'VOIDED'
                          AND sp.payment_method = 'CASH'
                          AND orig.cash_session_id IS DISTINCT FROM orig.voided_cash_session_id
                    ), 0.00)
                )
                """)
                    .param("sid", sessionId)
                    .query(BigDecimal.class)
                    .single()
                    .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);

            expectedCash = opening.add(cashSales).add(receivableCashCollected).subtract(creditNoteCashRefunds)
                    .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        }

        List<Map<String, Object>> recentSessions = jdbc.sql("""
            SELECT cs.id, cr.code AS register_code, cr.name AS register_name,
                   cs.user_id, u.full_name AS cashier_name, cs.opened_at, cs.closed_at,
                   cs.opening_balance, cs.expected_cash, cs.counted_cash, cs.difference, cs.status
            FROM cash_sessions cs
            JOIN cash_registers cr ON cr.id = cs.cash_register_id
            JOIN users u ON u.id = cs.user_id
            WHERE cr.branch_id = :bId
            ORDER BY cs.id DESC
            LIMIT 15
            """)
                .param("bId", bId)
                .query()
                .listOfRows();

        List<Map<String, Object>> cashRegisters = jdbc.sql("""
            SELECT id, branch_id, code, name, printer_name
            FROM cash_registers
            WHERE is_active = TRUE AND branch_id = :bId
            ORDER BY id
            """)
                .param("bId", bId)
                .query()
                .listOfRows();

        return Map.of(
                "hasOpenSession", hasOpen,
                "session", session,
                "todayPayments", breakdown,
                "receivableCashCollected", receivableCashCollected,
                "creditNoteCashRefunds", creditNoteCashRefunds,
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
        if (authUser == null || authUser.id() == null) {
            throw new BusinessException("Usuario autenticado requerido para abrir caja.");
        }
        Long userId = authUser.id();
        Long branchId = authUser.branchId() != null ? authUser.branchId() : 1L;
        BigDecimal opening = (req.openingBalance() != null ? req.openingBalance() : BigDecimal.ZERO)
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);

        if (opening.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("El saldo inicial de caja no puede ser negativo.");
        }

        Integer validRegister = jdbc.sql("""
            SELECT COUNT(*) FROM cash_registers
            WHERE id = :regId AND branch_id = :bId AND is_active = TRUE
            """)
                .param("regId", registerId)
                .param("bId", branchId)
                .query(Integer.class)
                .single();
        if (validRegister == 0) {
            throw new BusinessException("La caja seleccionada no existe, está inactiva o pertenece a otra sede.");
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

        Map<String, Object> session = jdbc.sql("""
            SELECT cs.*, cr.branch_id
            FROM cash_sessions cs
            JOIN cash_registers cr ON cr.id = cs.cash_register_id
            WHERE cs.id = :id
            FOR UPDATE OF cs
            """)
                .param("id", sessionId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Turno de caja no encontrado: #" + sessionId));

        if (!"OPEN".equals(session.get("status"))) {
            throw new BusinessException("El turno de caja #" + sessionId + " ya fue cerrado.");
        }

        Long sessionBranchId = ((Number) session.get("branch_id")).longValue();
        if (authUser != null && authUser.branchId() != null && !authUser.branchId().equals(sessionBranchId)) {
            throw new BusinessException("El turno de caja #" + sessionId + " pertenece a otra sede.");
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

        BigDecimal creditNoteCashRefunds = jdbc.sql("""
            SELECT (
                COALESCE((
                    SELECT SUM(sp.amount)
                    FROM sales nc
                    JOIN sales orig ON orig.id = nc.reference_sale_id
                    JOIN sale_payments sp ON sp.sale_id = orig.id
                    WHERE nc.cash_session_id = :sid
                      AND nc.doc_type = 'NOTA_CREDITO'
                      AND nc.status = 'CONFIRMED'
                      AND sp.payment_method = 'CASH'
                      AND orig.cash_session_id IS DISTINCT FROM nc.cash_session_id
                ), 0.00)
                +
                COALESCE((
                    SELECT SUM(sp.amount)
                    FROM sales orig
                    JOIN sale_payments sp ON sp.sale_id = orig.id
                    WHERE orig.voided_cash_session_id = :sid
                      AND orig.doc_type = 'NOTA_VENTA'
                      AND orig.status = 'VOIDED'
                      AND sp.payment_method = 'CASH'
                      AND orig.cash_session_id IS DISTINCT FROM orig.voided_cash_session_id
                ), 0.00)
            )
            """)
                .param("sid", sessionId)
                .query(BigDecimal.class)
                .single();

        BigDecimal expectedCash = opening.add(cashSales).add(receivableCash).subtract(creditNoteCashRefunds)
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        BigDecimal countedCash = req.countedCash()
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        BigDecimal difference = countedCash.subtract(expectedCash)
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);

        Long sessionOwnerId = ((Number) session.get("user_id")).longValue();
        Long actorId = (authUser != null && authUser.id() != null)
                ? authUser.id()
                : sessionOwnerId;
        boolean differentCashier = !sessionOwnerId.equals(actorId);

        Long authorizedBy = actorId;
        if (differentCashier || difference.compareTo(BigDecimal.ZERO) != 0) {
            authorizedBy = auditService.verifySupervisorPin(req.supervisorPin(), req.supervisorUsername(), actorId);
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
                actorId,
                authorizedBy,
                "CASH_SESSION_CLOSED",
                "cash_sessions",
                sessionId,
                Map.of("status", "OPEN", "openingBalance", opening, "ownerUserId", sessionOwnerId),
                Map.of("status", "CLOSED", "expectedCash", expectedCash, "countedCash", countedCash, "difference", difference, "creditNoteCashRefunds", creditNoteCashRefunds)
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
