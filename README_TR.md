# ADM TECHNICS · Werkbon 2.0.0

Bu sürümde sekiz Android ekranının yerleşimi yeniden kuruldu. Referans, gönderdiğiniz lacivert başlıklı ve turuncu vurgulu sekiz ekranlı tasarımdır. Ekran görüntüleri gerçek Jetpack Compose arayüzünden, Android / Robolectric test ortamında örnek kayıtlarla alınmıştır.

## Telefona kurulum

1. `Werkbon_V2.0.0.apk` dosyasını telefona indirin.
2. Mevcut Werkbon uygulaması kurulu kalırken APK'yı açın ve **Güncelle** seçeneğini kullanın.
3. Açılışta **Ayarlar → Uygulama bilgisi** bölümünde **2.0.0** yazdığını kontrol edin.

Yeni APK, gönderdiğiniz son kaynak projenin aynı uygulama kimliğini (`com.admtechnics.werkbon`) ve aynı imza anahtarını kullanır. Sürüm kodu 18'den 20'ye yükseltilmiştir. Telefondaki kurulumun imzası ayrıca okunamadı; Android imza uyuşmazlığı bildirirse mevcut uygulamayı silmeden hata mesajını paylaşın.

Uygulama güncellemesinde çalışma kayıtları ve ayarlar için aynı dosya adları ve veri yapıları kullanılır. Kurulumdan önce güncel yedeğinizi saklayın. Mevcut JSON yedekleme yöntemi, fiş fotoğraflarını ve PDF dosyalarını içermez.

## GitHub'a tam kaynak yükleme

`Werkbon_V2.0.0_Tam_Proje.zip` bir kaynak proje paketidir; ZIP dosyasını tek dosya olarak depoya yüklemek derleme kodunu değiştirmez.

1. ZIP'i bilgisayarda açın. En üst düzeyde `app`, `.github`, `gradle`, `build.gradle.kts` ve `settings.gradle.kts` bulunur.
2. Bu içeriği deponun ana dizinine, aynı adlardaki dosyaların yerine yükleyin. `app` klasörünü mevcut `app` klasörünün içine koymayın. Doğru kaynak yolu `app/src/main/java/com/admtechnics/werkbon/` olmalıdır.
3. Değişikliği kaydedin. GitHub Actions içindeki **Build APK** işlemi testleri çalıştırır ve APK oluşturur.
4. Başarılı işlemde `werkbon-apk` çıktısını indirin; içindeki `app-debug.apk` telefona kurulabilir.

Bu pakette bütün kaynak dosyaları vardır; parça kod bulup yapıştırmak gerekmez. Eski kaynak ZIP'inde ana dizinde duran kullanılmayan `ProjectsScreen.kt` ve `res/xml` altındaki yanlışlıkla tekrarlanmış kaynak klasörleri yeni tam projeye alınmadı. Asıl `ProjectsScreen.kt` dosyası uygulamanın Java/Kotlin kaynak dizinindedir.

## Yeni arayüz

| Ekran | Yerleşim |
| --- | --- |
| İş Yönetimi | Haftalık gezinme, koyu toplam bandı, proje/çalışan sayıları, günlük grafik ve hızlı işlemler |
| Werkbon | Beş kısa gün satırı, düzenleme paneli, haftalık toplam ve proje PDF listesi |
| Projeler | Kompakt ekleme formu, arama ve müşteri bilgili proje listesi |
| Faturalar | Bestelling PDF, yıl/hafta/proje, saat ve gider özeti, vergi, toplam, gönderim kontrolü ve geçmiş |
| Özet | Aylık/haftalık seçim, metrikler, grafik, çalışma ve gider ayrıntıları |
| Aylık | Hafta listesi, yatay aylık toplam, çalışan ücretleri ve giderler |
| Proforma | Yeni proforma formu, hesap ayrıntıları, durum filtreleri ve kayıt geçmişi |
| Ayarlar | Müşteri, çalışan, ücret, tema, firma, kategori, yedek ve Billit ayarları |

Başlık ve alt menü bütün sayfalarda ortaktır. Telefon dar olduğunda veya yazı büyütüldüğünde alt menü yatay kaydırılabilir; sekiz bölüm doğrudan erişilebilir. Seçim, düzenleme ve PDF işlemleri yuvarlatılmış alt panellerde açılır.

İlk açılışta referans tasarımın turuncu teması uygulanır. Sonraki tema seçiminiz saklanır. Tema rengi düğmelere, seçimlere, simgelere ve grafiklere uygulanır. Firma logosunun kendi turuncu rengi korunur. Android uygulama simgesi aynı orijinal logo ile uyarlanabilir biçimde tanımlandı.

## İşleyiş ve veri uyumu

