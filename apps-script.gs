/**
 * SKT Takip — Google Apps Script arka ucu (v2, 7 Aralık 2026)
 *
 * Yenilikler (v1'e göre):
 *  - Giriş: her çalışan adı + PIN ile girer ("Kullanıcılar" sayfası). Her istek imzalı oturum anahtarı (k) ister;
 *    anahtarsız kimse kayıt okuyamaz, ekleyemez, silemez.
 *  - Şube: çalışan yalnız kendi şubesinin kayıtlarını görür ve siler; yönetici hepsini görür. Şubesi boş eski
 *    kayıtlar herkese görünür (v1'de şube hiç yazılmıyordu).
 *  - Her kayıtta "Ekleyen" (7. sütun) tutulur.
 *  - Telegram anahtarı artık sayfada değil, burada Script Properties'te (TELEGRAM_TOKEN). Rapor "report" işlemiyle.
 *  - Yazma işlemleri kilitli (LockService): aynı anda kayıt giren çalışanlar birbirinin satırını ezmez.
 *  - Ürün listesi önbellekte (6 saat) ve sürüm numaralı: liste değişmediyse uygulama 11.500 ürünü yeniden indirmez.
 *
 *  - v1'deki doPost (girişsiz, bütün SKT sayfasını silip yeniden yazabiliyordu) kaldırıldı; uygulama kullanmıyordu.
 *
 * Kurulum adımları: KURULUM.md
 */

const SAYFA_SKT = 'SKT_DATA';
const SAYFA_URUN = 'Ürün Listesi';
const SAYFA_CAPRAZ = 'Çapraz Barkodlar';
const SAYFA_KULLANICI = 'Kullanıcılar';
const SAYFA_MESAJ = 'Mesajlar';      // 13 Ara 2026: uygulama içi mesajlaşma (Telegram yerine)
const OTURUM_GUN = 30;            // giriş 30 gün geçerli
const URUN_ONBELLEK_SN = 21600;   // 6 saat (CacheService üst sınırı)

// ---------------------------------------------------------------- yardımcılar
function ozellik(ad) { return PropertiesService.getScriptProperties().getProperty(ad) || ''; }
function json(o) { return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON); }
// v1 tabloya kimliğiyle bağlanıyordu (bağımsız script): kimlik Script Properties'te SHEET_ID
function tablo() {
  const id = ozellik('SHEET_ID');
  const t = id ? SpreadsheetApp.openById(id) : SpreadsheetApp.getActiveSpreadsheet();
  if (!t) throw new Error('SHEET_ID özelliği girilmemiş (KURULUM.md 4. adım)');
  return t;
}
let _tz = null;
function tz() { return _tz || (_tz = tablo().getSpreadsheetTimeZone() || 'Europe/Istanbul'); }
function sayfa(ad) { const s = tablo().getSheetByName(ad); if (!s) throw new Error('Sayfa bulunamadı: ' + ad); return s; }
function b64(bytes) { return Utilities.base64EncodeWebSafe(bytes).replace(/=+$/, ''); }
function metin(v) {
  if (v instanceof Date) return Utilities.formatDate(v, tz(), 'yyyy-MM-dd');   // tablonun saat dilimi
  return String(v == null ? '' : v).trim();
}
// İlk satır başlık mı? (Barkod/Ürün/Ad yazıyorsa)
function baslikVar(satirlar) {
  return satirlar.length > 0 && /barkod|ürün|urun|ad\b|tarih|açıklama/i.test(satirlar[0].map(String).join(' '));
}
function veriSatirlari(s) {
  const t = s.getDataRange().getValues();
  return { satirlar: baslikVar(t) ? t.slice(1) : t, ilk: baslikVar(t) ? 2 : 1 };
}
function kilitli(fn) {
  const k = LockService.getScriptLock();
  if (!k.tryLock(20000)) return { ok: false, error: 'Sistem meşgul, tekrar dene' };
  try { return fn(); } finally { k.releaseLock(); }
}

