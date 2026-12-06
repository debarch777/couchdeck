package com.couchdeck.remote;

import android.content.Context;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;

import javax.crypto.Cipher;

public class AdbKeyManager {
    private static final int KEY_SIZE_WORDS = 64; // 2048 / 32
    private static final int KEY_SIZE_BYTES = 256;
    private static final byte[] SHA1_DIGEST_PREAMBLE = new byte[]{
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };

    private final PrivateKey privateKey;
    private final RSAPublicKey publicKey;
    private final byte[] adbPublicPayload;
    private final String md5Fingerprint;

    public AdbKeyManager(Context context) throws Exception {
        File privFile = new File(context.getFilesDir(), "adbkey.pk8");
        File pubFile = new File(context.getFilesDir(), "adbkey.pub");

        KeyPair kp;
        if (privFile.exists() && pubFile.exists()) {
            byte[] pkcs8 = readAll(privFile);
            byte[] x509 = readAll(pubFile);
            KeyFactory kf = KeyFactory.getInstance("RSA");
            PrivateKey priv = kf.generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
            PublicKey pub = kf.generatePublic(new X509EncodedKeySpec(x509));
            kp = new KeyPair(pub, priv);
        } else {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            kp = kpg.generateKeyPair();
            writeAll(privFile, kp.getPrivate().getEncoded());
            writeAll(pubFile, kp.getPublic().getEncoded());
        }

        this.privateKey = kp.getPrivate();
        this.publicKey = (RSAPublicKey) kp.getPublic();
        byte[] struct524 = encodeAdbPublicKey(this.publicKey);
        String b64 = Base64.encodeToString(struct524, Base64.NO_WRAP);
        String fullLine = b64 + " couchdeck@android\0";
        this.adbPublicPayload = fullLine.getBytes(StandardCharsets.UTF_8);
        this.md5Fingerprint = formatFingerprint(MessageDigest.getInstance("MD5").digest(struct524));
    }

    public byte[] getAdbPublicPayload() {
        return adbPublicPayload;
    }

    public String getMd5Fingerprint() {
        return md5Fingerprint;
    }

    public byte[] signToken(byte[] token) throws Exception {
        byte[] input = new byte[SHA1_DIGEST_PREAMBLE.length + token.length];
        System.arraycopy(SHA1_DIGEST_PREAMBLE, 0, input, 0, SHA1_DIGEST_PREAMBLE.length);
        System.arraycopy(token, 0, input, SHA1_DIGEST_PREAMBLE.length, token.length);
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, privateKey);
        return cipher.doFinal(input);
    }

    private static byte[] encodeAdbPublicKey(RSAPublicKey pub) {
        BigInteger n = pub.getModulus();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = r32.subtract(n.mod(r32).modInverse(r32)).mod(r32);
        BigInteger r = BigInteger.ONE.shiftLeft(2048);
        BigInteger rr = r.multiply(r).mod(n);

        ByteBuffer buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(KEY_SIZE_WORDS);
        buf.putInt(n0inv.intValue());
        buf.put(toLittleEndian256(n));
        buf.put(toLittleEndian256(rr));
        buf.putInt(pub.getPublicExponent().intValue());
        return buf.array();
    }

    private static byte[] toLittleEndian256(BigInteger val) {
        byte[] out = new byte[KEY_SIZE_BYTES];
        byte[] be = val.toByteArray();
        int srcStart = (be.length > 0 && be[0] == 0) ? 1 : 0;
        int len = Math.min(KEY_SIZE_BYTES, be.length - srcStart);
        for (int i = 0; i < len; i++) {
            out[i] = be[be.length - 1 - i];
        }
        return out;
    }

    private static String formatFingerprint(byte[] digest) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < digest.length; i++) {
            if (i > 0) sb.append(':');
            sb.append(String.format("%02X", digest[i] & 0xFF));
        }
        return sb.toString();
    }

    private static byte[] readAll(File f) throws Exception {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static void writeAll(File f, byte[] data) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(data);
        }
    }
}
