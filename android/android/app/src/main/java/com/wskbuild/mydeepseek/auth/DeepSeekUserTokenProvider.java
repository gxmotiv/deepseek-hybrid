package com.wskbuild.mydeepseek.auth;

import android.content.Context;

/** Single source of truth for the DeepSeek web userToken consumed by the local API server. */
public final class DeepSeekUserTokenProvider {
    private final DeepSeekUserTokenVault vault;

    public DeepSeekUserTokenProvider(Context context) {
        vault = new DeepSeekUserTokenVault(context);
    }

    public String getDeepSeekUserToken() {
        return vault.getToken();
    }

    public void setDeepSeekUserToken(String token) throws Exception {
        vault.saveToken(token);
    }

    public void clearDeepSeekUserToken() {
        vault.clearToken();
    }

    public long getUpdatedAt() {
        return vault.updatedAt();
    }
}
