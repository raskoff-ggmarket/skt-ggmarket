# SKT Takip v1.1 — Kurulum

v1.1 ile gelenler: şube girişi (şube + PIN), şube ayrımı, kayıtlarda "Ekleyen", Telegram anahtarı sunucuda,
aynı anda kayıtta kilit, hızlı açılış. Uygulama (`index.html`) ve sunucu (`apps-script.gs`) **birlikte**
güncellenmeli: yeni uygulama eski sunucuyla, eski uygulama yeni sunucuyla çalışmaz. Adımları sırayla yap ve
3–6. adımları arka arkaya bitir.

## 1. Telegram bot anahtarını yenile
Eski anahtar herkese açık sayfada ve bu deponun geçmişinde duruyor; silmek yetmez, yenilenmeli.
Telegram'da **@BotFather** → `/mybots` → botu seç → **API Token** → **Revoke current token**.
Yeni anahtarı bir yere not et (kimseyle paylaşma, bu depoya yazma).

## 2. Eski sunucu kodunu yedekle
Google Sheets dosyasını aç → **Uzantılar › Apps Script**. Mevcut kodun tamamını kopyalayıp bilgisayarında bir
dosyaya kaydet (geri dönmek gerekirse). Bu yedekte eski Telegram anahtarı var; kimseyle paylaşma.

## 3. Yeni kodu yapıştır
Apps Script'teki kodu silip bu depodaki `apps-script.gs` dosyasının tamamını yapıştır → **Kaydet**.

## 4. Gizli ayarları gir
Sol menü **⚙️ Proje Ayarları › Komut dosyası özellikleri › Özellik ekle**:

| Özellik | Değer |
|---|---|
| `SHEET_ID` | Google Sheets dosyasının kimliği (eski kodun en üstündeki `SHEET_ID` değeri; tablo adresindeki `/d/` ile `/edit` arası) |
| `TELEGRAM_TOKEN` | 1. adımdaki **yeni** anahtar |
| `TELEGRAM_CHAT` | Raporların gittiği grubun kimliği (eski kodun `TG_CHAT_ID` değeri, `-100…` ile başlar) |

`SECRET` özelliğini elle girme; kurulum kendisi üretir.

## 5. Kurulumu bir kez çalıştır
Kod ekranında üstteki fonksiyon listesinden **kurulum** seç → **Çalıştır** → Google'ın istediği izinleri onayla.
Bu adım:
- giriş anahtarlarını imzalayan gizli `SECRET` değerini üretir,
- **Kullanıcılar** sayfasını açar (Ad · Şube · PIN · Rol · Aktif),
- eski 09:00 rapor zamanlayıcısını (`sendDailyTelegramReport`) silip yenisini (`gunlukRapor`, her gün 09:00 İstanbul) kurar.

## 6. Çalışanları ekle
Sheets'te **Kullanıcılar** sayfasına her çalışan için bir satır:

| Ad | Şube | PIN | Rol | Aktif |
|---|---|---|---|---|
| (çalışanın adı) | (şube adı) | (4–6 haneli) | `yönetici` ya da boş | `evet` / `hayır` |

- **Yönetici** tüm şubeleri görür, raporu tüm şubeler için gönderir. Kendini yönetici olarak ekle.
- **Çalışan** (Rol boş) yalnız kendi şubesinin kayıtlarını görür ve siler.
- Şubesi boş eski kayıtlar herkese görünür. Birine ait olsun istersen Sheets'te `SKT_DATA` sayfasında Şube sütununu doldur.
- İşten ayrılan çalışanın Aktif'ini `hayır` yap: en geç 5 dakikada uygulamadan düşer.
- Girişte listeden **Şube** seçilir + PIN yazılır (yönetici de kendi şubesiyle girer; yetkisi Rol sütunundan gelir) (büyük/küçük harf fark etmez). Aynı şubede birden çok satır olabilir; PIN'leri farklı olmalı. Ad sütunu kayıtlarda "Ekleyen" olarak görünür.

## 7. Yeni sürüm olarak yayınla (adres değişmez)
**Dağıt › Dağıtımları yönet** → mevcut dağıtımın yanındaki ✏️ → **Sürüm: Yeni sürüm** → **Dağıt**.
"Yeni dağıtım" değil, mevcut dağıtımı düzenle: böylece adres aynı kalır ve `index.html`'deki `GS_URL` değişmez.
(Yürüten: Ben · Erişim: Herkes — eskisi gibi.)

## 8. Uygulamayı GitHub'a gönder
Bu klasörde (`~/skt-ggmarket`), depo sahibi hesapla:

```bash
git push origin main
```

GitHub Pages 1–2 dakikada güncellenir. Telefonlarda uygulamayı kapatıp aç; giriş ekranı gelir.

## Sorun olursa
- **"Şube ya da PIN hatalı"**: Kullanıcılar sayfasında şube aynen yazılmış mı, Aktif `evet` mi? 5 hatalı denemeden sonra
  o şube 15 dakika kilitlenir.
- **"Kurulum yapılmamış"**: 5. adımı çalıştır.
- **Rapor gitmiyor**: 4. adımdaki özellikler doğru mu? Telegram'da bot grupta mı?
- **Sheets'te ürün listesini elle değiştirdim, uygulamada görünmüyor**: Ayarlar › Ürün Listesini Güncelle (sunucu
  önbelleği 6 saat; düğme önbelleği atlar).
- **Geri dönmek**: 2. adımdaki eski kodu yapıştırıp 7. adımı tekrarla, GitHub'da önceki `index.html`'e dön.

## Android uygulaması (APK, v1.2)
- İndirme: https://raskoff-ggmarket.github.io/skt-ggmarket/skt-takip.apk (telefonda "bilinmeyen kaynaklara izin ver" bir kez).
- Arayüz GitHub Pages'ten gelir: `index.html` güncellenince APK'yı yeniden kurmak gerekmez.
- Bildirim: her sabah 09:00 uygulama sunucuya `action=ozet` ile sorar, şubede 5 gün içinde dolan/geçmiş SKT varsa
  bildirim gösterir (kapalıyken de). Ayarlar › Bildirim › "Şimdi dene" ile denenir. Oturum 30 gün; dolunca bildirim
  "uygulamayı açıp giriş yap" der.
- Derleme: `android/build.sh` (Mac, Homebrew openjdk@17 + Android SDK). İmza anahtarı depoda değil:
  `~/android/skt-takip.jks` + `~/android/skt-takip.pass` — kaybolursa eski kurulumların üstüne güncelleme yapılamaz.
  Yeni sürümde `VC` (sürüm kodu) artırılmalı: `VC=2 VN=1.1 ./android/build.sh`.
