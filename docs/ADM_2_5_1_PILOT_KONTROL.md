# ADM Technics — Werkbon 2.5.1 deneme kontrol listesi

Bu test paketidir. Uygulama kimliği com.admtechnics.werkbon. APK ve portal sürümlerini birlikte verilen BUILD_INFO.txt dosyasından doğrulayın. Yalnızca aynı GitHub çalıştırmasının tested-bundle arşivini kullanın. BUILD_INFO.txt portal şemasını ve kaynak kaydını, SHA256SUMS.txt ise dosyaların doğrulama özetlerini verir. Telefon ve dış servis onayı ayrıca yapılır.

## İlk telefon denemesi

1. Mevcut uygulamada **Ayarlar → Yedekleme → Şimdi yedekle** yolunu açın. Yedeği telefon dışındaki özel bir klasöre kopyalayın.
2. Test APK’sını tercihen ayrı bir Android telefona kurun. Var olan kurulum üzerinde denerken Android güncellemeyi kabul etmiyorsa durun ve mevcut uygulamayı koruyun.
3. Bir deneme haftasında **Werkbon** ekranından çalışma ekleyin, saat ve molayı değiştirip kaydedin, ardından kaydı silin. Portal bağlantılı denemeyi, paketteki portal ZIP’iyle hazırlanmış ayrı test ortamında yapın. Onaylı bir deneme kaydını telefona aktarın. Aynı Werkbon ekranından düzenleyip iptal edin ve portalın sonucu gösterdiğini kontrol edin.

4. İlk açılan 15:45 bitişini 17:45 yapın; başlangıç ve molayı da ilk açılışta değiştirin. Haftalık fiş taramasında tarih/tutarı kontrol edin, doğru projeyi seçin; başka haftaya ait tarihi yalnız deneme fişinde sınayın. Ekip → Onaylı'dan deneme kaydını düzenleyin/iptal edin. Özet haftalık/aylık ve Ekip'te sabit maaş karşılığını karşılaştırın.

## 1. Geri dönüş hazırlığı (canlıya dokunmadan)
- [ ] Mevcut telefonda Ayarlar > Yedekleme > Şimdi yedekle; tam doğrulanmış ZIP'i cihaz dışındaki özel klasöre kopyala. ZIP hassas veriler içerebilir.
- [ ] Mevcut APK'yı silme. Mevcut imzalama anahtarıyla uyumluluğu pilot telefonda yükseltme testiyle doğrula. İmza uyuşmazlığı varsa dur; uygulamayı kaldırma.
- [ ] Ayrı pilot ortamında otomatik dağıtımı, cron'u ve veri yazımlarını duraklat. Yedekleme ve yükseltme adımlarını bu ortamda uygula.
- [ ] Pilotun mevcut sunucu sürümüyle manage.mjs backup ve verify çalıştır; yedeği özel kalıcı konumda sakla. Ayrı boş pilot DB'de restore dene.
- [ ] Eski uygulama sürümünü ve özel ortam ayarlarını koru. Geri dönüşü eski sunucu ve yükseltme öncesi doğrulanmış yedekle prova et. Yükseltmeden sonraki kayıtlar için ayrıca veri aktarımı planla.

## 2. İzole pilot kurulum
- [ ] Node 24, team-node kök dizin, npm ci, npm run build, npm start; HTTPS ve MySQL bağlantısı.
- [ ] Ayrı test DB, sentetik işçi ve müşteri; gerçek müşteri/çalışan verisi gerekmez.
- [ ] ADM_OUTBOUND_ENABLED=0, ADM_WORKFLOW_NOTIFICATIONS_ENABLED=0, ADM_SIGNATURE_REMINDERS_ENABLED=0, ADM_BESTELLING_MAIL_ENABLED=0, ADM_BESTELLING_ALERTS_ENABLED=0. Billit sandbox dışında gönderim yok.
- [ ] Sunucu /health, yönetici oturumu, çalışan oturumu; çalışan yönetici uçlarına erişemiyor.
- [ ] Cron her beş dakika çalışıyor; yedekleme ayrı görev; gerçek mesaj gönderimi kapalı.
- [ ] APK kurulumu yükseltme olarak yapılır, eski saatler/fişler/proformalar/Belgeler korunur.

