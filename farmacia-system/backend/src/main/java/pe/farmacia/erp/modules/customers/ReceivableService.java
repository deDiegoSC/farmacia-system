package pe.farmacia.erp.modules.customers;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.common.MoneyAndTaxCalculator;
import pe.farmacia.erp.common.SupervisorAuditService;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Service
public class ReceivableService {

    private static final List<String> ALLOWED_METHODS = List.of("CASH", "YAPE", "PLIN", "CARD_POS", "TRANSFER");

    private final JdbcClient jdbc;
    private final SupervisorAuditService auditService;

    public ReceivableService(JdbcClient jdbc, SupervisorAuditService auditService) {
        this.jdbc = jdbc;
        this.auditService = auditService;
    }

    public List<Map<String, Object>> listReceivables(String status) {
        return listReceivables(null, status, 0, 100);
    }

    public List<Map<String, Object>> listReceivables(Long branchId, String status, int page, int size) {
        String st = (status == null || status.isBlank() || "ALL".equalsIgnoreCase(status)) ? "" : status.trim().toUpperCase();
        int safeSize = Math.min(200, Math.max(1, size));
        int safeOffset = Math.max(0, page) * safeSize;
        return jdbc.sql("""
            SELECT r.id, r.customer_id, c.doc_number AS customer_doc, c.full_name AS customer_name,
                   r.sale_id, (TRIM(s.series) || '-' || LPAD(s.number::text, 8, '0')) AS document_number,
                   s.created_at AS sale_date,
                   r.original_amount, r.balance, r.due_date, r.status,
                   COALESCE((SELECT COUNT(*) FROM receivable_payments rp WHERE rp.receivable_id = r.id), 0) AS payment_count
            FROM receivables r
            JOIN customers c ON c.id = r.customer_id
            JOIN sales s ON s.id = r.sale_id
            WHERE (:st = '' OR r.status = :st)
              AND (:branchId IS NULL OR s.branch_id = :branchId)
            ORDER BY CASE WHEN r.status = 'OPEN' THEN 0 ELSE 1 END, r.due_date ASC NULLS LAST, r.id DESC
            LIMIT :lim OFFSET :off
            """)
                .param("st", st)
                .param("branchId", branchId)
                .param("lim", safeSize)
                .param("off", safeOffset)
                .query()
                .listOfRows();
    }

    @Transactional
    public Map<String, Object> registerPayment(
            Long receivableId,
            BigDecimal amountInput,
            String paymentMethodInput,
            Long userId
    ) {
        return registerPayment(receivableId, amountInput, paymentMethodInput, userId, null);
    }

    @Transactional
    public Map<String, Object> registerPayment(
            Long receivableId,
            BigDecimal amountInput,
            String paymentMethodInput,
            Long userId,
            Long actorBranchId
    ) {
        if (amountInput == null || amountInput.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException("El monto del abono debe ser mayor a 0.");
        }
        BigDecimal amount = amountInput.setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        String method = (paymentMethodInput != null && !paymentMethodInput.isBlank())
                ? paymentMethodInput.trim().toUpperCase()
                : "CASH";
        if (!ALLOWED_METHODS.contains(method)) {
            throw new BusinessException("Método de pago inválido para cobro de cuenta: " + method);
        }
        Long actorId = userId != null ? userId : 1L;

        Map<String, Object> rec = jdbc.sql("""
            SELECT r.id, r.customer_id, r.sale_id, r.balance, r.status, s.branch_id
            FROM receivables r
            JOIN sales s ON s.id = r.sale_id
            WHERE r.id = :id
            FOR UPDATE OF r
            """)
                .param("id", receivableId)
                .query()
                .listOfRows()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Cuenta por cobrar no encontrada: #" + receivableId));

        if (!"OPEN".equals(rec.get("status"))) {
            throw new BusinessException("La cuenta por cobrar #" + receivableId + " no está abierta (estado: " + rec.get("status") + ").");
        }
        Long branchId = ((Number) rec.get("branch_id")).longValue();
        if (actorBranchId != null && !actorBranchId.equals(branchId)) {
            throw new BusinessException("No puede cobrar una cuenta perteneciente a otra sucursal.");
        }

        BigDecimal currentBalance = ((BigDecimal) rec.get("balance"))
                .setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        if (amount.compareTo(currentBalance) > 0) {
            throw new BusinessException("El abono (" + amount + ") excede el saldo pendiente (" + currentBalance + ").");
        }

        Long cashSessionId = null;
        if ("CASH".equals(method)) {
            cashSessionId = jdbc.sql("""
                SELECT cs.id
                FROM cash_sessions cs
                JOIN cash_registers cr ON cr.id = cs.cash_register_id
                WHERE cr.branch_id = :branchId AND cs.user_id = :uId AND cs.status = 'OPEN'
                ORDER BY cs.id DESC
                LIMIT 1
                """)
                    .param("branchId", branchId)
                    .param("uId", actorId)
                    .query(Long.class)
                    .optional()
                    .orElseThrow(() -> new BusinessException("Debe tener una caja abierta propia en esta sede para registrar cobros en efectivo."));
        }

        jdbc.sql("""
            INSERT INTO receivable_payments (receivable_id, cash_session_id, payment_method, amount, received_by)
            VALUES (:recId, :csId, :method, :amt, :userId)
            """)
                .param("recId", receivableId)
                .param("csId", cashSessionId)
                .param("method", method)
                .param("amt", amount)
                .param("userId", actorId)
                .update();

        BigDecimal newBalance = currentBalance.subtract(amount).setScale(MoneyAndTaxCalculator.MONEY_SCALE, MoneyAndTaxCalculator.ROUNDING);
        String nextStatus = newBalance.compareTo(BigDecimal.ZERO) == 0 ? "PAID" : "OPEN";

        jdbc.sql("UPDATE receivables SET balance = :bal, status = :st WHERE id = :id")
                .param("bal", newBalance)
                .param("st", nextStatus)
                .param("id", receivableId)
                .update();

        auditService.recordAudit(
                actorId,
                actorId,
                "RECEIVABLE_PAYMENT",
                "receivables",
                receivableId,
                Map.of("balance", currentBalance, "status", "OPEN"),
                Map.of("amountPaid", amount, "balance", newBalance, "status", nextStatus, "method", method, "cashSessionId", cashSessionId != null ? cashSessionId : 0)
        );

        return Map.of(
                "receivableId", receivableId,
                "amountPaid", amount,
                "newBalance", newBalance,
                "status", nextStatus,
                "cashSessionId", cashSessionId != null ? cashSessionId : 0
        );
    }
}
