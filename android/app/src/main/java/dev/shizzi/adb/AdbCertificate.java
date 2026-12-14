package dev.shizzi.adb;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Pure-JCA self-signed X.509 v3 certificate generator without BouncyCastle. */
public final class AdbCertificate {
    // AlgorithmIdentifier: SEQUENCE { OID 1.2.840.113549.1.1.11 (sha256WithRSAEncryption), NULL }
    private static final byte[] SHA256_WITH_RSA_ALG_ID = new byte[]{
            0x30, 0x0d,
            0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x0b,
            0x05, 0x00,
    };
    // [0] EXPLICIT INTEGER 2 (X.509 v3)
    private static final byte[] VERSION_V3 = new byte[]{(byte) 0xa0, 0x03, 0x02, 0x01, 0x02};
    // OID 2.5.4.3 (id-at-commonName)
    private static final byte[] OID_COMMON_NAME = new byte[]{0x06, 0x03, 0x55, 0x04, 0x03};

    private AdbCertificate() {}

    public static X509Certificate create(KeyPair pair, long now)
            throws GeneralSecurityException, IOException {
        byte[] serial = der(0x02, new BigInteger(128, new SecureRandom()).setBit(0).toByteArray());
        byte[] subject = derCommonName("VPNShare ADB");
        byte[] validity = der(0x30, concat(
                derTime(now - 86_400_000L),
                derTime(now + 30L * 365 * 86_400_000L)));
        byte[] tbs = der(0x30, concat(
                VERSION_V3,
                serial,
                SHA256_WITH_RSA_ALG_ID,
                subject,
                validity,
                subject,
                pair.getPublic().getEncoded()));

        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(tbs);
        byte[] signature = signer.sign();

        byte[] encoded = der(0x30, concat(tbs, SHA256_WITH_RSA_ALG_ID, derBitString(signature)));
        X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(encoded));
        certificate.verify(pair.getPublic());
        return certificate;
    }

    private static byte[] derCommonName(String cn) {
        byte[] atv = der(0x30, concat(OID_COMMON_NAME, der(0x0c, cn.getBytes(StandardCharsets.UTF_8))));
        return der(0x30, der(0x31, atv));
    }

    private static byte[] derTime(long epochMillis) {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        Calendar cal = Calendar.getInstance(utc, Locale.US);
        cal.setTimeInMillis(epochMillis);
        int year = cal.get(Calendar.YEAR);
        // RFC 5280 §4.1.2.5: 1950..2049 must use UTCTime; >=2050 must use GeneralizedTime.
        boolean useUtc = year >= 1950 && year <= 2049;
        SimpleDateFormat fmt = new SimpleDateFormat(useUtc ? "yyMMddHHmmss'Z'" : "yyyyMMddHHmmss'Z'", Locale.US);
        fmt.setTimeZone(utc);
        return der(useUtc ? 0x17 : 0x18, fmt.format(new Date(epochMillis)).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] derBitString(byte[] bytes) {
        byte[] body = new byte[bytes.length + 1];
        body[0] = 0x00; // unused bits
        System.arraycopy(bytes, 0, body, 1, bytes.length);
        return der(0x03, body);
    }

    private static byte[] der(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(content.length + 6);
        out.write(tag);
        writeLength(out, content.length);
        out.write(content, 0, content.length);
        return out.toByteArray();
    }

    private static void writeLength(ByteArrayOutputStream out, int length) {
        if (length < 0x80) {
            out.write(length);
        } else if (length < 0x100) {
            out.write(0x81);
            out.write(length);
        } else if (length < 0x10000) {
            out.write(0x82);
            out.write((length >>> 8) & 0xff);
            out.write(length & 0xff);
        } else {
            out.write(0x83);
            out.write((length >>> 16) & 0xff);
            out.write((length >>> 8) & 0xff);
            out.write(length & 0xff);
        }
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] p : parts) total += p.length;
        byte[] out = new byte[total];
        int offset = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, offset, p.length);
            offset += p.length;
        }
        return out;
    }
}
