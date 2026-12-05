package pe.farmacia.erp.modules.billing;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import pe.farmacia.erp.common.SecretCryptoService;

import javax.xml.XMLConstants;
import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMValidateContext;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class SunatCryptoAndSignerTest {

    static {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    @Test
    void secretCryptoServiceEncryptsAndDecryptsStringsAndBytes() {
        SecretCryptoService crypto = new SecretCryptoService("TestMasterKeyForAes256GcmVerification2026!");
        String secret = "ClaveSolSecreta#2026";
        String enc1 = crypto.encryptString(secret);
        String enc2 = crypto.encryptString(secret);

        assertNotEquals(secret, enc1);
        assertNotEquals(enc1, enc2, "Random 12-byte IV should produce distinct ciphertexts");
        assertEquals(secret, crypto.decryptString(enc1));
        assertEquals(secret, crypto.decryptString(enc2));
    }

    @Test
    void xmlDigitalSignerInspectsPkcs12AndSignsValidEnvelopedXmlSignature() throws Exception {
        byte[] p12Bytes = generateTestPkcs12("CertPass123!");
        XmlDigitalSigner signer = new XmlDigitalSigner();

        XmlDigitalSigner.CertificateMetadata meta = signer.inspectPkcs12(p12Bytes, "CertPass123!");
        assertTrue(meta.subject().contains("SOSFAR BOTICA TEST"));
        assertEquals(64, meta.thumbprintSha256().length());

        UblXmlGenerator xmlGenerator = new UblXmlGenerator();
        Map<String, Object> sale = Map.ofEntries(
                Map.entry("id", 55L),
                Map.entry("doc_type", "FACTURA"),
                Map.entry("series", "F001"),
                Map.entry("number", 99),
                Map.entry("taxable_amount", new BigDecimal("50.00")),
                Map.entry("exempt_amount", BigDecimal.ZERO),
                Map.entry("unaffected_amount", BigDecimal.ZERO),
                Map.entry("igv_amount", new BigDecimal("9.00")),
                Map.entry("total", new BigDecimal("59.00")),
                Map.entry("status", "CONFIRMED"),
                Map.entry("customer_doc_type", "6"),
                Map.entry("customer_doc_number", "20555555551"),
                Map.entry("customer_name", "EMPRESA CLIENTE S.A.C.")
        );
        String unsignedXml = xmlGenerator.generateXml(new BillingGateway.SubmissionPayload(
                55L, "DOCUMENT", LocalDate.of(2026, 12, 4), "20600000001-01-F001-00000099.xml",
                "20600000001", "BOTICA SOSFAR", List.of(sale), Map.of(55L, List.of())
        ));

        String signedXml = signer.signUblXml(unsignedXml, p12Bytes, "CertPass123!");
        assertTrue(signedXml.contains("SignatureValue"));
        assertTrue(signedXml.contains("X509Certificate"));

        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        Document doc = dbf.newDocumentBuilder().parse(new ByteArrayInputStream(signedXml.getBytes(StandardCharsets.UTF_8)));

        NodeList sigNodes = doc.getElementsByTagNameNS(XMLSignature.XMLNS, "Signature");
        assertEquals(1, sigNodes.getLength());

        XmlDigitalSigner.KeyMaterial keyMaterial = signer.loadKeyMaterial(p12Bytes, "CertPass123!");
        DOMValidateContext valContext = new DOMValidateContext(keyMaterial.certificate().getPublicKey(), sigNodes.item(0));
        XMLSignatureFactory fac = XMLSignatureFactory.getInstance("DOM");
        XMLSignature signature = fac.unmarshalXMLSignature(valContext);
        assertTrue(signature.validate(valContext), "La firma XMLDSig enveloped debe validar criptográficamente");
    }

    public static byte[] generateTestPkcs12(String password) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair kp = kpg.generateKeyPair();

        Instant now = Instant.now();
        X500Name dn = new X500Name("CN=SOSFAR BOTICA TEST, O=BOTICA SOSFAR SAC, C=PE");
        JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
                dn,
                BigInteger.valueOf(System.currentTimeMillis()),
                Date.from(now.minus(1, ChronoUnit.DAYS)),
                Date.from(now.plus(365, ChronoUnit.DAYS)),
                dn,
                kp.getPublic()
        );
        ContentSigner contentSigner = new JcaContentSignerBuilder("SHA256WithRSA")
                .setProvider("BC")
                .build(kp.getPrivate());
        X509Certificate cert = new JcaX509CertificateConverter()
                .setProvider("BC")
                .getCertificate(builder.build(contentSigner));

        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        ks.setKeyEntry("sunat-test", kp.getPrivate(), password.toCharArray(), new Certificate[]{cert});
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ks.store(baos, password.toCharArray());
        return baos.toByteArray();
    }
}
