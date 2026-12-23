package de.bahnstatistik;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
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
        // Berechnung nicht drosseln, wenn die App im Hintergrund ist (ab Android 8)
        try { WebView.class.getMethod("setRendererPriorityPolicy", int.class, boolean.class).invoke(web, 2, false); } catch (Exception e) { /* egal */ }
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

    volatile boolean arbeitet;

    /** Funktionen fuer die Web-App: Hintergrunddienst waehrend des Ladens. */
    class Geraet {
        @JavascriptInterface public void arbeit(final boolean an) {
            runOnUiThread(new Runnable() { @Override public void run() { dienst(an); } });
        }
        @JavascriptInterface public void stand(String titel, String text, int prozent) {
            if (arbeitet) Dienst.zeige(Start.this, Dienst.LAUFEND, Dienst.meldung(Start.this, titel, text, prozent, true));
        }
        @JavascriptInterface public void fertig(String titel, String text) {
            Dienst.zeige(Start.this, Dienst.FERTIG, Dienst.meldung(Start.this, titel, text, 0, false));
        }
    }

    void dienst(boolean an) {
        if (an == arbeitet) return;
        Intent i = new Intent(this, Dienst.class);
        if (!an) { arbeitet = false; stopService(i); return; }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2);
        try {
            Context.class.getMethod("startForegroundService", Intent.class).invoke(this, i);
            arbeitet = true;
        } catch (Exception e) { /* laeuft dann nur bei offener App weiter */ }
    }

    @Override protected void onDestroy() { dienst(false); web.destroy(); super.onDestroy(); }

    boolean darf() {
        return checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int n, String[] p, int[] e) {
        if (n == 1 && wartet != null) { wartet.invoke(herkunft, darf(), false); wartet = null; }
    }

    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); web.saveState(b); }

    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else moveTaskToBack(true); }

    static String typ(String p) {
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "text/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".json")) return "application/json";
        if (p.endsWith(".woff2")) return "font/woff2";
        return "application/octet-stream";
    }
}
