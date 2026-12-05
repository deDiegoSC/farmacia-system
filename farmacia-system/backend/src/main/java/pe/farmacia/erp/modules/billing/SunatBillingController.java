package pe.farmacia.erp.modules.billing;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/sunat", "/api/v1/sunat"})
@PreAuthorize("hasAuthority('SUNAT_MANAGE')")
public class SunatBillingController {

    private final SunatBillingService billingService;

    public SunatBillingController(SunatBillingService billingService) {
        this.billingService = billingService;
    }

    @GetMapping("/submissions")
    public List<Map<String, Object>> listSubmissions(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String kind
    ) {
        return billingService.listSubmissions(status, kind);
    }

    @GetMapping("/summary")
    public Map<String, Object> getSummary() {
        return billingService.getSummary();
    }

    @PostMapping("/submissions/{id}/send")
    public Map<String, Object> sendSubmission(@PathVariable Long id) {
        return billingService.processSubmission(id, true);
    }

    @PostMapping("/process-pending")
    public Map<String, Object> processPending() {
        return billingService.processAllPending(true);
    }

    @PostMapping("/daily-summary")
    public Map<String, Object> createDailySummary(@RequestBody(required = false) Map<String, Object> body) {
        LocalDate date = LocalDate.now();
        Long branchId = 1L;
        if (body != null) {
            if (body.get("date") != null && !String.valueOf(body.get("date")).isBlank()) {
                date = LocalDate.parse(String.valueOf(body.get("date")));
            }
            if (body.get("branchId") instanceof Number n) {
                branchId = n.longValue();
            }
        }
        return billingService.createDailySummary(date, branchId);
    }

    @PostMapping("/void-communication")
    public Map<String, Object> createVoidCommunication(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestBody Map<String, Object> body
    ) {
        Long saleId = body.get("saleId") instanceof Number n ? n.longValue() : null;
        String reason = body.get("reason") != null ? String.valueOf(body.get("reason")) : null;
        Long userId = (authUser != null && authUser.id() != null) ? authUser.id() : null;
        String supervisorPin = body.get("supervisorPin") != null ? String.valueOf(body.get("supervisorPin")) : null;
        return billingService.createVoidCommunication(saleId, reason, userId, supervisorPin);
    }

    @GetMapping("/submissions/{id}/xml")
    public Map<String, Object> getXmlPreview(@PathVariable Long id) {
        return billingService.getXmlPreview(id);
    }
}
