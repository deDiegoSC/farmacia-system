package pe.farmacia.erp.modules.billing;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pruebas unitarias puras (sin Spring) para generación XML UBL 2.1, digest SHA-256,
 * formato QR SUNAT y reglas de gateway OSE simulado.
 */
class UblXmlGeneratorTest {

    private final UblXmlGenerator generator = new UblXmlGenerator();
    private final SimulatedOseBillingGateway gateway = new SimulatedOseBillingGateway(generator);

    @Test
    void shouldGenerateValidInvoiceXmlAndDeterministicSha256Hash() {
        Map<String, Object> sale = Map.ofEntries(
                Map.entry("id", 10L),
                Map.entry("doc_type", "FACTURA"),
                Map.entry("series", "F001"),
                Map.entry("number", 15),
                Map.entry("taxable_amount", new BigDecimal("100.00")),
                Map.entry("exempt_amount", BigDecimal.ZERO),
                Map.entry("unaffected_amount", BigDecimal.ZERO),
                Map.entry("igv_amount", new BigDecimal("18.00")),
                Map.entry("total", new BigDecimal("118.00")),
                Map.entry("status", "CONFIRMED"),
                Map.entry("customer_doc_type", "6"),
                Map.entry("customer_doc_number", "20555555551"),
                Map.entry("customer_name", "CLINICA SANTA ROSA S.A.C.")
        );
        List<Map<String, Object>> items = List.of(Map.of(
                "unit_label", "CAJA",
                "quantity_display", 2,
                "unit_price_incl_igv", new BigDecimal("59.00"),
                "taxable_amount", new BigDecimal("100.00"),
                "igv_amount", new BigDecimal("18.00"),
                "sku", "MED-001",
                "product_name", "Paracetamol 500mg"
        ));

        BillingGateway.SubmissionPayload payload = new BillingGateway.SubmissionPayload(
                1L,
                "DOCUMENT",
                LocalDate.of(2026, 12, 3),
                "20600000001-01-F001-00000015.xml",
                "20600000001",
                "BOTICA SALUD PERU",
                List.of(sale),
                Map.of(10L, items)
        );

        String xml1 = generator.generateXml(payload);
        String xml2 = generator.generateXml(payload);
        String hash1 = generator.computeSha256Base64(xml1);
        String hash2 = generator.computeSha256Base64(xml2);

        assertTrue(xml1.contains("<Invoice "));
        assertTrue(xml1.contains("<cbc:ID>F001-00000015</cbc:ID>"));
        assertTrue(xml1.contains("<cbc:InvoiceTypeCode listID=\"0101\">01</cbc:InvoiceTypeCode>"));
        assertTrue(xml1.contains("CLINICA SANTA ROSA S.A.C."));
        assertEquals(hash1, hash2);
        assertEquals(44, hash1.length()); // Base64 SHA-256

        BillingGateway.SubmissionResult result = gateway.sendSubmission(payload);
        assertEquals("ACCEPTED", result.status());
        assertEquals("0", result.cdrCode());
        assertEquals(hash1, result.xmlHash());
    }

    @Test
    void shouldGenerateCreditNoteDailySummaryAndVoidXml() {
        Map<String, Object> ncSale = Map.ofEntries(
                Map.entry("id", 20L),
                Map.entry("doc_type", "NOTA_CREDITO"),
                Map.entry("series", "BC01"),
                Map.entry("number", 3),
                Map.entry("reference_doc_type", "BOLETA"),
                Map.entry("reference_full_document", "B001-00000008"),
                Map.entry("credit_note_reason", "01"),
                Map.entry("taxable_amount", new BigDecimal("10.00")),
                Map.entry("exempt_amount", BigDecimal.ZERO),
                Map.entry("unaffected_amount", BigDecimal.ZERO),
                Map.entry("igv_amount", new BigDecimal("1.80")),
                Map.entry("total", new BigDecimal("11.80")),
                Map.entry("customer_doc_type", "1"),
                Map.entry("customer_doc_number", "44556677"),
                Map.entry("customer_name", "JUAN PEREZ")
        );

        String ncXml = generator.generateXml(new BillingGateway.SubmissionPayload(
                2L, "DOCUMENT", LocalDate.of(2026, 12, 3), "nc.xml",
                "20600000001", "BOTICA", List.of(ncSale), Map.of(20L, List.of())
        ));
        assertTrue(ncXml.contains("<CreditNote "));
        assertTrue(ncXml.contains("<cbc:ReferenceID>B001-00000008</cbc:ReferenceID>"));

        String rcXml = generator.generateXml(new BillingGateway.SubmissionPayload(
                3L, "DAILY_SUMMARY", LocalDate.of(2026, 12, 3), "rc.xml",
                "20600000001", "BOTICA", List.of(ncSale), Map.of()
        ));
        assertTrue(rcXml.contains("<SummaryDocuments "));
        assertTrue(rcXml.contains("RC-20261203-003"));

        String raXml = generator.generateXml(new BillingGateway.SubmissionPayload(
                4L, "VOID_COMMUNICATION", LocalDate.of(2026, 12, 3), "ra.xml",
                "20600000001", "BOTICA", List.of(ncSale), Map.of()
        ));
        assertTrue(raXml.contains("<VoidedDocuments "));
        assertTrue(raXml.contains("RA-20261203-004"));
    }

    @Test
    void shouldRejectNotaVentaInGatewayAndBuildOfficialQrPayload() {
        Map<String, Object> notaVenta = Map.of(
                "id", 99L,
                "doc_type", "NOTA_VENTA",
                "series", "NV01",
                "number", 1,
                "customer_doc_type", "0",
                "customer_doc_number", "00000000",
                "customer_name", "CLIENTES VARIOS"
        );

        BillingGateway.SubmissionResult res = gateway.sendSubmission(new BillingGateway.SubmissionPayload(
                9L, "DOCUMENT", LocalDate.now(), "nv.xml", "20600000001", "BOTICA", List.of(notaVenta), Map.of()
        ));
        assertEquals("REJECTED", res.status());
        assertEquals("9999", res.cdrCode());

        String qr = generator.buildQrPayload(
                "20600000001", "FACTURA", "F001", 15,
                new BigDecimal("18.00"), new BigDecimal("118.00"),
                LocalDate.of(2026, 12, 3), "6", "20555555551", "abcHash=="
        );
        assertEquals("20600000001|01|F001|00000015|18.00|118.00|2026-12-03|6|20555555551|abcHash==|", qr);
    }
}
