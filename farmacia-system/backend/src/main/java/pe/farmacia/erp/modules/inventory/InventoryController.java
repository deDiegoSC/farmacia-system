package pe.farmacia.erp.modules.inventory;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/inventory", "/api/v1/inventory"})
public class InventoryController {

    private final InventoryFefoService inventoryService;
    private final WarehouseTransferService transferService;
    private final InventoryCountService countService;

    public InventoryController(
            InventoryFefoService inventoryService,
            WarehouseTransferService transferService,
            InventoryCountService countService
    ) {
        this.inventoryService = inventoryService;
        this.transferService = transferService;
        this.countService = countService;
    }

    @GetMapping("/fefo-preview")
    @PreAuthorize("hasAnyAuthority('INVENTORY_READ','POS_SELL','POS_ORDER')")
    public InventoryFefoService.FefoPreviewResponse previewFefo(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestParam(defaultValue = "1") Long warehouseId,
            @RequestParam Long productId,
            @RequestParam(defaultValue = "1") Integer quantityBase
    ) {
        if (authUser != null && authUser.branchId() != null) {
            inventoryService.validateWarehouseInBranch(warehouseId, authUser.branchId());
        }
        return inventoryService.previewFefoAllocation(warehouseId, productId, quantityBase);
    }

    @GetMapping("/auto-lot")
    @PreAuthorize("hasAnyAuthority('INVENTORY_READ','POS_SELL','POS_ORDER')")
    public Map<String, String> generateAutoLot(
            @RequestParam Long productId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expirationDate
    ) {
        String code = inventoryService.generateAutoLotCode(productId, expirationDate);
        return Map.of("lotCode", code);
    }

    @GetMapping("/lots")
    @PreAuthorize("hasAnyAuthority('INVENTORY_READ','POS_SELL','POS_ORDER')")
    public List<Map<String, Object>> getLotsByProduct(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestParam(defaultValue = "1") Long warehouseId,
            @RequestParam Long productId
    ) {
        if (authUser != null && authUser.branchId() != null) {
            inventoryService.validateWarehouseInBranch(warehouseId, authUser.branchId());
        }
        return inventoryService.getProductLotsInWarehouse(warehouseId, productId);
    }

    @PostMapping("/adjustments")
    @PreAuthorize("hasAuthority('INVENTORY_ADJUST')")
    public Map<String, Object> createAdjustment(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestBody InventoryFefoService.CreateAdjustmentRequest req
    ) {
        Long uid = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        inventoryService.validateWarehouseInBranch(req.warehouseId(), branchId);
        var cleanReq = new InventoryFefoService.CreateAdjustmentRequest(
                req.warehouseId(), req.adjustmentType(), req.documentNumber(), req.reason(),
                uid, req.supervisorPin(), req.items()
        );
        Long id = inventoryService.registerAdjustment(cleanReq);
        return Map.of("id", id, "status", "CONFIRMED");
    }

    @GetMapping("/transfers")
    @PreAuthorize("hasAnyAuthority('INVENTORY_READ','POS_SELL','POS_ORDER')")
    public List<Map<String, Object>> listTransfers() {
        return transferService.listTransfers();
    }

    @PostMapping("/transfers")
    @PreAuthorize("hasAuthority('INVENTORY_TRANSFER')")
    public Map<String, Object> createTransfer(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestBody WarehouseTransferService.CreateTransferRequest req
    ) {
        Long uid = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        var cleanReq = new WarehouseTransferService.CreateTransferRequest(
                req.sourceWarehouseId(), req.targetWarehouseId(), req.remissionGuideNumber(),
                req.autoReceive(), uid, req.items()
        );
        return transferService.createTransfer(cleanReq);
    }

    @PostMapping("/transfers/{transferId}/receive")
    @PreAuthorize("hasAuthority('INVENTORY_TRANSFER')")
    public Map<String, Object> receiveTransfer(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long transferId
    ) {
        Long userId = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        return transferService.receiveTransfer(transferId, userId);
    }

    @PostMapping("/transfers/{transferId}/cancel")
    @PreAuthorize("hasAuthority('INVENTORY_TRANSFER')")
    public Map<String, Object> cancelTransfer(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long transferId,
            @RequestBody(required = false) Map<String, Object> body
    ) {
        Long userId = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        String pin = (body != null && body.get("supervisorPin") != null) ? String.valueOf(body.get("supervisorPin")) : "";
        return transferService.cancelTransfer(transferId, userId, pin);
    }

    @GetMapping("/counts")
    @PreAuthorize("hasAnyAuthority('INVENTORY_READ','POS_SELL','POS_ORDER')")
    public List<Map<String, Object>> listCounts(@RequestParam(required = false) Long warehouseId) {
        return countService.listCounts(warehouseId);
    }

    @PostMapping("/counts/apply")
    @PreAuthorize("hasAuthority('INVENTORY_ADJUST')")
    public Map<String, Object> applyCount(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestBody InventoryCountService.ApplyInventoryCountRequest req
    ) {
        Long uid = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        Long branchId = (authUser != null && authUser.branchId() != null) ? authUser.branchId() : 1L;
        inventoryService.validateWarehouseInBranch(req.warehouseId(), branchId);
        var cleanReq = new InventoryCountService.ApplyInventoryCountRequest(
                req.warehouseId(), req.laboratoryId(), req.blindCount(), req.reason(),
                uid, req.supervisorPin(), req.items()
        );
        return countService.applyBlindCount(cleanReq);
    }
}
