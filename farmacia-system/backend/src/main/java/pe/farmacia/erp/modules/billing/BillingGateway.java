package pe.farmacia.erp.modules.billing;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Interfaz limpia para aislar la integración con SUNAT/OSE (Nubefact, Bizlinks, SUNAT Beta/Prod).
 * Permite intercambiar el proveedor sin modificar la lógica de ventas ni el outbox.
 */
public interface BillingGateway {

    record SubmissionPayload(
            Long submissionId,
            String kind, // DOCUMENT, DAILY_SUMMARY, VOID_COMMUNICATION
            LocalDate referenceDate,
            String xmlFilename,
            String branchRuc,
            String branchName,
            List<Map<String, Object>> sales,
            Map<Long, List<Map<String, Object>>> saleItemsBySaleId
    ) {}

    record SubmissionResult(
            String status, // ACCEPTED, OBSERVED, REJECTED, SENT
            String ticket,
            String cdrCode,
            String cdrDescription,
            String xmlHash,
            String xmlContent
    ) {}

    SubmissionResult sendSubmission(SubmissionPayload payload);
}
