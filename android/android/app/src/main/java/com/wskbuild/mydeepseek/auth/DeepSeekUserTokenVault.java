package com.wskbuild.mydeepseek.auth;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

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
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build());
        return gen.generateKey();
    }

    private String encrypt(String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(iv, Base64.NO_WRAP) + "."
                + Base64.encodeToString(encrypted, Base64.NO_WRAP);
    }

    private String decrypt(String packed) throws Exception {
        String[] parts = packed.split("\\.", 2);
        if (parts.length != 2) throw new IllegalArgumentException("Invalid encrypted value");
        byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
        byte[] encrypted = Base64.decode(parts[1], Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    }

    public synchronized void saveToken(String value) throws Exception {
        String normalized = DeepSeekTokenValidator.normalize(value);
        if (normalized.isEmpty()) throw new IllegalArgumentException("DeepSeek userToken is empty");
        prefs.edit().putString(TOKEN, encrypt(normalized))
                .putLong(UPDATED, System.currentTimeMillis()).apply();
    }

    public synchronized String getToken() {
        try {
            String packed = prefs.getString(TOKEN, null);
            return packed == null ? null : decrypt(packed);
        } catch (Exception error) {
            return null;
        }
    }

    public synchronized void clearToken() {
        prefs.edit().remove(TOKEN).remove(UPDATED).apply();
    }

    public long updatedAt() { return prefs.getLong(UPDATED, 0L); }

    public void saveGitHubAccessToken(String token) {
        try { prefs.edit().putString("github_access_token", encrypt(token)).apply(); }
        catch (Exception error) { throw new IllegalStateException("Could not encrypt GitHub access token", error); }
    }

    public String getGitHubAccessToken() {
        try {
            String packed = prefs.getString("github_access_token", null);
            return packed == null ? null : decrypt(packed);
        } catch (Exception error) {
            return null;
        }
    }

    public void saveGistId(String id) { prefs.edit().putString("github_gist_id", id).apply(); }
    public String getGistId() { return prefs.getString("github_gist_id", null); }
}
