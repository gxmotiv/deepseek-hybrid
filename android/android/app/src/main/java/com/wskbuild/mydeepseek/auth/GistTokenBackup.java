package com.wskbuild.mydeepseek.auth;

import android.util.Base64;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** PBKDF2-HMAC-SHA256 + AES-256-GCM encrypted private GitHub Gist backup. */
public final class GistTokenBackup {
    private static final int ITERATIONS = 310000;
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build();

    private static SecretKey derive(char[] passphrase, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(passphrase, salt, ITERATIONS, 256);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
            return new SecretKeySpec(key, "AES");
        } finally { spec.clearPassword(); }
    }

    public JSONObject encrypt(String token, String passphrase) throws Exception {
        if (passphrase == null || passphrase.length() < 10) throw new IllegalArgumentException("Backup passphrase must be at least 10 characters");
        byte[] salt = new byte[16], iv = new byte[12];
        SecureRandom random = new SecureRandom(); random.nextBytes(salt); random.nextBytes(iv);
        JSONObject payload = new JSONObject().put("version", 1).put("userToken", DeepSeekTokenValidator.normalize(token))
                .put("createdAt", System.currentTimeMillis());
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, derive(passphrase.toCharArray(), salt), new GCMParameterSpec(128, iv));
        byte[] ciphertext = cipher.doFinal(payload.toString().getBytes(StandardCharsets.UTF_8));
        return new JSONObject().put("format", "gxmotiv.deepseek-user-token")
                .put("version", 1).put("kdf", "PBKDF2-HMAC-SHA256")
                .put("iterations", ITERATIONS).put("cipher", "AES-256-GCM")
                .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                .put("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP));
    }

    public String decrypt(JSONObject backup, String passphrase) throws Exception {
        if (!"gxmotiv.deepseek-user-token".equals(backup.optString("format"))
                || backup.optInt("version") != 1
                || backup.optInt("iterations") != ITERATIONS) {
            throw new IllegalArgumentException("Unsupported backup format");
        }
        byte[] salt = Base64.decode(backup.getString("salt"), Base64.NO_WRAP);
        byte[] iv = Base64.decode(backup.getString("iv"), Base64.NO_WRAP);
        byte[] encrypted = Base64.decode(backup.getString("ciphertext"), Base64.NO_WRAP);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, derive(passphrase.toCharArray(), salt), new GCMParameterSpec(128, iv));
        JSONObject payload = new JSONObject(new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8));
        String token = DeepSeekTokenValidator.normalize(payload.optString("userToken"));
        if (token.isEmpty()) throw new IllegalArgumentException("Backup contains no DeepSeek token");
        return token;
    }

    public String save(String accessToken, String gistId, JSONObject encrypted) throws IOException {
        JSONObject file = new JSONObject().put("content", encrypted.toString(2));
        JSONObject files = new JSONObject().put("deepseek-user-token.enc.json", file);
        JSONObject body = new JSONObject().put("description", "Encrypted DeepSeek web userToken backup").put("public", false).put("files", files);
        String url = gistId == null || gistId.isEmpty() ? "https://api.github.com/gists" : "https://api.github.com/gists/" + gistId;
        Request.Builder builder = new Request.Builder().url(url)
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .method(gistId == null || gistId.isEmpty() ? "POST" : "PATCH", RequestBody.create(body.toString(), JSON));
        try (Response response = http.newCall(builder.build()).execute()) {
            String text = response.body() == null ? "{}" : response.body().string();
            if (!response.isSuccessful()) throw new IOException("GitHub Gist save failed: HTTP " + response.code() + " " + text);
            return new JSONObject(text).getString("id");
        }
    }

    public JSONObject load(String accessToken, String gistId) throws IOException {
        if (gistId == null || gistId.isEmpty()) throw new IllegalArgumentException("No backup Gist is linked");
        Request request = new Request.Builder().url("https://api.github.com/gists/" + gistId)
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/vnd.github+json").get().build();
        try (Response response = http.newCall(request).execute()) {
            String text = response.body() == null ? "{}" : response.body().string();
            if (!response.isSuccessful()) throw new IOException("GitHub Gist restore failed: HTTP " + response.code() + " " + text);
            JSONObject gist = new JSONObject(text);
            JSONObject file = gist.getJSONObject("files").getJSONObject("deepseek-user-token.enc.json");
            return new JSONObject(file.getString("content"));
        }
    }
}
