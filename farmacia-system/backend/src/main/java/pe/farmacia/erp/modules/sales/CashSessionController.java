package pe.farmacia.erp.modules.sales;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

import java.math.BigDecimal;
import java.util.Map;

/**
 * Gestion formal de Apertura, Arqueo y Cierre de Turnos de Caja (cash_sessions).
 */
@RestController
@RequestMapping({"/api/cash-sessions", "/api/v1/cash-sessions"})
public class CashSessionController {

    private final CashSessionService cashSessionService;

    public CashSessionController(CashSessionService cashSessionService) {
        this.cashSessionService = cashSessionService;
    }

    public record OpenCashSessionReq(
            Long cashRegisterId,
            Long userId,
            @PositiveOrZero(message = "El saldo inicial de caja no puede ser negativo.") BigDecimal openingBalance
    ) {}

    public record CloseCashSessionReq(
            @NotNull(message = "El efectivo contado es obligatorio.") @PositiveOrZero(message = "El efectivo contado no puede ser negativo.") BigDecimal countedCash,
            Long userId,
            String supervisorPin,
            String supervisorUsername
    ) {
        public CloseCashSessionReq(BigDecimal countedCash, Long userId, String supervisorPin) {
            this(countedCash, userId, supervisorPin, null);
        }
    }

    @GetMapping("/active")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> getActiveCashSession(@AuthenticationPrincipal AuthenticatedUser authUser) {
        return cashSessionService.getActiveCashSession(authUser);
    }

    @PostMapping("/open")
    @PreAuthorize("hasAuthority('CASH_SESSION_MANAGE')")
    public Map<String, Object> openCashSession(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @Valid @RequestBody OpenCashSessionReq req
    ) {
        return cashSessionService.openCashSession(authUser, req);
    }

    @PostMapping("/{sessionId}/close")
    @PreAuthorize("hasAuthority('CASH_SESSION_MANAGE')")
    public Map<String, Object> closeCashSession(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long sessionId,
            @Valid @RequestBody CloseCashSessionReq req
    ) {
        return cashSessionService.closeCashSession(authUser, sessionId, req);
    }
}
