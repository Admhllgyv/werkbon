# Werkbon 2.2 doğrulama kaydı

Bu belge ilk 2.2.0 pilotunun kaydıdır. Sonraki fiş düzeltmesi için
[2.2.1 notlarına](WERKBON_2_2_1_FIS_TR.md) bakın.

Tarih: 4 Aralık 2026. Bu kayıt yerel geliştirme ortamındaki sonuçları anlatır.
GitHub Actions ayrıca bu kaynak sürümü için Android ve sunucu kontrollerini çalıştırır.

## Başarılı kontroller

| Bölüm | Sonuç |
|---|---|
| Android `testDebugUnitTest` | 104 test, 0 hata, 0 atlanan |
| Android `assembleDebug` | BUILD SUCCESSFUL |
| Python ekip servisi | 39 test, 0 hata |
| Web yardımcıları | 6 test, 0 hata |
| APK imzası | APK Signature Scheme v2 doğrulandı |

Komutlar:

```sh
gradle testDebugUnitTest assembleDebug --no-daemon
cd team-service
python -m unittest discover -s tests -v
node --test static/tests/format.test.mjs
```

## Kontrol edilen davranışlar

- Mevcut uygulamanın hesaplama, belge, tema ve yedekleme kontrolleri.
- Fiş toplamı ile KDV/ara toplamın ayrılması; negatif veya belirsiz tutarların önerilmemesi.
- OCR önerisinin mevcut tutarı değiştirmemesi; elle düzeltme, ekranın yeniden oluşması ve
  Kaydet sonrasında fotoğraf/tutar/tarihin korunması.
- Tesseract ile gerçek oluşturulmuş fiş görüntüsünden **12,10 € / 04.12.2026** okunması.
- Çalışan hesapları arasında erişim sınırı, yönetici yetkisi, oturum iptali ve istek doğrulama.
- Saat/fiş revizyonu değişince eski ekran üzerinden onay verilememesi.
- Aynı onay tekrar indirilince saat veya giderin çoğalmaması; kaynak kimliğinin APK yedeğinde korunması.
- İçe aktarımda en güncel yerel proje, çalışan ve fatura kayıtlarının kontrol edilmesi.
- Saat çakışması, yıl sınırında ISO hafta hesabı ve hafta sonu kayıtları.
- 07.00/17.00, 30 dakikalık tekrar, erteleme, izin günü, yaz/kış saati, geç sunucu başlangıcı
  ve kayıt geldiğinde bekleyen hatırlatmanın iptali.
- Mesaj sonucu belirsizken körlemesine tekrar gönderilmemesi; imzalı webhook ve teslim durumları.
- Sunucu veritabanı/fotoğraf yedeğinin bütünlük denetimi.

## APK bilgisi

- Paket: `com.admtechnics.werkbon`
- Sürüm: `2.2.0`, kod `22`
- En düşük Android: API 26
- Evrensel APK: ARM64, ARMv7, x86 ve x86_64
- Boyut: **70.032.881 bayt** (yaklaşık 70 MB / 66,79 MiB)
- Yerelde oluşturulan APK SHA-256:
  `4d110b6b25139b73e4c4b63edb0a3cfedfd2be404e07e19d81b5e5b8b4bf8ac8`
- İmza sertifikası SHA-256:
  `4703889f46ae1e54a61e435c4cf20a53b04e72707fe9530213c4ded1cadcdd69`

Önceki 2.1 kaynak paketindeki aynı geliştirme imza dosyası kullanılmıştır. GitHub'da
ayrıca derlenen APK'nın dosya özeti farklı olabilir; kaynak sürümü ve imza kimliği karşılaştırılır.
OCR modeli ve farklı cihazlar için yerel kütüphaneler APK içindedir.

## Henüz doğrulanmamış canlı adımlar

- Android cihazda kamera/galeriyle ML Kit'in gerçek fiş okuma başarısı.
- Dört gerçek çalışanın telefonlarıyla kullanılabilirlik ve uçtan uca pilot.
- Hostinger/sunucu kurulumu, HTTPS, alan adı ve işletim sistemi yedek zamanlaması.
- Gerçek WhatsApp hesabı, şablon onayı ve telefonlara teslim.
- Web ekranının oturum açıldıktan sonraki tarayıcı etkileşimleri. Oturum akışları API
  testleriyle kontrol edildi; tarayıcıda giriş ekranı görsel olarak incelendi.

Testler gerçek çalışanlara mesaj veya otomatik arama göndermedi. OCR başarısı yüzde yüz
olarak sunulmaz; tutar ve tarih kullanıcı doğrulamasından sonra gider kaydı olur.
