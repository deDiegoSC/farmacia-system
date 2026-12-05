package pe.farmacia.erp.modules.billing;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Enrutador dinámico de facturación electrónica:
 * selecciona OSE simulado local o SOAP SUNAT/OSE real según la configuración activa de la sede.
 */
@Primary
@Component
public class RoutingBillingGateway implements BillingGateway {

    private final SunatConfigService configService;
    private final SimulatedOseBillingGateway simulatedGateway;
    private final RealSunatSoapBillingGateway realSoapGateway;

    public RoutingBillingGateway(
            SunatConfigService configService,
            SimulatedOseBillingGateway simulatedGateway,
            RealSunatSoapBillingGateway realSoapGateway
    ) {
        this.configService = configService;
        this.simulatedGateway = simulatedGateway;
        this.realSoapGateway = realSoapGateway;
    }

    @Override
    public SubmissionResult sendSubmission(SubmissionPayload payload) {
        String mode = configService.resolveActiveBillingMode(payload.submissionId(), payload.branchRuc());
        if ("SIMULATED".equalsIgnoreCase(mode)) {
            return simulatedGateway.sendSubmission(payload);
        }
        return realSoapGateway.sendSubmission(payload);
    }
}
