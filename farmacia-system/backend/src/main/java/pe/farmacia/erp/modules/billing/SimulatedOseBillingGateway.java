package pe.farmacia.erp.modules.billing;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * Implementación OSE/SUNAT local realista sobre XML UBL 2.1.
 * Genera el XML real y su digest SHA-256; valida reglas tributarias básicas
 * para permitir probar ACCEPTED, OBSERVED y REJECTED sin credenciales productivas.
 */
@Component
public class SimulatedOseBillingGateway implements BillingGateway {

    private final UblXmlGenerator xmlGenerator;

    public SimulatedOseBillingGateway(UblXmlGenerator xmlGenerator) {
        this.xmlGenerator = xmlGenerator;
    }

    @Override
    public SubmissionResult sendSubmission(SubmissionPayload payload) {
        String xml = xmlGenerator.generateXml(payload);
        String xmlHash = xmlGenerator.computeSha256Base64(xml);
        String ticket = "OSE-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
                + "-" + String.format("%06d", payload.submissionId() != null ? payload.submissionId() : 0L);

        if (payload.sales() == null || payload.sales().isEmpty()) {
            return new SubmissionResult(
                    "REJECTED",
                    ticket,
                    "2010",
                    "CDR Simulado: El envío no contiene comprobantes asociados.",
                    xmlHash,
                    xml
            );
        }

        for (Map<String, Object> sale : payload.sales()) {
            String docType = String.valueOf(sale.getOrDefault("doc_type", ""));
            String custDocType = String.valueOf(sale.getOrDefault("customer_doc_type", "")).trim();
            String custDocNum = String.valueOf(sale.getOrDefault("customer_doc_number", "")).trim();

            if ("NOTA_VENTA".equals(docType)) {
                return new SubmissionResult(
                        "REJECTED",
                        ticket,
                        "9999",
                        "Regla de negocio: NOTA_VENTA no se declara ante SUNAT",
                        xmlHash,
                        xml
                );
            }

            if ("99999999".equals(custDocNum) || "20999999999".equals(custDocNum)) {
                return new SubmissionResult(
                        "REJECTED",
                        ticket,
                        "2800",
                        "CDR Simulado: El número de documento del receptor (" + custDocNum + ") no es válido en padrón SUNAT (modo prueba rechazo).",
                        xmlHash,
                        xml
                );
            }

            if ("FACTURA".equals(docType) && !"6".equals(custDocType)) {
                return new SubmissionResult(
                        "OBSERVED",
                        ticket,
                        "4001",
                        "CDR Observado: Factura emitida a documento distinto de RUC (6). Verifique datos del cliente.",
                        xmlHash,
                        xml
                );
            }
        }

        return new SubmissionResult(
                "ACCEPTED",
                ticket,
                "0",
                "El comprobante / envío " + payload.xmlFilename() + " ha sido aceptado por OSE (Simulado UBL 2.1)",
                xmlHash,
                xml
        );
    }
}
