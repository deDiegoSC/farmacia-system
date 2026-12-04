package pe.farmacia.erp.modules.catalog;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/catalog")
public class CatalogController {

    private final CatalogService catalogService;

    public CatalogController(CatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping("/products")
    @PreAuthorize("isAuthenticated()")
    public List<CatalogService.ProductSearchDto> searchProducts(
            @RequestParam(required = false, defaultValue = "") String q,
            @RequestParam(required = false, defaultValue = "1") Long warehouseId
    ) {
        return catalogService.searchProducts(q, warehouseId);
    }

    @GetMapping("/products/{productId}/substitutes")
    @PreAuthorize("isAuthenticated()")
    public List<CatalogService.ProductSearchDto> findSubstitutes(
            @PathVariable Long productId,
            @RequestParam(required = false, defaultValue = "1") Long warehouseId
    ) {
        return catalogService.findSubstitutes(productId, warehouseId);
    }

    @GetMapping("/masters")
    @PreAuthorize("isAuthenticated()")
    public Map<String, Object> getMasters() {
        return catalogService.getCatalogMasters();
    }

    @PostMapping("/products")
    @PreAuthorize("hasAuthority('CATALOG_WRITE')")
    public Map<String, Object> createProduct(@RequestBody CatalogService.CreateProductRequest req) {
        Long id = catalogService.createProduct(req);
        return Map.of("id", id, "status", "CREATED");
    }
}
