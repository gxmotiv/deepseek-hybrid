# Hybrid authentication integration

This branch adds the first native authentication layer for the Android hybrid app.

## Source projects checked

- UI: https://github.com/WSK-build/dsh-plugin-my-deepseek
- Local API engine: https://github.com/adop1344-bot/DeepSeekLocalServer
- Target repository: https://github.com/gxmotiv/deepseek-hybrid

The UI source is a Capacitor Android app. Its existing `DeepSeekAccountPlugin` performs a separate PKCE login against `platform.deepseek.com`; that token is not the browser `userToken` consumed by the local server. The original UI source files have not been changed.

The server source stores browser `userToken` values in its own encrypted `TokenStore`, validates them by requesting `/api/v0/chat/create_pow_challenge`, and exposes OpenAI-compatible `/v1/chat/completions`.

## Files added in this branch

- `android/android/app/src/main/java/com/wskbuild/mydeepseek/auth/DeepSeekUserTokenVault.java`
- `android/android/app/src/main/java/com/wskbuild/mydeepseek/auth/DeepSeekUserTokenProvider.java`
- `android/android/app/src/main/java/com/wskbuild/mydeepseek/auth/DeepSeekTokenValidator.java`
- `android/android/app/src/main/java/com/wskbuild/mydeepseek/auth/GitHubDeviceFlow.java`
- `android/android/app/src/main/java/com/wskbuild/mydeepseek/auth/GistTokenBackup.java`
- `android/android/app/src/main/java/com/wskbuild/mydeepseek/DeepSeekHybridAuthPlugin.java`
- `android/android/app/src/main/java/com/wskbuild/mydeepseek/MainActivity.java`
- `web/src/shared/hybrid-auth-plugin.ts`
- `web/src/components/HybridTokenSettings.tsx`
- `web/src/components/AccountField.tsx`

## Authentication behavior

- DeepSeek browser token is normalized from either a raw token or JSON containing `value`.
- The token is encrypted with an Android Keystore AES-GCM key and is never returned to JavaScript.
- Token save validates against the server's authenticated PoW challenge endpoint.
- GitHub OAuth Device Flow uses the configured public client ID and `read:user gist` scopes; no client secret is used.
- Backup is an unlisted/private Gist named `deepseek-user-token.enc.json`.
- Backup encryption uses PBKDF2-HMAC-SHA256 (310,000 iterations) and AES-256-GCM. Salt, IV and ciphertext are stored in the Gist; the passphrase is only used in memory for the requested operation.

## Remaining integration work

This is an authentication-layer branch, not a finished APK. The engine's foreground service, Ktor routes, PoW client and encrypted server token store still need to be integrated into the Capacitor Android app. The app Gradle configuration, manifest, 32-bit ABI filter and GitHub Actions APK workflow also need to be added and then built/tested. Do not treat this branch as an installable APK until that work and the Actions artifact check are complete.
