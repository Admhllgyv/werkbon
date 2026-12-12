# ADM TECHNICS Ekip — Hostinger kurulumu

Bu paket, çalışanların saat ve fişlerini göndereceği mobil portalın Hostinger sürümüdür.
Node.js 24 + Express + MySQL/MariaDB kullanır. Bu dal Werkbon 2.5.0-rc1 test APK'sı ile eşleşir; yeni hatırlatma, inceleme ve WhatsApp proje eşleştirme API'leri için aynı derlemenin APK ve sunucu paketini kullanın.

**Durum:** Kod ve yerel test paketi hazırdır. Bu belge, Hostinger'da canlı yayın veya
WhatsApp hesabı bağlantısının tamamlandığını ifade etmez. Gerçek çalışan hesapları,
proje atamaları, alan adı ve servis sırları kurulumda tanımlanır.

## 1. Hostinger'da seçilecek yer

Kullanıcının paylaştığı panelde:

**Web siteleri → Unlimited → Site oluştur → Node.js Web Uygulaması**

Portal için ayrı bir site adresi kullanın: öneri `ekip.admtechnics.be`.
Alan adı adımında alt alan adı seçeneği sunulmuyorsa önce geçici `hostingersite.com`
adresiyle kurulabilir; panelin alan adı bağlama adımından alt alan adı eklenir.
`ADM_PUBLIC_URL` her zaman o anda kullanılan tam HTTPS adresiyle aynı olmalıdır.
ADM TECHNICS'in tanıtım sitesi ayrı kalır; mevcut sitenin dosyalarına bu paket yüklenmez.

### GitHub ile kurulum (telefonda ZIP indirmeye gerek yok)

| Alan | Değer |
| --- | --- |
| Kaynak | Mevcut Git deposunu içe aktar / GitHub |
| Depo | `Admhllgyv/werkbon` |
| Dal (Branch) | `werkbon-2.5-adm-apk-3` (yalnızca test; canlıya otomatik dağıtmayın) |
| Kök dizin (Root directory) | `team-node` |
| Framework | `Express` |
| Runtime | `Node.js` |
| Node sürümü | `24.x` |
| Paket yöneticisi | `npm` |
| Build command | `npm run build` |
| Entry file | `server.mjs` |
| Start command sorulursa | `npm start` |
| Output directory sorulursa | `.` |

Paneldeki alanlar framework seçimine göre değişebilir. Giriş dosyası `server.mjs`;
`public` klasörü tek başına uygulama değildir. `team-service` eski Python alternatifi,
`app` ise Android uygulamasıdır; Hostinger kök dizini olarak seçilmez.

Bu dal geliştirme dalıdır. İlk deneme için GitHub bağlantısı kullanılabilir; portal
canlı kullanıma geçerken **otomatik dağıtımı kapatın**, güncellemeleri test ve yedek
sonrasında panelde Redeploy ile uygulayın. Böylece devam eden kod geliştirmesi
çalışanların kullandığı sürümü kendiliğinden değiştirmez.

### ZIP ile alternatif kurulum

Sürüme ait Hostinger ZIP paketi yalnızca sunucu dosyalarını içerir. ZIP'in kökünde
`package.json`, `package-lock.json`, `server.mjs`, `src`, `public` ve `scripts`
bulunur. Bu yöntemde kök dizin `.` olur. Aynı Express/Node/build/entry ayarları geçerlidir.
`node_modules` ve kişisel veriler pakete dahil değildir; bağımlılıklar Hostinger'da kurulur.

## 2. Veritabanı ve ilk yönetici

Hostinger site panelinden **Database / Veritabanı → Connect → Hostinger MySQL**
yoluyla bu portal için ayrı veritabanı oluşturun. Panelin verdiği sunucu, kullanıcı,
veritabanı adı ve parolayı **Environment variables / Ortam değişkenleri** bölümüne girin.
Gerçek parolaları GitHub'a, kod dosyalarına veya sohbet mesajına yazmayın.

| Değişken | Girilecek değer |
| --- | --- |
| `ADM_PUBLIC_URL` | Portalın tam HTTPS adresi; sonuna `/api` eklenmez |
| `DB_HOST` | Hostinger'ın gösterdiği veritabanı sunucusu |
| `DB_PORT` | Genellikle `3306`; panelde farklıysa onu kullanın |
| `DB_USER` | Hostinger'ın verdiği tam veritabanı kullanıcı adı |
| `DB_PASSWORD` | O veritabanının parolası |
| `DB_NAME` | Hostinger'ın verdiği tam veritabanı adı |
| `ADM_BOOTSTRAP_USERNAME` | İlk yönetici için örneğin `yonetici` |
| `ADM_BOOTSTRAP_NAME` | Örneğin `ADM Yönetici` |
| `ADM_BOOTSTRAP_PASSWORD` | Size ait, en az 12 karakterli güçlü ve benzersiz parola |
| `ADM_OUTBOUND_ENABLED` | İlk kurulumda `0` |
| `ADM_OCR_ENABLED` | `1` |

`.env.example` yalnızca alan adlarını ve örnekleri gösterir. `REPLACE_...` yazıları
şifre değildir. Uygulama ilk açılışta bu örnek yönetici parolasını kabul etmez.

İlk açılışta tablolar oluşturulur ve yalnızca hiç yönetici yoksa ilk yönetici eklenir.
Giriş yaptıktan sonra `ADM_BOOTSTRAP_PASSWORD` ve `ADM_BOOTSTRAP_USERNAME` ortam
ayarlarını kaldırıp yeniden dağıtın. Sonraki açılışlar mevcut yöneticinin parolasını
sıfırlamaz. Diğer çalışanları APK'nın Ekip → Hesaplar ve senkronizasyon bölümünden oluşturun.

Veritabanı tabloları InnoDB olmalıdır. Uygulama 8 MB'a kadar fotoğraf aldığı için
`max_allowed_packet` en az 16 MB olmalıdır; daha düşük sunucu ayarı açık bir başlangıç
hatası verir. Veritabanı hesapları bu portalın kendi veritabanıyla sınırlanmalıdır.

`ADM_TRUST_PROXY_HOPS` varsayılan `0`'dır. Hostinger'ın tek güvenilir ters proxy
üzerinden geldiği doğrulanırsa `1` yapılabilir. Doğrulamadan genel `true` kullanmayın.
Bu ayar giriş denemelerinin IP bazında sınırlanmasını etkiler; hesap/rol kontrolünü
ve onay mekanizmasını değiştirmez.

## 3. Çalışan akışı ve Werkbon bağlantısı

1. Yönetici giriş yapar; dört hesabı oluşturur, projeleri ekler ve çalışanlara atar.
2. Çalışan kendi kullanıcı adı ve parolasıyla girer; etkin projelerden seçim yapabilir.
3. Başlangıç, bitiş ve mola kaydedilir. Önceden manuel giriş yapmak mümkündür.
4. Fiş fotoğrafı seçildiğinde tutar/tarih önerisi görünür. Çalışan kontrol ederek kaydeder.
5. Yönetici **Onay bekleyenler** bölümünde kaydı inceler; onaylar veya düzeltme için iade eder.
6. Werkbon'un ekip bağlantısına portalın HTTPS adresi ve yönetici hesabı girilir.
7. Yerel çalışan/proje eşleştirmeleri kontrol edilerek onaylı kayıtlar içeri alınır.