// ---------------------------------------------------------------- oturum
function imzala(p) { return b64(Utilities.computeHmacSha256Signature(p, ozellik('SECRET'))); }
function tokenUret(u) {
  const p = [u.ad, u.sube, u.rol, Date.now() + OTURUM_GUN * 864e5].join('|');
  return b64(Utilities.newBlob(p).getBytes()) + '.' + imzala(p);
}
function tokenCoz(k) {
  if (!k || k.indexOf('.') < 0 || !ozellik('SECRET')) return null;
  const par = k.split('.');
  let p;
  try {
    const a = par[0] + '==='.slice((par[0].length + 3) % 4);
    p = Utilities.newBlob(Utilities.base64DecodeWebSafe(a)).getDataAsString();
  } catch (e) { return null; }
  if (imzala(p) !== par[1]) return null;
  const x = p.split('|');
  if (Date.now() > Number(x[3])) return null;
  return { ad: x[0], sube: x[1], rol: x[2] };
}
function kullanicilar() {
  const c = CacheService.getScriptCache();
  const v = c.get('kullanicilar');
  if (v) return JSON.parse(v);
  const s = tablo().getSheetByName(SAYFA_KULLANICI);
  if (!s) return [];
  const { satirlar } = veriSatirlari(s);
  const liste = satirlar.filter(r => metin(r[0])).map(r => ({
    ad: metin(r[0]).replace(/\|/g, ''),
    sube: metin(r[1]).replace(/\|/g, ''),
    pin: metin(r[2]),
    rol: /y[öo]netici/i.test(metin(r[3])) ? 'yonetici' : 'calisan',
    aktif: !/^(hay[ıi]r|pasif|0|false|yanlış|yanlis)$/i.test(metin(r[4]) || 'evet'),
  }));
  c.put('kullanicilar', JSON.stringify(liste), 300);   // 5 dk: sayfada pasif yapılan kişi en geç 5 dk'da düşer
  return liste;
}
function oturum(k) {
  const t = tokenCoz(k);
  if (!t) return null;
  const u = kullanicilar().find(x => x.ad === t.ad && x.aktif);
  return u ? { ad: u.ad, sube: u.sube, rol: u.rol } : null;
}
function norm(x) { return String(x || '').trim().replace(/\s+/g, ' ').toLocaleLowerCase('tr'); }
// Giriş: listeden şube + PIN (yönetici de kendi şubesiyle girer; rolü Kullanıcılar sayfasından gelir).
// Aynı şubede birden çok satır varsa PIN'i tutan satır seçilir.
function subeler() {
  const g = {};
  kullanicilar().filter(x => x.aktif && x.sube).forEach(x => { g[norm(x.sube)] = g[norm(x.sube)] || x.sube; });
  return Object.values(g).sort((x, y) => x.localeCompare(y, 'tr'));
}
function giris(sube, pin) {
  const s = norm(sube); pin = String(pin || '').trim();
  if (!ozellik('SECRET')) return { ok: false, error: 'Kurulum yapılmamış: Apps Script\'te "kurulum" fonksiyonunu çalıştır' };
  const c = CacheService.getScriptCache(), anahtar = 'hata_' + s;
  const n = Number(c.get(anahtar) || 0);
  if (n >= 5) return { ok: false, error: 'Çok fazla hatalı deneme. 15 dakika sonra tekrar dene.' };
    const u = kullanicilar().find(x => x.aktif && x.pin && x.pin === pin && norm(x.sube) === s);
  if (!s || !u) { c.put(anahtar, String(n + 1), 900); return { ok: false, error: 'Şube ya da PIN hatalı' }; }
  c.remove(anahtar);
  return { ok: true, k: tokenUret(u), ad: u.ad, sube: u.sube, rol: u.rol };
}

