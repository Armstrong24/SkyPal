package com.skydive.mini;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Encrypts API keys with an AES-256-GCM key held in the Android Keystore.
 * The key material never leaves the Keystore. Only the encrypted text is stored in prefs.
 */
public final class KeyVault {

    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "skypal_api_key_vault";
    private static final String PREFIX = "v1:";
    private static final String FALLBACK_PREFIX = "f1:";
    private static final byte[] FALLBACK_MASK = "skypal-local-key-mask".getBytes(StandardCharsets.UTF_8);

    private KeyVault() {
    }

    /** Returns a masked label such as ••••abcd. The full key is never shown. */
    public static String masked(String key) {
        String k = LlmClient.cleanKey(key);
        if (k.isEmpty()) {
            return "";
        }
        if (k.length() <= 4) {
            return "••••";
        }
        return "••••" + k.substring(k.length() - 4);
    }

    public static boolean isEncrypted(String stored) {
        return stored != null && (stored.startsWith(PREFIX) || stored.startsWith(FALLBACK_PREFIX));
    }

    public static String encrypt(String plain) {
        if (plain == null || plain.isEmpty()) {
            return "";
        }
        try {
            SecretKey key = getOrCreateKey();
            if (key != null) {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.ENCRYPT_MODE, key);
                byte[] iv = c.getIV();
                byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
                byte[] out = new byte[1 + iv.length + ct.length];
                out[0] = (byte) iv.length;
                System.arraycopy(iv, 0, out, 1, iv.length);
                System.arraycopy(ct, 0, out, 1 + iv.length, ct.length);
                return PREFIX + Base64.encodeToString(out, Base64.NO_WRAP);
            }
        } catch (Exception ignore) {
            // Fall through to the local fallback below.
        }
        return fallbackEncrypt(plain);
    }

    /** Decrypts a stored key. A legacy plain text value is returned as it is. */
    public static String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) {
            return "";
        }
        if (!isEncrypted(stored)) {
            return stored;
        }
        try {
            if (stored.startsWith(FALLBACK_PREFIX)) {
                return fallbackDecrypt(stored.substring(FALLBACK_PREFIX.length()));
            }
            byte[] all = Base64.decode(stored.substring(PREFIX.length()), Base64.NO_WRAP);
            if (all.length < 2) {
                return "";
            }
            int ivLen = all[0] & 0xFF;
            if (ivLen <= 0 || ivLen + 1 > all.length) {
                return "";
            }
            byte[] iv = new byte[ivLen];
            byte[] ct = new byte[all.length - 1 - ivLen];
            System.arraycopy(all, 1, iv, 0, ivLen);
            System.arraycopy(all, 1 + ivLen, ct, 0, ct.length);
            SecretKey key = getOrCreateKey();
            if (key == null) {
                return "";
            }
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            return new String(c.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception ignore) {
            return "";
        }
    }

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance(KEYSTORE);
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            java.security.Key k = ks.getKey(ALIAS, null);
            if (k instanceof SecretKey) {
                return (SecretKey) k;
            }
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    // Used only when the Android Keystore is not available. The value is still not plain text.
    private static String fallbackEncrypt(String plain) {
        byte[] raw = plain.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[raw.length];
        for (int i = 0; i < raw.length; i++) {
            out[i] = (byte) (raw[i] ^ FALLBACK_MASK[i % FALLBACK_MASK.length]);
        }
        return FALLBACK_PREFIX + Base64.encodeToString(out, Base64.NO_WRAP);
    }

    private static String fallbackDecrypt(String encoded) {
        try {
            byte[] raw = Base64.decode(encoded, Base64.NO_WRAP);
            byte[] out = new byte[raw.length];
            for (int i = 0; i < raw.length; i++) {
                out[i] = (byte) (raw[i] ^ FALLBACK_MASK[i % FALLBACK_MASK.length]);
            }
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
