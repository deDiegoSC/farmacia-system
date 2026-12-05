package pe.farmacia.erp.modules.billing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import pe.farmacia.erp.common.BusinessException;
import pe.farmacia.erp.modules.auth.AuthenticatedUser;

import java.util.Map;

@RestController
@RequestMapping({"/api/admin/sunat-config", "/api/v1/admin/sunat-config"})
@PreAuthorize("hasAuthority('USERS_ADMIN')")
public class SunatConfigController {

    private final SunatConfigService configService;

    public SunatConfigController(SunatConfigService configService) {
        this.configService = configService;
    }

    public record UpdateSunatConfigReq(
            Long branchId,
            @NotBlank(message = "El ambiente de facturación es obligatorio.") String billingMode,
            String endpointUrl,
            String solUser,
            String solPassword,
            String certSource,
            @NotBlank(message = "El PIN de supervisor es obligatorio para modificar la configuración SUNAT.") String supervisorPin
    ) {}

    public record DeleteCertReq(
            Long branchId,
            @NotBlank(message = "El PIN de supervisor es obligatorio.") String supervisorPin
    ) {}

    @GetMapping
    public Map<String, Object> getConfig(@RequestParam(required = false, defaultValue = "1") Long branchId) {
        return configService.getMaskedConfig(branchId);
    }

    @PutMapping
    public Map<String, Object> updateConfig(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @Valid @RequestBody UpdateSunatConfigReq req
    ) {
        return configService.updateConfig(
                req.branchId(),
                req.billingMode(),
                req.endpointUrl(),
                req.solUser(),
                req.solPassword(),
                req.certSource(),
                req.supervisorPin(),
                admin != null ? admin.id() : 1L
        );
    }

    @PostMapping(value = "/certificate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> uploadCertificate(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @RequestParam(required = false, defaultValue = "1") Long branchId,
            @RequestPart("file") MultipartFile file,
            @RequestParam("certPassword") String certPassword,
            @RequestParam("supervisorPin") String supervisorPin
    ) {
        try {
            return configService.uploadCertificate(
                    branchId,
                    file.getOriginalFilename(),
                    file.getBytes(),
                    certPassword,
                    supervisorPin,
                    admin != null ? admin.id() : 1L
            );
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException("No se pudo leer el archivo de certificado subido.");
        }
    }

    @DeleteMapping("/certificate")
    public Map<String, Object> deleteCertificate(
            @AuthenticationPrincipal AuthenticatedUser admin,
            @Valid @RequestBody DeleteCertReq req
    ) {
        return configService.deleteCertificate(
                req.branchId(),
                req.supervisorPin(),
                admin != null ? admin.id() : 1L
        );
    }
}
