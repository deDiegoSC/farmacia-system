package pe.farmacia.erp.modules.billing;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import pe.farmacia.erp.common.BusinessException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Conector SOAP SUNAT/OSE real para ambientes Beta y Producción.
 * Firma el XML UBL 2.1 con XMLDSig (certificado PKCS#12), comprime en ZIP
 * y transmite mediante sendBill / sendSummary con cabecera WS-Security UsernameToken.
 */
@Component
public class RealSunatSoapBillingGateway implements BillingGateway {

    private final SunatConfigService configService;
    private final UblXmlGenerator xmlGenerator;
    private final XmlDigitalSigner xmlSigner;
    private final HttpClient httpClient;

    public RealSunatSoapBillingGateway(
            SunatConfigService configService,
            UblXmlGenerator xmlGenerator,
            XmlDigitalSigner xmlSigner
    ) {
        this.configService = configService;
        this.xmlGenerator = xmlGenerator;
        this.xmlSigner = xmlSigner;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public SubmissionResult sendSubmission(SubmissionPayload payload) {
        SunatConfigService.RuntimeSunatSettings settings = configService.loadRuntimeSettings(
                payload.submissionId(), payload.branchRuc()
        );
        if (settings.solUser() == null || settings.solUser().isBlank() || settings.solPassword() == null) {
            throw new BusinessException("Credenciales SOL incompletas para envío real SUNAT/OSE.");
        }
        if (settings.certBytes() == null) {
            throw new BusinessException("No hay certificado digital PKCS#12 configurado para firmar el comprobante.");
        }

        String unsignedXml = xmlGenerator.generateXml(payload);
        String signedXml = xmlSigner.signUblXml(unsignedXml, settings.certBytes(), settings.certPassword());
        String xmlHash = xmlGenerator.computeSha256Base64(signedXml);

        String baseFilename = payload.xmlFilename().replaceFirst("\\.xml$", "");
        String zipFilename = baseFilename + ".zip";
        byte[] zipBytes = zipXml(payload.xmlFilename(), signedXml);
        String contentBase64 = Base64.getEncoder().encodeToString(zipBytes);

        boolean isSummaryOrVoid = "DAILY_SUMMARY".equals(payload.kind()) || "VOID_COMMUNICATION".equals(payload.kind());
        String soapEnvelope = buildSoapEnvelope(
                payload.branchRuc(),
                settings.solUser(),
                settings.solPassword(),
                zipFilename,
                contentBase64,
                isSummaryOrVoid
        );

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(settings.endpointUrl()))
                    .timeout(Duration.ofSeconds(25))
                    .header("Content-Type", "text/xml; charset=utf-8")
                    .header("SOAPAction", isSummaryOrVoid ? "urn:sendSummary" : "urn:sendBill")
                    .POST(HttpRequest.BodyPublishers.ofString(soapEnvelope, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return parseSoapResponse(response.statusCode(), response.body(), isSummaryOrVoid, xmlHash, signedXml);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            return new SubmissionResult(
                    "OBSERVED",
                    null,
                    "NET-ERR",
                    "Error de comunicación con SUNAT/OSE (" + settings.billingMode() + "): " + ex.getMessage(),
                    xmlHash,
                    signedXml
            );
        }
    }

    private SubmissionResult parseSoapResponse(int statusCode, String soapBody, boolean isSummaryOrVoid, String xmlHash, String signedXml) {
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(true);
            dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document doc = dbf.newDocumentBuilder().parse(new ByteArrayInputStream(soapBody.getBytes(StandardCharsets.UTF_8)));

            String faultCode = firstTagText(doc, "faultcode");
            String faultString = firstTagText(doc, "faultstring");
            if (faultCode != null || faultString != null || statusCode >= 500) {
                return new SubmissionResult(
                        "REJECTED",
                        null,
                        faultCode != null ? faultCode : String.valueOf(statusCode),
                        faultString != null ? faultString : "Error SOAP HTTP " + statusCode,
                        xmlHash,
                        signedXml
                );
            }

            if (isSummaryOrVoid) {
                String ticket = firstTagText(doc, "ticket");
                return new SubmissionResult(
                        "SENT",
                        ticket,
                        "0",
                        "Resumen/Baja recibido por SUNAT con ticket " + ticket,
                        xmlHash,
                        signedXml
                );
            }

            String appRespBase64 = firstTagText(doc, "applicationResponse");
            if (appRespBase64 == null || appRespBase64.isBlank()) {
                return new SubmissionResult(
                        "OBSERVED",
                        null,
                        String.valueOf(statusCode),
                        "Respuesta SOAP recibida sin nodo applicationResponse.",
                        xmlHash,
                        signedXml
                );
            }

            byte[] cdrZipBytes = Base64.getDecoder().decode(appRespBase64.replaceAll("\\s+", ""));
            String cdrXml = unzipFirstXml(cdrZipBytes);
            Document cdrDoc = dbf.newDocumentBuilder().parse(new ByteArrayInputStream(cdrXml.getBytes(StandardCharsets.UTF_8)));
            String respCode = firstTagText(cdrDoc, "ResponseCode");
            String respDesc = firstTagText(cdrDoc, "Description");
            String status = "0".equals(respCode) ? "ACCEPTED" : "OBSERVED";
            return new SubmissionResult(
                    status,
                    null,
                    respCode != null ? respCode : "0",
                    respDesc != null ? respDesc : "CDR recibido de SUNAT/OSE",
                    xmlHash,
                    signedXml
            );
        } catch (Exception ex) {
            return new SubmissionResult(
                    "OBSERVED",
                    null,
                    String.valueOf(statusCode),
                    "No se pudo interpretar la respuesta XML/CDR de SUNAT: " + ex.getMessage(),
                    xmlHash,
                    signedXml
            );
        }
    }

    private byte[] zipXml(String entryName, String xmlContent) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(xmlContent.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.finish();
            return baos.toByteArray();
        } catch (Exception e) {
            throw new BusinessException("No se pudo comprimir el XML UBL en formato ZIP.");
        }
    }

    private String unzipFirstXml(byte[] zipBytes) throws Exception {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!entry.isDirectory() && entry.getName().toLowerCase().endsWith(".xml")) {
                    return new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new BusinessException("El archivo CDR ZIP devuelto no contiene ningún XML.");
    }

    private String buildSoapEnvelope(
            String branchRuc,
            String solUser,
            String solPassword,
            String zipFilename,
            String contentBase64,
            boolean isSummaryOrVoid
    ) {
        String rucPrefix = branchRuc != null ? branchRuc.trim() : "";
        String fullSolUser = solUser.startsWith(rucPrefix) ? solUser : (rucPrefix + solUser);
        String operation = isSummaryOrVoid ? "sendSummary" : "sendBill";

        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/"
                                  xmlns:ser="http://service.sunat.gob.pe"
                                  xmlns:wsse="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd">
                  <soapenv:Header>
                    <wsse:Security>
                      <wsse:UsernameToken>
                        <wsse:Username>%s</wsse:Username>
                        <wsse:Password>%s</wsse:Password>
                      </wsse:UsernameToken>
                    </wsse:Security>
                  </soapenv:Header>
                  <soapenv:Body>
                    <ser:%s>
                      <fileName>%s</fileName>
                      <contentFile>%s</contentFile>
                    </ser:%s>
                  </soapenv:Body>
                </soapenv:Envelope>
                """.formatted(
                escapeXml(fullSolUser),
                escapeXml(solPassword),
                operation,
                escapeXml(zipFilename),
                contentBase64,
                operation
        );
    }

    private String firstTagText(Document doc, String localName) {
        NodeList nodes = doc.getElementsByTagNameNS("*", localName);
        if (nodes.getLength() == 0) {
            nodes = doc.getElementsByTagName(localName);
        }
        return nodes.getLength() > 0 ? nodes.item(0).getTextContent() : null;
    }

    private String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
