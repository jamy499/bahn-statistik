package de.bahnstatistik;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputType;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.widget.EditText;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/**
 * Steuert die Laeufe auf GitHub. Der Token wird in einem Android-Fenster eingegeben, mit einem Schluessel aus dem
 * Android-Keystore verschluesselt und nie an die Web-App gegeben. Moeglich sind nur die drei Aktionen in rufe().
 */
class GitHub {
    static final String NAME = "github-token", DATEI = "bahn.yml";
    final Start app;
    final SharedPreferences ablage;

    GitHub(Start a) { app = a; ablage = a.getSharedPreferences("sicher", 0); }

    SecretKey schluessel() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey k = (SecretKey) ks.getKey(NAME, null);
        if (k != null) return k;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
        return g.generateKey();
    }

    void speichere(String t) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, schluessel());
        byte[] v = c.doFinal(t.getBytes("UTF-8"));
        ablage.edit().putString("iv", Base64.encodeToString(c.getIV(), Base64.NO_WRAP)).putString("t", Base64.encodeToString(v, Base64.NO_WRAP)).apply();
    }

    String token() throws Exception {
        String iv = ablage.getString("iv", null), v = ablage.getString("t", null);
        if (iv == null || v == null) return null;
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, schluessel(), new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
        return new String(c.doFinal(Base64.decode(v, Base64.NO_WRAP)), "UTF-8");
    }

    @JavascriptInterface public boolean tokenDa() { return ablage.getString("t", null) != null; }

    @JavascriptInterface public void tokenLoeschen() { ablage.edit().clear().commit(); }

    @JavascriptInterface public void tokenEingeben() {
        app.runOnUiThread(new Runnable() { @Override public void run() {
            final EditText f = new EditText(app);
            f.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            f.setHint("github_pat_…");
            new AlertDialog.Builder(app).setTitle("GitHub-Token").setMessage("Wird verschlüsselt nur auf diesem Handy gespeichert.").setView(f)
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Speichern", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String t = f.getText().toString().trim();
                        if (!t.matches("github_pat_[A-Za-z0-9_]{20,300}")) { melde("token", 0, "Das ist kein passender Token. Er muss mit github_pat_ anfangen."); return; }
                        try { speichere(t); melde("token", 200, ""); } catch (Exception e) { melde("token", 0, "Der Token konnte nicht gespeichert werden."); }
                    }
                }).show();
        } });
    }

    /** aktion: status, starten oder abbrechen */
    @JavascriptInterface public void rufe(final String id, final String repo, final String aktion, final String daten) {
        new Thread(new Runnable() { @Override public void run() {
            HttpURLConnection c = null;
            try {
                if (!repo.matches("[A-Za-z0-9][A-Za-z0-9-]*/[A-Za-z0-9._-]+") || repo.contains("..")) throw new IllegalArgumentException();
                String t = token(), b = "https://api.github.com/repos/" + repo + "/actions/";
                if (t == null) { melde(id, 401, ""); return; }
                boolean post = !"status".equals(aktion);
                if ("status".equals(aktion)) b += "workflows/" + DATEI + "/runs?per_page=5";
                else if ("starten".equals(aktion)) b += "workflows/" + DATEI + "/dispatches";
                else if ("abbrechen".equals(aktion) && daten.matches("\\d{1,20}")) b += "runs/" + daten + "/cancel";
                else throw new IllegalArgumentException();
                c = (HttpURLConnection) new URL(b).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(15000); c.setReadTimeout(20000);
                c.setRequestProperty("Authorization", "Bearer " + t);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
                c.setRequestProperty("User-Agent", "Bahn-Statistik");
                if (post) {
                    c.setRequestMethod("POST"); c.setDoOutput(true);
                    byte[] k = "starten".equals(aktion) ? new JSONObject().put("ref", "main").put("inputs", new JSONObject(daten)).toString().getBytes("UTF-8") : new byte[0];
                    c.setFixedLengthStreamingMode(k.length); c.getOutputStream().write(k);
                }
                int s = c.getResponseCode();
                InputStream in = s < 400 ? c.getInputStream() : c.getErrorStream();
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                if (in != null) { byte[] p = new byte[8192]; int n; while ((n = in.read(p)) > 0) o.write(p, 0, n); }
                melde(id, s, o.toString("UTF-8"));
            } catch (Exception e) { melde(id, 0, ""); } finally { if (c != null) c.disconnect(); }
        } }).start();
    }

    void melde(String id, int status, String text) {
        final String js = "ghAntwort(" + JSONObject.quote(id) + "," + status + "," + JSONObject.quote(text) + ")";
        app.runOnUiThread(new Runnable() { @Override public void run() { app.web.evaluateJavascript(js, null); } });
    }
}
