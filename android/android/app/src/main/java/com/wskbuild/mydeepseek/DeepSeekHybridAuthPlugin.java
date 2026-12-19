package com.wskbuild.mydeepseek;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.wskbuild.mydeepseek.auth.DeepSeekTokenValidator;
import com.wskbuild.mydeepseek.auth.DeepSeekUserTokenVault;
import com.wskbuild.mydeepseek.auth.GistTokenBackup;
import com.wskbuild.mydeepseek.auth.GitHubDeviceFlow;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Capacitor bridge for the browser userToken and encrypted GitHub Gist backup. */
@CapacitorPlugin(name = "DeepSeekHybridAuth")
public class DeepSeekHybridAuthPlugin extends Plugin {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private DeepSeekUserTokenVault vault;
    private final DeepSeekTokenValidator validator = new DeepSeekTokenValidator();
    private final GitHubDeviceFlow deviceFlow = new GitHubDeviceFlow();
    private final GistTokenBackup backup = new GistTokenBackup();

    @Override public void load() {
        super.load();
        vault = new DeepSeekUserTokenVault(getContext());
    }

    @PluginMethod public void getTokenStatus(PluginCall call) {
        JSObject result = new JSObject();
        result.put("hasToken", vault.getToken() != null);
        result.put("updatedAt", vault.updatedAt());
        result.put("hasGitHub", vault.getGitHubAccessToken() != null);
        result.put("hasBackup", vault.getGistId() != null);
        call.resolve(result);
    }

    @PluginMethod public void saveToken(PluginCall call) {
        String raw = call.getString("token", "");
        worker.execute(() -> {
            try {
                String token = DeepSeekTokenValidator.normalize(raw);
                if (!validator.isValid(token)) {
                    call.reject("DeepSeek userToken validation failed (HTTP response was not successful)");
                    return;
                }
                vault.saveToken(token);
                JSObject result = new JSObject();
                result.put("saved", true);
                result.put("updatedAt", vault.updatedAt());
                call.resolve(result);
            } catch (Exception error) {
                call.reject("saveToken failed: " + error.getMessage(), error);
            }
        });
    }

    @PluginMethod public void clearToken(PluginCall call) {
        vault.clearToken();
        call.resolve();
    }

    @PluginMethod public void startGitHubDeviceFlow(PluginCall call) {
        worker.execute(() -> {
            try {
                JSONObject json = deviceFlow.requestCode();
                JSObject result = new JSObject();
                result.put("deviceCode", json.getString("device_code"));
                result.put("userCode", json.getString("user_code"));
                result.put("verificationUri", json.optString("verification_uri", "https://github.com/login/device"));
                result.put("interval", json.optInt("interval", 5));
                result.put("expiresIn", json.optInt("expires_in", 900));
                call.resolve(result);
            } catch (Exception error) {
                call.reject("GitHub Device Flow failed: " + error.getMessage(), error);
            }
        });
    }

    @PluginMethod public void pollGitHubDeviceFlow(PluginCall call) {
        String deviceCode = call.getString("deviceCode", "");
        worker.execute(() -> {
            try {
                JSONObject json = deviceFlow.poll(deviceCode);
                JSObject result = new JSObject();
                if (json.has("access_token")) {
                    String access = json.getString("access_token");
                    vault.saveGitHubAccessToken(access);
                    result.put("authorized", true);
                } else {
                    result.put("authorized", false);
                    result.put("error", json.optString("error", "authorization_pending"));
                }
                call.resolve(result);
            } catch (Exception error) {
                call.reject("GitHub authorization polling failed: " + error.getMessage(), error);
            }
        });
    }

    @PluginMethod public void backupToken(PluginCall call) {
        String passphrase = call.getString("passphrase", "");
        worker.execute(() -> {
            try {
                String token = vault.getToken();
                String access = vault.getGitHubAccessToken();
                if (token == null) throw new IllegalStateException("No DeepSeek userToken saved");
                if (access == null) throw new IllegalStateException("Sign in to GitHub first");
                JSONObject encrypted = backup.encrypt(token, passphrase);
                String id = backup.save(access, vault.getGistId(), encrypted);
                vault.saveGistId(id);
                JSObject result = new JSObject();
                result.put("saved", true);
                result.put("gistId", id);
                call.resolve(result);
            } catch (Exception error) {
                call.reject("Gist backup failed: " + error.getMessage(), error);
            }
        });
    }

    @PluginMethod public void restoreToken(PluginCall call) {
        String passphrase = call.getString("passphrase", "");
        worker.execute(() -> {
            try {
                String access = vault.getGitHubAccessToken();
                if (access == null) throw new IllegalStateException("Sign in to GitHub first");
                JSONObject encrypted = backup.load(access, vault.getGistId());
                String token = backup.decrypt(encrypted, passphrase);
                if (!validator.isValid(token)) throw new IllegalStateException("Restored DeepSeek userToken is expired or invalid");
                vault.saveToken(token);
                JSObject result = new JSObject();
                result.put("restored", true);
                result.put("updatedAt", vault.updatedAt());
                call.resolve(result);
            } catch (Exception error) {
                call.reject("Gist restore failed: " + error.getMessage(), error);
            }
        });
    }
}
