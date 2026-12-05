package pe.farmacia.erp.modules.catalog;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/api/catalog", "/api/v1/catalog"})
public class CatalogController {

    private final CatalogService catalogService;

    public CatalogController(CatalogService catalogService) {
        this.catalogService = catalogService;
    }

    public record UpdatePriceReq(
            @NotNull(message = "El nuevo precio es obligatorio.")
            @PositiveOrZero(message = "El precio no puede ser negativo.")
            BigDecimal newPriceInclIgv
    ) {}

    @GetMapping("/products")
    @PreAuthorize("hasAnyAuthority('CATALOG_READ','POS_SELL','POS_ORDER','INVENTORY_READ','PURCHASES_MANAGE','REPORTS_VIEW')")
    public List<CatalogService.ProductSearchDto> searchProducts(
            @RequestParam(required = false, defaultValue = "") String q,
            @RequestParam(required = false, defaultValue = "1") Long warehouseId
    ) {
        return catalogService.searchProducts(q, warehouseId);
    }

    @GetMapping("/products/{productId}/substitutes")
    @PreAuthorize("hasAnyAuthority('CATALOG_READ','POS_SELL','POS_ORDER','INVENTORY_READ','PURCHASES_MANAGE','REPORTS_VIEW')")
    public List<CatalogService.ProductSearchDto> findSubstitutes(
            @PathVariable Long productId,
            @RequestParam(required = false, defaultValue = "1") Long warehouseId
    ) {
        return catalogService.findSubstitutes(productId, warehouseId);
    }

    @GetMapping("/masters")
    @PreAuthorize("hasAnyAuthority('CATALOG_READ','POS_SELL','POS_ORDER','INVENTORY_READ','PURCHASES_MANAGE','REPORTS_VIEW')")
    public Map<String, Object> getMasters() {
        return catalogService.getCatalogMasters();
    }

    @PostMapping("/products")
    @PreAuthorize("hasAuthority('CATALOG_WRITE')")
    public Map<String, Object> createProduct(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @RequestBody CatalogService.CreateProductRequest req
    ) {
        Long uid = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        Long id = catalogService.createProduct(req, uid);
        return Map.of("id", id, "status", "CREATED");
    }

    @PutMapping("/products/{productId}")
    @PreAuthorize("hasAuthority('CATALOG_WRITE')")
    public Map<String, Object> updateProduct(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long productId,
            @RequestBody CatalogService.UpdateProductRequest req
    ) {
        Long uid = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        return catalogService.updateProduct(productId, req, uid);
    }

    @PostMapping("/products/{productId}/presentations")
    @PreAuthorize("hasAuthority('CATALOG_WRITE')")
    public Map<String, Object> addPresentation(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long productId,
            @RequestBody CatalogService.CreatePresentationReq req
    ) {
        Long uid = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        return catalogService.addPresentation(productId, req, uid);
    }

    @PatchMapping("/presentations/{presentationId}/price")
    @PreAuthorize("hasAuthority('CATALOG_WRITE')")
    public Map<String, Object> updatePresentationPrice(
            @AuthenticationPrincipal AuthenticatedUser authUser,
            @PathVariable Long presentationId,
            @Valid @RequestBody UpdatePriceReq req
    ) {
        Long uid = (authUser != null && authUser.id() != null) ? authUser.id() : 1L;
        return catalogService.updatePresentationPrice(presentationId, req.newPriceInclIgv(), uid);
    }

    @GetMapping("/products/{productId}/price-history")
    @PreAuthorize("hasAnyAuthority('CATALOG_READ','CATALOG_WRITE','REPORTS_VIEW')")
    public List<Map<String, Object>> getProductPriceHistory(@PathVariable Long productId) {
        return catalogService.getProductPriceHistory(productId);
    }
}