// ---------------------------------------------------------------- istekler
function doGet(e) {
  const q = (e && e.parameter) || {};
  const a = q.action || '';
  try {
    if (a === 'login') return json(giris(q.u, q.p));
    if (a === 'subeler') return json({ ok: true, subeler: subeler() });   // girişsiz: yalnız şube adları
    const u = oturum(q.k);
    if (!u) return json({ ok: false, error: 'oturum' });
    switch (a) {
      case 'me': return json({ ok: true, ad: u.ad, sube: u.sube, rol: u.rol });
      case 'load': return json(sktYukle(u));
      case 'products': { const r = urunler(q.v, q.f === '1'); r.g = urunGuncelleme(); return json(r); }
      case 'crossbarcodes': return json({ crossMap: caprazlar() });
      case 'saveskt': return json(kilitli(() => sktKaydet(u, q)));
      case 'delskt': return json(kilitli(() => sktSil(u, q)));
      case 'addproduct': return json(kilitli(() => urunEkle(q)));
      case 'addcross': return json(kilitli(() => caprazEkle(q)));
      case 'ozet': return json(ozet(u));
      case 'report': return json(raporGonder(u.rol === 'yonetici' ? '' : u.sube));
      case 'mesajlar': return json(mesajlar(q.son));
      case 'mesajyaz': return json(kilitli(() => mesajYaz(u, q.m)));
      case 'mesajsil': return json(kilitli(() => mesajSil(u, q.id)));
    }
    return json({ ok: false, error: 'Bilinmeyen işlem: ' + a });
  } catch (err) {
    return json({ ok: false, error: String((err && err.message) || err) });
  }
}

// Büyük veri (Excel/CSV'den ürün listesi) POST ile gelir: ?k=…&action=urunyukle, gövde JSON {liste:[{b,a}], dosya}
// İstemci Content-Type text/plain gönderir (CORS ön isteği olmasın).
function doPost(e) {
  const q = (e && e.parameter) || {};
  try {
    const u = oturum(q.k);
    if (!u) return json({ ok: false, error: 'oturum' });
    let g = {};
    try { g = JSON.parse((e.postData && e.postData.contents) || '{}'); } catch (x) { return json({ ok: false, error: 'Geçersiz veri' }); }
    if (q.action === 'urunyukle') return json(kilitli(() => urunListesiYukle(u, g)));
    return json({ ok: false, error: 'Bilinmeyen işlem: ' + q.action });
  } catch (err) {
    return json({ ok: false, error: String((err && err.message) || err) });
  }
}

// ---------------------------------------------------------------- SKT kayıtları
// SKT_DATA sütunları: Ürün Adı · Barkod · Tarih · Not · ID · Şube · Ekleyen
// 8 Ara 2026 (kullanıcı: "her şubeye aynı parti ürün gidebiliyor, her şube görsün, tek havuz olacak" + "her şube kendi
// sktlerini silebilir, master hepsini"): tüm kayıtlar herkese görünür; değiştirme/silme kaydın şubesinde ve yöneticide.
function duzenleyebilir(u, sube) { return u.rol === 'yonetici' || !sube || sube === u.sube; }
function gorebilir(u, sube) { return true; }
function duzenlemeHatasi(sube) { return 'Bu kaydı yalnız ' + sube + ' şubesi ya da yönetici değiştirebilir'; }

function sktYukle(u) {
  const { satirlar } = veriSatirlari(sayfa(SAYFA_SKT));
  const skts = {};
  satirlar.forEach(r => {
    const b = metin(r[1]); if (!b) return;
    const s = metin(r[5]);
    if (!gorebilir(u, s)) return;
    const k = { id: metin(r[4]), t: metin(r[2]), n: metin(r[3]), s: s, e: metin(r[6]) };
    if (!duzenleyebilir(u, s)) k.m = 1;                    // başka şubenin kaydı: bu kullanıcı yalnız görür
    (skts[b] = skts[b] || []).push(k);
  });
  let notifLog = {};
  const meta = tablo().getSheetByName('META');            // v1: bildirim kaydı META!A1'de
  if (meta) { try { notifLog = JSON.parse(meta.getRange('A1').getValue() || '{}'); } catch (e) { notifLog = {}; } }
  return { skts: skts, notifLog: notifLog };
}

