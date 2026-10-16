import org.bouncycastle.asn1.pkcs.PrivateKeyInfo;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x500.X500NameBuilder;
import org.bouncycastle.asn1.x500.style.BCStyle;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.openssl.PEMKeyPair;
import org.bouncycastle.openssl.PEMParser;
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter;
import org.bouncycastle.openssl.jcajce.JcaPEMWriter;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.FileReader;
import java.io.IOException;
import java.io.StringWriter;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.util.Date;

/// Генерирует пару ключей RSA и сертификат X.509, подписанный ключом CA.
/// Метод generate потокобезопасен. Всё изменяемое создаётся внутри вызова,
/// а общие поля (caKey, issuer, keySize) только читаются.
public class CertGenerator {
    private final PrivateKey caKey;
    private final X500Name issuer;
    private final int keySize;

    public CertGenerator(String caKeyPath, String issuerName, int keySize) throws IOException {
        this.caKey = loadPrivateKey(caKeyPath);
        this.issuer = new X500Name(issuerName);
        this.keySize = keySize;
    }

    /// Читает приватный ключ CA из PEM-файла (оба формата OpenSSL)
    private static PrivateKey loadPrivateKey(String path) throws IOException {
        try (PEMParser parser = new PEMParser(new FileReader(path))) {
            Object obj = parser.readObject();
            JcaPEMKeyConverter conv = new JcaPEMKeyConverter();
            if (obj instanceof PEMKeyPair pair) {//"BEGIN RSA PRIVATE KEY"
                return conv.getKeyPair(pair).getPrivate();
            }
            else if (obj instanceof PrivateKeyInfo info) {//"BEGIN PRIVATE KEY"
                return conv.getPrivateKey(info);
            }
            throw new IOException("Не понимаю формат ключа в " + path + ": " + obj);
        }
    }

    /// Возвращает ответ клиенту: приватный ключ в PEM, за ним сертификат в PEM
    public byte[] generate(String name) throws Exception {
        /// Пара ключей
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(keySize);
        KeyPair kp = kpg.generateKeyPair();

        /// Данные сертификата. Subject через билдер, а не "CN=" + name,
        /// чтобы имя с запятыми или '=' не превратилось в несколько полей
        X500Name subject = new X500NameBuilder(BCStyle.INSTANCE)
                .addRDN(BCStyle.CN, name)
                .build();
        BigInteger serial = new BigInteger(64, new SecureRandom());
        Date notBefore = new Date();
        Date notAfter = new Date(notBefore.getTime() + 365L * 24 * 60 * 60 * 1000);

        X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
                issuer, serial, notBefore, notAfter, subject, kp.getPublic());

        /// Подпись ключом CA
        ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA").build(caKey);
        X509CertificateHolder cert = builder.build(signer);

        /// Упаковка в PEM
        StringWriter sw = new StringWriter();
        try (JcaPEMWriter pw = new JcaPEMWriter(sw)) {
            pw.writeObject(kp.getPrivate());
            pw.writeObject(cert);
        }
        return sw.toString().getBytes(StandardCharsets.US_ASCII);
    }
}