package com.seekstars.muselauncher;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure-Java RFC 7748 X25519 + Noise Protocol Framework (Rev 34) {@code Noise_XX_25519_AESGCM_SHA256}.
 * Compatible with Android API 29+ (where JCA X25519 is absent) and Muse's {@code /v1/noise} gateway.
 */
final class NoiseXXCrypto {
    static final String PROTOCOL_NAME = "Noise_XX_25519_AESGCM_SHA256";
    static final int DH_LEN = 32;
    static final int TAG_LEN = 16;

    private static final byte[] EMPTY = new byte[0];
    private static final byte[] BASEPOINT = new byte[32];
    private static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    private static final BigInteger P_MINUS_2 = P.subtract(BigInteger.TWO);
    private static final BigInteger A24 = BigInteger.valueOf(121665);
    private static final SecureRandom RANDOM = new SecureRandom();

    static {
        BASEPOINT[0] = 9;
    }

    private NoiseXXCrypto() {}

    static final class KeyPair {
        final byte[] privateKey;
        final byte[] publicKey;

        KeyPair(byte[] privateKey, byte[] publicKey) {
            this.privateKey = privateKey;
            this.publicKey = publicKey;
        }

        void clearPrivate() {
            Arrays.fill(privateKey, (byte) 0);
        }
    }

    static KeyPair generateKeyPair() {
        byte[] priv = new byte[DH_LEN];
        RANDOM.nextBytes(priv);
        return keyPairFromPrivate(priv);
    }

    static KeyPair keyPairFromPrivate(byte[] privateKey) {
        if (privateKey == null || privateKey.length != DH_LEN) {
            throw new IllegalArgumentException("X25519 private key must be 32 bytes");
        }
        byte[] copy = Arrays.copyOf(privateKey, DH_LEN);
        byte[] pub = x25519Raw(copy, BASEPOINT);
        return new KeyPair(copy, pub);
    }

    /** RFC 7748 X25519 Diffie-Hellman with all-zero low-order output rejection. */
    static byte[] dh(byte[] privateKey, byte[] publicKey) throws GeneralSecurityException {
        if (privateKey == null || privateKey.length != DH_LEN || publicKey == null || publicKey.length != DH_LEN) {
            throw new GeneralSecurityException("X25519 keys must be 32 bytes");
        }
        byte[] shared = x25519Raw(privateKey, publicKey);
        int or = 0;
        for (byte b : shared) or |= (b & 0xFF);
        if (or == 0) {
            Arrays.fill(shared, (byte) 0);
            throw new GeneralSecurityException("Low-order X25519 public key");
        }
        return shared;
    }

    /** Raw RFC 7748 §5 X25519 scalar multiplication (used directly by RFC 7748 test vectors). */
    static byte[] x25519Raw(byte[] kBytes, byte[] uBytes) {
        BigInteger k = decodeScalar25519(kBytes);
        BigInteger x1 = decodeUCoordinate(uBytes);
        BigInteger x2 = BigInteger.ONE;
        BigInteger z2 = BigInteger.ZERO;
        BigInteger x3 = x1;
        BigInteger z3 = BigInteger.ONE;
        int swap = 0;

        for (int t = 254; t >= 0; t--) {
            int kt = k.testBit(t) ? 1 : 0;
            swap ^= kt;
            if (swap != 0) {
                BigInteger tmp = x2; x2 = x3; x3 = tmp;
                tmp = z2; z2 = z3; z3 = tmp;
            }
            swap = kt;

            BigInteger a = x2.add(z2).mod(P);
            BigInteger aa = a.multiply(a).mod(P);
            BigInteger b = x2.subtract(z2).mod(P);
            BigInteger bb = b.multiply(b).mod(P);
            BigInteger e = aa.subtract(bb).mod(P);
            BigInteger c = x3.add(z3).mod(P);
            BigInteger d = x3.subtract(z3).mod(P);
            BigInteger da = d.multiply(a).mod(P);
            BigInteger cb = c.multiply(b).mod(P);
            BigInteger daPlusCb = da.add(cb).mod(P);
            BigInteger daMinusCb = da.subtract(cb).mod(P);
            x3 = daPlusCb.multiply(daPlusCb).mod(P);
            z3 = x1.multiply(daMinusCb.multiply(daMinusCb).mod(P)).mod(P);
            x2 = aa.multiply(bb).mod(P);
            z2 = e.multiply(aa.add(A24.multiply(e).mod(P)).mod(P)).mod(P);
        }
        if (swap != 0) {
            BigInteger tmp = x2; x2 = x3; x3 = tmp;
            tmp = z2; z2 = z3; z3 = tmp;
        }
        BigInteger res = x2.multiply(z2.modPow(P_MINUS_2, P)).mod(P);
        return encodeUCoordinate(res);
    }

