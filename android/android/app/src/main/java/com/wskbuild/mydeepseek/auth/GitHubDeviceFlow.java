package com.wskbuild.mydeepseek.auth;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** GitHub OAuth Device Flow for a public OAuth App; no client secret is used. */
public final class GitHubDeviceFlow {
    public static final String CLIENT_ID = "Ov23liDRMOlzQkTqn5ru";
    private static final String DEVICE_URL = "https://github.com/login/device/code";
    private static final String TOKEN_URL = "https://github.com/login/oauth/access_token";
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build();

    public JSONObject requestCode() throws IOException {
        Request request = new Request.Builder().url(DEVICE_URL)
                .header("Accept", "application/json")
                .post(new FormBody.Builder().add("client_id", CLIENT_ID)
                        .add("scope", "read:user gist").build()).build();
        try (Response response = http.newCall(request).execute()) {
            String body = response.body() == null ? "{}" : response.body().string();
            JSONObject json = new JSONObject(body);
            if (!response.isSuccessful() || !json.has("device_code")) {
                throw new IOException(json.optString("error_description", json.optString("error", "GitHub device authorization failed")));
            }
            return json;
        }
    }

    public JSONObject poll(String deviceCode) throws IOException {
        Request request = new Request.Builder().url(TOKEN_URL)
                .header("Accept", "application/json")
                .post(new FormBody.Builder().add("client_id", CLIENT_ID)
                        .add("device_code", deviceCode)
                        .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code").build()).build();
        try (Response response = http.newCall(request).execute()) {
            String body = response.body() == null ? "{}" : response.body().string();
            JSONObject json = new JSONObject(body);
            if (json.has("access_token")) return json;
            String error = json.optString("error", "authorization_pending");
            if (!error.equals("authorization_pending") && !error.equals("slow_down")) {
                throw new IOException(json.optString("error_description", error));
            }
            return json;
        }
    }
}
