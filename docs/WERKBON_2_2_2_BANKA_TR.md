# Werkbon 2.2.2 — banka işlem görüntüsünden gider önerisi

Tarih: 4 Aralık 2026. Bu sürüm 2.2.1'in fiş okuma düzeltmesinin üzerine gelir.

## Sorunun nedeni

İncelenen başarısız örnekler, kart alışverişinin banka uygulamasındaki ayrıntı ekranlarıydı.
OCR tutarı ve eksi işaretini okuyabiliyordu. Fiş/iade okuyucusu negatif tutarı pozitif
masrafa çevirmediği için tutar alanı boş kalıyordu. Bu görüntüler için sorun, fotoğrafın
okunamamasından çok belge türünün doğru yorumlanmamasıydı.

## Yeni davranış

- Okuyucu, birden fazla sabit banka arayüzü işaretini birlikte tanıdığında ayrı banka
  işlem yolunu kullanır. Şimdiki destek, denenen Hollandaca işlem ayrıntısı düzenidir;
  bütün bankalar ve bütün ekran düzenleri için genel başarı iddiası değildir.
- Açık bir kart alışverişi açıklaması, tek ve çelişkisiz EUR tutarı ve başında eksi
  işareti birlikte varsa çıkan para pozitif **gider önerisi** olarak gösterilir.
- Gelen ödeme, iade/ters işlem, havale, bakiye/hesap özeti, yabancı para, çelişkili
  tutarlar veya eksik kuruş bilgisi otomatik masraf tutarı önermez.
- Banka ekranı olarak tanınan görüntü, başka bir satırda TOTAL yazsa bile sıradan
  fiş kurallarına geri düşmez. Sıradan fişlerde negatif/iade kontrolü devam eder.
- `In behandeling` bilgisi, **görüntüdeki** bekleme durumudur. Uygulama bankaya
  bağlanıp işlemin güncel durumunu sorgulamaz veya kesinleştiğini varsaymaz.
- Banka ekranındaki Hollandaca ay adlı tarih ile aynı tarihi gösteren sayısal
  ayrıntı uyuşuyorsa birlikte kabul edilir. Çelişen tarihler kullanıcı kontrolüne kalır.
  Sıradan fişlerin tarih ayrıştırma yolu değişmez.

Android'de **Banka işleminden okunanlar**, **Gider önerisi** ve **İşlem tarihi**
başlıkları gösterilir. Web ekip portalında da banka görüntüsü ve bekleyen işlem
uyarıları vardır. Web API'si görüntü türünü mevcut OCR metninden yeniden tanır;
kullanıcının doğruladığı tutarı, tarihi veya onay durumunu değiştirmez.

## Kullanım

1. 2.2.2'yi mevcut uygulamanın üzerine güncelleme olarak kurun.
2. Tutarı boş kalan kaydı düzenleyip **Yeniden oku** düğmesine basın. Gerekirse aynı
   özgün ekran görüntüsünü galeriden seçin; bunun için yeni masraf oluşturmak gerekmez.
3. Gider önerisini, işlem tarihini ve varsa bekleme uyarısını kontrol edin.
4. Doğruysa **Okunan bilgileri kullan**, ardından **Kaydet** düğmelerine dokunun.

Okuma sonucu tek başına kayıtlı gideri değiştirmez. Webde çalışan doğrulaması ve
yönetici onayı gereklilikleri de devam eder. Bu sürüm banka bağlantısı, ödeme,
fatura gönderimi veya Hostinger dağıtımı yapmaz.

## Örnek doğrulaması ve sınırları

Paylaşılan üç özgün görüntü, yerel sunucu OCR yolundan (görüntü hazırlama → Tesseract
5.5.0 / PSM 6 → ayrıştırıcı) yeniden geçirildi. Üçünde de beklenen tutar ve tarih
çıktı; iki görüntüdeki bekleme bilgisi de korundu. Bu **3 örneklik** doğrulama genel
OCR başarı yüzdesi değildir.

Android ayrıştırıcı ve onay/kayıt arayüzü, kişisel banka bilgileri içermeyen metin
örnekleriyle test edilir. Telefonda çalışan ML Kit motoru bu sunucu testiyle
doğrulanmış sayılmaz; cihazda aynı görüntülerle son kontrol gerekir.

Gerçek banka ekranları, kart/hesap numaraları, kişisel adlar, işlem referansları ve
tam ham OCR metinleri kaynak koduna veya GitHub'a eklenmedi.

## Derleme ve otomatik kontroller

| Kontrol | Sonuç |
|---|---|
| Android birim ve arayüz kontrolleri | 134 test, 0 hata, 0 atlanan |
| Python ekip servisi | 91 test, 0 hata |
| Web yardımcıları | 6 test, 0 hata |
| JavaScript sözdizimi | `node --check` başarılı |
| Android APK derlemesi | `BUILD SUCCESSFUL` |
| APK imzası | v2 doğrulandı; önceki pilot ile aynı sertifika |

Toplam **231 otomatik test** geçti. Buna ek olarak yukarıdaki üç özgün görüntü son
sunucu koduyla yeniden işlendi; beklenen alanların tamamı doğrulandı. Testlerde
banka önerisinin mevcut gideri kendiliğinden değiştirmediği, uygulama ve Kaydet
adımlarından sonra pozitif tutarın saklandığı, görüntü türü/bekleme bilgisinin tekrar
açılışta korunduğu ve webde elle düzeltilen tutarın OCR tarafından geri alınmadığı
kontrol edilir.

Yerelde hazırlanan APK:

- Paket: `com.admtechnics.werkbon`; sürüm `2.2.2`, kod `24`.
- Boyut: **70.068.068 bayt**, yaklaşık 70,1 MB.
- APK SHA-256: `f04b8f9b08d3331bc1aacccdc350659ff9421678f3c91f546ec65ce483cc5b54`.
- İmza sertifikası SHA-256: `4703889f46ae1e54a61e435c4cf20a53b04e72707fe9530213c4ded1cadcdd69`.

GitHub'da yeniden derlenen APK'nın dosya özeti farklı olabilir; kaynak sürümü ve
imza kimliği karşılaştırılır.