function sktKaydet(u, q) {
  const b = String(q.b || '').trim(), t = String(q.t || '').trim(), id = String(q.id || '').trim();
  if (!b || !/^\d{4}-\d{2}-\d{2}$/.test(t) || !id) return { ok: false, error: 'Eksik bilgi' };
  const s = sayfa(SAYFA_SKT);
  if (baslikVar(s.getRange(1, 1, 1, 7).getValues()) && !metin(s.getRange(1, 7).getValue())) s.getRange(1, 7).setValue('Ekleyen');
  const { satirlar, ilk } = veriSatirlari(s);
  const i = satirlar.findIndex(r => metin(r[4]) === id && metin(r[1]) === b);
  if (i >= 0) {                                        // düzenleme: aynı ID
    const eskiSube = metin(satirlar[i][5]);
    if (!duzenleyebilir(u, eskiSube)) return { ok: false, error: duzenlemeHatasi(eskiSube) };
    s.getRange(ilk + i, 3, 1, 2).setValues([[t, String(q.n || '')]]);
    if (!eskiSube && u.sube) s.getRange(ilk + i, 6).setValue(u.sube);
    return { ok: true };
  }
  const satir = s.getLastRow() + 1;
  s.getRange(satir, 2).setNumberFormat('@');           // barkod metin kalsın (baştaki sıfırlar silinmesin)
  s.getRange(satir, 3).setNumberFormat('@');
  s.getRange(satir, 1, 1, 7).setValues([[String(q.a || ''), b, t, String(q.n || ''), id, u.sube, u.ad]]);
  return { ok: true };
}

function sktSil(u, q) {
  const b = String(q.b || '').trim(), id = String(q.id || '').trim();
  const s = sayfa(SAYFA_SKT);
  const { satirlar, ilk } = veriSatirlari(s);
  const i = satirlar.findIndex(r => metin(r[4]) === id && metin(r[1]) === b);
  if (i < 0) return { ok: true };                      // zaten yok
  if (!duzenleyebilir(u, metin(satirlar[i][5]))) return { ok: false, error: duzenlemeHatasi(metin(satirlar[i][5])) };
  s.deleteRow(ilk + i);
  return { ok: true };
}

// ---------------------------------------------------------------- ürünler (önbellekli, sürümlü)
// Sütunlar başlıktan bulunur (v1 ile aynı): "barkod" ve "ürün/ad" yazan sütunlar; yoksa A ve B
function urunSutunlari(s) {
  const bas = s.getRange(1, 1, 1, Math.max(2, s.getLastColumn ? s.getLastColumn() : 2)).getValues()[0].map(h => String(h).toLowerCase().trim());
  let bc = 0, ac = 1;
  bas.forEach((h, i) => {
    if (h.indexOf('barkod') >= 0 || h.indexOf('barcode') >= 0 || h === 'no') bc = i;
    if (h.indexOf('ürün') >= 0 || h.indexOf('urun') >= 0 || h === 'ad' || h === 'adı' || h.indexOf('açıklama') >= 0) ac = i;
  });
  return { bc: bc, ac: ac };
}
function urunOku() {
  const s = sayfa(SAYFA_URUN);
  const { bc, ac } = urunSutunlari(s);
  const { satirlar } = veriSatirlari(s);
  return satirlar.filter(r => metin(r[bc]) && metin(r[ac])).map(r => ({ b: metin(r[bc]), a: metin(r[ac]) }));
}
function urunler(v, zorla) {
  const c = CacheService.getScriptCache();
  let surum = zorla ? null : c.get('urun_surum');
  if (surum && v && v === surum) return { same: true, v: surum };
  let liste = null;
  if (surum) {
    const n = Number(c.get('urun_parca') || 0);
    const adlar = []; for (let i = 0; i < n; i++) adlar.push('urun_' + i);
    const p = c.getAll(adlar);
    if (n && Object.keys(p).length === n) liste = JSON.parse(adlar.map(x => p[x]).join(''));
  }
  if (!liste) {
    liste = urunOku();
    const yazi = JSON.stringify(liste);
    surum = b64(Utilities.computeDigest(Utilities.DigestAlgorithm.MD5, yazi, Utilities.Charset.UTF_8)).slice(0, 12);
    const PARCA = 30000;                               // önbellek değeri en çok 100 KB; Türkçe harf 2 bayt
    const kayit = { urun_surum: surum, urun_parca: String(Math.ceil(yazi.length / PARCA)) };
    for (let i = 0; i * PARCA < yazi.length; i++) kayit['urun_' + i] = yazi.slice(i * PARCA, (i + 1) * PARCA);
    try { c.putAll(kayit, URUN_ONBELLEK_SN); } catch (e) { /* önbellek dolu: bir sonraki istekte sayfadan okunur */ }
    if (v && v === surum) return { same: true, v: surum };
  }
  return { products: liste, v: surum };
}
function urunEkle(q) {
  const b = String(q.b || '').trim(), a = String(q.a || '').trim();
  if (!b || !a) return { ok: false, error: 'Barkod ve ürün adı gerekli' };
  const s = sayfa(SAYFA_URUN);
  const { bc, ac } = urunSutunlari(s);
  if (veriSatirlari(s).satirlar.some(r => metin(r[bc]) === b)) return { ok: false, error: 'Ürün zaten listede var' };
  const satir = s.getLastRow() + 1;
  s.getRange(satir, bc + 1).setNumberFormat('@');
  s.getRange(satir, bc + 1).setValue(b);
  s.getRange(satir, ac + 1).setValue(a);
  CacheService.getScriptCache().remove('urun_surum');
  return { ok: true };
}

