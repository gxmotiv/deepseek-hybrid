package com.wskbuild.mydeepseek;

import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;

import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;
import com.getcapacitor.PluginHandle;

/** WebView host. Keeps the existing DeepSeek account OAuth bridge and adds hybrid auth. */
public class MainActivity extends BridgeActivity {
    private DeepSeekAccountPlugin accountPlugin;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(DeepSeekAccountPlugin.class);
        registerPlugin(DeepSeekHybridAuthPlugin.class);
        super.onCreate(savedInstanceState);
        installLoopbackInterceptor();
        enforceWebViewVersion();
    }

    private void enforceWebViewVersion() {
        if (!WebViewGate.isSupported()) WebViewGate.showUnsupported(this);
    }

    private void installLoopbackInterceptor() {
        final Bridge bridge = getBridge();
        if (bridge == null) return;
        final WebView webView = bridge.getWebView();
        if (webView == null) return;
        webView.setWebViewClient(new BridgeWebViewClient(bridge) {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                findAccountPlugin();
                if (accountPlugin != null && accountPlugin.completeFromLoopbackRedirect(uri)) {
                    view.postDelayed(() -> view.loadUrl(bridge.getAppUrl()), 1200);
                    return true;
                }
                return super.shouldOverrideUrlLoading(view, request);
            }
        });
    }

    private void findAccountPlugin() {
        if (accountPlugin != null) return;
        Bridge bridge = getBridge();
        if (bridge == null) return;
        PluginHandle handle = bridge.getPlugin("DeepSeekAccount");
        if (handle != null && handle.getInstance() instanceof DeepSeekAccountPlugin) {
            accountPlugin = (DeepSeekAccountPlugin) handle.getInstance();
        }
    }
}
