package pe.farmacia.erp.modules.customers;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api", "/api/v1"})
public class ThirdPartyController {

    private final JdbcClient jdbc;

    public ThirdPartyController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/customers")
    @PreAuthorize("hasAnyAuthority('CATALOG_READ','POS_SELL','POS_ORDER')")
    public List<Map<String, Object>> listCustomers(@RequestParam(required = false, defaultValue = "") String q) {
        String pattern = "%" + q.trim() + "%";
        return jdbc.sql("""
            SELECT c.id, c.doc_type, c.doc_number, c.full_name, c.address, c.phone, c.email, c.credit_limit,
                   COALESCE((SELECT SUM(r.balance) FROM receivables r WHERE r.customer_id = c.id AND r.status = 'OPEN'), 0.00) AS current_debt
            FROM customers c
            WHERE c.is_active = TRUE
              AND (c.full_name ILIKE :q OR c.doc_number ILIKE :q)
            ORDER BY c.id ASC
            LIMIT 50
            """)
                .param("q", pattern)
                .query()
                .listOfRows();
    }

    public record CreateCustomerReq(
            String docType,
            String docNumber,
            String fullName,
            String address,
            String phone,
            String email,
            BigDecimal creditLimit
    ) {}

    @PostMapping("/customers")
    @PreAuthorize("hasAnyAuthority('POS_SELL','POS_ORDER','CATALOG_WRITE')")
    @Transactional
    public Map<String, Object> createCustomer(@RequestBody CreateCustomerReq req) {
        Long id = jdbc.sql("""
            INSERT INTO customers (doc_type, doc_number, full_name, address, phone, email, credit_limit)
            VALUES (:dt, :dn, :fn, :addr, :ph, :em, :cl)
            ON CONFLICT (doc_type, doc_number)
            DO UPDATE SET full_name = EXCLUDED.full_name, address = EXCLUDED.address, phone = EXCLUDED.phone
            RETURNING id
            """)
                .param("dt", req.docType() != null ? req.docType() : "1")
                .param("dn", req.docNumber().trim())
                .param("fn", req.fullName().trim().toUpperCase())
                .param("addr", req.address())
                .param("ph", req.phone())
                .param("em", req.email())
                .param("cl", req.creditLimit() != null ? req.creditLimit() : BigDecimal.ZERO)
                .query(Long.class)
                .single();
        return Map.of("id", id, "status", "SAVED");
    }

    @GetMapping("/customers/{customerId}/history")
    @PreAuthorize("hasAnyAuthority('CATALOG_READ','POS_SELL','POS_ORDER')")
    public List<Map<String, Object>> getCustomerPurchaseHistory(@PathVariable Long customerId) {
        return jdbc.sql("""
            SELECT s.id AS sale_id, (s.series || '-' || LPAD(s.number::text, 8, '0')) AS document_number,
                   s.created_at, p.name AS product_name, si.unit_label, si.quantity_display, si.unit_price_incl_igv, si.line_total
            FROM sales s
            JOIN sale_items si ON si.sale_id = s.id
            JOIN products p ON p.id = si.product_id
            WHERE s.customer_id = :cId AND s.status = 'CONFIRMED'
            ORDER BY s.created_at DESC
            LIMIT 30
            """)
                .param("cId", customerId)
                .query()
                .listOfRows();
    }

    @GetMapping("/users")
    @PreAuthorize("hasAuthority('USERS_ADMIN')")
    public List<Map<String, Object>> listUsers() {
        return jdbc.sql("""
            SELECT u.id, u.username, u.full_name, u.dni, u.email, u.is_active,
                   COALESCE((
                       SELECT STRING_AGG(r.code, ', ')
                       FROM user_roles ur JOIN roles r ON r.id = ur.role_id
                       WHERE ur.user_id = u.id
                   ), '') AS roles
            FROM users u
            ORDER BY u.id
            """).query().listOfRows();
    }
}
