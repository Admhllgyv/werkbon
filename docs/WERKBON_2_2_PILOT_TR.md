# Werkbon 2.2 — Ekip saatleri ve fotoğraftan fiş okuma

Fiş tutarı okuma düzeltmesi: [2.2.1 kullanım ve doğrulama notları](WERKBON_2_2_1_FIS_TR.md).
Banka işlem görüntüsü desteği: [2.2.2 kullanım ve doğrulama notları](WERKBON_2_2_2_BANKA_TR.md).

## Bu sürümün durumu

Android uygulaması, çalışan web ekranı ve ekip sunucusu birlikte geliştirildi.
Canlı ekip sitesi ve WhatsApp gönderimi henüz kurulmadı. Kaynak kodun veya APK'nın hazır
olması çalışanlara mesaj gönderildiği anlamına gelmez.

**Fiş okuma APK içinde hemen denenebilir.** Ekipten saat toplamak için sunucu kurulumu gerekir.
Checkinatwork, otomatik telefon araması ve zorla cihaz alarmı bu sürümde yoktur.

## 1. Telefonda fiş fotoğrafını okutma

Werkbon'da ilgili günün gider bölümünü açın. Fotoğraf çekin veya galeri/dosyadan seçin.
Uygulama fotoğrafın metnini telefonda okur; tarih ve toplam tutar önerisini gösterir.
`Okunan bilgileri kullan` ile alanları doldurup kontrol edin, sonra gideri kaydedin.
Fotoğrafın okunması tek başına gideri kesinleştirmez. Proje ve gider türü yine seçilir.

- Okuma modeli APK'nın içindedir; modelin ayrıca indirilmesi gerekmez.
- Türkçe, Hollandaca, Fransızca ve İngilizce toplam/tarih etiketleri desteklenir.
- KDV, ara toplam, çelişkili toplam, negatif/iade toplamı ve başka para birimleri
  güvenilir bir euro tutarı olarak otomatik kabul edilmez.
- Okunamayan alan boş kalabilir; fotoğraf korunur ve elle tamamlanır.
- Mevcut tutarınız kendiliğinden değiştirilmez; öneriyi uygulamak sizin seçiminizdir.
- Fişin basılı tarihi ayrıca saklanır. Fiş tarihi ile kaydı açtığınız iş günü farklıysa
  uyarı gösterilir; seçtiğiniz çalışma günü sessizce değiştirilmez.

Gerçek telefon, ışık ve fiş kalitesine bağlı okuma başarısı pilotta kontrol edilmelidir.
Android ekran ve metin çözümleme testleri, gerçek cihazdaki ML Kit kamera testinin yerini tutmaz.

### Gerçek arayüz kodundan test görüntüsü

Bu görüntü Android ekran testinde örnek OCR metniyle alındı. Üstteki mevcut tutar/tarih
ile aşağıdaki okuma önerisi ayrı gösterilir; bir kamera doğruluk ölçümü değildir.

![Fiş okuma ve doğrulama ekranı](images/receipt-ocr.png)

## 2. Çalışanın sade ekranı

Yönetici dahil dört kişiye ayrı hesap açılabilir. Çalışan yalnızca kendisine atanmış
projeleri ve kendi kayıtlarını görür. Projeler şehir önceliğiyle sıralanır.

Çalışan istediği an projeyi ve başlangıç saatini kaydedebilir. Çıkışta bitiş ve mola
bilgisini ekleyip kontrol için gönderir. Aynı gün farklı projelerde çakışmayan kayıtlar
tutulabilir. Fiş fotoğrafı web ekranından da yüklenir; sunucudaki Tesseract tutar ve
tarih önerir, çalışan doğrular.

Saat ücreti, müşteri faturaları, banka bilgileri veya Billit anahtarları çalışan
servisine taşınmaz.

## 3. Hatırlatma düzeni

Saatler Belçika/Hollanda yerel saatidir; yaz/kış saati hesaba katılır.

| Eksik bilgi | İlk soru | İkinci soru | Yönetici panelinde uyarı |
|---|---|---|---|
| Başlangıç | 07.00 | 07.30 | 08.00 |
| Bitiş | 17.00 | 17.30 | 18.00 |

