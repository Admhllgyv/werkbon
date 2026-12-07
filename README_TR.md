# ADM TECHNICS · Werkbon 2.1.0

Bu sürüm, 2.0 tasarımı üzerine günlük kullanım ve veri koruma iyileştirmeleri ekler. Uygulama kimliği `com.admtechnics.werkbon`, sürüm kodu `21`, sürüm adı `2.1.0`'dır. Tam kaynak paketi bütün Kotlin dosyalarını, kaynakları, Gradle ayarlarını, imza anahtarını ve testleri içerir; parça kod arayıp yapıştırmanız gerekmez.

## GitHub üzerinden kurulum

1. `Werkbon_V2.1.0_Tam_Proje.zip` dosyasını bilgisayarda açın.
2. İçindeki `app`, `.github`, `gradle` klasörlerini ve ana dizindeki dosyaları mevcut deponuzun **ana dizinine** yerleştirin. ZIP dosyasını tek dosya olarak depoya yüklemek kaynak kodu güncellemez; `app` klasörü başka bir `app` klasörünün içine girmemelidir.
3. Değişikliği kaydedin. **Actions → Build APK** işlemi otomatik testleri ve APK derlemesini çalıştırır.
4. Başarılı işlemde `werkbon-apk` çıktısını indirin; içindeki `app-debug.apk` dosyasını telefonda açın.
5. Mevcut uygulama kurulu kalırken **Güncelle** ile devam edin. **Ayarlar → Uygulama bilgisi** bölümünde `2.1.0` görmelisiniz.

Bu paket, önceki 2.0 paketinin uygulama kimliğini ve imza anahtarını kullanır. Android yine de imza uyuşmazlığı bildirirse mevcut uygulamayı silmeden hata mesajını paylaşın. Telefondaki kurulumun gerçek imzasına bu çalışma sırasında erişilmedi.

## İlk açılışta üç ayar

### Gözen için proforma gerekmemesi

**Ayarlar → Firmalar / Müşteriler → Gözen** kaydını açın. **Proforma onayı gerekli** kutusunu kaldırıp kaydedin.

- Bu müşteriye doğrudan haftalık fatura hazırlanmaya devam edilir.
- Eski, onay yöntemi ayrıca kaydedilmemiş Gözen belgeleri artık bekleyen onay sayısına dahil edilmez; **Onay gerekmiyor** görünür.
- İsterseniz aynı bölümden isteğe bağlı bir **çalışma dökümü** PDF'si oluşturabilirsiniz.
- Yeni belgeler, oluşturuldukları andaki onay yöntemini ve müşteri BTW bilgisini saklar. Daha sonra müşteri ayarını değiştirmeniz, yeni sürümde oluşturulmuş belgenin geçmişini yeniden yazmaz.
- Eski müşteri kayıtlarında kutu ilk yüklemede seçili kalır. FVDL gibi onay isteyen müşteriler otomatik olarak değiştirilmez.

### Projeleri şehirden bulmak

**Projeler → ilgili proje → Projeyi düzenle → Proje şehri** alanını doldurun.

Proje listeleri ve Werkbon seçimleri şehir adına göre alfabetik sıralanır. Şehir alanı boş olan eski projelerde proje adı kullanılır. Müşterinin kayıtlı adresi, işin yapıldığı şehir olarak kabul edilmez. Eski çalışma kayıtlarının etiketleri ve proje kodları korunur.

### Otomatik ikinci yedek kopyası

**Ayarlar → Yedekleme** ekranında önce doğrulanan yerel yedeği kontrol edin. Ardından **Otomatik kopya için klasör seç** ile Android'in erişim verdiği bir klasör seçin. Uygulama bu klasörün içinde `ADM_Technics_Yedekler` bölümünü kullanır.

Seçilen klasör telefonun içindeyse, bu kopya telefon kaybına karşı koruma sağlamaz. Telefon dışında koruma için klasörü desteklenen bir bulut sağlayıcısıyla eşitleyin veya **Tam yedeği dosyaya kaydet** ile bilgisayarınızda / cihaz dışında da saklayın. Her bulut sağlayıcısı Android klasör seçimini desteklemez; buluta eşitlemenin tamamlandığını uygulama bağımsız olarak doğrulayamaz. Ekrandaki durum, dosyanın seçtiğiniz sağlayıcıya yazılıp geri okunarak doğrulanmasını bildirir.

## Kullanım değişiklikleri

