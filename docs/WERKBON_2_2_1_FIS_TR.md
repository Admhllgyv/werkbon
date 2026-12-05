# Werkbon 2.2.1 — fiş tutarı okuma düzeltmesi

Banka işlem görüntüleri için sonraki düzeltme: [2.2.2 notları](WERKBON_2_2_2_BANKA_TR.md).

Tarih: 4 Aralık 2026. Bu güncelleme 2.2 ekip pilotunun üzerine hazırlanmıştır.

## Bildirilen sorun

Telefondaki denemelerde fiş tarihleri doğru bulunurken tutarların yaklaşık %50–60'ı
bulunabiliyordu. Bu oran kullanıcının gözlemidir. Tutarı bulunamayan fişlerin özgün
fotoğrafları henüz geliştirme ortamına ulaşmadığı için bu sürüm için gerçek fiş
başarı oranı ölçülmedi.

## Yapılan düzeltmeler

- Önceki sürüm, fotoğrafı OCR'den önce en fazla 1600 piksele ve JPEG 80 kalitesine
  indiriyordu. Bu küçültme yolu değiştirildi. Yeni çıktı en fazla 4096 piksel uzun kenar,
  8 milyon piksel ve JPEG 92 kalitesi ile hazırlanır. Küçük fotoğraflar büyütülmez.
  Örneğin 2000 × 6000 kaynak görüntü, eski yolda 500 × 1500 olurken yeni yolda
  1365 × 4096 olur. Bu ölçüm, metin tanıma doğruluğu ölçümü değildir.
- Bellekte açılan fotoğraf boyutu sınırlıdır. Kamera yönü ve aynalanmış EXIF yönleri
  düzeltilir. Başarısız bir yeniden kodlama kaynak dosyayı yarım bırakmaz.
- Hazırlama arka planda yürür. Bekleyen işin kimliği ekran yeniden oluşurken saklanır;
  tamamlanan fotoğraf tekrar içe alındığında aynı iş için yeniden sıkıştırılmaz.
- `EUR12,34`, `42, 80`, tek başına `BEDRAG` başlığı, dahil KDV toplamları ve
  `TOTAAL` / `EUR` / `42,80` gibi satırlara ayrılmış belirli düzenler desteklenir.
- Para birimi ve negatif/iade kontrolleri güçlendirildi. Birbirinden farklı toplamlar
  otomatik olarak en büyük değer seçilerek çözülmez.
- **Okunan metni göster** bölümü, cihazın gerçekten okuduğu satırları açar. Bu metin
  seçilebilir; açmak masraf tutarını değiştirmez ve otomatik olarak kimseye göndermez.
- **Tarih ayrıştırma kuralları değiştirilmedi.** İş günü/hafta dağılımı da değişmez.
- Web ekip servisine de tutar biçimi ve iade korumaları eklendi. Bu servis henüz
  Hostinger'a kurulmuş veya çalışanlara açılmış değildir.

## Telefonda nasıl denenir?

1. 2.2.1 sürümünü mevcut uygulamanın üzerine güncelleme olarak kurun.
2. Tutarı bulunamayan bir fiş kaydını düzenleyin. Galeriden **özgün fotoğrafı yeniden seçin**
   veya fişin yeni fotoğrafını çekin. Böylece daha ayrıntılı hazırlama yolu kullanılır.
3. Toplam ve tarih önerisini kontrol edin, doğruysa **Okunan bilgileri kullan** ve
   **Kaydet** düğmelerine dokunun. Onaydan önce öneri mevcut tutarı değiştirmez.
4. Tutar hâlâ boşsa **Okunan metni göster** bölümünün ekran görüntüsü ile özgün fiş
   fotoğrafını birlikte paylaşın. Tutar satırının hiç okunmaması ile okunup toplam
   olarak seçilmemesi böylece ayırt edilebilir.

Eski sürümde küçültülmüş bir fotoğrafa **Yeniden oku** demek yeni ayrıştırma kurallarını
kullanır, fakat kaybolmuş görüntü ayrıntısını geri getiremez. Fotoğrafı yeniden seçmek
yeni bir masraf oluşturmayı gerektirmez; mevcut kayıt düzenlenebilir.

## Doğrulama kaydı

| Kontrol | Sonuç |
|---|---|
| Android birim ve arayüz kontrolleri | 118 test, 0 hata, 0 atlanan |
| Python ekip servisi | 61 test, 0 hata |
| Web yardımcıları | 6 test, 0 hata |
| Android APK derlemesi | `BUILD SUCCESSFUL` |
| APK imzası | APK Signature Scheme v2 doğrulandı; önceki pilot ile aynı sertifika |

Toplam **185 otomatik test** geçti. Fotoğraf hazırlama testleri uzun fişin gerçek çıktı
boyutunu, sekiz EXIF yönünün köşe yerleşimini, boyut sınırlarını, geçersiz dosyanın
korunmasını ve hazırlanmış fotoğrafın tekrar içe alımında kaynak URI gerekmemesini
kontrol eder. Arayüz kontrolü, okunan metne bakmanın kayıtlı masrafı değiştirmediğini
doğrular. Test fotoğrafları ve OCR metinleri kontrollü örneklerdir; kullanıcı fişlerinde
ölçülmüş bir tanıma yüzdesi anlamına gelmez.

Yerelde hazırlanan dosya:

- Paket: `com.admtechnics.werkbon`; sürüm `2.2.1`, sürüm kodu `23`.
- Boyut: **69.365.871 bayt**, yaklaşık 69,4 MB.
- APK SHA-256: `980e96be004c44625e6c50e10c91e0beb219ce8b667bdf5dcdadedeaddf348e5`.
- İmza sertifikası SHA-256: `4703889f46ae1e54a61e435c4cf20a53b04e72707fe9530213c4ded1cadcdd69`.

GitHub'da yeniden derlenen APK'nın dosya özeti farklı olabilir; kaynak sürümü ve imza
kimliği karşılaştırılır. Bu sürüm canlı WhatsApp gönderimi veya Hostinger dağıtımı yapmaz.

## Hostinger için sonraki adım

Paylaşılan abonelik ekranında **Unlimited Web Hosting** görünüyor. Hostinger'ın
4 Aralık 2026'da kontrol edilen belgeleri, Business/Unlimited planında Node.js web
uygulaması, MySQL ve kısa cron işleri desteklendiğini belirtiyor. Mevcut Python/FastAPI,
SQLite ve Tesseract/Docker sunucusu bu ortama doğrudan kopyalanarak çalışmaz.

Mevcut paketi kullanmak için sunucu katmanını desteklenen yapıya uyarlamak gerekir;
bu uyarlama 2.2.1 fiş düzeltmesine dahil değildir. Yeni paket satın alınmadan önce
hesaptaki **Web siteleri → Site oluştur / Web sitesi ekle** menüsünde
**Web App / Web uygulaması** seçeneği kontrol edilmelidir. Mevcut ADM TECHNICS sitesini
silmek veya başka sisteme geçirmek bu kontrolün parçası değildir.

Resmî başvuru belgeleri:

- https://www.hostinger.com/support/how-to-deploy-a-nodejs-website-in-hostinger/
- https://www.hostinger.com/support/hostinger-node-js-limits-for-web-and-cloud-plans/
- https://www.hostinger.com/support/connecting-a-hostinger-mysql-database-to-a-node-js-application/
- https://www.hostinger.com/support/how-to-run-cron-jobs-for-node-js-websites-at-hostinger/
