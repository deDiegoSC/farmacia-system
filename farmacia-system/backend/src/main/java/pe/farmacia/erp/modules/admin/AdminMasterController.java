package pe.farmacia.erp.modules.admin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/admin", "/api/v1/admin"})
@PreAuthorize("hasAuthority('USERS_ADMIN')")
public class AdminMasterController {

    private final AdminMasterService adminService;

    public AdminMasterController(AdminMasterService adminService) {
        this.adminService = adminService;
    }

    // ==================== DATOS DE LA EMPRESA / SEDE ====================

    public record UpdateBranchReq(
            @NotBlank(message = "El nombre o razón social de la empresa es obligatorio.") String name,
            @NotBlank(message = "El RUC de la empresa es obligatorio.") String ruc,
            String address,
            String ubigeo,
            String phone,
            String sunatEstablishmentCode
    ) {}

    @GetMapping("/branch")
    public Map<String, Object> getBranch(@AuthenticationPrincipal AuthenticatedUser admin) {
        Long branchId = (admin != null && admin.branchId() != null) ? admin.branchId() : 1L;
        return adminService.getBranch(branchId);
    }

    @PutMapping("/branch")
    public Map<String, Object> updateBranch(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @Valid @RequestBody UpdateBranchReq req
    ) {
        Long branchId = (admin != null && admin.branchId() != null) ? admin.branchId() : 1L;
        Long adminId = (admin != null && admin.id() != null) ? admin.id() : 1L;
        return adminService.updateBranch(
                branchId,
                req.name(),
                req.ruc(),
                req.address(),
                req.ubigeo(),
                req.phone(),
                req.sunatEstablishmentCode(),
                adminId
        );
    }

    // ==================== PROVEEDORES ====================

    public record CreateSupplierReq(
            @NotBlank(message = "El RUC es obligatorio.") String ruc,
            @NotBlank(message = "La razón social es obligatoria.") String businessName,
            String contactName,
            String phone,
            String email,
            String address,
            Integer paymentTermsDays
    ) {}

    public record UpdateSupplierReq(
            String businessName,
            String contactName,
            String phone,
            String email,
            String address,
            Integer paymentTermsDays,
            Boolean isActive
    ) {}

    @GetMapping("/suppliers")
    public List<Map<String, Object>> listSuppliers() {
        return adminService.listSuppliers();
    }

    @PostMapping("/suppliers")
    public Map<String, Object> createSupplier(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @Valid @RequestBody CreateSupplierReq req
    ) {
        return adminService.createSupplier(
                req.ruc(), req.businessName(), req.contactName(), req.phone(), req.email(), req.address(),
                req.paymentTermsDays(), admin != null ? admin.id() : 1L
        );
    }

    @PutMapping("/suppliers/{supplierId}")
    public Map<String, Object> updateSupplier(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @PathVariable Long supplierId,
            @RequestBody UpdateSupplierReq req
    ) {
        return adminService.updateSupplier(
                supplierId, req.businessName(), req.contactName(), req.phone(), req.email(), req.address(),
                req.paymentTermsDays(), req.isActive(), admin != null ? admin.id() : 1L
        );
    }

    // ==================== CAJAS REGISTRADORAS ====================

    public record CreateCashRegisterReq(
            Long branchId,
            @NotBlank(message = "El código de caja es obligatorio.") String code,
            @NotBlank(message = "El nombre de caja es obligatorio.") String name,
            String printerName
    ) {}

    public record UpdateCashRegisterReq(
            String name,
            String printerName,
            Boolean isActive
    ) {}

    @GetMapping("/cash-registers")
    public List<Map<String, Object>> listCashRegisters() {
        return adminService.listCashRegisters();
    }

    @PostMapping("/cash-registers")
    public Map<String, Object> createCashRegister(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @Valid @RequestBody CreateCashRegisterReq req
    ) {
        return adminService.createCashRegister(
                req.branchId(), req.code(), req.name(), req.printerName(), admin != null ? admin.id() : 1L
        );
    }

    @PutMapping("/cash-registers/{registerId}")
    public Map<String, Object> updateCashRegister(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @PathVariable Long registerId,
            @RequestBody UpdateCashRegisterReq req
    ) {
        return adminService.updateCashRegister(
                registerId, req.name(), req.printerName(), req.isActive(), admin != null ? admin.id() : 1L
        );
    }

    // ==================== SERIES DE COMPROBANTES ====================

    public record CreateSeriesReq(
            Long branchId,
            Long cashRegisterId,
            @NotBlank(message = "El tipo de comprobante es obligatorio.") String docType,
            @NotBlank(message = "La serie es obligatoria.") String series,
            Integer currentNumber
    ) {}

    public record UpdateSeriesReq(
            Long cashRegisterId,
            Integer currentNumber,
            Boolean isActive
    ) {}

    @GetMapping("/document-series")
    public List<Map<String, Object>> listDocumentSeries() {
        return adminService.listDocumentSeries();
    }

    @PostMapping("/document-series")
    public Map<String, Object> createDocumentSeries(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @Valid @RequestBody CreateSeriesReq req
    ) {
        return adminService.createDocumentSeries(
                req.branchId(), req.cashRegisterId(), req.docType(), req.series(), req.currentNumber(),
                admin != null ? admin.id() : 1L
        );
    }

    @PutMapping("/document-series/{seriesId}")
    public Map<String, Object> updateDocumentSeries(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @PathVariable Long seriesId,
            @RequestBody UpdateSeriesReq req
    ) {
        return adminService.updateDocumentSeries(
                seriesId, req.cashRegisterId(), req.currentNumber(), req.isActive(), admin != null ? admin.id() : 1L
        );
    }

    // ==================== ROLES Y USUARIOS ====================

    public record CreateUserReq(
            @NotBlank(message = "El usuario es obligatorio.") String username,
            @NotBlank(message = "El nombre completo es obligatorio.") String fullName,
            String dni,
            String email,
            @NotBlank(message = "La contraseña es obligatoria.") String password,
            String supervisorPin,
            @NotEmpty(message = "Debe asignar al menos un rol.") List<String> roles
    ) {}

    public record UpdateUserReq(
            String username,
            String fullName,
            String dni,
            String email,
            Boolean isActive,
            String newPassword,
            String newSupervisorPin,
            Boolean unlockAccount,
            List<String> roles
    ) {}

    @GetMapping("/roles")
    public List<Map<String, Object>> listRoles() {
        return adminService.listRoles();
    }

    @PostMapping("/users")
    public Map<String, Object> createUser(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @Valid @RequestBody CreateUserReq req
    ) {
        return adminService.createUser(
                req.username(), req.fullName(), req.dni(), req.email(),
                req.password(), req.supervisorPin(), req.roles(),
                admin != null ? admin.id() : 1L
        );
    }

    @PutMapping("/users/{userId}")
    public Map<String, Object> updateUser(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @PathVariable Long userId,
            @RequestBody UpdateUserReq req
    ) {
        return adminService.updateUser(
                userId, req.username(), req.fullName(), req.dni(), req.email(),
                req.isActive(), req.newPassword(), req.newSupervisorPin(),
                req.unlockAccount(), req.roles(), admin != null ? admin.id() : 1L
        );
    }
}