| Bölüm | 2.1.0 davranışı |
| --- | --- |
| Ana sayfa / Werkbon | Haftalık toplam kartları aynı yüksekliği kullanır. Büyük yazı boyutlarında da birlikte büyür. |
| Saat girişi | Başlangıç ve bitiş için 24 saatlik halka saat; isteyen için klavye seçeneği. |
| Mola | Saat biçiminde yazmak yerine hazır süreler ve süre artırma/azaltma. |
| Özet | İlk açılış haftalık. Aylık seçenek aynı yerde bulunur. |
| Çalışma ayrıntıları | Haftalık kayıtlar günlere; aylık kayıtlar haftalara ve günlere ayrılır. Gün toplamları görünür. |
| Çalışan ücretleri | Haftalık saat, saatlik ücret ve haftalık kazanç birlikte gösterilir. |
| Aylık | Ana yerleşim korunur; hafta ayrıntısında gün grupları kullanılır. |
| Projeler | Şehir alanı, şehir sıralaması, işçilik tutarı, çalışan maliyeti ve belge geçmişi. |
| Proforma | Müşteri bazında onay gerekli / gereksiz akışı. Onaysız belgeler bekleyenler arasında sayılmaz. |
| Firma bilgileri | Seçili logo gerçek küçük görseliyle gösterilir. Yeni logo, firma bilgileri kaydedilene kadar taslakta kalır. |
| Tema | Renk seçenekleri yalnızca tema bölümündedir. Vurgu, başlık/menü, zemin, kart, yazı ve çizgi renkleri ayrı değişebilir. |
| Yedekleme | Dosyaları da içeren doğrulanmış ZIP yedeği, otomatik görevler, ikinci kopya ve kontrollü geri yükleme. |

## Proje tutarları ve geçmiş

Proje ayrıntısında aşağıdaki tutarlar birbirinden ayrıdır:

- **İşçilik geliri:** kayıtlı çalışma saatleri × ilgili müşteri ücreti.
- **Çalışan ücretleri:** kayıtlı çalışma saatleri × Ayarlar'daki güncel çalışan ücreti.
- **Tahmini fatura · KDV hariç:** işçilik ve müşteriye aynı tutarla yansıtılan fiş/giderler.
- **İşçilikten kalan:** işçilik geliri − çalışan ücretleri. Bu değer tahsil edilmiş net kâr değildir; diğer işletme giderleri ve KDV bu hesapta bulunmaz.

Ücreti veya müşteri bağlantısı bulunmayan kayıtlar sıfır ücretmiş gibi kabul edilmez. Kısmi tutar belirtilir; tam bir kalan tutar hesaplanamıyorsa `—` gösterilir. Çalışan ücretleri tarihsel bordro kayıtları değil, mevcut ücretlerle hesaplanan tahminlerdir.

Proje altında Billit aktarım geçmişi, proformalar / çalışma dökümleri ve Werkbon PDF arşivi açılabilir. Yeni oluşturulan PDF'ler ayrı ve değiştirilmeyen kopyalar halinde saklanır. Aynı haftayı yeniden oluşturmak önceki özgün PDF'yi silmez. Eski sürümden gerçekten mevcut olan ve güvenle eşleştirilen Werkbon PDF'leri de gösterilir; bulunmayan dosya için hayali tarih veya gönderim kaydı üretilmez.

PDF oluşturulması, belgenin yazdırıldığı veya müşteriye teslim edildiği anlamına gelmez. Billit'e aktarım da müşteriye gönderim / tahsilat anlamına gelmez. Projeye bağlı geçmişi korumak için kayıtları bulunan projeler silinmez; boş projeler kaldırılabilir.

## Yedekleme nasıl çalışır?

### Kapsam

Tam ZIP yedeği şu dosyaları birlikte taşır:

- Firma, müşteriler, çalışanlar, projeler, tema ve Billit bağlantı bilgileri.
- Haftalık çalışma ve gider kayıtları.
- Proformalar, yerel fatura geçmişi ve oluşturulan belge geçmişi.
- Telefonda mevcut fiş fotoğrafları, logolar ve PDF dosyaları.

Eski sürümden kalma bir görsel zaten eksikse bu durum yedekleme ekranında uyarı olarak gösterilir. Yedekleme eksik bir dosyayı geri yaratamaz. ZIP, Billit bağlantı bilgilerini de içerdiği için seçtiğiniz yedek klasörünün erişimi size ait olmalıdır.

### Zamanlama

