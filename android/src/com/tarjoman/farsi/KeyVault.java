package com.tarjoman.farsi;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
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
 * Hardware-backed Android Keystore AES-256-GCM Vault for API Keys (zero external deps).
 * Automatically migrates legacy plaintext keys stored in SharedPreferences on first read.
 */
public class KeyVault {

    private static final String KEY_ALIAS = "tarjoman_farsi_api_aes_v1";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String ENC_PREFIX = "enc_gcm_v1:";
    private static final int GCM_IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;

    private static SecretKey getOrCreateKey() throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null;
        KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            KeyStore.Entry entry = ks.getEntry(KEY_ALIAS, null);
            if (entry instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            }
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build();
        kg.init(spec);
        return kg.generateKey();
    }

    public static String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) return "";
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return plaintext;
        try {
            SecretKey key = getOrCreateKey();
            if (key == null) return plaintext;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ct, 0, combined, iv.length, ct.length);
            return ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP);
        } catch (Exception e) {
            return plaintext;
        }
    }

    public static String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) return "";
        if (!stored.startsWith(ENC_PREFIX)) return stored;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return "";
        try {
            SecretKey key = getOrCreateKey();
            if (key == null) return "";
            byte[] combined = Base64.decode(stored.substring(ENC_PREFIX.length()), Base64.NO_WRAP);
            if (combined.length <= GCM_IV_LEN) return "";
            byte[] iv = new byte[GCM_IV_LEN];
            byte[] ct = new byte[combined.length - GCM_IV_LEN];
            System.arraycopy(combined, 0, iv, 0, GCM_IV_LEN);
            System.arraycopy(combined, GCM_IV_LEN, ct, 0, ct.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    public static void putSecret(Context ctx, String keyName, String value) {
        SharedPreferences p = AiEngine.prefs(ctx);
        String clean = value != null ? value.trim() : "";
        p.edit().putString(keyName, clean.isEmpty() ? "" : encrypt(clean)).apply();
    }

    public static String getSecret(Context ctx, String keyName) {
        SharedPreferences p = AiEngine.prefs(ctx);
        String raw = p.getString(keyName, "");
        if (raw == null || raw.isEmpty()) return "";
        if (raw.startsWith(ENC_PREFIX)) {
            return decrypt(raw);
        }
        // Seamless one-time migration of legacy plaintext API key to AES-GCM
        String clean = raw.trim();
        if (!clean.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            String enc = encrypt(clean);
            if (enc.startsWith(ENC_PREFIX)) {
                p.edit().putString(keyName, enc).apply();
            }
        }
        return clean;
    }
}