    private static BigInteger decodeScalar25519(byte[] kBytes) {
        byte[] clamped = Arrays.copyOf(kBytes, DH_LEN);
        clamped[0] &= (byte) 248;
        clamped[31] &= (byte) 127;
        clamped[31] |= (byte) 64;
        return fromLittleEndian(clamped);
    }

    private static BigInteger decodeUCoordinate(byte[] uBytes) {
        byte[] masked = Arrays.copyOf(uBytes, DH_LEN);
        masked[31] &= (byte) 0x7F;
        return fromLittleEndian(masked).mod(P);
    }

    private static BigInteger fromLittleEndian(byte[] le) {
        byte[] be = new byte[le.length];
        for (int i = 0; i < le.length; i++) be[i] = le[le.length - 1 - i];
        return new BigInteger(1, be);
    }

    private static byte[] encodeUCoordinate(BigInteger u) {
        byte[] be = u.mod(P).toByteArray();
        byte[] le = new byte[DH_LEN];
        int srcEnd = be.length - 1;
        for (int i = 0; i < DH_LEN && srcEnd - i >= 0; i++) {
            le[i] = be[srcEnd - i];
        }
        return le;
    }

    static final class CipherState {
        private byte[] key;
        private long nonce;

        CipherState() {}

        CipherState(byte[] key) {
            initializeKey(key);
        }

        boolean hasKey() {
            return key != null;
        }

        void initializeKey(byte[] newKey) {
            clear();
            key = Arrays.copyOf(newKey, 32);
            nonce = 0L;
        }

