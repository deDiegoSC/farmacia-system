package pe.farmacia.erp.modules.billing;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Generador de XML UBL 2.1 (Factura 01, Boleta 03, Nota de Crédito 07, Resumen Diario RC, Com. Baja RA),
 * cálculo de digest SHA-256 y cadena QR oficial SUNAT.
 */
@Component
public class UblXmlGenerator {

    private static final ZoneId LIMA_ZONE = ZoneId.of("America/Lima");
    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter COMPACT_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    public String sunatDocTypeCode(String docType) {
        if (docType == null) return "00";
        return switch (docType) {
            case "FACTURA" -> "01";
            case "BOLETA" -> "03";
            case "NOTA_CREDITO" -> "07";
            default -> "00";
        };
    }

    public String generateXml(BillingGateway.SubmissionPayload payload) {
        String kind = payload.kind() != null ? payload.kind() : "DOCUMENT";
        return switch (kind) {
            case "DAILY_SUMMARY" -> buildDailySummaryXml(payload);
            case "VOID_COMMUNICATION" -> buildVoidCommunicationXml(payload);
            default -> buildSingleDocumentXml(payload);
        };
    }

    private String buildSingleDocumentXml(BillingGateway.SubmissionPayload payload) {
        if (payload.sales() == null || payload.sales().isEmpty()) {
            return "<EmptySubmission id=\"" + payload.submissionId() + "\"/>";
        }
        Map<String, Object> sale = payload.sales().get(0);
        String docType = str(sale.get("doc_type"), "BOLETA");
        if ("NOTA_CREDITO".equals(docType)) {
            return buildCreditNoteXml(payload, sale);
        }
        return buildInvoiceXml(payload, sale);
    }

    private String buildInvoiceXml(BillingGateway.SubmissionPayload payload, Map<String, Object> sale) {
        Long saleId = ((Number) sale.get("id")).longValue();
        String docType = str(sale.get("doc_type"), "BOLETA");
        String typeCode = sunatDocTypeCode(docType);
        String fullDoc = formatFullDocument(sale);
        LocalDate issueDate = extractDate(sale.get("created_at"), payload.referenceDate());
        List<Map<String, Object>> items = payload.saleItemsBySaleId().getOrDefault(saleId, List.of());

        BigDecimal taxable = bd(sale.get("taxable_amount"));
        BigDecimal exempt = bd(sale.get("exempt_amount"));
        BigDecimal unaffected = bd(sale.get("unaffected_amount"));
        BigDecimal igv = bd(sale.get("igv_amount"));
        BigDecimal total = bd(sale.get("total"));
        BigDecimal lineExtTotal = taxable.add(exempt).add(unaffected);

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<Invoice xmlns=\"urn:oasis:names:specification:ubl:schema:xsd:Invoice-2\"\n");
        sb.append("         xmlns:cac=\"urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2\"\n");
        sb.append("         xmlns:cbc=\"urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2\"\n");
        sb.append("         xmlns:ext=\"urn:oasis:names:specification:ubl:schema:xsd:CommonExtensionComponents-2\">\n");
        sb.append("  <ext:UBLExtensions>\n");
        sb.append("    <ext:UBLExtension><ext:ExtensionContent/></ext:UBLExtension>\n");
        sb.append("  </ext:UBLExtensions>\n");
        sb.append("  <cbc:UBLVersionID>2.1</cbc:UBLVersionID>\n");
        sb.append("  <cbc:CustomizationID>2.0</cbc:CustomizationID>\n");
        sb.append("  <cbc:ID>").append(esc(fullDoc)).append("</cbc:ID>\n");
        sb.append("  <cbc:IssueDate>").append(issueDate.format(ISO_DATE)).append("</cbc:IssueDate>\n");
        sb.append("  <cbc:InvoiceTypeCode listID=\"0101\">").append(typeCode).append("</cbc:InvoiceTypeCode>\n");
        sb.append("  <cbc:DocumentCurrencyCode>PEN</cbc:DocumentCurrencyCode>\n");
        appendSupplierParty(sb, payload.branchRuc(), payload.branchName());
        appendCustomerParty(sb, sale);
        appendTaxTotal(sb, taxable, exempt, unaffected, igv);
        sb.append("  <cac:LegalMonetaryTotal>\n");
        sb.append("    <cbc:LineExtensionAmount currencyID=\"PEN\">").append(fmt2(lineExtTotal)).append("</cbc:LineExtensionAmount>\n");
        sb.append("    <cbc:TaxInclusiveAmount currencyID=\"PEN\">").append(fmt2(total)).append("</cbc:TaxInclusiveAmount>\n");
        sb.append("    <cbc:PayableAmount currencyID=\"PEN\">").append(fmt2(total)).append("</cbc:PayableAmount>\n");
        sb.append("  </cac:LegalMonetaryTotal>\n");