## 3. İşlevsel kabul
- [ ] Portalın 3 sekmesi (Takvim / Haftalık / Aylık) ve APK alt görünümleri aynı koordinat, yükseklik ve boşlukta; küçük Android ekranı ve seçili dilde kontrol.
- [ ] Ayarlar > Çalışanlar > Web hesapları > Müşteri erişimleri: BE/NL ayrı atama, aynı firmanın yeni projeleri, erişim kaldırıldığında geçmiş kayıtların korunması, eski liste kaydetme çatışması.
- [ ] 3 günlük ilk dönem + 2 günlük ikinci dönem imzalanır; imzalayan ücret görmez. 24/39 saat, sonra 39/39; her dönem ayrı PDF kanıtı.
- [ ] Aynı saat iki kez gelmez. APK açılışında ve açıkken otomatik aktarım; eksik eşleşme yönetici istisna listesinde.
- [ ] Aktarılan saat düzenle, iade, iptal; işlem sırasında bağlantı kesintisi ve yeniden açılış; faturalanmış dönem değiştirilemez. Etkilenen imza geçersiz, geçmiş korunmuş.
- [ ] Yedek/restore sonrasında saatler, imza görüntüsü ve düzeltme geçmişi aynı.
- [ ] Gözen imza zorunlu, FVDL proforma/Bestelling (gerçek müşteri tercihleri ayrıca doğrulanır); BE/NL BTW ayrımı.
- [ ] Sentetik Bestelling: doğru, yanlış tutar, yanlış yıl, yanlış müşteri, tekrarlı PDF. Fatura onayı manuel; yalnızca sandbox.
- [ ] Gerçek telefon PDF üretimi, paylaşım, tarih seçici, imza çizimi ve APK yaşam döngüsü kontrolü. Industrial Werkbon/Proforma: üst turuncu çizginin eşit logo taşmaları, logo genişliğinde alt çizgi, okunabilir fiş ekleri, çok sayfalı tablolar, imza gerektirmeyen müşteride boş imza alanı olmaması; önceki PDF arşivleri aynı.

## 4. Ayrı sağlayıcı pilotu (açık izin ve ayar gerekir)
- [ ] FVDL siparişlerinin şirket Gmail hesabına ulaştığı doğrulandı. Bu sürüm Gmail salt okunur OAuth içerir; Hostinger IMAP henüz yok. Ayrı sunucu OAuth bağlantısı doğrulanacak.
- [ ] Gerçek gönderici adresleri ve müşteri kartı adları yönetici tarafından doğrulanır. OAuth sırları yalnızca özel sunucu ortamında.
- [ ] Meta onaylı dil şablonları, benzersiz izinli pilot numaraları; önce tek test alıcısı, izinli test mesajı ve webhook teslimat sonucu.
- [ ] Kapalı APK bildirimi yalnızca yeni PDF adayı; kesin proforma eşleştirmesi APK'da. Varsayılan bildirim aralığı 06:00–21:00. APK’da şirket aralığı değişirse ertesi gün uygulanır.
- [ ] Başka çalışanlara açmadan önce pilot kabulü. Gerçek fatura gönderimi manuel. Tüm gerçek bağlantılar ve dağıtım ayrı doğrulama gerektirir.

- [ ] Timewax: Google Calendar gerçek kaynak denemesi veri vermedi; mevcut izinli normal tarayıcı görünümünün ayrı manuel test kaydı kullanılacak. `TIMEWAX_STAGING_KABUL.md` adımlarını tamamla. Preview anahtarı salt önizleme; ayrı kayıt anahtarları, test DB, aktif izinler, doğrulanmış kaynak/dönem, kodlu/kodsuz plan ve salt okunur APK/portal. Otomatik aktarım kapalı; gerçek saat, proje, maaş, fatura veya sağlayıcıya yazma yok.

- [ ] Timewax portalında yalnız yetkili hesaplarda ilk sekme, 4 eşit sekme; diğer hesaplarda eski 3 sekme. Ayrı ay/gün görüntüsü, plan değişikliği ve yetki iptali testi. APK çalışan erişim kutucuğu ve yönetici takviminde ayrı Timewax görünümü; gerçek saatleri değiştirme yok.

- [ ] Aynı FVDL mailinde sipariş, proforma ve Werkbon: yalnız sipariş adlı PDF otomatik aday olsun. Ortak BE/NL göndericisinde tek genel bildirim, manuel kesin eşleşme ve aynı PDF tekrarında bildirim yok.

- [ ] Billit canlı hesap panelinde gerçek API anahtarı ve ayrı Party ID ile yalnız GET doğrulaması; APK firma BTW eşleşmesi. Eski fatura no/referans araması. Bu sürümde canlı POST yok; gerçek fatura oluşturma ve teslim ayrı kabul testi gerektirir. API anahtarını sohbete veya GitHub'a yazmayın.

- [ ] Billit sandbox: gerçek POST yalnız açık kullanıcı onayıyla; işlem kaydı önce diske yazılır, aynı çalışma için kalıcı Idempotency-Key. Bağlantıyı kes, APK'yı kapat/aç, salt okunur kontrolle aynı Billit ID'yi geri al; müşteri/Party ID/tutar çelişkisi bloke. Eski yedek yarım işlemi silemez. Test işleminde yoksa açık doğrulama ve yeniden GET, otomatik tekrar yok. Canlı POST bu aşamada kapalı.

- [ ] Canlı pilot: Ayarlar'da ayrı canlı bağlantıyı doğrula. Billit otomatik gönderimi ve sıradaki gerçek numarayı kontrol et. Faturalar'da Canlı seç, çalışma haftası ayrı, müşteri/BTW/tutar/numara/Party ID ve gerekiyorsa onay/imza istisnasını açıkça doğrula. Tek onaydan sonra gerçek fatura oluşturma; ayrı teslim API henüz yok. Belirsiz canlı işlemde yalnız GET kurtarma; otomatik tekrar yok. Test/UNKNOWN geçmişi aynı çalışmayı tekrar faturalamayı hâlâ bloke eder. İlk gerçek işlem kullanıcı tarafından cihazda yapılacak.

