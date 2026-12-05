package pe.farmacia.erp.modules.lookup;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/api/lookup", "/api/v1/lookup"})
@PreAuthorize("isAuthenticated()")
public class DocumentLookupController {

    private final DocumentLookupService lookupService;

    public DocumentLookupController(DocumentLookupService lookupService) {
        this.lookupService = lookupService;
    }

    @GetMapping("/dni/{dni}")
    public DocumentLookupService.DniLookupResult lookupDni(@PathVariable String dni) {
        return lookupService.lookupDni(dni);
    }

    @GetMapping("/ruc/{ruc}")
    public DocumentLookupService.RucLookupResult lookupRuc(@PathVariable String ruc) {
        return lookupService.lookupRuc(ruc);
    }
}