- 2.1.0 ilk açılışında mevcut kayıtlar yeni alanlarla kaydedilmeden önce tam yedek alınır.
- Kayıt değişiklikleri kısa gecikmeyle otomatik yedek kuyruğuna alınır.
- Uygulama açıldığında ve arka plana geçtiğinde ayrıca kontrol edilir.
- Android WorkManager ile 15 dakikalık asgari aralıklı ek görev bulunur. Bu kesin bir saat garantisi değildir: Android pil, yük ve arka plan koşulları nedeniyle çalıştırmayı geciktirebilir. Zorla durdurulan uygulamanın arka planda kesintisiz çalışması garanti edilmez.
- Veri değişmediyse doğrulanmış son arşiv yeniden kullanılır. Son işlem sırasında uygulama kapanıp değişiklik işareti kaydedilememiş olsa bile içerik karşılaştırması değişikliği yakalar.
- **Şimdi yedekle**, kullanıcının başlattığı açık bir işlemdir ve sonucu ekranda görünür.

Telefonda en yeni 20 yedeğe kadar, toplam yaklaşık 750 MB sınırıyla saklama yapılır; son iki doğrulanmış yedek korunur. İkinci klasörde en yeni 30 kopya tutulur. Tek arşiv ve toplam açılmış veri için 1 GB sınırı bulunur. Sınır veya depolama/erişim sorunu varsa dosyalar sessizce atlanmaz; işlem başarısız olarak bildirilir ve önceki doğrulanmış yedek korunur.

### Doğrulama ve geri yükleme

Dosyalar liste, boyut ve SHA-256 özetleriyle doğrulanır. Geri yükleme önce ayrı bir çalışma alanında denetlenir. Tam ve geçerli yedek onaylandıktan sonra mevcut dosyalar kurtarma kopyasına alınır. İşlem yarıda kalırsa açılışta işlem günlüğü üzerinden önceki duruma dönülür. Bozuk kayıt dosyası, varsayılan boş verilerle sessizce değiştirilmez; kurtarma ekranı açılır.

Eski JSON yedekleri içe aktarılabilir. Bunlar görsel ve PDF içermez; telefonda zaten var olan dosyalar korunur. Kayıtları gerçekten içermeyen bir dosya, geçerli tam yedekmiş gibi kabul edilmez.

Android'in kendi sistem yedeklemesi kapatılmadı. Uygulamanın ZIP arşivleri ve geçici yedek çalışma dosyaları bu yedekten hariç tutulur; yarıda kalmış geri yüklemeyi onarmak için gereken günlük ve eski dosyalar korunur. Sistem yedeği cihaz ayarlarına, kotaya ve Android koşullarına bağlı ek bir imkândır; uygulama içindeki doğrulanmış tam ZIP ve cihaz dışındaki ikinci kopyanın yerini tutmaz.

## Fatura akışı

Mevcut Billit uç noktası **sandbox** olarak kalır. Fatura numaraları, müşteri sipariş referansları, BE/NL ayrımı ve aynı işin tekrar gönderilmesini engelleyen kontrol korunur. Bu geliştirme sırasında Billit'e gerçek fatura gönderilmedi ve fatura geçmişi temizlenmedi.

FVDL'nin mevcut ücret kuralı 2026 için €46,61 ve 2027 için €48,00'dır. Diğer müşteriler kendi kayıtlı ücretlerini kullanır. Yeni proforma kayıtlarının BTW anlık bilgisi, proje sonradan farklı müşteri kimliğine bağlanırsa yanlış belgenin yeniden kullanılmasını veya yanlış faturayla ilişkilendirilmesini önlemeye yardımcı olur. Birden çok olası eşleşmede otomatik ilişkilendirme yapılmaz.

## Doğrulama ve sınırlar

Son derleme, test sayıları, dosya özetleri ve doğrulama sınırları `docs/DOGRULAMA.md` içindedir. Testler izole örnek veriler kullanır. Ekran görüntüleri gerçek Compose arayüzünden Android / Robolectric ortamında alınır; görsel taslak değildir.

Bu ortamda fiziksel telefona kurulum, Android kamera / dosya sağlayıcısı izin pencereleri, canlı bulut eşitlemesi ve Billit'e gönderim doğrulanamaz. Android'in native PDF çizim motoru Robolectric 4.13 üzerinde uçtan uca çalışmadığı için yeni PDF üretimi cihaz testi gerektirir; özgün PDF dosyalarının byte bütünlüğü ve açılma akışı otomatik olarak kontrol edilir.

## Geliştirici için

- Android Gradle Plugin 8.5.2; Gradle 8.7; Kotlin 1.9.24.
- Java 17 hedefi; compile / target SDK 34; minimum API 26.
- Compose BOM 2024.06.00; Compose compiler 1.5.14.
- WorkManager 2.9.1; DocumentFile 1.0.1.

