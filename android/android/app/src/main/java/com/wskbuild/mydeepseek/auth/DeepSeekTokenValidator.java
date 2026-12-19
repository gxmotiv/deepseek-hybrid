package com.wskbuild.mydeepseek.auth;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Validates the browser userToken against the DeepSeek chat web session endpoint. */
public final class DeepSeekTokenValidator {
    private static final String VALIDATE_URL = "https://chat.deepseek.com/api/v0/chat_session/create";
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build();

    public static String normalize(String input) {
        if (input == null) return "";
        String value = input.trim();
        try {
            JSONObject json = new JSONObject(value);
            if (json.has("value")) value = json.optString("value", "").trim();
        } catch (Exception ignored) { }
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            value = value.substring(1, value.length() - 1);
        }
        return value.trim();
    }

    public boolean isValid(String rawToken) throws IOException {
        String token = normalize(rawToken);
        if (token.isEmpty()) return false;
        Request request = new Request.Builder().url(VALIDATE_URL)
                .header("Authorization", "Bearer " + token)
                .header("Origin", "https://chat.deepseek.com")
                .header("Referer", "https://chat.deepseek.com/")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
                .header("Content-Type", "application/json")
                .post(RequestBody.create("{}", JSON)).build();
        try (Response response = client.newCall(request).execute()) {
            return response.isSuccessful();
        }
    }
}
