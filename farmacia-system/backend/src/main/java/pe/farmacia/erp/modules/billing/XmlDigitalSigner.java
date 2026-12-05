package pe.farmacia.erp.modules.billing;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import pe.farmacia.erp.common.BusinessException;

import javax.xml.XMLConstants;
import javax.xml.crypto.dsig.CanonicalizationMethod;
import javax.xml.crypto.dsig.DigestMethod;
import javax.xml.crypto.dsig.Reference;
import javax.xml.crypto.dsig.SignatureMethod;
import javax.xml.crypto.dsig.SignedInfo;
import javax.xml.crypto.dsig.Transform;
import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMSignContext;
import javax.xml.crypto.dsig.keyinfo.KeyInfo;
import javax.xml.crypto.dsig.keyinfo.KeyInfoFactory;
import javax.xml.crypto.dsig.keyinfo.X509Data;
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec;
import javax.xml.crypto.dsig.spec.TransformParameterSpec;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.List;

/**
 * Validador de certificados PKCS#12 (.p12 / .pfx) y firmador XMLDSig enveloped RSA-SHA256
 * sobre el nodo <ext:ExtensionContent/> exigido por SUNAT UBL 2.1.
 */
@Component
public class XmlDigitalSigner {

    private static final String EXT_NS = "urn:oasis:names:specification:ubl:schema:xsd:CommonExtensionComponents-2";

    public record CertificateMetadata(
            String subject,
            String serialNumber,
            OffsetDateTime validFrom,
            OffsetDateTime validTo,
            String thumbprintSha256
    ) {}

    public record KeyMaterial(
            PrivateKey privateKey,
            X509Certificate certificate,
            CertificateMetadata metadata
    ) {}

    public CertificateMetadata inspectPkcs12(byte[] p12Bytes, String password) {
        return loadKeyMaterial(p12Bytes, password).metadata();
    }

    public String signUblXml(String unsignedXml, byte[] p12Bytes, String password) {
        if (unsignedXml == null || unsignedXml.isBlank()) {
            throw new BusinessException("El XML UBL a firmar está vacío.");
        }
        KeyMaterial material = loadKeyMaterial(p12Bytes, password);
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(true);
            dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);

            Document doc = dbf.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(unsignedXml.getBytes(StandardCharsets.UTF_8)));

            NodeList extNodes = doc.getElementsByTagNameNS(EXT_NS, "ExtensionContent");
            if (extNodes.getLength() == 0) {
                throw new BusinessException("El XML UBL no contiene <ext:ExtensionContent/> para alojar la firma.");
            }
            Node extensionContent = extNodes.item(0);

            XMLSignatureFactory fac = XMLSignatureFactory.getInstance("DOM");
            Reference ref = fac.newReference(
                    "",
                    fac.newDigestMethod(DigestMethod.SHA256, null),
                    Collections.singletonList(fac.newTransform(Transform.ENVELOPED, (TransformParameterSpec) null)),
                    null,
                    null
            );

            SignedInfo signedInfo = fac.newSignedInfo(
                    fac.newCanonicalizationMethod(CanonicalizationMethod.EXCLUSIVE, (C14NMethodParameterSpec) null),
                    fac.newSignatureMethod("http://www.w3.org/2001/04/xmldsig-more#rsa-sha256", null),
                    Collections.singletonList(ref)
            );

            KeyInfoFactory kif = fac.getKeyInfoFactory();
            X509Data x509Data = kif.newX509Data(List.of(material.certificate()));
            KeyInfo keyInfo = kif.newKeyInfo(Collections.singletonList(x509Data));

            DOMSignContext dsc = new DOMSignContext(material.privateKey(), extensionContent);
            dsc.setDefaultNamespacePrefix("ds");

            XMLSignature signature = fac.newXMLSignature(signedInfo, keyInfo, null, "SignatureSP", null);
            signature.sign(dsc);

            TransformerFactory tf = TransformerFactory.newInstance();
            tf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            Transformer transformer = tf.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no");

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            transformer.transform(new DOMSource(doc), new StreamResult(out));
            return out.toString(StandardCharsets.UTF_8);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException("Error al firmar digitalmente el comprobante UBL: " + ex.getMessage());
        }
    }

    public KeyMaterial loadKeyMaterial(byte[] p12Bytes, String password) {
        if (p12Bytes == null || p12Bytes.length == 0) {
            throw new BusinessException("No hay archivo de certificado PKCS#12 (.p12 / .pfx) disponible.");
        }
        char[] pwdChars = password != null ? password.toCharArray() : new char[0];
        try {
            KeyStore ks = KeyStore.getInstance("PKCS12");
            ks.load(new ByteArrayInputStream(p12Bytes), pwdChars);
            Enumeration<String> aliases = ks.aliases();
            while (aliases.hasMoreElements()) {
                String alias = aliases.nextElement();
                if (ks.isKeyEntry(alias)) {
                    PrivateKey key = (PrivateKey) ks.getKey(alias, pwdChars);
                    X509Certificate cert = (X509Certificate) ks.getCertificate(alias);
                    if (key != null && cert != null) {
                        byte[] derDigest = MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
                        CertificateMetadata meta = new CertificateMetadata(
                                cert.getSubjectX500Principal().getName(),
                                cert.getSerialNumber().toString(16).toUpperCase(),
                                cert.getNotBefore().toInstant().atOffset(ZoneOffset.UTC),
                                cert.getNotAfter().toInstant().atOffset(ZoneOffset.UTC),
                                HexFormat.of().formatHex(derDigest).toUpperCase()
                        );
                        return new KeyMaterial(key, cert, meta);
                    }
                }
            }
            throw new BusinessException("El archivo PKCS#12 no contiene ninguna llave privada con certificado X.509.");
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException("No se pudo abrir el certificado PKCS#12 (contraseña incorrecta o archivo inválido).");
        }
    }
}