```bash
bash gradlew testDebugUnitTest assembleDebug --no-daemon
```

GitHub iş akışı aynı test ve derleme görevlerini çalıştırır. İlk derlemede Gradle ve bağımlılıkların indirilmesi için internet gerekir. Yerel SDK yolunuzu Android Studio veya `local.properties` ile belirtin; kişisel SDK yolları kaynak paketine dahil edilmez.

- APK: `app/build/outputs/apk/debug/app-debug.apk`
- Test raporu: `app/build/reports/tests/testDebugUnitTest/`
- Gerçek arayüz görüntüleri: `app/build/outputs/design/`

### Resmî teknik kaynaklar

- [WorkManager: tekrarlayan işler ve sistem kısıtları](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)
- [Android Auto Backup: kapsam, kota ve yedekleme kuralları](https://developer.android.com/identity/data/autobackup)
- [Android dosya / klasör seçimi ve kalıcı erişim](https://developer.android.com/training/data-storage/shared/documents-files)


### Müşteri firmaları — yıllık ücret anlaşmaları
Ayarlar → Müşteri firmaları → firma kartı içinde standart ücret, proforma koşulu ve yıllık ücret anlaşmaları düzenlenir. Bir çalışma yılına (ISO hafta yılı) bir anlaşma bedeli tanımlanır; bu bedel faturanın, proformanın ve tahmini iş tutarının hesaplanmasında kullanılır. Ayrı anlaşma bulunmayan yılda standart ücret kullanılır. İsteğe bağlı sözleşme referansı/notu eklenebilir. FVDL'nin önceki 2026 €46,61 / 2027 €48,00 kuralı, eski tam adlı müşteri kartlarında düzenlenebilir anlaşmalara dönüşür. BE ve NL kartları bağımsızdır. Değişiklikler Müşteriyi kaydet ile uygulanır, mevcut fatura ve proforma kayıtları yeniden fiyatlandırılmaz. Mevcut uygulama yedeği anlaşmaları da içerir.


### Test kayıtlarının güvenli arşivi
Ayarlar → Billit entegrasyonu → Test kayıtları. Yalnızca test olduğundan emin olduğunuz faturaları ve proformaları tek tek seçin, doğrulama kutusunu işaretleyin ve arşivleyin. Eski faturalar ortam bilgisi taşımıyorsa önce Billit'ten doğrulayın; canlı faturalar test arşivine alınamaz. Bağlı fatura test arşivine alınmadan faturalanmış belge arşivlenemez. Test arşivi ekranından kayıtlar geri getirilebilir. Ana liste temizlenir fakat geçmiş kayıt, numara, PDF ve mükerrer gönderim engeli korunur. Billit sunucusundaki faturalar silinmez. Mevcut yedekleme sistemi arşiv bilgilerini de saklar.


## 2.5.1-rc1 test paketi
GitHub Actions'ta Android, Node/MySQL, portal yerleşimi ve eski servis testleri birlikte başarılı olursa **werkbon-2.5.1-rc1-tested-bundle** adlı arşiv oluşur. İçinde aynı kaynak kodundan üretilen `Werkbon_2_5_1_RC1.apk`, `ADM_Ekip_Hostinger_2_5_1_RC1.zip`, kaynak commit/çalıştırma bilgisi ve SHA-256 doğrulama dosyası bulunur. Bu bir test paketidir; otomatik canlı dağıtım yapılmaz. APK sürüm kodu 30, sunucu şeması 11; uygulama kimliği ve mevcut test imzalama ayarı değişmez. Fiziksel telefon imza uyumu ayrıca doğrulanmalıdır. Test anahtarı üretim imzası değildir. APK ilk yükseltme açılışında eski kayıtları yeni alanlarla kaydetmeden önce doğrulanan yerel yedek oluşturur. İkinci kopya için ayrıca mevcut yedeği güvenli bir konumda saklayın.

Sunucu şeması 6'ya yükseltilir. Canlıya geçmeden önce cron ve WhatsApp gönderimlerini durdurun; şifreli sunucu yedeğini doğrulayın, ayrı boş test veritabanına geri yükleyip test edin. Otomatik dağıtımı kapalı tutun. Eski sunucu kodunu yeni şemaya bağlayarak geri dönüş yapmayın. Gerçek WhatsApp pilotu, Meta onayı ve çalışan izni ayrıca doğrulanmalıdır. Test paketinin başarılı olması gerçek telefon veya canlı hosting testinin yerine geçmez.
