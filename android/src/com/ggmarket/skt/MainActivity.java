package com.ggmarket.skt;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/**
 * SKT Takip: GitHub Pages'teki uygulamayı tam ekran açar. Arayüz sunucudan geldiği için site güncellenince
 * APK'yı yeniden kurmak gerekmez. Sayfa, giriş yapınca oturumu SKTAndroid köprüsüyle buraya verir;
 * Sabah alarmı bu oturumla her gün 09:00'da şubenin yaklaşan SKT'lerini sorup bildirim gösterir.
 */
public class MainActivity extends Activity {
    static final String ADRES = "https://raskoff-ggmarket.github.io/skt-ggmarket/";
    static final String HOST = "raskoff-ggmarket.github.io";
    static final String LISTE = "liste";
    static final String MESAJ = "mesaj";
    static final String GUNCELLE = "guncelle";
    private static final int KAMERA = 2, BILDIRIM = 1, DOSYA = 3;
    private ValueCallback<Uri[]> dosyaCevap;     // Excel/CSV seçilirken sayfanın beklediği yanıt
    private boolean listeAc = false;             // bildirime basıldı: sayfa yüklenince Liste sekmesi
    private static final String LISTE_JS =
            "(function(){if(window.goTab){try{setFilter('all');}catch(e){}goTab('list');window.scrollTo(0,0);}})()";
    private static final String MESAJ_JS = "(function(){if(window.goTab){goTab('mesajlar');}})()";
    private boolean mesajAc = false;             // mesaj bildirimine basıldı: sayfa yüklenince Mesaj sekmesi
    private WebView w;
    private PermissionRequest bekleyen;          // kamera izni sorulurken sayfanın isteği
    private boolean cevrimdisiDenendi = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);                    // oturum + önbellek localStorage'da
        s.setMediaPlaybackRequiresUserGesture(false);    // barkod kamerası
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e) { /* yok */ }
                return true;                              // dış bağlantılar tarayıcıda açılır
            }

            @Override
            public void onPageStarted(WebView v, String url, Bitmap f) { cevrimdisiDenendi = false; }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (listeAc) { listeAc = false; v.evaluateJavascript(LISTE_JS, null); }
                if (mesajAc) { mesajAc = false; v.evaluateJavascript(MESAJ_JS, null); }
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                // İnternet yoksa sayfanın son kayıtlı hâlini aç (veriler zaten telefonda önbellekte)
                if (r.isForMainFrame() && !cevrimdisiDenendi) {
                    cevrimdisiDenendi = true;
                    v.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);
                    v.loadUrl(ADRES);
                    v.postDelayed(() -> v.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT), 3000);
                }
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest r) {
                runOnUiThread(() -> {
                    if (!HOST.equals(r.getOrigin().getHost())) { r.deny(); return; }
                    if (checkSelfPermission("android.permission.CAMERA") == PackageManager.PERMISSION_GRANTED) {
                        r.grant(r.getResources());
                    } else {
                        bekleyen = r;
                        requestPermissions(new String[]{"android.permission.CAMERA"}, KAMERA);
                    }
                });
            }

            /** <input type=file>: ürün listesi (Excel/CSV) seçimi. WebView bunu kendisi açamaz. */
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (dosyaCevap != null) dosyaCevap.onReceiveValue(null);
                dosyaCevap = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.ms-excel",
                        "text/csv", "text/comma-separated-values", "text/plain", "application/octet-stream"});
                try {
                    startActivityForResult(Intent.createChooser(i, "Ürün listesi seç"), DOSYA);
                } catch (Exception e) {
                    dosyaCevap = null;
                    Toast.makeText(MainActivity.this, "Dosya seçici açılamadı", Toast.LENGTH_LONG).show();
                    return false;
                }
                return true;
            }
        });
        w.addJavascriptInterface(new Kopru(this), "SKTAndroid");
        setContentView(w);
        listeAc = getIntent().getBooleanExtra(LISTE, false);
        mesajAc = getIntent().getBooleanExtra(MESAJ, false);
        if (getIntent().getBooleanExtra(GUNCELLE, false)) Guncelle.baslat(this);
        if (b != null) w.restoreState(b);
        else w.loadUrl(ADRES);

        Sabah.kanal(this);
        Sabah.kur(this);
        Mesaj.kur(this);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, BILDIRIM);
        }
    }

    /** Uygulama zaten açıkken bildirime basıldı */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        if (i.getBooleanExtra(LISTE, false)) w.evaluateJavascript(LISTE_JS, null);
        if (i.getBooleanExtra(MESAJ, false)) w.evaluateJavascript(MESAJ_JS, null);
        if (i.getBooleanExtra(GUNCELLE, false)) Guncelle.baslat(this);
    }

    @Override
    public void onRequestPermissionsResult(int kod, String[] izin, int[] sonuc) {
        if (kod == KAMERA && bekleyen != null) {
            if (sonuc.length > 0 && sonuc[0] == PackageManager.PERMISSION_GRANTED) bekleyen.grant(bekleyen.getResources());
            else bekleyen.deny();
            bekleyen = null;
        }
    }

    @Override
    protected void onActivityResult(int kod, int sonuc, Intent veri) {
        super.onActivityResult(kod, sonuc, veri);
        if (kod != DOSYA || dosyaCevap == null) return;
        Uri u = (sonuc == RESULT_OK && veri != null) ? veri.getData() : null;
        dosyaCevap.onReceiveValue(u != null ? new Uri[]{u} : null);   // iptalde de yanıt şart, yoksa düğme bir daha açılmaz
        dosyaCevap = null;
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        w.saveState(b);
    }

    @Override
    public void onBackPressed() {
        if (w.canGoBack()) w.goBack(); else super.onBackPressed();
    }

    @Override
    protected void onResume() { super.onResume(); w.onResume(); }

    @Override
    protected void onPause() { w.onPause(); super.onPause(); }

    /** Sayfadan çağrılan köprü (index.html: window.SKTAndroid). */
    static class Kopru {
        private final Activity a;
        Kopru(Activity a) { this.a = a; }

        /** Giriş/çıkışta sayfa çağırır. k boşsa çıkış yapılmıştır. */
        @JavascriptInterface
        public void oturum(String url, String k, String sube) {
            // Oturum anahtarı yalnız Google Apps Script adresine gider
            if (url == null || !url.startsWith("https://script.google.com/")) return;
            SharedPreferences.Editor e = Sabah.ayar(a).edit();
            e.putString("url", url).putString("k", k == null ? "" : k).putString("sube", sube == null ? "" : sube);
            e.apply();
        }

        /** 1.7: ana ekrandaki "Güncelle" düğmesi */
        @JavascriptInterface
        public void guncelle() { a.runOnUiThread(() -> Guncelle.baslat(a)); }

        /** Sayfa yeni özellikleri buna göre açar (1.6 = 7: etiket bildirimi, 1.7 = 8: uygulama içi güncelleme) */
        @JavascriptInterface
        public int surum() {
            try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionCode; } catch (Exception e) { return 0; }
        }

        /** Sayfa mesajları gösterdi: bu ID'ye kadar bildirim gösterme */
        @JavascriptInterface
        public void mesajGoruldu(String id) {
            try { Mesaj.goruldu(a, Long.parseLong(id)); } catch (Exception e) { /* geçersiz */ }
        }

        /** Ayarlar › Bildirim › Şimdi dene */
        @JavascriptInterface
        public void dene() {
            a.runOnUiThread(() -> Toast.makeText(a, "Kontrol ediliyor…", Toast.LENGTH_SHORT).show());
            new Thread(() -> Sabah.calis(a, true)).start();
        }

        /** Excel'i İndirilenler'e kaydet (WebView kendisi dosya indiremez). */
        @JavascriptInterface
        public void excel(String ad, String b64) {
            String mesaj;
            try {
                byte[] veri = Base64.decode(b64, Base64.DEFAULT);
                ad = ad.replaceAll("[^A-Za-z0-9_.-]", "_");
                mesaj = "✅ İndirilenler klasörüne kaydedildi: " + ad;
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, ad);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    Uri u = a.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    try (OutputStream o = a.getContentResolver().openOutputStream(u)) { o.write(veri); }
                } else {
                    File f = new File(a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), ad);
                    try (FileOutputStream o = new FileOutputStream(f)) { o.write(veri); }
                    mesaj = "✅ Kaydedildi: " + f.getAbsolutePath();
                }
            } catch (Exception ex) {
                mesaj = "❌ Excel kaydedilemedi";
            }
            final String m = mesaj;
            a.runOnUiThread(() -> Toast.makeText(a, m, Toast.LENGTH_LONG).show());
        }
    }

}