- [ ] Billit teslim pilotu: otomatik gönderim ayarının kapalı olduğunu kullanıcı doğrular, aynı faturayı başka cihazdan göndermez. Fatura geçmişinde gerçek teslim, bekleme, hata ve ödeme bilgileri salt okunur sorgulanır. Peppol açık onay; e-posta yalnız uygun olmayan BE kartları dışındaki tek doğrulanmış alıcıya (yasal uygunluk kullanıcı kontrolü); alternatif kanala otomatik düşme yok. Sandbox'tan gerçek e-posta gönderilmez. Bağlantı kesilirse yeni gönderim değil GET; aynı cihazdaki gönderim denemesi eski ZIP ile silinmez. Yeni cihazda Billit hesabından manuel kontrol. İlk gerçek gönderim kullanıcı onayıyla yapılır.

- [ ] APK final approved HTML actual screenshot acceptance: home six action tiles, hero, document list, 8 equal navigation tracks, summary salary target and per-worker contributions. Test selected date work/receipt, weekly/monthly date-effective pay and missing mappings. Legacy hourly amounts preserved until user explicitly records owner/office and dated terms. No prototype data in production. Remaining team/project/settings and portal exact comparison before calling final.

- [ ] Proje: eski çalışma ekleme/düzeltme ve fiş kaydı projeyi üste taşır; yalnız görüntüleme taşımaz. Arşivlenen proje yeni seçimlerden çıkar, geçmiş ve PDF kalır; eşitleme sonrası portalda aynı ID pasif, yeniden etkinleştirme aynı ID. Eski kayıtlar için tarih fallback. Eşleşen APK ve Node paketi kullanın.

- [ ] Ekip gerçek haftalık/aylık takvim, ayrı dönemli Timewax, altı işlem kartı, seçili güne çalışma ekleme, gerçek izin/eksik/imza kontrolü. Bağlı olmayan sunucu sayaçlarında —. Ana sayfa ve Werkbon ortak başlık/alt menü geometrisi aynı, son HTML'de onaylanan özet kartları farklı boyutlu. Bağlantılar alt sayfası gerçek servis durumlarını gösterir.

- [ ] Tek çalışan kartı: aktif/pasif, saha, tarihli ücret, yeni çalışma varsayılanları, kesin bağlı web hesabı, şifre sıfırlama, müşteri ve Timewax, hatırlatma. Bağlı hesabı pasife alırken gerçek sunucu hesabı ve oturum kapanır; maaş/geçmiş ayrı. Yerel etkinleştirme portalı kendiliğinden açmaz. Bağlı olmayan hesaplar için durum uyarısı. Telefon, dil, gün ve WhatsApp izni sunucudan gelir. Aktif çalışanları onayla ve mevcut kişi kayıtlarını koru.

- [ ] Eşleşen APK/portal ile çalışan kartındaki başlangıç, mola ve bitiş saatlerini değiştir ve tam eşitle. Yeni formda kişisel varsayılanları ve vardiya esaslı hatırlatma önizlemesini kontrol et. Diğer çalışanların varsayılanlarını, kayıtlı sabit hatırlatmaları ve eski kayıtları karşılaştır. v13–v19 yedeklerini ayrı boş pilot veritabanında geri yükle ve yeni şifreli v20 yedeğini doğrula.

- [ ] Portalda aktarılmış bir çalışma ve onaylanmış bir fiş için gerekçeli düzeltme veya iptal talebi aç. APK'da Ekip → İade / iptal ekranından bağlı kayıt ve inceleme kararını kontrol et. Kararın portalda görünmesini ve inceleme sırasında kaynak kaydın, imzanın ve finansal geçmişin korunmasını doğrula.

- [ ] Portal aylık haftalar -> haftalık günler -> gün detayına gerçek gezinme; imzalar korunur. Timewax haftalık salt okunur plan listesi, 7 gün, gerçek okuma zamanı varsa göster. Kaynak yoksa hata; sahte plan yok. CI ekran görüntülerini onaylı HTML ile karşılaştır. Timewax Google bağlantısı önceki gerçek denemede veri vermedi; izinli gerçek salt okunur kaynak doğrulanmadan canlı olarak hazır sayılmaz.

## RC3 ek kabul
- Çalışan ekleme formunda telefon, ücret ve isteğe bağlı web giriş bilgileri. Portal yoksa yerel kayıt yine kaydedilmeli. Var olan kesin hesap bağları yeniden seçilmemeli. Gerçek portal hesabı yaratma, giriş, parola sıfırlama ve silme sadece izinli pilot ortamında sınanır.
- Timewax izin listesi yalnız APK'daki güncel ve doğrulanmış çalışanlar. Kaynak yetkisi verilmeden gerçek plan gösterilmez. Canlı kaynak #5 kapsamında açık.
- Eski tarihli yönetici günlük maliyeti, ofis çalışanının katkıdan çıkarılması ve ücret kaydederken ileri planların kaldırılması. Mevcut gerçek kayıtları ve yedekleri koruyun.
