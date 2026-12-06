package pe.farmacia.erp.modules.customers;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/receivables", "/api/v1/receivables"})
public class ReceivableController {

    private final ReceivableService receivableService;

    public ReceivableController(ReceivableService receivableService) {
        this.receivableService = receivableService;
    }

    public record ReceivablePaymentReq(
            @NotNull(message = "El monto del abono es obligatorio.")
            @Positive(message = "El monto del abono debe ser mayor a 0.")
            BigDecimal amount,
            String paymentMethod
    ) {}

    @GetMapping
    @PreAuthorize("hasAnyAuthority('POS_SELL','CASH_SESSION_MANAGE','REPORTS_VIEW','CATALOG_READ')")
    public List<Map<String, Object>> listReceivables(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size
    ) {
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        return receivableService.listReceivables(branchId, status, page, size);
    }

    @PostMapping("/{receivableId}/payments")
    @PreAuthorize("hasAnyAuthority('POS_SELL','CASH_SESSION_MANAGE')")
    public Map<String, Object> registerPayment(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long receivableId,
            @Valid @RequestBody ReceivablePaymentReq req
    ) {
        Long uid = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        return receivableService.registerPayment(receivableId, req.amount(), req.paymentMethod(), uid, branchId);
    }
}