- `Store.kt`, `BillitManager.kt`, `Bestelling.kt` ve `PdfMaker.kt` gönderdiğiniz son sürümle aynıdır. Mevcut veri dosyalarının yapısı değiştirilmedi.
- Billit bağlantısı mevcut **sandbox** adresini kullanır. Bu çalışma sırasında harici bir fatura gönderilmedi.
- FVDL BE ve NL müşteri kayıtları ayrı kalır. Sipariş referansı müşterinin PDF'inden alınır; yeni bir BE referansı üretilmez.
- Mevcut fatura numaralandırması, aynı sipariş / aynı müşteri-proje-hafta tekrarını engelleyen kontrol ve doğrudan haftalık fatura akışı korunur.
- FVDL için 2026'da €46,61 ve 2027'de €48,00 kuralı, ana sayfa ve rapor tahminlerine de uygulanır. Diğer müşteriler kendi kayıtlı ücretlerini kullanır.
- Ana sayfada eşleşmeyen müşteri/proje varsa kısmi toplam açıkça belirtilir ve eksik projeler görülebilir. Yanlış bir müşteri tahmin edilerek tutar tamamlanmaz.
- Çalışma ve gider düzenleme panelleri **Kaydet** ile kaydeder. Vazgeçmek mevcut kaydı değiştirmez.
- Daha önce kullanılmış proje kodu, eski kayıtların bağlantısını korumak için düzenleme ekranında sabittir; proje adı düzenlenebilir.
- Yeni proformaların oluşturulan PDF dosyası uygulama içinde ayrıca saklanır. Geçmişten açılan bu dosya, kaydedilen özgün PDF'dir. Eski kayıtta PDF dosyası yoksa bu durum açıkça belirtilir; dönemin formundan güncel bilgilerle yeniden PDF hazırlanabilir.
- Fatura geçmişindeki düzenleme yalnızca uygulamadaki yerel kayıt içindir; Billit'teki faturayı değiştirmez.

## Doğrulama

Gerçek Android derlemesi: `assembleDebug` **başarılı**.

Otomatik testler: **24 test, 0 hata, 0 atlanan test**.

- 6 veri uyumu / hesap / referans / tekrar engeli kontrolü.
- 13 gerçek Compose ekranı ve panel yerleşimi kontrolü.
- 3 finans arayüzü kontrolü: doğrudan fatura kontrol adımı, aynı işin tekrar engellenmesi ve saklanan PDF'nin yeniden açılması.
- 2 çalışma / gider kontrolü: açık kaydetme davranışı ve virgüllü tutarın doğru saklanması.

393 dp ekranlar, 360 dp dar ekran ve %130 yazı ölçeği incelendi. İmza sertifikası gönderdiğiniz kaynak projedeki anahtarla karşılaştırıldı; eşleşiyor.

### Doğrulamanın sınırı

Bu çalışma fiziksel telefona kurulum içermez. Kamera, Android paylaşım / indirme pencereleri, yerel Android PDF üretimi ve Billit'e canlı ağ isteği cihaz üzerinde doğrulanmadı. Kullanılan Robolectric 4.13 ortamında Android `PdfDocument` motoru çalışmadığı için yeni PDF üretimi uçtan uca doğrulanmış sayılmaz; çalışan PDF üreticisi test aracını memnun etmek için başka bir üreticiyle değiştirilmedi. PDF geçmişini açma testi, geçerli bir örnek PDF'nin byte içeriklerini koruyarak çalıştırılmıştır.

Telefonda ilk kontrol için: mevcut bir haftayı açın, bir çalışma kaydını düzenleyip kaydedin; sonra Werkbon PDF'sini ve bir proformayı oluşturup **Görüntüle** ile açın. Gönderim yapmadan önce Billit ekranındaki yıl, hafta, müşteri ve toplamı kontrol edin.

## Geliştirici için

- Android Gradle Plugin 8.5.2, Gradle 8.7, Kotlin 1.9.24.
- Java 17 hedefi, Android SDK 34, minimum Android API 26.
- Compose BOM 2024.06.00, Kotlin Compose compiler 1.5.14.

```bash
gradle testDebugUnitTest assembleDebug --no-daemon
```

Gradle Wrapper ile eşdeğer komut:

```bash
bash gradlew testDebugUnitTest assembleDebug --no-daemon
```

Testler yalnızca izole örnek kayıt kullanır; Billit'e istek atmaz. Ekranlar `app/build/outputs/design/`, test raporu `app/build/reports/tests/testDebugUnitTest/`, APK `app/build/outputs/apk/debug/app-debug.apk` konumuna yazılır. Yerel SDK yolunuzu Android Studio veya `local.properties` ile belirtin; bu dosya pakete dahil edilmez.
