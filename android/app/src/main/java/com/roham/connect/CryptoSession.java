package com.roham.connect;

import android.util.Base64;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class CryptoSession {
    public enum Channel {
        CONTROL,
        DATA,
        AUDIO
    }

    private static final String CURVE = "secp256r1";
    private static final int TAG_BITS = 128;
    private static final int NONCE_LENGTH = 12;

    private final SecretKeySpec controlKey;
    private final SecretKeySpec dataKey;
    private final SecretKeySpec audioKey;
    private final byte[] noncePrefix;
    private final Map<Channel, Long> counters = new EnumMap<>(Channel.class);

    public CryptoSession(byte[] controlKey, byte[] dataKey, byte[] audioKey) {
        this.controlKey = new SecretKeySpec(controlKey, "AES");
        this.dataKey = new SecretKeySpec(dataKey, "AES");
        this.audioKey = new SecretKeySpec(audioKey, "AES");
        this.noncePrefix = randomBytes(4);
    }

    private SecretKeySpec keyFor(Channel channel) {
        switch (channel) {
            case CONTROL:
                return controlKey;
            case DATA:
                return dataKey;
            default:
                return audioKey;
        }
    }

    private byte[] nextNonce(Channel channel) {
        long current = counters.containsKey(channel) ? counters.get(channel) : 0L;
        counters.put(channel, current + 1L);
        ByteBuffer buffer = ByteBuffer.allocate(NONCE_LENGTH);
        buffer.put(noncePrefix);
        buffer.putLong(current);
        return buffer.array();
    }

    public synchronized byte[] seal(byte[] plaintext, Channel channel) {
        try {
            byte[] nonce = nextNonce(channel);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keyFor(channel), new GCMParameterSpec(TAG_BITS, nonce));
            byte[] encrypted = cipher.doFinal(plaintext);
            byte[] combined = new byte[nonce.length + encrypted.length];
            System.arraycopy(nonce, 0, combined, 0, nonce.length);
            System.arraycopy(encrypted, 0, combined, nonce.length, encrypted.length);
            return combined;
        } catch (Exception exception) {
            AppLog.e("CryptoSession seal failed", exception);
            return null;
        }
    }

    public synchronized byte[] open(byte[] combined, Channel channel) {
        if (combined == null || combined.length < NONCE_LENGTH + 16) {
            return null;
        }
        try {
            byte[] nonce = Arrays.copyOfRange(combined, 0, NONCE_LENGTH);
            byte[] encrypted = Arrays.copyOfRange(combined, NONCE_LENGTH, combined.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, keyFor(channel), new GCMParameterSpec(TAG_BITS, nonce));
            return cipher.doFinal(encrypted);
        } catch (Exception exception) {
            return null;
        }
    }

    public static byte[] randomBytes(int count) {
        byte[] bytes = new byte[count];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    public static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec(CURVE), new SecureRandom());
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    public static byte[] encodePublicKey(PublicKey publicKey) {
        ECPublicKey key = (ECPublicKey) publicKey;
        byte[] x = fixed32(key.getW().getAffineX());
        byte[] y = fixed32(key.getW().getAffineY());
        byte[] encoded = new byte[65];
        encoded[0] = 0x04;
        System.arraycopy(x, 0, encoded, 1, 32);
        System.arraycopy(y, 0, encoded, 33, 32);
        return encoded;
    }

    private static byte[] fixed32(BigInteger value) {
        byte[] bytes = value.toByteArray();
        byte[] out = new byte[32];
        if (bytes.length == 32) {
            return bytes;
        }
        if (bytes.length > 32) {
            System.arraycopy(bytes, bytes.length - 32, out, 0, 32);
            return out;
        }
        System.arraycopy(bytes, 0, out, 32 - bytes.length, bytes.length);
        return out;
    }

    private static byte[] normalize32(byte[] value) {
        if (value.length == 32) {
            return value;
        }
        byte[] out = new byte[32];
        if (value.length > 32) {
            System.arraycopy(value, value.length - 32, out, 0, 32);
        } else {
            System.arraycopy(value, 0, out, 32 - value.length, value.length);
        }
        return out;
    }

    public static PublicKey decodePublicKey(byte[] encoded) {
        try {
            if (encoded == null || encoded.length != 65 || encoded[0] != 0x04) {
                throw new IllegalArgumentException("Public key must be an uncompressed P-256 point");
            }
            byte[] xBytes = Arrays.copyOfRange(encoded, 1, 33);
            byte[] yBytes = Arrays.copyOfRange(encoded, 33, 65);
            BigInteger x = new BigInteger(1, xBytes);
            BigInteger y = new BigInteger(1, yBytes);
            AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec(CURVE));
            ECParameterSpec specification = parameters.getParameterSpec(ECParameterSpec.class);
            ECPublicKeySpec keySpec = new ECPublicKeySpec(new ECPoint(x, y), specification);
            return KeyFactory.getInstance("EC").generatePublic(keySpec);
        } catch (Exception exception) {
            throw new IllegalArgumentException(exception);
        }
    }

    public static byte[] sharedSecret(PrivateKey privateKey, byte[] peerPublicKey) {
        try {
            KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
            agreement.init(privateKey);
            agreement.doPhase(decodePublicKey(peerPublicKey), true);
            return normalize32(agreement.generateSecret());
        } catch (Exception exception) {
            throw new IllegalArgumentException(exception);
        }
    }

    public static byte[] keyMaterial(String pin, byte[] secret) {
        if (secret != null && secret.length > 0) {
            return secret;
        }
        return (pin == null ? "" : pin).getBytes(StandardCharsets.UTF_8);
    }

    public static byte[][] deriveKeys(byte[] sharedSecret, byte[] material) {
        try {
            byte[] prefix = "ROHAM-Connect-v1".getBytes(StandardCharsets.UTF_8);
            byte[] salt = new byte[prefix.length + material.length];
            System.arraycopy(prefix, 0, salt, 0, prefix.length);
            System.arraycopy(material, 0, salt, prefix.length, material.length);
            byte[] control = hkdf(sharedSecret, salt, "ROHAM-Connect-v1:control", 32);
            byte[] data = hkdf(sharedSecret, salt, "ROHAM-Connect-v1:data", 32);
            byte[] audio = hkdf(sharedSecret, salt, "ROHAM-Connect-v1:audio", 32);
            return new byte[][]{control, data, audio};
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static byte[] hkdf(byte[] ikm, byte[] salt, String info, int length) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        byte[] effectiveSalt = salt == null ? new byte[0] : salt;
        mac.init(new SecretKeySpec(effectiveSalt, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update(info.getBytes(StandardCharsets.UTF_8));
        mac.update((byte) 1);
        byte[] okm = mac.doFinal();
        return Arrays.copyOf(okm, length);
    }

    public static String base64(byte[] value) {
        return Base64.encodeToString(value, Base64.NO_WRAP);
    }

    public static byte[] fromBase64(String value) {
        return Base64.decode(value, Base64.NO_WRAP);
    }
}