        int idx = 1;
        for (Map<String, Object> item : items) {
            appendInvoiceLine(sb, idx++, item, "InvoiceLine", "InvoicedQuantity");
        }
        sb.append("</Invoice>");
        return sb.toString();
    }

    private String buildCreditNoteXml(BillingGateway.SubmissionPayload payload, Map<String, Object> sale) {
        Long saleId = ((Number) sale.get("id")).longValue();
        String fullDoc = formatFullDocument(sale);
        LocalDate issueDate = extractDate(sale.get("created_at"), payload.referenceDate());
        String refDoc = str(sale.get("reference_full_document"), "");
        String refDocType = sunatDocTypeCode(str(sale.get("reference_doc_type"), "BOLETA"));
        String reasonCode = str(sale.get("credit_note_reason"), "01");
        List<Map<String, Object>> items = payload.saleItemsBySaleId().getOrDefault(saleId, List.of());

        BigDecimal taxable = bd(sale.get("taxable_amount"));
        BigDecimal exempt = bd(sale.get("exempt_amount"));
        BigDecimal unaffected = bd(sale.get("unaffected_amount"));
        BigDecimal igv = bd(sale.get("igv_amount"));
        BigDecimal total = bd(sale.get("total"));

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<CreditNote xmlns=\"urn:oasis:names:specification:ubl:schema:xsd:CreditNote-2\"\n");
        sb.append("            xmlns:cac=\"urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2\"\n");
        sb.append("            xmlns:cbc=\"urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2\"\n");
        sb.append("            xmlns:ext=\"urn:oasis:names:specification:ubl:schema:xsd:CommonExtensionComponents-2\">\n");
        sb.append("  <ext:UBLExtensions>\n");
        sb.append("    <ext:UBLExtension><ext:ExtensionContent/></ext:UBLExtension>\n");
        sb.append("  </ext:UBLExtensions>\n");
        sb.append("  <cbc:UBLVersionID>2.1</cbc:UBLVersionID>\n");
        sb.append("  <cbc:CustomizationID>2.0</cbc:CustomizationID>\n");
        sb.append("  <cbc:ID>").append(esc(fullDoc)).append("</cbc:ID>\n");
        sb.append("  <cbc:IssueDate>").append(issueDate.format(ISO_DATE)).append("</cbc:IssueDate>\n");
        sb.append("  <cbc:DocumentCurrencyCode>PEN</cbc:DocumentCurrencyCode>\n");
        sb.append("  <cac:DiscrepancyResponse>\n");
        sb.append("    <cbc:ReferenceID>").append(esc(refDoc)).append("</cbc:ReferenceID>\n");
        sb.append("    <cbc:ResponseCode>").append(esc(reasonCode)).append("</cbc:ResponseCode>\n");
        sb.append("    <cbc:Description>Anulacion de la operacion</cbc:Description>\n");
        sb.append("  </cac:DiscrepancyResponse>\n");
        sb.append("  <cac:BillingReference>\n");
        sb.append("    <cac:InvoiceDocumentReference>\n");
        sb.append("      <cbc:ID>").append(esc(refDoc)).append("</cbc:ID>\n");
        sb.append("      <cbc:DocumentTypeCode>").append(refDocType).append("</cbc:DocumentTypeCode>\n");
        sb.append("    </cac:InvoiceDocumentReference>\n");
        sb.append("  </cac:BillingReference>\n");
        appendSupplierParty(sb, payload.branchRuc(), payload.branchName());
        appendCustomerParty(sb, sale);
        appendTaxTotal(sb, taxable, exempt, unaffected, igv);
        sb.append("  <cac:LegalMonetaryTotal>\n");
        sb.append("    <cbc:PayableAmount currencyID=\"PEN\">").append(fmt2(total)).append("</cbc:PayableAmount>\n");
        sb.append("  </cac:LegalMonetaryTotal>\n");

        int idx = 1;
        for (Map<String, Object> item : items) {
            appendInvoiceLine(sb, idx++, item, "CreditNoteLine", "CreditedQuantity");
        }
        sb.append("</CreditNote>");
        return sb.toString();
    }

    private String buildDailySummaryXml(BillingGateway.SubmissionPayload payload) {
        LocalDate refDate = payload.referenceDate() != null ? payload.referenceDate() : LocalDate.now(LIMA_ZONE);
        String summaryId = "RC-" + refDate.format(COMPACT_DATE) + "-" + String.format("%03d", payload.submissionId() % 1000);

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<SummaryDocuments xmlns=\"urn:sunat:names:specification:ubl:peru:schema:xsd:SummaryDocuments-1\"\n");
        sb.append("                  xmlns:cac=\"urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2\"\n");
        sb.append("                  xmlns:cbc=\"urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2\"\n");
        sb.append("                  xmlns:ext=\"urn:oasis:names:specification:ubl:schema:xsd:CommonExtensionComponents-2\"\n");
        sb.append("                  xmlns:sac=\"urn:sunat:names:specification:ubl:peru:schema:xsd:SunatAggregateComponents-1\">\n");
        sb.append("  <ext:UBLExtensions>\n");
        sb.append("    <ext:UBLExtension><ext:ExtensionContent/></ext:UBLExtension>\n");
        sb.append("  </ext:UBLExtensions>\n");
        sb.append("  <cbc:UBLVersionID>2.0</cbc:UBLVersionID>\n");
        sb.append("  <cbc:CustomizationID>1.1</cbc:CustomizationID>\n");
        sb.append("  <cbc:ID>").append(summaryId).append("</cbc:ID>\n");
        sb.append("  <cbc:ReferenceDate>").append(refDate.format(ISO_DATE)).append("</cbc:ReferenceDate>\n");
        sb.append("  <cbc:IssueDate>").append(LocalDate.now(LIMA_ZONE).format(ISO_DATE)).append("</cbc:IssueDate>\n");
        appendSupplierParty(sb, payload.branchRuc(), payload.branchName());

        int line = 1;
        for (Map<String, Object> sale : payload.sales()) {
            String fullDoc = formatFullDocument(sale);
            String docTypeCode = sunatDocTypeCode(str(sale.get("doc_type"), "BOLETA"));
            String custDocType = str(sale.get("customer_doc_type"), "0").trim();
            String custDocNum = str(sale.get("customer_doc_number"), "00000000");
            BigDecimal total = bd(sale.get("total"));
            BigDecimal taxable = bd(sale.get("taxable_amount"));
            BigDecimal exempt = bd(sale.get("exempt_amount"));
            BigDecimal unaffected = bd(sale.get("unaffected_amount"));
            BigDecimal igv = bd(sale.get("igv_amount"));
            String actionCode = "CREDITED".equals(sale.get("status")) || "VOIDED".equals(sale.get("status")) ? "3" : "1";

            sb.append("  <sac:SummaryDocumentsLine>\n");
            sb.append("    <cbc:LineID>").append(line++).append("</cbc:LineID>\n");
            sb.append("    <cbc:DocumentTypeCode>").append(docTypeCode).append("</cbc:DocumentTypeCode>\n");
            sb.append("    <cbc:ID>").append(esc(fullDoc)).append("</cbc:ID>\n");
            sb.append("    <cac:AccountingCustomerParty>\n");
            sb.append("      <cbc:CustomerAssignedAccountID>").append(esc(custDocNum)).append("</cbc:CustomerAssignedAccountID>\n");
            sb.append("      <cbc:AdditionalAccountID>").append(esc(custDocType)).append("</cbc:AdditionalAccountID>\n");
            sb.append("    </cac:AccountingCustomerParty>\n");
            sb.append("    <cac:Status><cbc:ConditionCode>").append(actionCode).append("</cbc:ConditionCode></cac:Status>\n");
            sb.append("    <sac:TotalAmount currencyID=\"PEN\">").append(fmt2(total)).append("</sac:TotalAmount>\n");
            sb.append("    <sac:BillingPayment>\n");
            sb.append("      <cbc:PaidAmount currencyID=\"PEN\">").append(fmt2(taxable)).append("</cbc:PaidAmount>\n");
            sb.append("      <cbc:InstructionID>01</cbc:InstructionID>\n");
            sb.append("    </sac:BillingPayment>\n");
            if (exempt.compareTo(BigDecimal.ZERO) > 0) {
                sb.append("    <sac:BillingPayment>\n");
                sb.append("      <cbc:PaidAmount currencyID=\"PEN\">").append(fmt2(exempt)).append("</cbc:PaidAmount>\n");
                sb.append("      <cbc:InstructionID>02</cbc:InstructionID>\n");
                sb.append("    </sac:BillingPayment>\n");
            }
            if (unaffected.compareTo(BigDecimal.ZERO) > 0) {
                sb.append("    <sac:BillingPayment>\n");
                sb.append("      <cbc:PaidAmount currencyID=\"PEN\">").append(fmt2(unaffected)).append("</cbc:PaidAmount>\n");
                sb.append("      <cbc:InstructionID>03</cbc:InstructionID>\n");
                sb.append("    </sac:BillingPayment>\n");
            }
            sb.append("    <cac:TaxTotal><cbc:TaxAmount currencyID=\"PEN\">").append(fmt2(igv)).append("</cbc:TaxAmount></cac:TaxTotal>\n");
            sb.append("  </sac:SummaryDocumentsLine>\n");
        }
        sb.append("</SummaryDocuments>");
        return sb.toString();
    }

    private String buildVoidCommunicationXml(BillingGateway.SubmissionPayload payload) {
        LocalDate refDate = payload.referenceDate() != null ? payload.referenceDate() : LocalDate.now(LIMA_ZONE);
        String voidId = "RA-" + refDate.format(COMPACT_DATE) + "-" + String.format("%03d", payload.submissionId() % 1000);

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<VoidedDocuments xmlns=\"urn:sunat:names:specification:ubl:peru:schema:xsd:VoidedDocuments-1\"\n");
        sb.append("                 xmlns:cac=\"urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2\"\n");
        sb.append("                 xmlns:cbc=\"urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2\"\n");
        sb.append("                 xmlns:ext=\"urn:oasis:names:specification:ubl:schema:xsd:CommonExtensionComponents-2\"\n");
        sb.append("                 xmlns:sac=\"urn:sunat:names:specification:ubl:peru:schema:xsd:SunatAggregateComponents-1\">\n");
        sb.append("  <ext:UBLExtensions>\n");
        sb.append("    <ext:UBLExtension><ext:ExtensionContent/></ext:UBLExtension>\n");
        sb.append("  </ext:UBLExtensions>\n");
        sb.append("  <cbc:UBLVersionID>2.0</cbc:UBLVersionID>\n");
        sb.append("  <cbc:CustomizationID>1.0</cbc:CustomizationID>\n");
        sb.append("  <cbc:ID>").append(voidId).append("</cbc:ID>\n");
        sb.append("  <cbc:ReferenceDate>").append(refDate.format(ISO_DATE)).append("</cbc:ReferenceDate>\n");
        sb.append("  <cbc:IssueDate>").append(LocalDate.now(LIMA_ZONE).format(ISO_DATE)).append("</cbc:IssueDate>\n");
        appendSupplierParty(sb, payload.branchRuc(), payload.branchName());

        int line = 1;
        for (Map<String, Object> sale : payload.sales()) {
            String docTypeCode = sunatDocTypeCode(str(sale.get("doc_type"), "FACTURA"));
            String series = str(sale.get("series"), "F001").trim();
            int number = sale.get("number") != null ? ((Number) sale.get("number")).intValue() : 1;

            sb.append("  <sac:VoidedDocumentsLine>\n");
            sb.append("    <cbc:LineID>").append(line++).append("</cbc:LineID>\n");
            sb.append("    <cbc:DocumentTypeCode>").append(docTypeCode).append("</cbc:DocumentTypeCode>\n");
            sb.append("    <sac:DocumentSerialID>").append(esc(series)).append("</sac:DocumentSerialID>\n");
            sb.append("    <sac:DocumentNumberID>").append(String.format("%08d", number)).append("</sac:DocumentNumberID>\n");
            sb.append("    <sac:VoidReasonDescription>Anulacion autorizada por supervisor</sac:VoidReasonDescription>\n");
            sb.append("  </sac:VoidedDocumentsLine>\n");
        }
        sb.append("</VoidedDocuments>");
        return sb.toString();
    }

    private void appendSupplierParty(StringBuilder sb, String ruc, String name) {
        sb.append("  <cac:AccountingSupplierParty>\n");
        sb.append("    <cac:Party>\n");
        sb.append("      <cac:PartyIdentification><cbc:ID schemeID=\"6\">").append(esc(str(ruc, "20600000001"))).append("</cbc:ID></cac:PartyIdentification>\n");
        sb.append("      <cac:PartyLegalEntity><cbc:RegistrationName>").append(esc(str(name, "BOTICA DEMO"))).append("</cbc:RegistrationName></cac:PartyLegalEntity>\n");
        sb.append("    </cac:Party>\n");
        sb.append("  </cac:AccountingSupplierParty>\n");
    }

    private void appendCustomerParty(StringBuilder sb, Map<String, Object> sale) {
        String custDocType = str(sale.get("customer_doc_type"), "0").trim();
        String custDocNum = str(sale.get("customer_doc_number"), "00000000");
        String custName = str(sale.get("customer_name"), "CLIENTES VARIOS");

        sb.append("  <cac:AccountingCustomerParty>\n");
        sb.append("    <cac:Party>\n");
        sb.append("      <cac:PartyIdentification><cbc:ID schemeID=\"").append(esc(custDocType)).append("\">")
                .append(esc(custDocNum)).append("</cbc:ID></cac:PartyIdentification>\n");
        sb.append("      <cac:PartyLegalEntity><cbc:RegistrationName>").append(esc(custName)).append("</cbc:RegistrationName></cac:PartyLegalEntity>\n");
        sb.append("    </cac:Party>\n");
        sb.append("  </cac:AccountingCustomerParty>\n");
    }

    private void appendTaxTotal(StringBuilder sb, BigDecimal taxable, BigDecimal exempt, BigDecimal unaffected, BigDecimal igv) {
        sb.append("  <cac:TaxTotal>\n");
        sb.append("    <cbc:TaxAmount currencyID=\"PEN\">").append(fmt2(igv)).append("</cbc:TaxAmount>\n");
        if (taxable.compareTo(BigDecimal.ZERO) > 0 || igv.compareTo(BigDecimal.ZERO) > 0) {
            sb.append("    <cac:TaxSubtotal>\n");
            sb.append("      <cbc:TaxableAmount currencyID=\"PEN\">").append(fmt2(taxable)).append("</cbc:TaxableAmount>\n");
            sb.append("      <cbc:TaxAmount currencyID=\"PEN\">").append(fmt2(igv)).append("</cbc:TaxAmount>\n");
            sb.append("      <cac:TaxCategory><cac:TaxScheme><cbc:ID>1000</cbc:ID><cbc:Name>IGV</cbc:Name></cac:TaxScheme></cac:TaxCategory>\n");
            sb.append("    </cac:TaxSubtotal>\n");
        }
        if (exempt.compareTo(BigDecimal.ZERO) > 0) {
            sb.append("    <cac:TaxSubtotal>\n");
            sb.append("      <cbc:TaxableAmount currencyID=\"PEN\">").append(fmt2(exempt)).append("</cbc:TaxableAmount>\n");
            sb.append("      <cbc:TaxAmount currencyID=\"PEN\">0.00</cbc:TaxAmount>\n");
            sb.append("      <cac:TaxCategory><cac:TaxScheme><cbc:ID>9997</cbc:ID><cbc:Name>EXO</cbc:Name></cac:TaxScheme></cac:TaxCategory>\n");
            sb.append("    </cac:TaxSubtotal>\n");
        }
        if (unaffected.compareTo(BigDecimal.ZERO) > 0) {
            sb.append("    <cac:TaxSubtotal>\n");
            sb.append("      <cbc:TaxableAmount currencyID=\"PEN\">").append(fmt2(unaffected)).append("</cbc:TaxableAmount>\n");
            sb.append("      <cbc:TaxAmount currencyID=\"PEN\">0.00</cbc:TaxAmount>\n");
            sb.append("      <cac:TaxCategory><cac:TaxScheme><cbc:ID>9998</cbc:ID><cbc:Name>INA</cbc:Name></cac:TaxScheme></cac:TaxCategory>\n");
            sb.append("    </cac:TaxSubtotal>\n");
        }
        sb.append("  </cac:TaxTotal>\n");
    }

    private void appendInvoiceLine(StringBuilder sb, int lineNum, Map<String, Object> item, String tagName, String qtyTag) {
        int qtyDisp = item.get("quantity_display") != null ? ((Number) item.get("quantity_display")).intValue() : 1;
        String unitLabel = str(item.get("unit_label"), "UND");
        String sunatUnitCode = item.get("unit_sunat_code") != null && !String.valueOf(item.get("unit_sunat_code")).isBlank()
                ? String.valueOf(item.get("unit_sunat_code")).trim()
                : ("CAJA".equalsIgnoreCase(unitLabel) ? "BX" : "NIU");
        String productName = str(item.get("product_name"), "PRODUCTO");
        String sku = str(item.get("sku"), "SKU");
        BigDecimal taxable = bd(item.get("taxable_amount"));
        BigDecimal igv = bd(item.get("igv_amount"));
        BigDecimal unitPriceIncl = bd(item.get("unit_price_incl_igv"));
        String taxTypeCode = str(item.get("tax_type_code"), "GRAVADO").trim().toUpperCase();
        String afectacionCode = item.get("sunat_afectacion_code") != null && !String.valueOf(item.get("sunat_afectacion_code")).isBlank()
                ? String.valueOf(item.get("sunat_afectacion_code")).trim()
                : ("EXONERADO".equals(taxTypeCode) ? "20" : ("INAFECTO".equals(taxTypeCode) ? "30" : "10"));
        BigDecimal taxRate = item.get("tax_rate") != null
                ? bd(item.get("tax_rate"))
                : ("GRAVADO".equals(taxTypeCode) ? new BigDecimal("18.00") : new BigDecimal("0.00"));
        String schemeId = "EXONERADO".equals(taxTypeCode) ? "9997" : ("INAFECTO".equals(taxTypeCode) ? "9998" : "1000");
        String schemeName = "EXONERADO".equals(taxTypeCode) ? "EXO" : ("INAFECTO".equals(taxTypeCode) ? "INA" : "IGV");
        BigDecimal unitValWithoutIgv = qtyDisp > 0
                ? taxable.divide(BigDecimal.valueOf(qtyDisp), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        sb.append("  <cac:").append(tagName).append(">\n");
        sb.append("    <cbc:ID>").append(lineNum).append("</cbc:ID>\n");
        sb.append("    <cbc:").append(qtyTag).append(" unitCode=\"").append(esc(sunatUnitCode)).append("\">").append(qtyDisp).append("</cbc:").append(qtyTag).append(">\n");
        sb.append("    <cbc:LineExtensionAmount currencyID=\"PEN\">").append(fmt2(taxable)).append("</cbc:LineExtensionAmount>\n");
        sb.append("    <cac:PricingReference><cac:AlternativeConditionPrice><cbc:PriceAmount currencyID=\"PEN\">")
                .append(fmt2(unitPriceIncl)).append("</cbc:PriceAmount><cbc:PriceTypeCode>01</cbc:PriceTypeCode></cac:AlternativeConditionPrice></cac:PricingReference>\n");
        sb.append("    <cac:TaxTotal>\n");
        sb.append("      <cbc:TaxAmount currencyID=\"PEN\">").append(fmt2(igv)).append("</cbc:TaxAmount>\n");
        sb.append("      <cac:TaxSubtotal>\n");
        sb.append("        <cbc:TaxableAmount currencyID=\"PEN\">").append(fmt2(taxable)).append("</cbc:TaxableAmount>\n");
        sb.append("        <cbc:TaxAmount currencyID=\"PEN\">").append(fmt2(igv)).append("</cbc:TaxAmount>\n");
        sb.append("        <cac:TaxCategory>\n");
        sb.append("          <cbc:Percent>").append(fmt2(taxRate)).append("</cbc:Percent>\n");
        sb.append("          <cbc:TaxExemptionReasonCode>").append(esc(afectacionCode)).append("</cbc:TaxExemptionReasonCode>\n");
        sb.append("          <cac:TaxScheme><cbc:ID>").append(schemeId).append("</cbc:ID><cbc:Name>").append(schemeName).append("</cbc:Name></cac:TaxScheme>\n");
        sb.append("        </cac:TaxCategory>\n");
        sb.append("      </cac:TaxSubtotal>\n");
        sb.append("    </cac:TaxTotal>\n");
        sb.append("    <cac:Item><cbc:Description>").append(esc(productName)).append("</cbc:Description><cbc:SellersItemIdentification><cbc:ID>")
                .append(esc(sku)).append("</cbc:ID></cbc:SellersItemIdentification></cac:Item>\n");
        sb.append("    <cac:Price><cbc:PriceAmount currencyID=\"PEN\">").append(fmt2(unitValWithoutIgv)).append("</cbc:PriceAmount></cac:Price>\n");
        sb.append("  </cac:").append(tagName).append(">\n");
    }

    public String computeSha256Base64(String xmlContent) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((xmlContent != null ? xmlContent : "").getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }

    /**
     * Formato oficial SUNAT para código QR en representación impresa de comprobante electrónico:
     * RUC | TIPO_DOC | SERIE | NUMERO | IGV | TOTAL | FECHA_EMISION | TIPO_DOC_CLI | NUM_DOC_CLI | HASH |
     */
    public String buildQrPayload(
            String branchRuc,
            String docType,
            String series,
            Integer number,
            BigDecimal igv,
            BigDecimal total,
            LocalDate issueDate,
            String customerDocType,
            String customerDocNumber,
            String xmlHash
    ) {
        String ruc = str(branchRuc, "20600000001").trim();
        String tipo = sunatDocTypeCode(docType);
        String ser = str(series, "B001").trim();
        String num = String.format("%08d", number != null ? number : 1);
        String igvStr = fmt2(igv);
        String totStr = fmt2(total);
        String fecStr = (issueDate != null ? issueDate : LocalDate.now(LIMA_ZONE)).format(ISO_DATE);
        String cliTipo = str(customerDocType, "0").trim();
        String cliNum = str(customerDocNumber, "00000000").trim();
        String hash = str(xmlHash, "PENDIENTE").trim();

        return String.join("|", ruc, tipo, ser, num, igvStr, totStr, fecStr, cliTipo, cliNum, hash, "");
    }

    private String formatFullDocument(Map<String, Object> sale) {
        String series = str(sale.get("series"), "B001").trim();
        int num = sale.get("number") != null ? ((Number) sale.get("number")).intValue() : 1;
        return series + "-" + String.format("%08d", num);
    }

    private LocalDate extractDate(Object createdAtObj, LocalDate fallback) {
        if (createdAtObj instanceof java.sql.Timestamp ts) {
            return ts.toInstant().atZone(LIMA_ZONE).toLocalDate();
        }
        if (createdAtObj instanceof java.time.OffsetDateTime odt) {
            return odt.atZoneSameInstant(LIMA_ZONE).toLocalDate();
        }
        if (createdAtObj instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        return fallback != null ? fallback : LocalDate.now(LIMA_ZONE);
    }

    private BigDecimal bd(Object val) {
        if (val instanceof BigDecimal b) return b.setScale(2, RoundingMode.HALF_UP);
        if (val instanceof Number n) return BigDecimal.valueOf(n.doubleValue()).setScale(2, RoundingMode.HALF_UP);
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private String fmt2(BigDecimal val) {
        return (val != null ? val : BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private String str(Object val, String fallback) {
        return val != null ? String.valueOf(val) : fallback;
    }

    private String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
