package de.bahnstatistik;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import android.os.PowerManager;

/** Haelt die App am Leben, solange Monate geladen und berechnet werden, und zeigt den Fortschritt an. */
public class Dienst extends Service {
    static final int LAUFEND = 1, FERTIG = 2;
    PowerManager.WakeLock wach;
    WifiManager.WifiLock wlan;

    // Klassen ab Android 8 per Reflection, weil gegen Android 6 gebaut wird
    static Notification meldung(Context c, String titel, String text, int prozent, boolean laeuft) {
        Notification.Builder b;
        String kanal = laeuft ? "laden" : "fertig";
        try {
            Class<?> k = Class.forName("android.app.NotificationChannel");
            Object o = k.getConstructor(String.class, CharSequence.class, int.class).newInstance(kanal, laeuft ? "Laden und Berechnen" : "Fertig", laeuft ? 2 : 3);
            NotificationManager.class.getMethod("createNotificationChannel", k).invoke(c.getSystemService(NOTIFICATION_SERVICE), o);
            b = Notification.Builder.class.getConstructor(Context.class, String.class).newInstance(c, kanal);
        } catch (Exception e) { b = new Notification.Builder(c); }
        Intent i = new Intent(c, Start.class).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        b.setSmallIcon(laeuft ? android.R.drawable.stat_sys_download : android.R.drawable.stat_sys_download_done).setContentTitle(titel).setContentText(text)
            .setOnlyAlertOnce(true).setOngoing(laeuft).setAutoCancel(!laeuft).setContentIntent(PendingIntent.getActivity(c, 0, i, 0x04000000 | PendingIntent.FLAG_UPDATE_CURRENT));
        if (laeuft) b.setProgress(100, Math.max(0, prozent), prozent < 0);
        return b.build();
    }

    static void zeige(Context c, int id, Notification n) { ((NotificationManager) c.getSystemService(NOTIFICATION_SERVICE)).notify(id, n); }

    @SuppressWarnings("deprecation")
    @Override public int onStartCommand(Intent i, int f, int id) {
        startForeground(LAUFEND, meldung(this, "Bahn-Statistik", "Wird vorbereitet …", -1, true));
        if (wach == null) {
            wach = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bahnstatistik:laden");
            wach.acquire(6 * 3600 * 1000L);
            wlan = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "bahnstatistik:laden");
            wlan.acquire();
        }
        return START_NOT_STICKY;
    }

    @Override public void onTaskRemoved(Intent i) { stopSelf(); }

    @Override public void onDestroy() {
        if (wach != null && wach.isHeld()) wach.release();
        if (wlan != null && wlan.isHeld()) wlan.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
