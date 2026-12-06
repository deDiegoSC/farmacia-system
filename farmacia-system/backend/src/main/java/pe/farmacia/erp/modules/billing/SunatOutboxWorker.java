package pe.farmacia.erp.modules.billing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Worker asíncrono del patrón Outbox SUNAT (skill sunat-billing-async).
 * Despacha comprobantes pendientes en segundo plano con backoff exponencial,
 * sin bloquear nunca el checkout del POS.
 */
@Component
public class SunatOutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(SunatOutboxWorker.class);

    private final SunatBillingService billingService;

    @Value("${sunat.worker.enabled:true}")
    private boolean enabled;

    public SunatOutboxWorker(SunatBillingService billingService) {
        this.billingService = billingService;
    }

    @Scheduled(fixedDelayString = "${sunat.worker.delay-ms:15000}")
    public void pollOutbox() {
        if (!enabled) {
            return;
        }
        int recovered = billingService.requeueStaleSentSubmissions();
        if (recovered > 0) {
            log.warn("Recuperados {} envío(s) SUNAT atascados en estado SENT (>5 min) hacia PENDING.", recovered);
        }
        List<Long> pendingIds = billingService.findEligiblePendingIds();
        for (Long id : pendingIds) {
            try {
                billingService.processSubmission(id, false);
            } catch (Exception ex) {
                log.warn("Error procesando envío SUNAT #{}: {}", id, ex.getMessage());
            }
        }
    }
}