function urunGuncelleme() {
  try { return JSON.parse(ozellik('URUN_GUNCELLEME') || 'null'); } catch (e) { return null; }
}
// Yönetici Excel/CSV'den listeyi yükler: "Ürün Listesi" sayfası tamamen yenilenir (yalnız Barkod + Ürün Adı).
function urunListesiYukle(u, g) {
  if (u.rol !== 'yonetici') return { ok: false, error: 'Yalnız yönetici ürün listesi yükleyebilir' };
  const gorulen = {}, satirlar = [];
  (Array.isArray(g.liste) ? g.liste : []).forEach(x => {
    const b = String((x && x.b) || '').trim(), a = String((x && x.a) || '').trim().replace(/\s+/g, ' ');
    if (!b || !a || gorulen[b]) return;
    gorulen[b] = 1; satirlar.push([b, a]);
  });
  if (satirlar.length < 10) return { ok: false, error: 'Listede yeterli ürün yok (' + satirlar.length + ')' };
  const s = sayfa(SAYFA_URUN);
  s.clearContents();
  s.getRange(1, 1, satirlar.length + 1, 1).setNumberFormat('@');   // barkod metin (baştaki sıfırlar kalsın)
  s.getRange(1, 1, 1, 2).setValues([['Barkod', 'Ürün Adı']]);
  s.getRange(2, 1, satirlar.length, 2).setValues(satirlar);
  const bilgi = { zaman: Utilities.formatDate(new Date(), tz(), "yyyy-MM-dd'T'HH:mm"), ekleyen: u.ad, adet: satirlar.length,
                  dosya: String(g.dosya || '').slice(0, 120) };
  PropertiesService.getScriptProperties().setProperty('URUN_GUNCELLEME', JSON.stringify(bilgi));
  CacheService.getScriptCache().remove('urun_surum');
  return { ok: true, adet: satirlar.length, g: bilgi };
}

// ---------------------------------------------------------------- çapraz barkodlar
function caprazlar() {
  const { satirlar } = veriSatirlari(sayfa(SAYFA_CAPRAZ));
  const m = {};
  satirlar.forEach(r => { const a = metin(r[0]), c = metin(r[1]); if (a && c) (m[a] = m[a] || []).push(c); });
  return m;
}
function caprazEkle(q) {
  const ana = String(q.main || '').trim(), cap = String(q.cross || '').trim();
  if (!ana || !cap) return { ok: false, error: 'Barkod eksik' };
  const s = sayfa(SAYFA_CAPRAZ);
  if (veriSatirlari(s).satirlar.some(r => metin(r[1]) === cap)) return { ok: false, error: 'Bu barkod zaten kayıtlı' };
  const satir = s.getLastRow() + 1;
  s.getRange(satir, 1, 1, 2).setNumberFormat('@');
  s.getRange(satir, 1, 1, 2).setValues([[ana, cap]]);
  return { ok: true };
}

