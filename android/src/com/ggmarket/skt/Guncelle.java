package com.ggmarket.skt;

import android.app.Activity;
import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;

/**
 * 13 Ara 2026 (APK 1.7, kullanıcı: "her güncelleme uygulama içinden olsun, bildirim gönder yeni sürüm güncelle diye"):
 * surum.json'daki APK sürümü telefondakinden yeniyse bildirim gösterir; "Güncelle" ile APK uygulama içinden indirilir
 * ve Android'in kurulum ekranı açılır (Android sessiz kuruluma izin vermez: kullanıcı bir kez "Güncelle"ye basar).
 */
public class Guncelle {
    static final String SURUM_URL = MainActivity.ADRES + "surum.json";
    static final String APK_URL = MainActivity.ADRES + "skt-takip.apk";
    private static final int BILDIRIM_ID = 20;

    static int buSurum(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode; } catch (Exception e) { return 0; }
    }

    /** Günde bir kez (Mesaj kontrolüyle birlikte) yeni sürüm var mı bak; varsa bir kez bildirim göster. */
    static void kontrol(Context c) {
        SharedPreferences p = Sabah.ayar(c);
        long simdi = System.currentTimeMillis();
        if (simdi - p.getLong("sv_bakildi", 0) < 6 * 3600000L) return;
        p.edit().putLong("sv_bakildi", simdi).apply();
        JSONObject d;
        try { d = Sabah.getir(SURUM_URL + "?t=" + simdi); } catch (Exception e) { return; }
        int yeni = d.optInt("apk"), bu = buSurum(c);
        if (yeni <= bu || yeni == p.getInt("sv_bildirildi", 0)) return;
        p.edit().putInt("sv_bildirildi", yeni).apply();
        Mesaj.kanal(c);
        Intent ac = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(MainActivity.GUNCELLE, true);
        PendingIntent pi = PendingIntent.getActivity(c, 20, ac, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String metin = "SKT Takip " + d.optString("apkAd") + " hazır. Güncellemek için dokun." + (d.optString("not").isEmpty() ? "" : "\n" + d.optString("not"));
        Notification.Builder b = new Notification.Builder(c, Mesaj.KANAL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done).setColor(0xFF1B5E3B)
                .setContentTitle("🆕 Yeni sürüm var").setContentText("SKT Takip " + d.optString("apkAd") + " — güncellemek için dokun")
                .setStyle(new Notification.BigTextStyle().bigText(metin))
                .setContentIntent(pi).setAutoCancel(true);
        try { c.getSystemService(NotificationManager.class).notify(BILDIRIM_ID, b.build()); } catch (SecurityException e) { }
    }

    /** APK'yı indir, bitince kurulum ekranını aç. */
    static void baslat(Activity a) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(a, "SKT Takip'e \"bilinmeyen uygulamaları yükle\" izni ver, sonra tekrar Güncelle'ye bas.", Toast.LENGTH_LONG).show();
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
            } catch (Exception e) { /* ayar ekranı yok */ }
            return;
        }
        File eski = new File(a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "skt-takip.apk");
        if (eski.exists()) eski.delete();
        DownloadManager dm = a.getSystemService(DownloadManager.class);
        DownloadManager.Request r = new DownloadManager.Request(Uri.parse(APK_URL + "?t=" + System.currentTimeMillis()))
                .setTitle("SKT Takip güncelleniyor")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(a, Environment.DIRECTORY_DOWNLOADS, "skt-takip.apk");
        final long id = dm.enqueue(r);
        Toast.makeText(a, "Yeni sürüm indiriliyor…", Toast.LENGTH_SHORT).show();
        BroadcastReceiver bitti = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) != id) return;
                try { a.unregisterReceiver(this); } catch (Exception e) { }
                Uri u = dm.getUriForDownloadedFile(id);
                if (u == null) { Toast.makeText(a, "İndirme başarısız, internetini kontrol edip tekrar dene.", Toast.LENGTH_LONG).show(); return; }
                Intent kur = new Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                try { a.startActivity(kur); } catch (Exception e) { Toast.makeText(a, "Kurulum açılamadı: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
            }
        };
        IntentFilter f = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(bitti, f, Context.RECEIVER_EXPORTED);
        else a.registerReceiver(bitti, f);
    }
}