Çalışanın gönderdiği satır, yönetici onayı olmadan APK'nın çalışma kayıtlarına veya
giderlerine eklenmez. Sunucuda sadece onaylanan kayıtlar dışa aktarılır. APK başarıyla
kaydetmeden aktarım bildirimi göndermez; aynı kaynak kimliği tekrar eklenmez.
Aynı çalışan için çakışan çalışma aralıkları ve güncel olmayan onaylar engellenir.
Gün aşan vardiya günlere bölünerek girilir; yanlışlıkla tek güne dönüştürülmez.

WhatsApp 2.5 pilotu, açıkça seçilmiş (en fazla beş) ve izin vermiş çalışan numaralarından gelen
imzalı metin mesajlarını saat veya izin önerisine dönüştürür. Çalışan güncel özetin altındaki
Onayla / Düzenle / İptal düğmelerini kullanır; görünür onay kodu yoktur. Her yeni özet için
önceki düğmeler geçersizleşir. Düzenle ile başlangıç, bitiş, mola ve uygun olduğunda proje
veya izin tarihleri değiştirilebilir. Tamamlanan çalışma ve izin yine APK'da yönetici onayı bekler.
Canlı Meta düğme teslimi ayrı pilot testinde doğrulanmalıdır. Eski bekleyen kodlar kabul edilmez.
Varsayılan olarak kapalıdır. Test aşamasında ADM_OUTBOUND_ENABLED=0 kalmalıdır.
WHATSAPP_PILOT_PHONE, tek test çalışanın ülke kodlu telefonudur. İsteğe bağlı WHATSAPP_PILOT_PHONES, virgülle ayrılmış en fazla beş farklı E.164 numarasıdır ve doluysa eski tek numara ayarının yerine geçer. Geçersiz veya yinelenen numaralar içeren liste sekreteri devre dışı bırakır; her çalışan ayrıca Meta test alıcı listesinde doğrulanmalı, aktif olmalı ve kendi hesabından izin vermelidir. Sohbetler ve onay düğmeleri çalışan bazında ayrıdır. ADM_WHATSAPP_ASSISTANT_ENABLED=1
yalnızca ayrı test ortamında, güncel Meta tokenı ve doğrulanmış mesaj teslimi sonrasında açılır.
Fotoğrafla WhatsApp fiş alımı, genel amaçlı AI sohbeti, Checkinatwork ve otomatik arama henüz yoktur.
Hatırlatmalar için çalışan diline uygun Meta onaylı şablon çevirileri ayrıca tanımlanır.

## 4. Fiş ve banka ekranı okuma

Görüntü işleme ve OCR bu sunucuda yapılır. Paketlenmiş Tesseract.js modeli kullanılır;
fotoğraflar harici bir yapay zekâ/OCR hizmetine gönderilmez ve çalışma sırasında
model indirilmez. JPEG, PNG ve WebP kabul edilir; sınır 8 MB / 16 megapikseldir.

Orijinal fotoğraf ile yönü düzeltilmiş görüntü kopyası, kaydıyla birlikte tek veritabanı
işleminde saklanır. Hostinger'ın sürüm klasörü değiştiğinde fotoğraflar bu klasörle
silinmez. Dosya bütünlüğü SHA-256 ile kontrol edilir.

Küçük kuruş yazılarını okumak için geçici OCR görüntüsü büyütülür; saklanan fotoğraf
gereksiz büyütülmez. OCR en çok 45 saniye çalışır, aynı web sürecinde bir görsel işler.
OCR kapalı, meşgul veya başarısız olduğunda geçerli fotoğraf korunur; alanlar kullanıcı
kontrolüne bırakılır. Tutar bilinmiyorsa sıfır veya tahmini bir tutar kaydedilmez.

Banka işlem ekranları ayrı tanınır. Açıkça bir kart harcaması olan negatif tutar,
pozitif gider **önerisi** olur. Gelen para, iade, döviz, banka bakiyesi veya çelişen
bilgiler otomatik gider önerisine dönüştürülmez. `In behandeling` uyarısı, yüklenen
resimde işlemin beklemede göründüğünü belirtir; bankanın şu anki durumunu sorgulamaz.

## 5. Saat hatırlatmaları

Web uygulamasının içinde sürekli çalışan bir zamanlayıcı yoktur. Hostinger'ın
**Advanced → Cron Jobs** bölümü, `cron.mjs` dosyasını **her beş dakikada** çalıştırır.

- Sorular, APK’dan eşitlenen kişisel çalışma başlangıcında ve bitişinde gider. Kayıt yoksa varsayılan tekrar süresi 120 dakikadır. Örneğin 07:00–15:45 düzeninde sorular 07:00 ve 15:45, tekrarlar 09:00 ve 17:45 olur.
- Sabah ve akşam ön bildirimleri ile tekrar sonrası yönetici paneli uyarısı ayrı ayrı açılabilir. Ön bildirimler ve yönetici uyarısı yeni düzende varsayılan kapalıdır.
- Varsayılan gönderim aralığı 06:00–21:00 ve APK’nın WhatsApp ayarından değiştirilebilir. Otomatik arama yoktur. Önceden kaydedilmiş altı saatli özel düzenler, APK’dan çalışma saatine göre hesaplama seçilene kadar geçerlidir.
- Saatini önceden giren, çalışmadığını işaretleyen veya erteleyen kişiye gereksiz soru gönderilmez.
- Saatler `Europe/Amsterdam` diliminde değerlendirilir; yaz/kış saati test edilmiştir.
- Aynı cron iki kez çalışsa da aynı hatırlatma yeniden gönderilmez.
- Gönderilip gönderilmediği belirsiz kalan mesaj körlemesine tekrar gönderilmez.

Hostinger cron komutu şablonu:

```sh
/opt/alt/alt-nodejs24/root/bin/node --env-file=/home/KULLANICI/domains/ALAN/hbuilds/config/.env /home/KULLANICI/domains/ALAN/hbuilds/current/nodejs/cron.mjs
```

`KULLANICI` ve `ALAN` paneldeki gerçek değerlerle değiştirilir. Zamanlama `*/5 * * * *`
olur. Hostinger cron zamanlayıcısı UTC kullanır; betik kendi içinde Amsterdam saatine
çevirir. Site ortam değişkenleri cron'a kendiliğinden geçmediği için `--env-file`
zorunludur. Komut uzunluğu 255 karakteri geçmemelidir. Paneldeki güncel dosya yolu
kontrol edilerek komut hazırlanır; Node sürümüyle ikili yolu aynı olmalıdır.

