package io.github.muntashirakon.adb;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

import static org.junit.Assert.*;

public class PairingAuthCtxTest {
    @Test
    public void hkdfSha256MatchesRfc5869EmptySaltVector() throws GeneralSecurityException {
        // RFC 5869 Appendix A.3 (SHA-256, zero-length salt & info)
        byte[] ikm = new byte[22];
        java.util.Arrays.fill(ikm, (byte) 0x0b);
        byte[] out = new byte[16];
        PairingAuthCtx.hkdfSha256Expand(ikm, new byte[0], out);
        // Expected first 16 bytes of OKM from RFC 5869 A.3: 8da4e775a563c18f715f802a063c5a31
        byte[] expected = new byte[]{
                (byte) 0x8d, (byte) 0xa4, (byte) 0xe7, 0x75,
                (byte) 0xa5, 0x63, (byte) 0xc1, (byte) 0x8f,
                0x71, 0x5f, (byte) 0x80, 0x2a,
                0x06, 0x3c, 0x5a, 0x31
        };
        assertArrayEquals(expected, out);
    }

    @Test
    public void aliceAndBobExchangeAndEncryptDecrypt() {
        byte[] password = "123456".getBytes(StandardCharsets.UTF_8);
        PairingAuthCtx alice = PairingAuthCtx.createAlice(password);
        PairingAuthCtx bob = PairingAuthCtx.createBob(password);
        assertNotNull(alice);
        assertNotNull(bob);
        try {
            assertTrue(alice.initCipher(bob.getMsg()));
            assertTrue(bob.initCipher(alice.getMsg()));

            byte[] payload = "adb-peer-info-payload".getBytes(StandardCharsets.UTF_8);
            byte[] encrypted = alice.encrypt(payload);
            assertNotNull(encrypted);
            assertEquals(payload.length + 16, encrypted.length);

            byte[] decrypted = bob.decrypt(encrypted);
            assertArrayEquals(payload, decrypted);

            // Tampered ciphertext must fail authentication and return null.
            encrypted[encrypted.length - 1] ^= 0x01;
            assertNull(bob.decrypt(encrypted));
        } finally {
            alice.destroy();
            bob.destroy();
        }
    }
}
