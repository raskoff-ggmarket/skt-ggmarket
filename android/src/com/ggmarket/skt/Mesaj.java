package com.ggmarket.skt;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;

/**
 * 13 Ara 2026 (APK 1.5): uygulama içi Mesajlar. Her ~15 dakikada sunucuya "son görülen mesajdan sonra yeni var mı"
 * diye sorar; başka şubelerden yeni mesaj varsa bildirim gösterir. Uygulama kapalıyken de çalışır
 * (Android pil tasarrufunda aralığı biraz uzatabilir).
 */
public class Mesaj extends BroadcastReceiver {
    static final String KANAL = "mesaj";
    private static final int BILDIRIM_ID = 15, ETIKET_ID = 16;
    private static final java.util.Locale TR = new java.util.Locale("tr", "TR");
    private static final long ARALIK = 15 * 60000L;

    @Override
    public void onReceive(Context ctx, Intent i) {
        final Context c = ctx.getApplicationContext();
        kur(c);
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try { kontrol(c); Guncelle.kontrol(c); } finally { pr.finish(); }
        }).start();
    }

    static void kur(Context c) {
        PendingIntent pi = PendingIntent.getBroadcast(c, 15, new Intent(c, Mesaj.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        c.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + ARALIK, pi);
    }

    /** Sayfa mesajları gösterince çağırır: o ID'ye kadar görüldü, bildirim kalksın. */
    static void goruldu(Context c, long id) {
        SharedPreferences p = Sabah.ayar(c);
        if (id > p.getLong("ms_son", 0)) p.edit().putLong("ms_son", id).apply();
        c.getSystemService(NotificationManager.class).cancel(BILDIRIM_ID);
        c.getSystemService(NotificationManager.class).cancel(ETIKET_ID);
    }

    /** 1.6 (13 Ara 2026): mesajda @şube ya da @herkes var mı (büyük/küçük harf fark etmez) */
    static boolean etiketli(String m, String sube) {
        if (sube == null || sube.isEmpty()) return false;
        java.util.regex.Matcher x = java.util.regex.Pattern.compile("@([^\\s@.,!?:;()]+)").matcher(m);
        String s = sube.toLowerCase(TR);
        while (x.find()) { String e = x.group(1).toLowerCase(TR); if (e.equals(s) || e.equals("herkes")) return true; }
        return false;
    }

    static void kontrol(Context c) {
        SharedPreferences p = Sabah.ayar(c);
        String url = p.getString("url", ""), k = p.getString("k", ""), sube = p.getString("sube", "");
        if (url.isEmpty() || k.isEmpty()) return;
        long son = p.getLong("ms_son", 0);
        JSONObject d;
        try {
            d = Sabah.getir(url + "?k=" + URLEncoder.encode(k, "UTF-8") + "&action=mesajlar&son=" + son
                    + "&t=" + System.currentTimeMillis());
        } catch (Exception e) { return; }      // internet yok: 15 dk sonra yine denenir
        if (!d.optBoolean("ok")) return;
        long yeniSon = d.optLong("son", son);
        if (son == 0) {                         // ilk kurulum: eski mesajlar için bildirim gösterme
            p.edit().putLong("ms_son", yeniSon).apply();
            return;
        }
        JSONArray a = d.optJSONArray("mesajlar");
        int adet = 0;
        String tek = "", tekKim = "", etKim = "", etMetin = "";
        Notification.InboxStyle st = new Notification.InboxStyle();
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null || x.optLong("id") <= son || sube.equals(x.optString("sube"))) continue;   // kendi şubemin mesajı değil
            adet++;
            tekKim = x.optString("sube", x.optString("ad"));
            tek = x.optString("m");
            if (adet <= 6) st.addLine(tekKim + ": " + tek);
            if (etiketli(tek, sube)) { etKim = tekKim; etMetin = tek; }
        }
        p.edit().putLong("ms_son", Math.max(son, yeniSon)).apply();
        if (adet == 0) return;
        kanal(c);
        if (!etKim.isEmpty()) {          // etiketlendim: ayrı, öne çıkan bildirim
            Intent ae = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(MainActivity.MESAJ, true);
            PendingIntent pe = PendingIntent.getActivity(c, 16, ae, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification.Builder be = new Notification.Builder(c, KANAL)
                    .setSmallIcon(android.R.drawable.sym_action_chat).setColor(0xFFF5C542)
                    .setContentTitle("📣 " + etKim + " seni etiketledi").setContentText(etMetin)
                    .setStyle(new Notification.BigTextStyle().bigText(etMetin))
                    .setContentIntent(pe).setAutoCancel(true);
            try { c.getSystemService(NotificationManager.class).notify(ETIKET_ID, be.build()); } catch (SecurityException e) { }
            if (adet == 1) return;       // tek mesajsa ikinci bildirim gösterme
        }
        Intent ac = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(MainActivity.MESAJ, true);
        PendingIntent pi = PendingIntent.getActivity(c, 15, ac, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String baslik = adet == 1 ? "💬 " + tekKim : "💬 " + adet + " yeni mesaj";
        Notification.Builder b = new Notification.Builder(c, KANAL)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setColor(0xFF1B5E3B)
                .setContentTitle(baslik)
                .setContentText(adet == 1 ? tek : tekKim + ": " + tek)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setNumber(adet);
        b.setStyle(adet == 1 ? new Notification.BigTextStyle().bigText(tek) : st.setBigContentTitle(baslik));
        try {
            c.getSystemService(NotificationManager.class).notify(BILDIRIM_ID, b.build());
        } catch (SecurityException e) { /* bildirim izni yok */ }
    }

    static void kanal(Context c) {
        NotificationChannel k = new NotificationChannel(KANAL, "Mesajlar", NotificationManager.IMPORTANCE_HIGH);
        k.setDescription("Şubelerden gelen yeni mesajlar");
        c.getSystemService(NotificationManager.class).createNotificationChannel(k);
    }
}