WhatsApp için ayrıca resmi işletme hesabı/numarası, geçerli API bilgileri, onaylı
Türkçe mesaj şablonu ve çalışanların kendi hesaplarından açtığı bildirim izni gerekir.
`ADM_OUTBOUND_ENABLED=0` iken hiçbir gerçek mesaj gönderilmez. Henüz bağlı olmayan
kurulumlar panelde bağlantı bekliyor olarak görünür. Çalışanları bu aşamada gerçek
mesajla test etmeyin; önce kurulum ve izin tamamlanır.

## 6. Şifreli yedek ve geri yükleme

MySQL verisi uygulamanın dağıtım klasöründen ayrıdır. Bu, uygulama güncellemesi sırasında
verinin korunmasını sağlar; ayrıca yedek gerekir.

- `ADM_BACKUP_DIR`: `hbuilds`, `public` ve `public_html` dışında, özel ve kalıcı klasör.
  Örnek: `/home/KULLANICI/domains/ALAN/private/adm-backups`.
- `ADM_BACKUP_PASSPHRASE`: yönetici parolasından ayrı, güçlü, en az 16 karakterli sır.
  Bu sır olmadan şifreli yedek açılamaz; ayrı güvenli yerde saklanır.
- `ADM_BACKUP_KEEP`: saklanacak otomatik arşiv sayısı, varsayılan `30`.

Komutlar (`--env-file` site ortam dosyasıyla çalıştırılır):

```sh
node --env-file=/TAM/YOL/.env manage.mjs backup
node --env-file=/TAM/YOL/.env manage.mjs verify /TAM/YOL/arsiv.admbak
node --env-file=/YENI/BOS/VERITABANI.env manage.mjs restore /TAM/YOL/arsiv.admbak
```

Yedek, kullanıcı/proje/saat/gider/onay/aktarım kayıtları ve orijinal fotoğrafları içerir.
Sıkıştırma ve şifreleme akış halinde yapılır; diske şifresiz geçici yedek yazılmaz.
Dosya tamamlanıp doğrulanmadan eski arşivler temizlenmez. Fotoğraf hash'leri ve arşiv
bütünlüğü denetlenir. Geri yükleme yalnızca boş hedef veritabanına yapılır; mevcut
çalışan kayıtlarının üstüne yazmaz. Oturum anahtarları geri yüklenmez, tekrar giriş gerekir.

Geri yüklerken `ADM_OUTBOUND_ENABLED=0` olmalı ve hatırlatma cron'u durdurulmalıdır.
Yedekte sırada veya gönderim sırasında görünen mesajlar sonradan gönderilmiş olabilir;
bu nedenle geri yüklenen bu mesajlar `uncertain` (kontrol gerekli) durumuna alınır.
Veri ve mesaj geçmişi kontrol edilmeden gönderimleri yeniden açmayın. Yedekten sonra
oluşmuş, yedekte hiç bulunmayan işlemleri arşivden çıkarmak mümkün değildir.

Otomatik yedek için ayrı cron komutunda `cron.mjs` yerine `manage.mjs backup` kullanın;
örneğin `0 */6 * * *` ile altı saatte bir. İşletme ihtiyacına göre sıklık artırılabilir.
Sunucudaki arşivleri ayrıca başka bir yerde saklama adımı canlıya geçişte kurulmalıdır.
Bu paket harici bulut yedekleme hesabı oluşturmaz. Aynı hosting hesabındaki tek kopya,
hesabın tamamına erişim kaybına karşı bağımsız yedek sayılmaz.

İlk canlı kullanımdan önce bir örnek saat ve fotoğrafla yedek alınıp boş test
veritabanına geri yüklenmesi denenir. Uygulama başlatma veya kapatma tek başına
kesintisiz yedek garantisi değildir; sunucu cron'u ve yedek sonuçlarının takibi gerekir.

## 7. Geliştirme ve doğrulama

Node 24 ve test veritabanı oluşturma/silme yetkisi olan **yalnızca deneme** MySQL/MariaDB
hesabı gerekir. `ADM_TEST_DB_URL` kesinlikle canlı hesap olmamalıdır.

```sh
npm ci
npm run build
npm run check
ADM_TEST_DB_URL=mysql://TEST_USER:TEST_PASSWORD@127.0.0.1:3306/adm_test npm test
```

Testler kendilerine ait `adm_test_...` veritabanlarını oluşturup temizler. Test hesabı
verilmezse veritabanı gerektiren testler açıkça atlanır; bu sonuç tam doğrulama sayılmaz.
CI'da gerçek MariaDB servisi kurulur ve hiçbir testin atlanmadığı sonuç esas alınır.

Android ve önceki Python sunucu kodu da mevcut GitHub iş akışında doğrulanmaya devam eder.
Özel banka görüntüleri, gerçek çalışan bilgileri, parolalar ve API sırları test deposuna
ve kurulum ZIP'ine konmamıştır.

## Resmi kurulum kaynakları

4 Aralık 2026 tarihinde kontrol edilen Hostinger belgeleri:

- [Node.js uygulaması, kök dizin, giriş dosyası ve dağıtım](https://www.hostinger.com/support/how-to-deploy-a-nodejs-website-in-hostinger/)
- [Hostinger Node.js sınırları](https://www.hostinger.com/support/hostinger-node-js-limits-for-web-and-cloud-plans/)
- [Node.js uygulamasına MySQL bağlama](https://www.hostinger.com/support/connecting-a-hostinger-mysql-database-to-a-node-js-application/)
- [Node.js cron, UTC ve ortam değişkenleri](https://www.hostinger.com/support/how-to-run-cron-jobs-for-node-js-websites-at-hostinger/)


### Standart ve çalışan bazında hatırlatma düzeni
Çalışan ayarlarında standart düzen kullanılabilir veya kişiye özel zamanlama kaydedilebilir. Göreli zamanlamada ön bildirim, yanıtsız tekrar ve panel uyarısı için 5–240 dakika aralık seçilebilir. Ayar değişiklikleri ertesi yerel gün uygulanır; eşitlenen vardiya saatinin değişmesi henüz gönderilmemiş soruyu aynı gün yeniden zamanlar. Belirsiz gönderimler otomatik tekrar edilmez. Eski altı saatli düzenler ve yeni ayarlar aynı şifreli yedekte korunur.


### 2.5 — Şehir ve firma ile WhatsApp kaydı
Yeni çalışma kaydında çalışan şehir ve firma adını belirtir; proje kodu gerekmez. İster ayrı ayrı yazabilir, ister "Dün 07:00-15:45 çalıştım mola 45; şehir: Groningen; firma: FVDL" biçiminde gönderebilir. Sabah onaylanan başlangıç ayrı bir kalıcı kayıt olarak tutulur, akşam tamamlanır. Proje eşleştirmesi Ekip → Onaylar ve kayıtlar bölümünde yönetici tarafından açıkça seçilir. Eşleştirme yalnızca bekleyen çalışma oluşturur; onay ayrı işlemdir. İptal geçmişi saklanır. Eşleştirilmemiş saatler ücret/fatura/imza hesabına girmez; çakışma ve hatırlatma kontrollerine dahildir. Şema 6 yeni tabloyu ekler, v3–v5 arşivleri desteklenir. Çalışan bazında WhatsApp izin kısıtları değişmez; pilot alıcı listesi açıkça yapılandırılır.

### 2.5.1 — Müşteri bazlı imza tercihi ve çalışma durumu bildirimleri
APK müşteri kartındaki imza ve WhatsApp tercihleri, katalog aktarımında siteye eşitlenir. Eski APK bu ayarları silmez. Şema 7 iki yeni tabloyu içerir; v3–v6 şifreli yedekler boş veritabanına yüklenebilir. Düzeltmeye gönderme, isteğe bağlı yönetici kontrolü ve iptal olayları için ayrı WhatsApp gönderim kuyruğu vardır. Gönderim ancak ADM_OUTBOUND_ENABLED=1 ve ADM_WORKFLOW_NOTIFICATIONS_ENABLED=1, açık müşteri tercihi, aktif çalışan izni, benzersiz ve pilot listesinde doğrulanmış telefon, uygun dilin Meta onaylı durum şablonu ve geçerli bağlantıyla çalışır. Onaylı şablonun üç gövde parametresi sırasıyla tarih/proje kodu, yerelleştirilmiş durum, portal HTTPS bağlantısıdır. Düzeltme nedeni güvenli portalda kalır. Cron mevcut düzeni korur, her çalıştırmada en fazla beş durum işler; 24 saatten eski veya değişmiş kayıtlar iptal/süresi doldu olarak işaretlenir, belirsiz gönderimler otomatik tekrar edilmez. Canlı gönderim anahtarları varsayılan kapalıdır. İmza hatırlatma zamanlaması, mail ve finans bildirimleri, çoklu dönem imzası ve onaysız otomatik APK aktarımı henüz tamamlanmadı.


### 2.5.1 — Müşteri bazlı imza hatırlatmaları
Müşteri kartındaki imza gerekli, imza hatırlatması ve WhatsApp bildirimleri tercihlerinin üçü de açık olmalı. Cron son çalışma gününde (varsayılan Cuma, 14:30 sonrası ve saatler tamamlandıktan sonra) ve mevcut haftada başka projeye geçiş kayıtlardan ilk görüldüğü gün eksik imza kapsamını kontrol eder. Bir çalışan/proje/gün için en fazla bir bildirim, yalnızca o haftanın eksik imzalı tamamlanmış tarihleri; örtüşen geçerli imzalar iki kez sayılmaz. Gelecek saatler, imzalanmış kayıtlar, açık/iade edilmiş çalışma, doğrulanmamış bağlı fişler, devam eden düzeltme, izin/çalışılmayan günler için gönderim yapılmaz. Proje değişikliği önceden bilinmez; çalışan yeni projeyi kaydetmeden otomatik geçiş hatırlatması oluşmaz.
ADM_OUTBOUND_ENABLED=1 ve ADM_SIGNATURE_REMINDERS_ENABLED=1, benzersiz izinli pilot telefon, geçerli bağlantı ve çalışanın diline özel onaylı WHATSAPP_SIGNATURE_TEMPLATE_TR / WHATSAPP_SIGNATURE_LANGUAGE_TR (diğer diller için NL, RO, EN, FR, DE, BG) gereklidir. Ayrı imza şablonunun gövde parametreleri: proje kodu, eksik tarih listesi, portal HTTPS bağlantısı. Metin şablonu örneği: "ADM Technics: {{1}} projesinde {{2}} tarihlerindeki Werkbon imzanız eksik. Yetkiliye imzalatmak için {{3}} adresini açın." Meta onayı alınmadan etkinleştirmeyin. Genel son-gün başlama saati ADM_SIGNATURE_REMINDER_CLOCK (varsayılan 14:30, Amsterdam/Brüksel yerel saat). Cron bir çalıştırmada en fazla üç imza mesajı işler. Belirsiz sonuç ve yedekten dönüşte otomatik tekrar yok; durum webhook ile güncellenir. Şema 10, v3–v9 eski yedek uyumluluğu.


### 2.5.1 — Bestellung e-posta bağlantısı (ilk aşama)
İlk posta sağlayıcısı olarak Gmail API salt okunur OAuth bağlantısı eklendi. Gerçek posta kutusu henüz belirlenmedi; Hostinger IMAP bağdaştırıcısı bu aşamada yok. Yönetici APK'sı müşteri kartlarında takip açık olan kesin müşteri adlarını gönderir; sunucu yalnızca özel ortam ayarındaki aynı adlara bağlı açık gönderici adreslerinden PDF eklerini arar. ADM_BESTELLING_MAIL_ENABLED varsayılan 0; Gmail OAuth client ID, secret, yalnızca gmail.readonly kapsamıyla alınmış refresh token ve ADM_BESTELLING_MAIL_SENDERS JSON listesi özel Hostinger ortamında tanımlanır. Parola veya token APK'ya veya yedeklere yazılmaz. Son 45 gün, en fazla 20 posta / 12 PDF adayı, PDF başına 3 MiB; sınır aşımı belirtilir. Kaynak mesajlar okunmuş olarak işaretlenmez, silinmez, gönderilmez; sunucu posta gövdesini veya eki kalıcı kaydetmez. From adresi eşleşmesi tek başına gönderenin kimliğini kanıtlamaz: aday manuel olarak doğrulanmalıdır. PDF'de çalışma yılı yoksa APK eşleşmeyi önerir; finansal onay ve Billit gönderimi otomatik yapılmaz. Canlı posta bağlantısı, yönetici WhatsApp bildirimi, tam arşiv taraması, Hostinger IMAP ve arka plan cron eşleştirmesi henüz yok.


### Kapalı APK posta bildirimi
ADM_BESTELLING_ALERTS_ENABLED, ADM_BESTELLING_OWNER_USERNAME, ADM_BESTELLING_NOTIFY_FROM (UTC ISO), WHATSAPP_BESTELLING_TEMPLATE ve WHATSAPP_BESTELLING_LANGUAGE ayarlanmalı. Yönetici kendi hesabında WhatsApp izni vermeli ve benzersiz pilot numarası kullanmalı. Şablon iki parametre alır: müşteri ve geliş tarihi; metin belge adayı olduğunu söylemelidir. APK müşteri listesini beş dakikada bir yayınlar, boş liste takibi kaldırır. Ayar değişikliklerinin sunucuya ulaştığını doğrulayın. Cron son iki günlük adayları tarar; aynı PDF içeriği ve müşteri tekrar bildirilmez, belirsiz gönderimler tekrar edilmez. Fatura onayı değildir. Gönderim, uygulamada kayıtlı şirket aralığında çalışır. Gerçek sağlayıcı bağlantısı ve şablon onayı gereklidir.


## 2.5.1-rc1 güncelleme notu
APK versionCode 30 ve sunucu veritabanı şeması 20 aynı commit'ten gelen test paketinde birlikte dağıtılır. Eski sunucu şema 20 veritabanını açamaz; yalnızca dosyaları eski sürüme döndürmek güvenli geri dönüş değildir. Güncellemeden önce canlı yazmaları ve cron'u durdurun, eski uygulama ile doğrulanmış şifreli yedek alın ve ayrı boş veritabanında geri yüklemeyi sınayın. Pilot ortamda gönderim bayrakları kapalı kalmalıdır. Ayrıntılı kabul kontrol listesi tested-bundle içindeki PILOT_KONTROL.md dosyasındadır.


### Gerçek Bestellung posta biçimi ve ortak gönderici
Şirket posta kutusunda alınan gerçek FVDL iletileriyle doğrulandı: aynı iletide Bestelling-BE… PDF, proforma ve Werkbon ekleri bulunabiliyor. Otomatik tarama yalnız sipariş adı taşıyan PDF eklerini alır; konu başlığının tek başına eşleşmesi yeterli değildir. Farklı adlı gerçek siparişler manuel PDF seçimiyle incelenebilir. Aynı gönderici BE/NL kartlarına yetkiliyse kapalı-APK WhatsApp bildirimi müşteri adı tahmin etmek yerine yerelleştirilmiş müşteri doğrulanacak etiketini kullanır. Aynı göndericiden aynı PDF tekrar bildirilmez. Kesin müşteri, proje, BTW ve tutar eşleşmesi APK'da ve kullanıcının kontrolüyle yapılır. Gmail sağlayıcısı gerçek posta kutusunda doğrulandı, sunucu için ayrı salt okunur OAuth ayarı ve Meta şablon onayı hâlâ gereklidir. Özel gönderici adreslerini sadece özel ortamda ayarlayın.


### Kişiye özel çalışma varsayılanları (şema 13)
APK'da Çalışanlar kartındaki başlangıç/mola/bitiş, doğrulanmış hesaplar için başarılı tam senkronizasyonla portala aktarılır. Yeni çalışma formunu doldurur ve göreli WhatsApp hatırlatmalarına vardiya saatini sağlar. Mevcut çalışma, imza, maaş veya Timewax planı değişmez. Kişisel ayarı bulunmayan hesapta form 07:00 / 00:45 / 15:45 ile açılır. Eski APK alanı göndermediğinde mevcut kişisel değer silinmez. Tablo şifreli yedekte korunur. v12 ve daha eski arşivler varsayılanlar tablosu boş olarak geri yüklenebilir.

### Kilitli kayıtlar için çalışan talepleri (şema 14)

Çalışan, kendi onaylanmış veya aktarılmış portal çalışma ya da fiş kaydı için gerekçeli düzeltme/iptal talebi gönderebilir. Yönetici talebi ve bağlı kaydı APK’da Ekip → İade / iptal bölümünden açar. İnceleme kararı kaynak kaydı değiştirmez. Gerekli çalışma düzeltmeleri mevcut kontrollü APK akışından yapılır. Talepler şifreli yedekle korunur. Şema 13 arşivi geri yüklendiğinde yeni talep tablosu boş başlar.

### WhatsApp şablon taslakları (şema 15)

Ayarlar → Bağlantılar → WhatsApp → Şablon kütüphanesi, yedi dilde vardiya, çalışma durumu, eksik imza ve sipariş bildirimi taslaklarını açar. Her taslak kendi dilinde, bildirim türünde ve kayıt sürümünde saklanır. Önizleme örnek değerler kullanır. Meta onayı için hazırlanıyor durumu yalnızca taslak takibidir. Teslimat, özel sunucu ayarlarında tanımlı Meta şablonlarını ve mevcut izinleri kullanır. Taslaklar şifreli sunucu yedeğine dahil edilir. Şema 14 arşivinden geri yüklemede kütüphane boş başlar.

### Şirketin otomatik WhatsApp gönderim saatleri (şema 16)

Ayarlar → Bağlantılar → WhatsApp → Otomatik bildirim saatleri aynı gün içindeki ilk ve son saati ayarlar. Varsayılan 06:00–21:00 aralığı Europe/Amsterdam saatine göre uygulanır. Son saat aralığa dahil değildir. Düzen ertesi yerel gün başlar ve vardiya mesajları, çalışma durumu, eksik imza ve WhatsApp sipariş uyarısı için geçerlidir. Gelen mesajlara verilen pilot cevaplar kendi kurallarını kullanır. Şirket aralığı gönderim izinlerini yönetmez ve etkinleştirme yapmaz. Yedek aralığı saklar. Şema 15 ve daha eski arşivlerde varsayılan aralık kullanılır.

### Kişiye göre günlük WhatsApp mesajları (şema 17)

Vardiya esaslı düzen sabah ve akşam ön bildirimlerini, soruları ve eksik kayıt tekrarlarını ayrı ayrı ayarlatır. Düzen ertesi yerel gün uygulanır. Standart kullanan çalışan şirket düzenini takip eder. Bir soru veya tekrar kapanırsa önceki bildirim gecikmiş olarak yeniden gönderilmez. Sabit saat kullanan hesaplar vardiya düzenine açık seçimle geçebilir. Mevcut izinler ve dil şablonları geçerli olmaya devam eder.

### WhatsApp iş akışı tercihleri (şema 18)

Ayarlar → Bağlantılar → WhatsApp → İş akışı bildirimleri, çalışma onayı veya aktarımı, iade, iptal, eksik imza ve gelen sipariş uyarısını ayrı ayrı yönetir. Çalışan kartındaki kişisel hatırlatma ekranından dört çalışan bildirimi ayrı kapatılabilir. Firma ayarı kapalıysa kişi tercihi gönderimi açmaz. Değişiklik kaydedildiğinde uygulanır. Henüz gönderim için alınmamış bekleyen bildirimler iptal edilir ve tekrar açıldığında gönderilmez. Sipariş uyarısı yeniden açıldığında yalnız açılıştan sonra gelen e-postalar değerlendirilir. İzin, pilot ve onaylı şablon kuralları geçerlidir. Eski yedek ve mevcut hesaplar önceki tercihleriyle devam eder.

### WhatsApp izin kararı bildirimi (şema 19)

Yönetici izin talebini onayladığında veya reddettiğinde, çalışan izin verdiyse karar bildirimi kurumun gönderim aralığında sıradan işlenebilir. Bu özellik varsayılan kapalıdır. Pilot alıcısı, ADM_OUTBOUND_ENABLED, ADM_LEAVE_NOTIFICATIONS_ENABLED ve çalışan dilinde ayrıca onaylanmış WHATSAPP_LEAVE_TEMPLATE_<DİL> ile WHATSAPP_LEAVE_LANGUAGE_<DİL> gerekir. APK İş akışı bildirimleri bölümünde şirket ve kişisel izin kararı tercihi ayrı denetlenir. İzin şablonu sırasıyla tarih aralığı, sabit karar metni ve HTTPS portal bağlantısı alır. İzin türü, çalışan notu ve karar açıklaması portaldadır. Değişen karar sürümleri sırada iptal edilir. Şablon taslağı gönderim ayarını değiştirmez.

### Yöneticiye yeni izin talebi bildirimi (şema 20)

Yeni portal talebi ve WhatsApp üzerinden onaylı yeni talep, Ekip → İzin talepleri bölümüne yönlendiren genel bir mesaj için sıraya alınabilir. Yöneticiye isim, tarih, izin türü ve açıklama WhatsApp ile gönderilmez. Varsayılan kapalıdır. Pilot denemesi için ADM_OUTBOUND_ENABLED, ADM_LEAVE_REQUEST_ALERTS_ENABLED, ADM_LEAVE_REQUEST_ALERT_ADMIN ve yöneticinin diline uygun ayrı onaylanmış WHATSAPP_LEAVE_REQUEST_TEMPLATE_<DİL> ile WHATSAPP_LEAVE_REQUEST_LANGUAGE_<DİL> gerekir. Yönetici hesabı tekil pilot numarasıyla kendi bildirim iznini verir. Şablonda sırasıyla genel mesaj ve HTTPS portal bağlantısı kullanılır. APK Bağlantılar → WhatsApp → İş akışı bildirimleri üzerinden kapatılabilir.

Meta şablonu talebe özel HTTPS adresini desteklediğinde `ADM_LEAVE_REQUEST_APP_LINKS_ENABLED=1` ile ilgili bekleyen talebe bağlantı eklenebilir. Bu seçenek varsayılan kapalıdır ve `ADM_PUBLIC_URL` için portalın HTTPS ana adresini gerektirir. Açılış sayfası talep bilgisi göstermez. “Werkbon’da aç” düğmesi yalnızca aynı portala daha önce bağlanmış yetkili yönetici APK’sında bekleyen kaydı açar. Yönetici kararı ayrıca onaylar. Android ve WhatsApp ile fiziksel pilot denemesi gerekir.

### Çalışma kaydı alındı bildirimi (şema 21)

Çalışan portalda çalışma kaydını kontrole gönderdiğinde, şirket, çalışan ve müşteri tercihleri uygunsa tek bir WhatsApp alındı bildirimi sıraya alınır. Taslaklar, APK yönetici girişleri ve WhatsApp sohbetinde zaten onaylanan kayıtlar bu bildirimi oluşturmaz. Bekleyen düzenleme mevcut bildirimi günceller. Kayıt incelendiyse veya izin geri çekildiyse sıradaki bildirim iptal edilir.

Özellik varsayılan kapalıdır. Pilot için `ADM_OUTBOUND_ENABLED=1`, `ADM_WORK_RECEIVED_NOTIFICATIONS_ENABLED=1`, çalışan izni, benzersiz pilot numarası ve çalışanın dilinde `WHATSAPP_WORK_RECEIVED_TEMPLATE_<DİL>` ile `WHATSAPP_WORK_RECEIVED_LANGUAGE_<DİL>` gerekir. Onaylı şablon, çalışma tarihi ve HTTPS portal adresini bu sırayla alır. Örnek metin “{{1}} tarihli çalışma kaydınız alındı. Ayrıntılar için {{2}} adresini açın.” Şirket saat aralığı geçerlidir ve belirsiz teslimat yedek dönüşünde tekrarlanmaz.

### Haftalık eksik çalışma hatırlatması (şema 22)

APK Bağlantılar → WhatsApp → Haftalık eksik çalışma hatırlatması bölümünden gün ve saat seçilir. Varsayılan Cuma 17:45, Belçika ve Hollanda saatidir. Kaydedilen değişiklik ertesi yerel gün uygulanır. Şirketin gönderim aralığının dışındaki saatler kullanılmaz. Seçilen gün, Pazartesi’den o güne kadar tamamlanması gereken kayıtlar kontrol edilir. Henüz bitmemiş bugünkü vardiya, tatil, bekleyen veya onaylı izin, çalışılmayan gün ve tamamlanmış kayıtlar hatırlatma oluşturmaz. Çalışan başına hafta içinde en fazla bir bildirim hazırlanır. Kayıtlar gönderimden hemen önce tekrar kontrol edilir.

Özellik varsayılan kapalıdır. Pilot için `ADM_OUTBOUND_ENABLED=1`, `ADM_WEEKLY_MISSING_ENABLED=1` ve çalışanın dilinde `WHATSAPP_WEEKLY_MISSING_TEMPLATE_<DİL>` ile `WHATSAPP_WEEKLY_MISSING_LANGUAGE_<DİL>` gerekir. Şirket ve çalışan ayrı ayrı bildirimden çıkabilir. Şablonda eksik tarihler ve portal adresi bu sırayla verilir. Gün ve saat yedeğe alınır. Belirsiz teslimat tekrar edilmez.

### Yöneticiye düzeltme veya iptal talebi bildirimi (şema 23)

Çalışan onaylı saat veya fiş için yeni bir talep açtığında, seçilmiş ve izin vermiş yöneticiye genel bir uyarı sıraya alınabilir. Kayıt değişirse, talep kapanırsa veya yönetici alıcı izni kalkarsa bekleyen uyarı gönderilmez. Mesajda çalışanın adı, açıklaması, tarih, fiş veya mali veri bulunmaz.

Özellik varsayılan kapalıdır. Pilot için `ADM_OUTBOUND_ENABLED=1`, `ADM_CORRECTION_REQUEST_ALERTS_ENABLED=1`, `ADM_CORRECTION_REQUEST_ALERT_ADMIN` ile tekil izinli pilot yönetici ve yöneticinin dilinde `WHATSAPP_CORRECTION_REQUEST_TEMPLATE_<DİL>` ile `WHATSAPP_CORRECTION_REQUEST_LANGUAGE_<DİL>` gerekir. Şablonda genel mesaj ve HTTPS bağlantısı kullanılır. Meta şablonu uygunsa `ADM_CORRECTION_REQUEST_APP_LINKS_ENABLED=1` ile Ekip → İade / iptal içindeki ilgili talep APK’da açılabilir. İlgili kayıt ve karar, yetkili yönetici APK’sında kalır.

### Yöneticiye müşteri imzası bildirimi (şema 24)

Portalda bir döneme ait müşteri imzası kaydedildiğinde, seçilmiş ve izin vermiş yöneticiye genel bir uyarı sıraya alınabilir. Aynı dönem için daha yeni bir imza varsa önceki bekleyen uyarı iptal edilir. Mesaj imzayı, imzalayanın adını, müşteri veya çalışan adını ve çalışma tarihlerini içermez.

Özellik varsayılan kapalıdır. Pilot için `ADM_OUTBOUND_ENABLED=1`, `ADM_SIGNATURE_RECEIVED_ALERTS_ENABLED=1`, `ADM_SIGNATURE_RECEIVED_ALERT_ADMIN` ile tekil izinli pilot yönetici ve yöneticinin dilinde `WHATSAPP_SIGNATURE_RECEIVED_TEMPLATE_<DİL>` ile `WHATSAPP_SIGNATURE_RECEIVED_LANGUAGE_<DİL>` gerekir. Şablonda genel mesaj ve HTTPS bağlantısı kullanılır. Meta şablonu uygunsa `ADM_SIGNATURE_RECEIVED_APP_LINKS_ENABLED=1` ile yalnız aynı portala bağlı yetkili yönetici APK’sında ilgili imza açılır. Eski imza ve çalışma geçmişi korunur.

### Yöneticiye yeni çalışma kaydı bildirimi (şema 25)

Çalışan portalda çalışma kaydını gönderdiğinde, seçilmiş ve izin vermiş yöneticiye genel bir uyarı sıraya alınabilir. Portalda imzayla birlikte gönderilen çalışma da kapsamdadır. Düzenlenen bekleyen kayıt aynı bildirimi günceller. Onay veya aktarım tamamlanırsa bekleyen bildirim iptal edilir. Mesajda çalışanın adı, proje, çalışma saatleri ve açıklama bulunmaz.

Özellik varsayılan kapalıdır. Pilot için `ADM_OUTBOUND_ENABLED=1`, `ADM_MANAGER_WORK_ALERTS_ENABLED=1`, `ADM_MANAGER_WORK_ALERT_ADMIN` ile tekil izinli pilot yönetici ve yöneticinin dilinde `WHATSAPP_MANAGER_WORK_TEMPLATE_<DİL>` ile `WHATSAPP_MANAGER_WORK_LANGUAGE_<DİL>` gerekir. Meta şablonu uygunsa `ADM_MANAGER_WORK_APP_LINKS_ENABLED=1` ile ilgili kayıt APK’daki Gelen kayıtlar incelemesini açar. Yönetici kararı ayrıca verir.

### Yöneticiye eksik çalışma uyarısı (şema 26)

Çalışanın kişisel hatırlatma düzeninde yönetici uyarısının vakti geldiyse ve çalışma hâlâ eksikse, seçilmiş ve izin vermiş yöneticiye bir genel uyarı hazırlanabilir. Uyarı, seçilen gönderim aralığında ve aynı yerel günde işlenir. Çalışan kaydı tamamlamışsa, iletişim iznini kaldırmışsa veya yönetici uyarıyı kapatmışsa bekleyen gönderim iptal edilir. Ertesi gün geçmiş uyarı toplu olarak gönderilmez.

Özellik varsayılan kapalıdır. Pilot için `ADM_OUTBOUND_ENABLED=1`, `ADM_MANAGER_MISSING_ALERTS_ENABLED=1`, `ADM_MANAGER_MISSING_ALERT_ADMIN` ile tekil izinli pilot yönetici ve yöneticinin dilinde `WHATSAPP_MANAGER_MISSING_TEMPLATE_<DİL>` ile `WHATSAPP_MANAGER_MISSING_LANGUAGE_<DİL>` gerekir. Şablonda genel mesaj ve HTTPS bağlantısı kullanılır. Meta şablonu uygunsa `ADM_MANAGER_MISSING_APP_LINKS_ENABLED=1` ile ilgili açık uyarı APK’nın Ekip → Eksikler bölümünden görüntülenir. Yönetici arama ekranını açabilir veya uyarıyı kapatabilir.

### Günlük ve haftalık yönetici özetleri (şema 27)

APK’da Bağlantılar → WhatsApp sekreteri → Yönetici özetleri üzerinden günlük ve haftalık özet ayrı açılır. Günlük varsayılan saat 19.00, haftalık varsayılan gün ve saat cuma 19.00’dır. Haftalık özet pazartesiden gönderim gününe kadar olan kayıtları kapsar. İki seçenek de başlangıçta kapalıdır. Yeni saat ve gün ertesi gün uygulanır. Gönderimi kapatmak sıradaki özetleri iptal eder.

Yetkili pilot için `ADM_OUTBOUND_ENABLED=1`, `ADM_MANAGER_SUMMARIES_ENABLED=1`, `ADM_MANAGER_SUMMARY_ADMIN` ve yönetici hesabının tekil pilot numarasıyla açık iletişim izni gerekir. Yönetici dilinde ayrı onaylı `WHATSAPP_MANAGER_DAILY_TEMPLATE_<DİL>` ve `WHATSAPP_MANAGER_WEEKLY_TEMPLATE_<DİL>` adları ile aynı başlıklardaki `LANGUAGE` kodlarını tanımlayın. Her şablonun iki gövde alanı vardır. Bunlar özetin tarih aralığı ve HTTPS bağlantısıdır. `ADM_MANAGER_SUMMARY_APP_LINKS_ENABLED=1` eşleşen APK’da ilgili özeti açar. Süreler ve sayaçlar APK’da yönetici hesabıyla görüntülenir. Gün ve hafta başına tek bildirim hazırlanır.


### Timewax tarayici aktarim testi (yalniz ayri test ortami)
Yerel Chrome okuyucusunun gorunen satirlari bir tam plan degildir. `POST /api/timewax-reader/preview` yalniz aktarim baglantisi icin hazirlandi; plan, kullanici veya mali kayit yazmaz. Varsayilan kapali. HTTPS test ortami, browser pilot modu ve iki izinli kullanici, APK'da onaylanmis ilgili Timewax izinleri, kesin Chrome uzanti origin'i ve tam kaynak adi ile ADM kullanici kimligi eslestirmesi gereklidir. Ayri, rastgele 32 bayttan uretilen `twr_` + 64 kucuk hex anahtarin yalniz SHA-256 ozeti sunucu env'de tanimlanir. Bu anahtar normal ADM oturumu degildir. Gercek anahtar, kaynak adlari veya kullanici kimlikleri repoya eklenmez. Yalniz sunucu kodu hazir; mevcut Chrome 0.4.0 sunucuya baglanmaz. Uzanti istemci aktarimi ve izinli staging testi ayri kabul adimidir. API `complete:false`, 10 dakika icinde okunmus ornek, kesin iki kaynak, sifir belirsiz satir ve benzersiz tarih/proje/calisan eslesmeleri ister; yalniz adet, SHA-256 ve alis zamani dondurur. Gercek plan saklama veya silme yok.

### Timewax kısmi gözlem altyapısı (şema 31, henüz kapalı)

`timewax_observations` ayrı InnoDB tablosudur. Kısmi, tarih bazlı kaynak gözlemi; gerçek çalışma, ücret, fatura veya onaylı haftalık pilot snapshot değildir. Mevcut preview endpoint salt önizleme olarak kalır. Aşağıda açıklanan ayrı, varsayılan kapalı, staging-only manuel kayıt endpoint'i ve oturumlu okuma endpoint'i yeni tabloyu kullanır. Canlıya açılmaz. Şifreli arşivler canonical SHA256 ve kayıt kapsamını doğrular; v3–v30 arşivleri yeni tablo boş olarak geri yüklenebilir. Şema 30 uygulaması şema 31 veritabanını açmaz; eski sürüme dönüş için yükseltme öncesi doğrulanmış şifreli yedek ve ayrı boş DB gerekir. Pilot güvenlik sınırları bir kapsamda en fazla 5000 kayıt ve görüntüleme için en fazla 500 örtüşen gözlemdir; sınırda kayıtlar silinmez ve eksik sonuç sunulmaz. Uzun süreli otomasyon öncesi kayıpsız saklama/özetleme politikası ve testleri gereklidir. Canlı dağıtım yapmayın.


### Manuel Timewax gözlem kayıt yolu (yalnız staging)

`POST /api/timewax-reader/observation` varsayılan kapalıdır. Yalnız `https://timewax-test.admtechnics.be`, açıkça ayarlanmış `u..._timewax_test` veritabanı (transaction içinde SELECT DATABASE kontrolü), tam Chrome extension origin, ayrı çalışan bazlı `two_` anahtarı ve `ADM_TIMEWAX_OBSERVATION_READER_MAPPINGS` eşlemesi kabul edilir. Sunucu eşleşmeyi mevcut doğrulanmış preview kaynak listesi ve aktif pilot erişimiyle kontrol eder; eski pilot erişim hash'i değiştirilmez. Gözlem kapsam hash'i kullanıcı ID + tam Timewax kaynak adına bağlıdır. Önizleme anahtarı kayıt anahtarı değildir. Body yalnız `source` ve `observation`; gözlem her zaman `complete:false`, tarih/kod/etiket bazlıdır. Saat, iş ataması ve ücret aktarılmaz. İstemci güvenilir seçili Agenda dönemini doğrulamadan gönderemez; sunucu tarayıcı görünümünün tamlığını bağımsız ispatlayamaz. Otomatik aktarım ve plan ekranı henüz bağlanmadı. Anahtarları/gerçek kaynak adlarını repoya koymayın. Ayrı test DB ve güncel CI onayı olmadan etkinleştirmeyin.


### Timewax gözlem gösterim bağlantısı (yalnız staging)

Yeni salt okunur sözleşme: `GET /api/timewax-observation?start=YYYY-MM-DD&end=YYYY-MM-DD` kendi oturumu, `GET /api/admin/timewax-observation?start=YYYY-MM-DD&end=YYYY-MM-DD&workerId=<id>` APK yönetici Bearer oturumu. Kayıt/önizleme anahtarları oturum değildir. Yalnız aktif eşlenmiş hesap ve mevcut Timewax izni, açık staging gözlem ayarı ve doğrulanmış gerçek test DB ile çalışır. İstemciler eski `/api/timewax` ve `/api/admin/timewax` sözleşmelerini kullanmaya devam edebilir; yeni sözleşme otomatik geçiş değildir. Gözlem sonucu `complete:false`, `mode:browser-observation`, tarih aralığı, `fetchedAt`, gün bazında `unknown/partial/stale` ve olay bazında `lastSeenAt/notSeenInLatest/stale` içerir. `code:null` kodsuz plan demektir. Bilinmeyen veya son okumada görünmeyen plan, iptal veya boş gün anlamına gelmez. Kaynak eşlemesi değişince eski kapsam gösterilmez. APK/portal ekranı yalnız sunucunun hesap bazında bildirdiği observationAvailable/timewaxObservationAvailable özelliğiyle yeni yolu kullanır; aksi halde mevcut plan modu korunur. Yeni yol hatasında eski yola otomatik geçiş yoktur. Gerçek tarayıcı ve telefon kabulü ayrıca gerekir; canlıya dağıtmayın.

## Fatura taslağı hazır bildirimi (RC15)

APK açıkken doğrulanmış otomatik taslakların yalnızca opak dönem kimlikleri `/api/admin/invoice-ready` adresine gönderilir. Sunucu aynı yönetici/proje/hafta için yalnız bir bildirim kuyruğa alır. Çalışma verisi, müşteri, tutar, Bestellung numarası veya PDF gönderilmez. Gönderim penceresi, pilot telefon, yönetici opt-in ve genel outbound ayarı korunur. Doğrudan müşteriler için yalnız bitmiş önceki hafta; Bestellung için son iki günde alınan benzersiz eşleşme bildirim oluşturur. APK'nın taze doğrulaması yoksa mesaj bekler; 24 saat sonunda süresi dolar. Eski, iptal, teslim edilmiş, restore veya belirsiz gönderimler yeniden canlandırılmaz. Mevcut kapalı-APK Bestellung geldi bildirimi ayrı kalır. Yeni bildirimi canlıya almadan önce uyumlu RC15 sunucu/APK yedeği ve onaylı sıfır parametreli Meta utility şablonu gerekli. Örnek metin: "Werkbon uygulamasında bir fatura taslağı hazırlandı. Faturalar bölümünden güncel taslağı kontrol edin. Billit'e aktarım yapılmadı." `ADM_INVOICE_READY_ENABLED=0` varsayılandır; gerçek yönetici ve şablon ancak operatör doğrulamasından sonra yapılandırılır. Bu bildirim fatura onayı veya aktarım yetkisi değildir.

## Elle WhatsApp teslimat testi

APK → Ayarlar → Çalışanlar → WhatsApp sekreteri bölümündeki **Test mesajı gönder** tek bir izinli test alıcısına Meta üzerinden şablon yollar. `ADM_OUTBOUND_ENABLED` ve mevcut Meta gönderici ayarları gerekir. `WHATSAPP_TEST_TEMPLATE` ve `WHATSAPP_TEST_LANGUAGE` için varsayılan Meta test şablonu `hello_world / en_US` kullanılır. Gönderici bu şablonu kabul etmiyorsa kendi Meta hesabınızda onaylanmış, parametresiz test şablonunu ve dilini tanımlayın. Test telefonu mevcut izinli pilot listesinde, etkin ve tek bir hesaba bağlı olmalı. Çalışan iletişim izni gerekir. **Teslimi kontrol et**, imzalı webhook'tan gelen durumu gösterir.

RC30: `ADM_WHATSAPP_MANUAL_TEST_ENABLED=1` yalnızca APK’da açıkça onaylanan test şablonuna izin verir. Otomatik hatırlatmaları açmaz. Pilot listedeki benzersiz telefon ve iletişim izni kontrolleri devam eder. Meta bağlantı kontrolü, hesabın döndürdüğü gönderici numarasını yöneticiye gösterir.

## Firma WhatsApp numarası (RC33)

**Firma numarasından mesaj yaz**, APK’nın bağlı olduğu ekip sunucusu üzerinden Meta ile gönderim yapar. Çalışan etkin ve izinli olmalı, telefon tekil olmalı ve çalışan son 24 saatte seçili firma numarasına yazmış olmalı. Şablonlu teslimat testi ayrı çalışır. Teslimat durumunu APK’dan kontrol edebilirsiniz.

Mevcut `WHATSAPP_PHONE_ID` varsayılan firma göndericisidir. Yeni hat Meta’ya kaydedildiğinde erişim belirtecinin ve webhook aboneliğinin bu numarayı kapsadığını doğrulayın. Meta’nın verdiği Phone Number ID’yi Hostinger’daki `ADM_WHATSAPP_COMPANY_SENDER_IDS` listesine ekleyin. Gerekirse birden fazla kimliği virgülle ayırın. APK’da **WhatsApp sekreteri → Firma WhatsApp numarası** bölümünden Meta’nın doğruladığı numarayı seçin. Firma gönderimi, otomatik hatırlatmalar ve sekreter yanıtları seçili numarayı kullanır.
