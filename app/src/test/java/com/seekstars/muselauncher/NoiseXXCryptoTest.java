package com.seekstars.muselauncher;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class NoiseXXCryptoTest {

    private static byte[] hex(String s) {
        int len = s.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) Integer.parseInt(s.substring(i, i + 2), 16);
        }
        return out;
    }

    private static String toHex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte v : b) sb.append(String.format("%02x", v & 0xFF));
        return sb.toString();
    }

    @Test
    public void rfc7748X25519TestVectors() throws Exception {
        // RFC 7748 §5.2 Vector 1
        byte[] s1 = hex("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4");
        byte[] u1 = hex("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c");
        byte[] expected1 = hex("c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552");
        assertArrayEquals(expected1, NoiseXXCrypto.x25519Raw(s1, u1));

        // RFC 7748 §5.2 Vector 2
        byte[] s2 = hex("4b66e9d4d1b4673c5ad22691957d6af5c11b6421e0ea01d42ca4169e7918ba0d");
        byte[] u2 = hex("e5210f12786811d3f4b7959d0538ae2c31dbe7106fc03c3efc4cd549c715a493");
        byte[] expected2 = hex("95cbde9476e8907d7aade45cb4b873f88b595a68799fa152e6f8f7647aac7957");
        assertArrayEquals(expected2, NoiseXXCrypto.x25519Raw(s2, u2));

        // RFC 7748 §6.1 Alice-Bob DH
        byte[] alicePriv = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a");
        byte[] alicePubExpected = hex("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a");
        byte[] bobPriv = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb");
        byte[] bobPubExpected = hex("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f");
        byte[] sharedExpected = hex("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742");

        NoiseXXCrypto.KeyPair alice = NoiseXXCrypto.keyPairFromPrivate(alicePriv);
        NoiseXXCrypto.KeyPair bob = NoiseXXCrypto.keyPairFromPrivate(bobPriv);
        assertArrayEquals(alicePubExpected, alice.publicKey);
        assertArrayEquals(bobPubExpected, bob.publicKey);
        assertArrayEquals(sharedExpected, NoiseXXCrypto.dh(alice.privateKey, bob.publicKey));
        assertArrayEquals(sharedExpected, NoiseXXCrypto.dh(bob.privateKey, alice.publicKey));
    }

    @Test
    public void rejectsLowOrderX25519PublicKeys() {
        NoiseXXCrypto.KeyPair kp = NoiseXXCrypto.generateKeyPair();
        byte[] allZero = new byte[32];
        assertThrows(GeneralSecurityException.class, () -> NoiseXXCrypto.dh(kp.privateKey, allZero));
    }

    @Test
    public void noiseXXMatchesIndependentCryptographyReferenceVector() throws Exception {
        byte[] initS = hex("e61ef9919cde45dd5f82166404bd08e38bceb5dfdfded0a34c8df7ed542214d1");
        byte[] initE = hex("893e28b9dc6ca8d611ab664754b8ceb7bac5117349a4439a6b0569da977c464a");
        byte[] respS = hex("4a3acbfdb163dec651dfa3194dece676d437029c62a408b4c5ea9114246e4893");
        byte[] respE = hex("bbdb4cdbd309f1a1f2e1456967fe288cadd6f712d65dc7b7793d5e63da6b375b");
        byte[] prologue = hex("4a6f686e2047616c74");

        NoiseXXCrypto.Handshake init = NoiseXXCrypto.Handshake.initiator(
                prologue, NoiseXXCrypto.keyPairFromPrivate(initS), NoiseXXCrypto.keyPairFromPrivate(initE));
        NoiseXXCrypto.Handshake resp = NoiseXXCrypto.Handshake.responder(
                prologue, NoiseXXCrypto.keyPairFromPrivate(respS), NoiseXXCrypto.keyPairFromPrivate(respE));

        byte[] msg1 = init.writeMessage("hello-1".getBytes(StandardCharsets.UTF_8));
        assertEquals(
                "ca35def5ae56cec33dc2036731ab14896bc4c75dbb07a61f879f8e3afa4c794468656c6c6f2d31",
                toHex(msg1));
        assertEquals("hello-1", new String(resp.readMessage(msg1), StandardCharsets.UTF_8));

        byte[] msg2 = resp.writeMessage("hello-2".getBytes(StandardCharsets.UTF_8));
        assertEquals(
                "95ebc60d2b1fa672c1f46a8aa265ef51bfe38e7ccb39ec5be34069f144808843757117acceb05bd7a45733bc22015c97a9d0cbaf41b80446d5988ff5127235d7695643d5829412a1bff57ba1f2a2eecc65c0001c85f3819878a5e75f3274e1a974984768e3b674",
                toHex(msg2));
        assertEquals("hello-2", new String(init.readMessage(msg2), StandardCharsets.UTF_8));

        byte[] msg3 = init.writeMessage("hello-3".getBytes(StandardCharsets.UTF_8));
        assertEquals(
                "c90f1cf77eba4e50edb038991565e36c9758943a989229b6051244dc4fbecb69562c2a8e885e23041ec3343a759536bae5217ea38fc1e72bcb6db20e5332ede0ccafe971f5e304",
                toHex(msg3));
        assertEquals("hello-3", new String(resp.readMessage(msg3), StandardCharsets.UTF_8));

        assertTrue(init.isFinished());
        assertTrue(resp.isFinished());

        NoiseXXCrypto.Transport tInit = init.split();
        NoiseXXCrypto.Transport tResp = resp.split();
        assertEquals(
                "50a92422bc8615a9d1707c2bad32b7950add1d37b4ce13fc0842b3e3960a5a57",
                toHex(tInit.handshakeHash));
        assertArrayEquals(tInit.handshakeHash, tResp.handshakeHash);

        byte[] ctI2R = tInit.encrypt("transport-from-initiator".getBytes(StandardCharsets.UTF_8));
        assertEquals("1b1c010712edeedd2e8b99cdfb3e051db5e98329f7cbcb3f4a16b53bdde00f2bcabf4bf93417cf75", toHex(ctI2R));
        assertEquals("transport-from-initiator", new String(tResp.decrypt(ctI2R), StandardCharsets.UTF_8));

        byte[] ctR2I = tResp.encrypt("transport-from-responder".getBytes(StandardCharsets.UTF_8));
        assertEquals("8b2cb47d39f73498759fc8f1e166d8a198e10549f1286159d30a952c756de9837a3db5ac6b63ee7f", toHex(ctR2I));
        assertEquals("transport-from-responder", new String(tInit.decrypt(ctR2I), StandardCharsets.UTF_8));
    }

    @Test
    public void tamperedCiphertextFailsWithoutAdvancingNonce() throws Exception {
        NoiseXXCrypto.Handshake init = NoiseXXCrypto.Handshake.initiator(NoiseXXCrypto.generateKeyPair());
        NoiseXXCrypto.Handshake resp = NoiseXXCrypto.Handshake.responder(
                new byte[0], NoiseXXCrypto.generateKeyPair(), null);
        resp.readMessage(init.writeMessage(new byte[0]));
        init.readMessage(resp.writeMessage(new byte[0]));
        resp.readMessage(init.writeMessage(new byte[0]));
        NoiseXXCrypto.Transport tInit = init.split();
        NoiseXXCrypto.Transport tResp = resp.split();

        byte[] good = tInit.encrypt("frame-0".getBytes(StandardCharsets.UTF_8));
        byte[] tampered = Arrays.copyOf(good, good.length);
        tampered[0] ^= 0x01;
        assertThrows(GeneralSecurityException.class, () -> tResp.decrypt(tampered));
        // Failed decrypt must not increment nonce, so the valid frame still decrypts cleanly.
        assertEquals("frame-0", new String(tResp.decrypt(good), StandardCharsets.UTF_8));

        byte[] second = tInit.encrypt("frame-1".getBytes(StandardCharsets.UTF_8));
        assertEquals("frame-1", new String(tResp.decrypt(second), StandardCharsets.UTF_8));
    }
}
