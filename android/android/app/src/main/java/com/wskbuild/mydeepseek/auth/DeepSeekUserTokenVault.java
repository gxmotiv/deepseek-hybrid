package com.wskbuild.mydeepseek.auth;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** AES-GCM encrypted token storage backed by Android Keystore. */
public final class DeepSeekUserTokenVault {
    private static final String PREFS = "deepseek_hybrid_auth_v1";
    private static final String KEY_ALIAS = "gxmotiv.deepseek.hybrid.auth.v1";
    private static final String TOKEN = "deepseek_user_token";
    private static final String UPDATED = "deepseek_token_updated_at";
    private final SharedPreferences prefs;

    public DeepSeekUserTokenVault(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) return (SecretKey) ks.getKey(KEY_ALIAS, null);
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return gen.generateKey();
    }

    public synchronized void saveToken(String value) throws Exception {
        String normalized = DeepSeekTokenValidator.normalize(value);
        if (normalized.isEmpty()) throw new IllegalArgumentException("DeepSeek userToken is empty");
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        byte[] encrypted = cipher.doFinal(normalized.getBytes(StandardCharsets.UTF_8));
        prefs.edit().putString(TOKEN, Base64.encodeToString(iv, Base64.NO_WRAP) + "."
                + Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putLong(UPDATED, System.currentTimeMillis()).apply();
    }

    public synchronized String getToken() {
        try {
            String packed = prefs.getString(TOKEN, null);
            if (packed == null) return null;
            String[] parts = packed.split("\\.", 2);
            if (parts.length != 2) return null;
            byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
            byte[] encrypted = Base64.decode(parts[1], Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception error) {
            return null;
        }
    }

    public synchronized void clearToken() {
        prefs.edit().remove(TOKEN).remove(UPDATED).apply();
    }

    public long updatedAt() { return prefs.getLong(UPDATED, 0L); }
    public void saveGitHubAccessToken(String token) { prefs.edit().putString("github_access_token", token).apply(); }
    public String getGitHubAccessToken() { return prefs.getString("github_access_token", null); }
    public void saveGistId(String id) { prefs.edit().putString("github_gist_id", id).apply(); }
    public String getGistId() { return prefs.getString("github_gist_id", null); }
}
