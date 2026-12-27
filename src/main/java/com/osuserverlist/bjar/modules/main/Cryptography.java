package com.osuserverlist.bjar.modules.main;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import org.bouncycastle.crypto.engines.RijndaelEngine;
import org.bouncycastle.crypto.modes.CBCBlockCipher;
import org.bouncycastle.crypto.modes.CBCModeCipher;
import org.bouncycastle.crypto.paddings.PaddedBufferedBlockCipher;
import org.bouncycastle.crypto.paddings.ZeroBytePadding;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.crypto.params.ParametersWithIV;

public class Cryptography {
    public static String generateChecksum(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(input.getBytes());

            // Convert byte array into hex string
            StringBuilder hexString = new StringBuilder();
            for (byte b : digest) {
                hexString.append(String.format("%02x", b));
            }

            return hexString.toString(); // 32 characters
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("MD5 algorithm not found", e);
        }
    }

    public static byte[] encryptRijndaelCBC(byte[] plaintext, byte[] key, byte[] iv) throws Exception {
       RijndaelEngine engine = new RijndaelEngine(256);
       CBCModeCipher cbc = CBCBlockCipher.newInstance(engine);
       PaddedBufferedBlockCipher cipher = new PaddedBufferedBlockCipher(cbc, new ZeroBytePadding());

       cipher.init(true, new ParametersWithIV(new KeyParameter(key), iv));

       byte[] output = new byte[cipher.getOutputSize(plaintext.length)];
       int len = cipher.processBytes(plaintext, 0, plaintext.length, output, 0);
       len += cipher.doFinal(output, len);

       byte[] result = new byte[len];
       System.arraycopy(output, 0, result, 0, len);
       return result;
    }

    public static byte[] decryptRijndaelCBC(byte[] ciphertext, byte[] key, byte[] iv) throws Exception {
       RijndaelEngine engine = new RijndaelEngine(256);
       CBCModeCipher cbc = CBCBlockCipher.newInstance(engine);
       PaddedBufferedBlockCipher cipher = new PaddedBufferedBlockCipher(cbc, new ZeroBytePadding());

       cipher.init(false, new ParametersWithIV(new KeyParameter(key), iv));

       byte[] output = new byte[cipher.getOutputSize(ciphertext.length)];
       int len = cipher.processBytes(ciphertext, 0, ciphertext.length, output, 0);
       len += cipher.doFinal(output, len);

       byte[] result = new byte[len];
       System.arraycopy(output, 0, result, 0, len);
       return result;
    }

    /** Cuts off what the game client fills its last block with: n bytes that all have the value n. */
    public static byte[] withoutPadding(byte[] text) {
        int fill = text.length == 0 ? 0 : text[text.length - 1];
        if (fill < 1 || fill > 32 || fill > text.length) {
            return text;
        }
        for (int i = text.length - fill; i < text.length; i++) {
            if (text[i] != fill) {
                return text;
            }
        }
        return java.util.Arrays.copyOf(text, text.length - fill);
    }
}
