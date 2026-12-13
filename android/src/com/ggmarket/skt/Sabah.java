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

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * Her sabah 09:00 (telefon saatiyle) sunucudan girişteki şubenin 5 gün içinde dolan / geçmiş SKT'lerini sorar
 * ve varsa tek bir bildirim gösterir. Uygulama kapalıyken de çalışır. İnternet yoksa 30 dk sonra tekrar dener (13:00'e kadar).
 */
public class Sabah extends BroadcastReceiver {
    static final String KANAL = "skt";
    static final String TEKRAR = "tekrar";
    private static final int SAAT = 9, SON_DENEME_SAATI = 13, BILDIRIM_ID = 9;

    static SharedPreferences ayar(Context c) { return c.getSharedPreferences("skt", Context.MODE_PRIVATE); }

    @Override
    public void onReceive(Context ctx, Intent i) {
        final Context c = ctx.getApplicationContext();
        if (!i.getBooleanExtra(TEKRAR, false)) kur(c);       // yarınki alarm
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try { calis(c, false); } finally { pr.finish(); }
        }).start();
    }

    /** Yeniden başlatma / güncelleme sonrası alarmı geri kur. */
    public static class Yeniden extends BroadcastReceiver {
        @Override
        public void onReceive(Context ctx, Intent i) { kur(ctx.getApplicationContext()); Mesaj.kur(ctx.getApplicationContext()); }
    }

    private static PendingIntent pi(Context c, boolean tekrar) {
        Intent i = new Intent(c, Sabah.class).putExtra(TEKRAR, tekrar);
        return PendingIntent.getBroadcast(c, tekrar ? 2 : 1, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    /** Bir sonraki 09:00 alarmı (uyku modunda da çalışır; Android birkaç dakika kaydırabilir). */
    static void kur(Context c) {
        Calendar k = Calendar.getInstance();
        k.set(Calendar.HOUR_OF_DAY, SAAT);
        k.set(Calendar.MINUTE, 0);
        k.set(Calendar.SECOND, 0);
        k.set(Calendar.MILLISECOND, 0);
        if (k.getTimeInMillis() <= System.currentTimeMillis() + 60000) k.add(Calendar.DAY_OF_MONTH, 1);
        AlarmManager am = c.getSystemService(AlarmManager.class);
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, k.getTimeInMillis(), pi(c, false));
    }

    private static void tekrarKur(Context c) {
        if (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) >= SON_DENEME_SAATI) return;
        c.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + 30 * 60000L, pi(c, true));
    }

    static void kanal(Context c) {
        NotificationChannel k = new NotificationChannel(KANAL, "SKT uyarıları", NotificationManager.IMPORTANCE_HIGH);
        k.setDescription("Her sabah 09:00: SKT'si yaklaşan ürünler");
        c.getSystemService(NotificationManager.class).createNotificationChannel(k);
    }

    /** deneme=true: Ayarlar'daki "Şimdi dene" (sonuç ne olursa olsun bildirim gösterir, günlük kaydı tutmaz). */
    static void calis(Context c, boolean deneme) {
        SharedPreferences p = ayar(c);
        String url = p.getString("url", ""), k = p.getString("k", ""), sube = p.getString("sube", "");
        String bugun = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        if (k.isEmpty() || url.isEmpty()) {
            if (deneme) bildir(c, "SKT Takip", "Önce uygulamada şubenle giriş yap.", null, null);
            return;
        }
        if (!deneme && bugun.equals(p.getString("son", ""))) return;   // bugün zaten gösterildi
        JSONObject d;
        try {
            d = getir(url + "?k=" + URLEncoder.encode(k, "UTF-8") + "&action=ozet&t=" + System.currentTimeMillis());
        } catch (Exception e) {
            if (deneme) bildir(c, "SKT Takip", "Bağlantı hatası. İnternetini kontrol edip tekrar dene.", null, null);
            else tekrarKur(c);
            return;
        }
        if (!d.optBoolean("ok")) {
            if ("oturum".equals(d.optString("error"))) {
                p.edit().putString("k", "").putString("son", bugun).apply();
                bildir(c, "SKT Takip", "Oturumun süresi doldu. Bildirim almaya devam etmek için uygulamayı açıp giriş yap.", null, null);
            } else if (deneme) {
                bildir(c, "SKT Takip", "Sunucu hatası: " + d.optString("error"), null, null);
            } else tekrarKur(c);
            return;
        }
        if (!deneme) p.edit().putString("son", bugun).apply();
        sube = d.optString("sube", sube);
        boolean yonetici = "yonetici".equals(d.optString("rol"));
        JSONArray a = d.optJSONArray("kayitlar");
        String baslik = "SKT Takip" + (sube.isEmpty() ? "" : " · " + sube) + (yonetici ? " (tüm şubeler)" : "");
        if (a == null || a.length() == 0) {
            if (deneme) bildir(c, baslik, "✅ 5 gün içinde SKT'si dolan ürün yok.", null, null);
            return;
        }
        int gecmis = 0, bugunSon = 0, yakin = 0;
        Notification.InboxStyle st = new Notification.InboxStyle();
        int satir = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            int g = x.optInt("d");
            if (g < 0) gecmis++; else if (g == 0) bugunSon++; else yakin++;
            if (satir < 7) {
                String isaret = g < 0 ? "🚨 " : g <= 3 ? "🔴 " : "🟡 ";
                String ne = g < 0 ? (-g) + " gün geçti" : g == 0 ? "bugün son gün" : g + " gün kaldı";
                String s = x.optString("s");
                st.addLine(isaret + x.optString("ad") + " — " + ne + (yonetici && !s.isEmpty() ? " [" + s + "]" : ""));
                satir++;
            }
        }
        if (a.length() > 7) st.setSummaryText("+" + (a.length() - 7) + " ürün daha");
        StringBuilder ozet = new StringBuilder();
        if (gecmis > 0) ozet.append(gecmis).append(" ürünün SKT'si geçti");
        if (bugunSon > 0) ozet.append(ozet.length() > 0 ? " · " : "").append(bugunSon).append(" ürün bugün son gün");
        if (yakin > 0) ozet.append(ozet.length() > 0 ? " · " : "").append(yakin).append(" ürün 5 gün içinde");
        bildir(c, baslik, ozet.toString(), st, a.length());
    }

    private static void bildir(Context c, String baslik, String metin, Notification.InboxStyle st, Integer adet) {
        kanal(c);
        Intent ac = new Intent(c, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.LISTE, st != null);       // ürün bildirimi: Liste sekmesi açılsın
        PendingIntent pi = PendingIntent.getActivity(c, 0, ac, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(c, KANAL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setColor(0xFF1B5E3B)
                .setContentTitle(baslik)
                .setContentText(metin)
                .setContentIntent(pi)
                .setAutoCancel(true);
        if (st != null) b.setStyle(st.setBigContentTitle(baslik));
        else b.setStyle(new Notification.BigTextStyle().bigText(metin));
        if (adet != null) b.setNumber(adet);
        try {
            c.getSystemService(NotificationManager.class).notify(BILDIRIM_ID, b.build());
        } catch (SecurityException e) { /* bildirim izni verilmemiş */ }
    }

    static JSONObject getir(String adres) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(adres).openConnection();
        h.setConnectTimeout(20000);
        h.setReadTimeout(40000);                 // Apps Script ilk istekte yavaş uyanabilir
        h.setInstanceFollowRedirects(true);      // script.google.com → googleusercontent.com yönlendirmesi
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] t = new byte[8192];
            int n;
            while ((n = in.read(t)) > 0) o.write(t, 0, n);
            return new JSONObject(o.toString("UTF-8"));
        } finally {
            h.disconnect();
        }
    }
}
