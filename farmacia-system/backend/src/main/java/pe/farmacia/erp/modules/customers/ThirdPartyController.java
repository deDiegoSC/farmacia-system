package pe.farmacia.erp.modules.customers;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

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
    public List<Map<String, Object>> listCustomers(
            @RequestParam(required = false, defaultValue = "") String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        String pattern = "%" + q.trim() + "%";
        int safeSize = Math.min(200, Math.max(1, size));
        int safeOffset = Math.max(0, page) * safeSize;
        return jdbc.sql("""
            SELECT c.id, c.doc_type, c.doc_number, c.full_name, c.address, c.phone, c.email, c.credit_limit,
                   COALESCE((SELECT SUM(r.balance) FROM receivables r WHERE r.customer_id = c.id AND r.status = 'OPEN'), 0.00) AS current_debt
            FROM customers c
            WHERE c.is_active = TRUE
              AND (c.full_name ILIKE :q OR c.doc_number ILIKE :q)
            ORDER BY c.id ASC
            LIMIT :lim OFFSET :off
            """)
                .param("q", pattern)
                .param("lim", safeSize)
                .param("off", safeOffset)
                .query()
                .listOfRows();
    }

    public record CreateCustomerReq(
            String docType,
            @NotBlank(message = "El número de documento es obligatorio.") String docNumber,
            @NotBlank(message = "El nombre o razón social es obligatorio.") String fullName,
            String address,
            String phone,
            String email,
            @DecimalMin(value = "0.00", message = "La línea de crédito no puede ser negativa.") BigDecimal creditLimit
    ) {}

    @PostMapping("/customers")
    @PreAuthorize("hasAnyAuthority('POS_SELL','POS_ORDER','CATALOG_WRITE')")
    @Transactional
    public Map<String, Object> createCustomer(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @Valid @RequestBody CreateCustomerReq req
    ) {
        String dt = (req.docType() != null && !req.docType().isBlank()) ? req.docType().trim() : "1";
        if (!List.of("0", "1", "4", "6").contains(dt)) {
            throw new BusinessException("Tipo de documento inválido (use 1=DNI, 6=RUC, 4=CE, 0=Otro).");
        }
        String dn = req.docNumber().trim();
        if ("1".equals(dt) && !dn.matches("^[0-9]{8}$")) {
            throw new BusinessException("El DNI debe tener exactamente 8 dígitos numéricos.");
        }
        if ("6".equals(dt) && !dn.matches("^[0-9]{11}$")) {
            throw new BusinessException("El RUC debe tener exactamente 11 dígitos numéricos.");
        }
        if ("4".equals(dt) && !dn.matches("^[A-Za-z0-9-]{6,20}$")) {
            throw new BusinessException("El Carné de Extranjería debe tener entre 6 y 20 caracteres alfanuméricos.");
        }

        BigDecimal creditLimit = req.creditLimit() != null ? req.creditLimit() : BigDecimal.ZERO;
        if (creditLimit.compareTo(BigDecimal.ZERO) > 0) {
            boolean canAssignCredit = authUser != null && authUser.permissions() != null
                    && (authUser.permissions().contains("USERS_ADMIN") || authUser.permissions().contains("CATALOG_WRITE"));
            if (!canAssignCredit) {
                throw new BusinessException("No tiene permisos para asignar línea de crédito a clientes.");
            }
        }

        Long existingId = jdbc.sql("""
            SELECT id FROM customers WHERE TRIM(doc_type) = :dt AND TRIM(doc_number) = :dn
            """)
                .param("dt", dt)
                .param("dn", dn)
                .query(Long.class)
                .optional()
                .orElse(null);
        if (existingId != null) {
            throw new BusinessException("Ya existe un cliente registrado con el documento " + dn + ".");
        }

        Long id = jdbc.sql("""
            INSERT INTO customers (doc_type, doc_number, full_name, address, phone, email, credit_limit)
            VALUES (:dt, :dn, :fn, :addr, :ph, :em, :cl)
            RETURNING id
            """)
                .param("dt", dt)
                .param("dn", dn)
                .param("fn", req.fullName().trim().toUpperCase())
                .param("addr", req.address() != null && !req.address().isBlank() ? req.address().trim() : null)
                .param("ph", req.phone() != null && !req.phone().isBlank() ? req.phone().trim() : null)
                .param("em", req.email() != null && !req.email().isBlank() ? req.email().trim() : null)
                .param("cl", creditLimit)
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
