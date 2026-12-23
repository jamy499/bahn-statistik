package de.bahnstatistik;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.ByteArrayInputStream;
import java.io.IOException;

/** Zeigt die mitgelieferte Web-App. Alles unter HOST kommt aus der APK, nicht aus dem Netz. */
public class Start extends Activity {
    static final String HOST = "appassets.androidplatform.net";
    WebView web;
    GeolocationPermissions.Callback wartet;
    String herkunft;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setGeolocationEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.addJavascriptInterface(new Geraet(), "Geraet");
        web.addJavascriptInterface(new GitHub(this), "GitHubApp");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!HOST.equals(u.getHost())) return null;
                String p = u.getPath() == null ? "" : u.getPath().replaceFirst("^/", "");
                if (p.length() == 0) p = "index.html";
                try {
                    return new WebResourceResponse(typ(p), p.endsWith(".jz") || p.endsWith(".woff2") ? null : "utf-8", getAssets().open(p));
                } catch (IOException e) {
                    return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
                }
            }
            @SuppressWarnings("deprecation")
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
                Uri u = Uri.parse(url);
                if (HOST.equals(u.getHost())) return false;
                if ("https".equals(u.getScheme())) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e) { /* kein Browser */ }
                }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
                if (!HOST.equals(Uri.parse(origin).getHost())) { cb.invoke(origin, false, false); return; }
                if (darf()) { cb.invoke(origin, true, false); return; }
                wartet = cb; herkunft = origin;
                requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION}, 1);
            }
        });
        boolean nacht = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (b == null || web.restoreState(b) == null) web.loadUrl("https://" + HOST + "/index.html?d=" + (nacht ? 1 : 0));
    }

    /** Einzige Funktion fuer die Web-App: Bildschirm waehrend der Berechnung anlassen. */
    class Geraet {
        @JavascriptInterface public void wach(final boolean an) {
            runOnUiThread(new Runnable() { @Override public void run() { web.setKeepScreenOn(an); } });
        }
    }

    boolean darf() {
        return checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int n, String[] p, int[] e) {
        if (wartet != null) { wartet.invoke(herkunft, darf(), false); wartet = null; }
    }

    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); web.saveState(b); }

    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }

    static String typ(String p) {
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "text/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".json")) return "application/json";
        if (p.endsWith(".woff2")) return "font/woff2";
        return "application/octet-stream";
    }
}
