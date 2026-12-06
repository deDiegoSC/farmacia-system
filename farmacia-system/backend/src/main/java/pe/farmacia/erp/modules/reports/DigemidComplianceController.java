package pe.farmacia.erp.modules.reports;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/reports/digemid", "/api/v1/reports/digemid"})
public class DigemidComplianceController {

    private static final MediaType XLSX_MEDIA_TYPE =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final DigemidComplianceService complianceService;

    public DigemidComplianceController(DigemidComplianceService complianceService) {
        this.complianceService = complianceService;
    }

    // ==================== 1. PRECIOS OPPF ====================

    @GetMapping("/oppf-prices")
    @PreAuthorize("hasAuthority('REPORTS_VIEW')")
    public Map<String, Object> getOppfPrices(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "1") Long warehouseId,
            @RequestParam(defaultValue = "false") boolean onlyWithDigemidCode,
            @RequestParam(defaultValue = "false") boolean onlyWithStock
    ) {
        Long branchId = (user != null && user.branchId() != null) ? user.branchId() : 1L;
        return complianceService.getOppfPriceReport(branchId, warehouseId, onlyWithDigemidCode, onlyWithStock);
    }

    @GetMapping("/oppf-prices/excel")
    @PreAuthorize("hasAuthority('REPORTS_VIEW')")
    public ResponseEntity<byte[]> exportOppfPricesExcel(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "1") Long warehouseId,
            @RequestParam(defaultValue = "false") boolean onlyWithDigemidCode,
            @RequestParam(defaultValue = "false") boolean onlyWithStock
    ) throws Exception {
        Long branchId = (user != null && user.branchId() != null) ? user.branchId() : 1L;
        byte[] bytes = complianceService.exportOppfPriceExcel(branchId, warehouseId, onlyWithDigemidCode, onlyWithStock);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=Reporte_Precios_OPPF_DIGEMID.xlsx")
                .contentType(XLSX_MEDIA_TYPE)
                .body(bytes);
    }

    // ==================== 2. BALANCE TRIMESTRAL PSICOTROPICOS ====================

    @GetMapping("/psychotropic-balance")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE')")
    public Map<String, Object> getPsychotropicBalance(
            @RequestParam(defaultValue = "1") Long warehouseId,
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Integer quarter
    ) {
        return complianceService.getPsychotropicQuarterlyBalance(warehouseId, year, quarter);
    }

    @GetMapping("/psychotropic-balance/excel")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE')")
    public ResponseEntity<byte[]> exportPsychotropicBalanceExcel(
            @RequestParam(defaultValue = "1") Long warehouseId,
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Integer quarter
    ) throws Exception {
        byte[] bytes = complianceService.exportPsychotropicQuarterlyBalanceExcel(warehouseId, year, quarter);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=Balance_Trimestral_Psicotropicos_D3_D4.xlsx")
                .contentType(XLSX_MEDIA_TYPE)
                .body(bytes);
    }

    // ==================== 3. FARMACOVIGILANCIA / TECNOVIGILANCIA ====================

    public record CreatePharmacovigilanceReq(
            @NotBlank(message = "El tipo de vigilancia es obligatorio.") String reportType,
            @NotNull(message = "La fecha del evento es obligatoria.") LocalDate eventDate,
            @NotBlank(message = "Las iniciales del paciente son obligatorias.") String patientInitials,
            Integer patientAge,
            String patientSex,
            Long productId,
            String productNameSnapshot,
            String lotCode,
            String sanitaryRegistration,
            String severity,
            @NotBlank(message = "La descripción del evento adverso es obligatoria.") String adverseEventDescription,
            String actionTaken,
            String ereportingCode,
            String status
    ) {}

    public record UpdatePharmacovigilanceReq(
            String severity,
            String adverseEventDescription,
            String actionTaken,
            String ereportingCode,
            String status
    ) {}

    @GetMapping("/pharmacovigilance")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE','REPORTS_VIEW')")
    public List<Map<String, Object>> listPharmacovigilance(@AuthenticationPrincipal AuthenticatedUser user) {
        Long branchId = (user != null && user.branchId() != null) ? user.branchId() : 1L;
        return complianceService.listPharmacovigilance(branchId);
    }

    @PostMapping("/pharmacovigilance")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE','CATALOG_WRITE')")
    public Map<String, Object> createPharmacovigilance(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreatePharmacovigilanceReq req
    ) {
        Long branchId = (user != null && user.branchId() != null) ? user.branchId() : 1L;
        Long userId = (user != null && user.id() != null) ? user.id() : 1L;
        return complianceService.createPharmacovigilance(
                branchId, req.reportType(), req.eventDate(), req.patientInitials(),
                req.patientAge(), req.patientSex(), req.productId(), req.productNameSnapshot(),
                req.lotCode(), req.sanitaryRegistration(), req.severity(),
                req.adverseEventDescription(), req.actionTaken(), req.ereportingCode(),
                req.status(), userId
        );
    }

    @PutMapping("/pharmacovigilance/{id}")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE','CATALOG_WRITE')")
    public Map<String, Object> updatePharmacovigilance(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id,
            @RequestBody UpdatePharmacovigilanceReq req
    ) {
        Long userId = (user != null && user.id() != null) ? user.id() : 1L;
        return complianceService.updatePharmacovigilance(
                id, req.severity(), req.adverseEventDescription(), req.actionTaken(),
                req.ereportingCode(), req.status(), userId
        );
    }

    @GetMapping("/pharmacovigilance/excel")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE','REPORTS_VIEW')")
    public ResponseEntity<byte[]> exportPharmacovigilanceExcel(@AuthenticationPrincipal AuthenticatedUser user) throws Exception {
        Long branchId = (user != null && user.branchId() != null) ? user.branchId() : 1L;
        byte[] bytes = complianceService.exportPharmacovigilanceExcel(branchId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=Farmacovigilancia_CENAFyT.xlsx")
                .contentType(XLSX_MEDIA_TYPE)
                .body(bytes);
    }

    // ==================== 4. SALDOS DESCARTABLES Y BAJAS ====================

    public record CreateDisposalReq(
            Long warehouseId,
            @NotBlank(message = "El tipo de baja es obligatorio.") String disposalType,
            @NotNull(message = "El producto es obligatorio.") Long productId,
            Long lotId,
            @NotNull(message = "La cantidad es obligatoria.")
            @Positive(message = "La cantidad debe ser mayor a 0.") Integer quantityBase,
            @NotBlank(message = "El motivo es obligatorio.") String reason,
            String actNumber,
            String entityName,
            String status,
            LocalDate disposalDate,
            Boolean deductStock,
            String supervisorPin
    ) {}

    public record UpdateDisposalReq(
            String actNumber,
            String entityName,
            String status,
            LocalDate disposalDate
    ) {}

    @GetMapping("/disposals")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE','INVENTORY_ADJUST','REPORTS_VIEW')")
    public Map<String, Object> getDisposals(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "1") Long warehouseId
    ) {
        Long branchId = (user != null && user.branchId() != null) ? user.branchId() : 1L;
        return complianceService.getDisposalsOverview(branchId, warehouseId);
    }

    @PostMapping("/disposals")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE','INVENTORY_ADJUST')")
    public Map<String, Object> createDisposal(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateDisposalReq req
    ) {
        Long branchId = (user != null && user.branchId() != null) ? user.branchId() : 1L;
        Long userId = (user != null && user.id() != null) ? user.id() : 1L;
        return complianceService.createDisposal(
                branchId, req.warehouseId(), req.disposalType(), req.productId(), req.lotId(),
                req.quantityBase(), req.reason(), req.actNumber(), req.entityName(),
                req.status(), req.disposalDate(), Boolean.TRUE.equals(req.deductStock()),
                req.supervisorPin(), userId
        );
    }

    @PutMapping("/disposals/{id}")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE','INVENTORY_ADJUST')")
    public Map<String, Object> updateDisposal(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id,
            @RequestBody UpdateDisposalReq req
    ) {
        Long userId = (user != null && user.id() != null) ? user.id() : 1L;
        return complianceService.updateDisposal(id, req.actNumber(), req.entityName(), req.status(), req.disposalDate(), userId);
    }

    @GetMapping("/disposals/excel")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE','INVENTORY_ADJUST','REPORTS_VIEW')")
    public ResponseEntity<byte[]> exportDisposalsExcel(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "1") Long warehouseId
    ) throws Exception {
        Long branchId = (user != null && user.branchId() != null) ? user.branchId() : 1L;
        byte[] bytes = complianceService.exportDisposalsExcel(branchId, warehouseId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=Saldos_Descartables_Bajas_DIRIS.xlsx")
                .contentType(XLSX_MEDIA_TYPE)
                .body(bytes);
    }

    // ==================== 5. CAMBIOS ADMINISTRATIVOS ====================

    public record CreateAdminChangeReq(
            @NotBlank(message = "El tipo de cambio es obligatorio.") String changeType,
            @NotNull(message = "La fecha efectiva es obligatoria.") LocalDate effectiveDate,
            @NotBlank(message = "La entidad (DIRIS/DIRESA/GERESA) es obligatoria.") String entityName,
            String expedientNumber,
            String qfName,
            String qfCqfp,
            @NotBlank(message = "El detalle es obligatorio.") String summary,
            String status
    ) {}

    public record UpdateAdminChangeReq(
            String expedientNumber,
            String status,
            String summary
    ) {}

    @GetMapping("/admin-changes")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE')")
    public List<Map<String, Object>> listAdminChanges(@AuthenticationPrincipal AuthenticatedUser user) {
        Long branchId = (user != null && user.branchId() != null) ? user.branchId() : 1L;
        return complianceService.listAdminChanges(branchId);
    }

    @PostMapping("/admin-changes")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE')")
    public Map<String, Object> createAdminChange(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody CreateAdminChangeReq req
    ) {
        Long branchId = (user != null && user.branchId() != null) ? user.branchId() : 1L;
        Long userId = (user != null && user.id() != null) ? user.id() : 1L;
        return complianceService.createAdminChange(
                branchId, req.changeType(), req.effectiveDate(), req.entityName(),
                req.expedientNumber(), req.qfName(), req.qfCqfp(), req.summary(),
                req.status(), userId
        );
    }

    @PutMapping("/admin-changes/{id}")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE')")
    public Map<String, Object> updateAdminChange(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id,
            @RequestBody UpdateAdminChangeReq req
    ) {
        Long userId = (user != null && user.id() != null) ? user.id() : 1L;
        return complianceService.updateAdminChange(id, req.expedientNumber(), req.status(), req.summary(), userId);
    }

    @GetMapping("/admin-changes/excel")
    @PreAuthorize("hasAnyAuthority('USERS_ADMIN','POS_VOID_SALE')")
    public ResponseEntity<byte[]> exportAdminChangesExcel(@AuthenticationPrincipal AuthenticatedUser user) throws Exception {
        Long branchId = (user != null && user.branchId() != null) ? user.branchId() : 1L;
        byte[] bytes = complianceService.exportAdminChangesExcel(branchId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=Cambios_Administrativos_DIRIS.xlsx")
                .contentType(XLSX_MEDIA_TYPE)
                .body(bytes);
    }
}