Saati önceden giren kişi ilgili hatırlatmayı almaz. Yönetici onayı bekliyor olması
yeni hatırlatma sebebi değildir. `Bugün çalışmıyorum` ve kişiye özel çalışma günleri
gereksiz soruları önler. `Henüz başlamadım` veya `Devam ediyorum` seçimi 30, 60 ya da
120 dakika erteleyebilir. Erteleme sonrasındaki tekrar ve yönetici uyarısı da ileri
alınır; normal sabah/akşam tetik saatinden önce soru gönderilmez.

Yönetici uyarısı web panelinde ve APK'nın **Ekip kayıtları → Eksikler** bölümündedir;
bu sürümde telefona push bildirimi değildir. `Çalışanı ara` telefonun arama ekranını
açar. Aramayı yönetici başlatır.

WhatsApp ilk bağlantısı, onaylı Türkçe mesaj şablonundan çalışan sayfasına bağlantı
verir. **WhatsApp sohbetine serbestçe yazılan cevaplar veya WhatsApp'a gönderilen
fotoğraflar bu pilotta otomatik kayda çevrilmez.** Çalışan bağlantıyı açıp formdan
kaydeder. Şablon, resmi hesap ve çalışan bildirim tercihi hazır olmadan gönderim kapalıdır.

## 4. Senin kontrolün ve Werkbon'a aktarım

APK'da **Ayarlar → Ekip kayıtları** üzerinden HTTPS ekip adresi ve yönetici hesabıyla
bağlantı kurulur. Bölüm açıldığında veya `Yenile` seçildiğinde gelen kayıtlar alınır.

1. **Bekleyen:** Saatleri, projeyi ve fişi incele. Uygun kaydı onayla; hatalı çalışma
   kaydını açıklamayla iade et. Ayrıntılar web ekranında düzenlenebilir.
2. **Onaylı:** Yerel çalışan ve proje eşleşmesini kontrol et, `Werkbon'a işle` seç.
3. Kaynak kimliği kabul edilen kaydın içinde saklanır. Bağlantı kopup aynı kayıt tekrar
   alınırsa ikinci saat veya gider satırı oluşmaz.

Onay tek başına telefondaki saatleri değiştirmez. Yerel kayıt başarıyla yazıldıktan
sonra sunucuya aktarıldı bilgisi verilir. Sunucudaki yeni kayıtlar ana çalışma
tablolarına kendiliğinden yazılmaz.

Eski bir APK yedeğine dönüldüğünde `Eski yedekte eksik kalan onayları getir` ile
sunucudaki onaylı geçmiş yeniden alınabilir. Yerelde zaten bulunan kaynak kimlikleri
tekrar eklenmez. Çakışan çalışma saatleri ve faturalanmış proje/haftaya yeni eklemeler
kontrol için durdurulur. Hafta sonu kaydı varsa Werkbon ve özetlerde o günler görünür.

## 5. Canlıya almak için gerekenler

- Docker/Python çalıştırabilen sunucu ve HTTPS alan adı.
- Dört gerçek hesap ve çalışanlara proje atamaları.
- İlk pilot: bir çalışanın bir günlük saati, bir fişi, yönetici onayı ve APK aktarımı.
- Resmi WhatsApp bağlantısı, mesaj şablonu onayı ve çalışanların kendi bildirim tercihleri.
- Sunucu yedeği için otomatik zamanlama, güvenli ikinci konuma kopyalama ve geri yükleme denemesi.

Kurulum, ortam değişkenleri, yedekleme ve sınırlar için
[Ekip servisi kurulum notları](../team-service/README_TR.md) ve
[API sözleşmesi](TEAM_API_CONTRACT.md) dosyalarına bakın.

Mevcut Hostinger paketinin bu sunucuyu çalıştırıp çalıştıramayacağı henüz doğrulanmadı.
Çalışan alanı ayrı bir alt alan adıyla mevcut tanıtım sitesiyle birlikte kullanılabilir;
hesap/alan adı kurulmadan canlı adres varmış gibi sunulmaz.

## Resmi teknik başvurular

- [Android'de ML Kit metin tanıma](https://developers.google.com/ml-kit/vision/text-recognition/v2/android)
- [WhatsApp mesaj şablonları ve onay durumu](https://developers.facebook.com/documentation/business-messaging/whatsapp/templates/overview)
- [Meta API sürümleme](https://developers.facebook.com/docs/graph-api/guides/versioning/)