// ---------------------------------------------------------------- Telegram raporu
function html(s) { return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;'); }
function gunFarki(t) {
  const bugun = new Date(Utilities.formatDate(new Date(), tz(), 'yyyy-MM-dd') + 'T00:00:00');
  const d = new Date(String(t).slice(0, 10) + 'T00:00:00');
  return Math.round((d - bugun) / 864e5);
}
// 5 gün içinde SKT'si dolan / geçen kayıtlar. ok(s): bu şubenin kaydı dahil mi
function yaklasanlar(ok) {
  const { satirlar } = veriSatirlari(sayfa(SAYFA_SKT));
  const acil = [], krit = [], uyari = [];
  let adlar = null;                                       // eski kayıtlarda ürün adı boş olabilir
  const adBul = b => { if (!adlar) { adlar = {}; urunOku().forEach(p => { adlar[p.b] = p.a; }); } return adlar[b] || b; };
  satirlar.forEach(r => {
    const b = metin(r[1]), t = metin(r[2]), s = metin(r[5]);
    if (!b || !t || !ok(s)) return;
    const d = gunFarki(t);
    if (isNaN(d)) return;
    const x = { ad: metin(r[0]) || adBul(b), b: b, d: d, s: s };
    if (d < 0) acil.push(x); else if (d <= 3) krit.push(x); else if (d <= 5) uyari.push(x);
  });
  return { acil: acil, krit: krit, uyari: uyari };
}
// Android uygulamasının sabah bildirimi: girişteki şubenin (yöneticiye hepsinin) yaklaşan kayıtları
function ozet(u) {
  const y = yaklasanlar(s => gorebilir(u, s));
  const sirala = a => a.sort((x, z) => x.d - z.d);
  return { ok: true, sube: u.sube, rol: u.rol, kayitlar: sirala(y.acil).concat(sirala(y.krit), sirala(y.uyari)) };
}
function raporMetni(sube) {
  const { acil, krit, uyari } = yaklasanlar(s => true);
  const tarih = Utilities.formatDate(new Date(), tz(), 'dd.MM.yyyy');
  // Büyük harfli adları normal yazıma çevir; yabancı adlarda I → ı hatası olmasın (Barilla, Barılla değil)
  const TR = /[çğıöşüÇĞİÖŞÜ]/;
  const kucuk = t => String(t || '').trim().split(/\s+/).map(k => {
    const tr = TR.test(k), l = tr ? k.toLocaleLowerCase('tr') : k.replace(/İ/g, 'i').toLowerCase();
    return l ? (tr ? l[0].toLocaleUpperCase('tr') : l[0].toUpperCase()) + l.slice(1) : l;
  }).join(' ');
  const kes = (t, n) => t.length > n ? t.slice(0, n - 1) + '…' : t;
  const sag = (t, n) => (' '.repeat(n) + t).slice(-n), sol = (t, n) => (t + ' '.repeat(n)).slice(0, n);
  // Telegram'da tablo yok: <pre> eş aralıklı yazıyla hizalı sütunlar (telefon ekranına ~32 karakter sığar)
  const tablo = (baslik, liste, gunBas, gun) => {
    if (!liste.length) return '';
    liste.sort((x, z) => x.d - z.d);
    const G = 6, W = 32 - G, bos = ' '.repeat(G);
    // uzun ürün adı kesilmez, kelime kelime alt satıra sarılır
    const sar = t => t.split(' ').reduce((a, k) => { const s = a[a.length - 1]; if (s && (s + ' ' + k).length <= W) a[a.length - 1] = s + ' ' + k; else a.push(kes(k, W)); return a; }, []);
    let t = sol(gunBas, G) + 'Ürün\n' + '─'.repeat(32) + '\n';
    liste.forEach(x => {
      sar(kucuk(x.ad).replace(/(\d) (?=\S{1,3}( |$))/g, '$1\u00a0')).forEach((s, i) => t += (i ? bos : sol(gun(x), G)) + s + '\n');
      t += bos + x.b + (x.s ? ' · ' + kes(kucuk(x.s), W - 16) : '') + '\n';
    });
    return '\n' + baslik + '\n<pre>' + html(t.trimEnd()) + '</pre>\n';
  };
  let m = '📊 Günlük SKT raporu · ' + tarih + (sube ? ' · ' + html(kucuk(sube)) : '') + '\n';
  m += tablo('🚨 SKT geçmiş', acil, 'Geçen', x => Math.abs(x.d) + 'g');
  m += tablo('🔴 Kritik (0-3 gün)', krit, 'Kalan', x => x.d === 0 ? 'bugün' : x.d + 'g');
  m += tablo('🟡 Uyarı (4-5 gün)', uyari, 'Kalan', x => x.d + 'g');
  const top = acil.length + krit.length + uyari.length;
  m += top ? '\n📦 Toplam ' + top + ' kayıt' : '\n✅ 5 gün içinde SKT dolacak ürün yok.';
  return m;
}
function raporGonder(sube) {
  const token = ozellik('TELEGRAM_TOKEN'), chat = ozellik('TELEGRAM_CHAT');
  if (!token || !chat) return { ok: false, error: 'Telegram ayarı yok (TELEGRAM_TOKEN / TELEGRAM_CHAT)' };
  let m = raporMetni(sube);
  if (m.length > 4000) m = m.slice(0, 3990) + '\n…';    // Telegram mesaj sınırı 4096
  const r = UrlFetchApp.fetch('https://api.telegram.org/bot' + token + '/sendMessage', {
    method: 'post', contentType: 'application/json', muteHttpExceptions: true,
    payload: JSON.stringify({ chat_id: chat, text: m, parse_mode: 'HTML' }),
  });
  const d = JSON.parse(r.getContentText() || '{}');
  return d.ok ? { ok: true } : { ok: false, error: d.description || 'Telegram gönderilemedi' };
}
// Zamanlayıcı her sabah 09:00'da bunu çalıştırır (kurulum fonksiyonu kurar)
function gunlukRapor() { console.log(JSON.stringify(raporGonder(''))); }   // sonuç Yürütme günlüğünde görünür

// ---------------------------------------------------------------- kurulum (editörden BİR KEZ çalıştır)
function kurulum() {
  const p = PropertiesService.getScriptProperties();
  if (!p.getProperty('SECRET')) p.setProperty('SECRET', Utilities.getUuid() + Utilities.getUuid());
  const t = tablo();
  if (!t.getSheetByName(SAYFA_KULLANICI)) {
    const s = t.insertSheet(SAYFA_KULLANICI);
    s.getRange(1, 1, 1, 5).setValues([['Ad', 'Şube', 'PIN', 'Rol', 'Aktif']]).setFontWeight('bold');
    s.getRange('C:C').setNumberFormat('@');           // PIN metin: baştaki sıfır silinmesin
    s.setFrozenRows(1);
  }
  ScriptApp.getProjectTriggers()                       // yalnız saatli tetikleyiciler (eski 09:00 raporu); diğerlerine dokunma
    .filter(tr => tr.getEventType() === ScriptApp.EventType.CLOCK)
    .forEach(tr => ScriptApp.deleteTrigger(tr));
  // 13 Ara 2026: Telegram 09:00 raporu kaldırıldı (kullanıcı isteği); rapor uygulamanın 💬 Mesaj sekmesinde
  CacheService.getScriptCache().removeAll(['kullanicilar', 'urun_surum']);
  Logger.log('Kurulum tamam. "Kullanıcılar" sayfasına çalışanları ekle.');
}
// 13 Ara 2026 (kullanıcı: "Telegram olayını kaldırabilirsin"): 09:00 Telegram tetikleyicisini sil. Editörden BİR KEZ çalıştırıldı.
function telegramKapat() {
  const t = ScriptApp.getProjectTriggers().filter(tr => tr.getHandlerFunction() === 'gunlukRapor');
  t.forEach(tr => ScriptApp.deleteTrigger(tr));
  console.log('Silinen Telegram tetikleyicisi: ' + t.length + ', kalan tetikleyici: ' + ScriptApp.getProjectTriggers().length);
}

// ---------------------------------------------------------------- mesajlar
// 13 Ara 2026 (kullanıcı: "Telegram olmuyor, Raskoff Mesajlar gibi yapsak, kullanıcıların mesaj yazabildiği bir yer"):
// tüm şubeler tek sohbette. "Mesajlar" sayfası sütunları: ID · Zaman · Şube · Ad · Rol · Mesaj. Sayfa yoksa açılır.
const MESAJ_SON = 150;          // ilk açılışta gönderilen son mesaj sayısı
function mesajSayfasi() {
  const t = tablo();
  let s = t.getSheetByName(SAYFA_MESAJ);
  if (!s) {
    s = t.insertSheet(SAYFA_MESAJ);
    s.appendRow(['ID', 'Zaman', 'Şube', 'Ad', 'Rol', 'Mesaj']);
    s.setFrozenRows(1);
    s.setColumnWidth(6, 420);
  }
  return s;
}
function mesajSatirlari() {
  const s = mesajSayfasi(), n = s.getLastRow();
  if (n < 2) return [];
  return s.getRange(2, 1, n - 1, 6).getValues().filter(r => r[0] !== '' && r[5] !== '').map(r => ({
    id: Number(r[0]), z: r[1] instanceof Date ? r[1].toISOString() : String(r[1]),
    sube: String(r[2]), ad: String(r[3]), rol: String(r[4]), m: String(r[5]),
  }));
}
function mesajlar(son) {
  const hepsi = mesajSatirlari(), s = Number(son) || 0;
  const liste = s ? hepsi.filter(x => x.id > s) : hepsi.slice(-MESAJ_SON);
  return { ok: true, mesajlar: liste, son: hepsi.length ? hepsi[hepsi.length - 1].id : 0 };
}
function mesajYaz(u, m) {
  m = String(m || '').replace(/\r/g, '').trim();
  if (!m) return { ok: false, error: 'Mesaj boş' };
  if (m.length > 1000) return { ok: false, error: 'Mesaj çok uzun (en çok 1000 karakter)' };
  if (/^[=+\-@]/.test(m)) m = "'" + m;          // tabloda formül gibi çalışmasın
  const s = mesajSayfasi(), hepsi = mesajSatirlari(), pr = PropertiesService.getScriptProperties();
  // sayaç ayrı tutulur: son mesaj silinse de aynı ID yeniden verilmez (telefonlar "son görülen ID"ye göre sorar)
  const id = Math.max(Number(pr.getProperty('MESAJ_ID')) || 0, hepsi.length ? hepsi[hepsi.length - 1].id : 0) + 1;
  pr.setProperty('MESAJ_ID', String(id));
  const z = new Date();
  s.appendRow([id, z, u.sube, u.ad, u.rol, m]);
  return { ok: true, mesaj: { id: id, z: z.toISOString(), sube: u.sube, ad: u.ad, rol: u.rol, m: m.replace(/^'/, '') } };
}
function mesajSil(u, id) {
  id = Number(id);
  const s = mesajSayfasi(), n = s.getLastRow();
  if (!id || n < 2) return { ok: false, error: 'Mesaj bulunamadı' };
  const v = s.getRange(2, 1, n - 1, 3).getValues();
  for (let i = 0; i < v.length; i++) {
    if (Number(v[i][0]) !== id) continue;
    if (u.rol !== 'yonetici' && String(v[i][2]) !== u.sube) return { ok: false, error: 'Yalnız kendi mesajını silebilirsin' };
    s.deleteRow(i + 2);
    return { ok: true };
  }
  return { ok: false, error: 'Mesaj bulunamadı' };
}