        synchronized byte[] encryptWithAd(byte[] ad, byte[] plaintext) throws GeneralSecurityException {
            if (key == null) return plaintext == null ? EMPTY : Arrays.copyOf(plaintext, plaintext.length);
            if (nonce == -1L) throw new GeneralSecurityException("Noise nonce exhausted");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, aesGcmIv(nonce)));
            if (ad != null && ad.length > 0) cipher.updateAAD(ad);
            byte[] out = cipher.doFinal(plaintext == null ? EMPTY : plaintext);
            nonce++;
            return out;
        }

        synchronized byte[] decryptWithAd(byte[] ad, byte[] ciphertext) throws GeneralSecurityException {
            if (key == null) return ciphertext == null ? EMPTY : Arrays.copyOf(ciphertext, ciphertext.length);
            if (nonce == -1L) throw new GeneralSecurityException("Noise nonce exhausted");
            if (ciphertext == null || ciphertext.length < TAG_LEN) {
                throw new GeneralSecurityException("Noise ciphertext shorter than GCM tag");
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, aesGcmIv(nonce)));
            if (ad != null && ad.length > 0) cipher.updateAAD(ad);
            byte[] out = cipher.doFinal(ciphertext);
            nonce++;
            return out;
        }

        synchronized void clear() {
            if (key != null) Arrays.fill(key, (byte) 0);
            key = null;
            nonce = 0L;
        }

        /** Noise spec §4.1: AESGCM IV is 4 zero bytes followed by 8-byte big-endian uint64 nonce. */
        private static byte[] aesGcmIv(long n) {
            byte[] iv = new byte[12];
            for (int i = 0; i < 8; i++) {
                iv[11 - i] = (byte) (n >>> (i * 8));
            }
            return iv;
        }
    }

    static final class Transport {
        final CipherState send;
        final CipherState recv;
        final byte[] handshakeHash;

        Transport(CipherState send, CipherState recv, byte[] handshakeHash) {
            this.send = send;
            this.recv = recv;
            this.handshakeHash = handshakeHash;
        }

        byte[] encrypt(byte[] plaintext) throws GeneralSecurityException {
            return send.encryptWithAd(EMPTY, plaintext);
        }

        byte[] decrypt(byte[] ciphertext) throws GeneralSecurityException {
            return recv.decryptWithAd(EMPTY, ciphertext);
        }

        void clear() {
            send.clear();
            recv.clear();
        }
    }

    static final class Handshake {
        private final boolean initiator;
        private final KeyPair localStatic;
        private final KeyPair fixedEphemeral;
        private final CipherState cipher = new CipherState();
        private KeyPair localEphemeral;
        private byte[] remoteEphemeral;
        private byte[] remoteStatic;
        private byte[] h;
        private byte[] ck;
        private int step;

        static Handshake initiator(KeyPair localStatic) throws GeneralSecurityException {
            return new Handshake(true, EMPTY, localStatic, null);
        }

        static Handshake initiator(byte[] prologue, KeyPair localStatic, KeyPair fixedEphemeral)
                throws GeneralSecurityException {
            return new Handshake(true, prologue, localStatic, fixedEphemeral);
        }

        static Handshake responder(byte[] prologue, KeyPair localStatic, KeyPair fixedEphemeral)
                throws GeneralSecurityException {
            return new Handshake(false, prologue, localStatic, fixedEphemeral);
        }

        private Handshake(boolean initiator, byte[] prologue, KeyPair localStatic, KeyPair fixedEphemeral)
                throws GeneralSecurityException {
            if (localStatic == null) throw new IllegalArgumentException("Missing local static keypair");
            this.initiator = initiator;
            this.localStatic = new KeyPair(
                    Arrays.copyOf(localStatic.privateKey, DH_LEN),
                    Arrays.copyOf(localStatic.publicKey, DH_LEN));
            this.fixedEphemeral = fixedEphemeral;

            byte[] name = PROTOCOL_NAME.getBytes(StandardCharsets.US_ASCII);
            h = name.length <= 32 ? Arrays.copyOf(name, 32) : sha256(name);
            ck = Arrays.copyOf(h, h.length);
            mixHash(prologue != null ? prologue : EMPTY);
        }

        boolean isFinished() {
            return step == 3;
        }

        byte[] remoteStaticPublicKey() {
            return remoteStatic == null ? null : Arrays.copyOf(remoteStatic, remoteStatic.length);
        }

        byte[] writeMessage(byte[] payload) throws GeneralSecurityException {
            byte[] data = payload != null ? payload : EMPTY;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (initiator && step == 0) {
                // -> e
                localEphemeral = fixedEphemeral != null ? copyKeyPair(fixedEphemeral) : generateKeyPair();
                out.write(localEphemeral.publicKey, 0, DH_LEN);
                mixHash(localEphemeral.publicKey);
                byte[] encPayload = encryptAndHash(data);
                out.write(encPayload, 0, encPayload.length);
                step = 1;
                return out.toByteArray();
            }
            if (!initiator && step == 1) {
                // <- e, ee, s, es
                localEphemeral = fixedEphemeral != null ? copyKeyPair(fixedEphemeral) : generateKeyPair();
                out.write(localEphemeral.publicKey, 0, DH_LEN);
                mixHash(localEphemeral.publicKey);
                mixKey(dh(localEphemeral.privateKey, remoteEphemeral));
                byte[] encS = encryptAndHash(localStatic.publicKey);
                out.write(encS, 0, encS.length);
                mixKey(dh(localStatic.privateKey, remoteEphemeral));
                byte[] encPayload = encryptAndHash(data);
                out.write(encPayload, 0, encPayload.length);
                step = 2;
                return out.toByteArray();
            }
            if (initiator && step == 2) {
                // -> s, se
                byte[] encS = encryptAndHash(localStatic.publicKey);
                out.write(encS, 0, encS.length);
                mixKey(dh(localStatic.privateKey, remoteEphemeral));
                byte[] encPayload = encryptAndHash(data);
                out.write(encPayload, 0, encPayload.length);
                step = 3;
                return out.toByteArray();
            }
            throw new IllegalStateException("Unexpected Noise write at step " + step + " initiator=" + initiator);
        }

        byte[] readMessage(byte[] message) throws GeneralSecurityException {
            if (message == null) throw new GeneralSecurityException("Null Noise handshake message");
            int pos = 0;
            if (!initiator && step == 0) {
                // -> e
                if (message.length < DH_LEN) throw new GeneralSecurityException("Truncated Noise msg1");
                remoteEphemeral = Arrays.copyOfRange(message, pos, pos + DH_LEN);
                pos += DH_LEN;
                mixHash(remoteEphemeral);
                byte[] payload = decryptAndHash(Arrays.copyOfRange(message, pos, message.length));
                step = 1;
                return payload;
            }
            if (initiator && step == 1) {
                // <- e, ee, s, es
                int encStaticLen = DH_LEN + TAG_LEN;
                if (message.length < DH_LEN + encStaticLen + TAG_LEN) {
                    throw new GeneralSecurityException("Truncated Noise msg2");
                }
                remoteEphemeral = Arrays.copyOfRange(message, pos, pos + DH_LEN);
                pos += DH_LEN;
                mixHash(remoteEphemeral);
                mixKey(dh(localEphemeral.privateKey, remoteEphemeral));
                remoteStatic = decryptAndHash(Arrays.copyOfRange(message, pos, pos + encStaticLen));
                pos += encStaticLen;
                mixKey(dh(localEphemeral.privateKey, remoteStatic));
                byte[] payload = decryptAndHash(Arrays.copyOfRange(message, pos, message.length));
                step = 2;
                return payload;
            }
            if (!initiator && step == 2) {
                // -> s, se
                int encStaticLen = DH_LEN + TAG_LEN;
                if (message.length < encStaticLen + TAG_LEN) {
                    throw new GeneralSecurityException("Truncated Noise msg3");
                }
                remoteStatic = decryptAndHash(Arrays.copyOfRange(message, pos, pos + encStaticLen));
                pos += encStaticLen;
                mixKey(dh(localEphemeral.privateKey, remoteStatic));
                byte[] payload = decryptAndHash(Arrays.copyOfRange(message, pos, message.length));
                step = 3;
                return payload;
            }
            throw new IllegalStateException("Unexpected Noise read at step " + step + " initiator=" + initiator);
        }

        Transport split() throws GeneralSecurityException {
            if (step != 3) throw new IllegalStateException("Noise handshake incomplete");
            byte[][] keys = hkdf2(ck, EMPTY);
            CipherState c1 = new CipherState(keys[0]);
            CipherState c2 = new CipherState(keys[1]);
            Arrays.fill(keys[0], (byte) 0);
            Arrays.fill(keys[1], (byte) 0);
            byte[] hash = Arrays.copyOf(h, h.length);
            clear();
            return initiator ? new Transport(c1, c2, hash) : new Transport(c2, c1, hash);
        }

        void clear() {
            localStatic.clearPrivate();
            if (localEphemeral != null) localEphemeral.clearPrivate();
            if (ck != null) Arrays.fill(ck, (byte) 0);
            cipher.clear();
        }

        private void mixHash(byte[] data) throws GeneralSecurityException {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(h);
            md.update(data);
            h = md.digest();
        }

        private void mixKey(byte[] ikm) throws GeneralSecurityException {
            byte[][] out = hkdf2(ck, ikm);
            Arrays.fill(ck, (byte) 0);
            ck = out[0];
            cipher.initializeKey(out[1]);
            Arrays.fill(out[1], (byte) 0);
        }

        private byte[] encryptAndHash(byte[] plaintext) throws GeneralSecurityException {
            byte[] ct = cipher.encryptWithAd(h, plaintext);
            mixHash(ct);
            return ct;
        }

        private byte[] decryptAndHash(byte[] ciphertext) throws GeneralSecurityException {
            byte[] pt = cipher.decryptWithAd(h, ciphertext);
            mixHash(ciphertext);
            return pt;
        }

        private static KeyPair copyKeyPair(KeyPair kp) {
            return new KeyPair(Arrays.copyOf(kp.privateKey, DH_LEN), Arrays.copyOf(kp.publicKey, DH_LEN));
        }

        private static byte[] sha256(byte[] data) throws GeneralSecurityException {
            return MessageDigest.getInstance("SHA-256").digest(data);
        }

        private static byte[] hmacSha256(byte[] key, byte[] data) throws GeneralSecurityException {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        }

        private static byte[][] hkdf2(byte[] chainingKey, byte[] inputKeyMaterial) throws GeneralSecurityException {
            byte[] tempKey = hmacSha256(chainingKey, inputKeyMaterial);
            byte[] out1 = hmacSha256(tempKey, new byte[]{1});
            byte[] in2 = Arrays.copyOf(out1, out1.length + 1);
            in2[out1.length] = 2;
            byte[] out2 = hmacSha256(tempKey, in2);
            Arrays.fill(tempKey, (byte) 0);
            Arrays.fill(in2, (byte) 0);
            return new byte[][]{out1, out2};
        }
    }
}
