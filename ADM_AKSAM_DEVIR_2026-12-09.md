# ADM Technics — 9 Aralık 2026 akşam devri

## Yeni konuşmada ilk yapılacak iş
Sahip, bu konuşmanın ağırlaştığını ve yeni konuşmadan devam etmek istediğini belirtti. Sıradaki iş **Timewax için ayrı Hostinger HTTPS test bağlantısı**, ardından gerçek tarayıcıdan sunucuya no-write preview aktarımının doğrulanmasıdır. Yeniden Google Calendar, API anahtarı isteme, FVDL'ye mesaj atma, manuel Excel aktarımı veya baştan okuyucu tasarlama yok. Önce mevcut kaynakları ve gerçek erişim imkânlarını kontrol et. Hostinger canlı dağıtımı ya da ek ücretli hizmet satın alma açık onay gerektirir. Yeni test ortamı henüz kurulmuş değildir.

## GitHub ve kanıtlar
- Repo: `Admhllgyv/werkbon`, dal: `werkbon-2.5.1-codex`. Her yeni işte gerçek HEAD'i kontrol et. Kodun son kaydı: `ede93a0d679a0087f7d6c210c66cb01d9f28794e` (Chrome 0.5.0). Bu devir değişikliği yalnız dokümantasyondur.
- Uzantı kaynakları: [tools/timewax-reader](tools/timewax-reader/). ZIP'i yeniden üretmek gerekirse kökünde yalnız manifest.json, reader.js, monitor.js, popup.html, popup.js, transfer.js olmalı; test dosyaları ayrı. Yerel ZIP adı ADM_Timewax_0_5_0.zip; bu konuşmada ZIP bütünlüğü ve manifest sürümü yeniden doğrulandı. Sohbet eki kalıcı kaynak değildir; GitHub kodundan tekrar oluşturulabilir.
- Son eşleşen APK + sunucu kaynak commit: `a2de8ba9c9a8c8a40316e6e4e81bc78d4835d622`; RC6, şema 30. [CI 48367830932](https://github.com/Admhllgyv/werkbon/actions/runs/48367830932) bu devir sırasında yeniden doğrulandı: build, hostinger-node, portal-layout, team-service, tested-bundle beşi de success.
- [Eşleşen test paketi](https://github.com/Admhllgyv/werkbon/actions/runs/48367830932/artifacts/16315945954), [APK](https://github.com/Admhllgyv/werkbon/actions/runs/48367830932/artifacts/16315842299), [Hostinger](https://github.com/Admhllgyv/werkbon/actions/runs/48367830932/artifacts/16313959841), [test sonuçları](https://github.com/Admhllgyv/werkbon/actions/runs/48367830932/artifacts/16315677706). Artifact metadata: expired=false, expires_at 2027-03-09T17:56:52Z. Bunlar otomatik test kanıtı; kurulum/gerçek cihaz kabulü değil.
- Ayrıntılı geçmiş: [ADM_SABAH_DEVIR_2026-12-09.md](ADM_SABAH_DEVIR_2026-12-09.md). AGENTS.md ve ilgili kabul belgeleri esas alınır; daha yeni gerçek sahibin ekran bazlı kararları eski planın önündedir.

## Sahibin ekran bazlı çalışma kararı
Bir ekranı tamamla, bağlı fonksiyonları incele, gerekli kodu ayrı commit et, eşleşen APK/portal gerektiğinde paketle, test et ve sahibin gerçek cihaz onayından sonra bir sonrakine geç. Her anlamlı yazılım değişikliğinden ve çalışma oturumu sonundan sonra GitHub'a kanıt ve sonraki adımı kaydet. Onaylı ekranları yeniden tasarlama. APK ana yönetim sistemi, portal yardımcı kanal.

Ana sayfanın altı maddesi:
1. Timewax: gerçek kullanılabilir otomatik planlama istiyor; sürekli elle aktarım istemiyor. Başarılı tarayıcı okuma yoluna devam; güvenilir ve izinli çözüm mümkün olmazsa kaldırma seçeneği.
2. Ekip Portal yönlendirmesi: sahibi çalışıyor dedi, koru.
3. Haftalık durum ve hesaplar: sahibi başarılı dedi, koru.
4. Haftalık çalışma dağılımı: sahibi beğendi, aynen koru.
5. Hızlı işlemler: hedef sayfa, seçili hafta/gün ve geri dönüş testleri açık; görsel değişiklik yok.
6. Haftanın belgeleri: görsel onaylı; doğru hafta/belge ve geri dönüş işlev testleri açık. Belge tasarımı ve geçmiş korunacak.

## Timewax — gerçek cihaz kanıtı ve sürümler
- Google Agenda bağlantısı yeşil, ancak iki ayrı Google hesabı denemesinde plan gelmedi. Kişisel ayarlarda resource eşleştirme yoktu. Sahip FVDL ile tekrar iletişim kurmak istemiyor. Yetkili mevcut Timewax Agenda / Lijstweergave oturumundan normal görünür metin okuma yöntemine döndük. Önceki 7 Aralık özel Test 3 de bu yöntemi doğrulamıştı.
- 0.1.0: gerçek Windows Chrome görünür liste okuması 6 kodlu plan / 12 kişi-gün, 0 belirsiz.
- 0.2.0: dakikada bir periyodik okuma doğrulandı.
- 0.3.0: gerçek arka sekme okuması 8 toplam / 6 arka sekme.
- 0.4.0: isteğe bağlı 5 dakikalık normal yenileme, aynı kaynak ve dönem + yeni belge epoch kontrolü. Gerçek son ekranlarda 19 başarılı okuma / 14 arka sekme / 2/2 yenileme, 6 kodlu plan / 12 kişi-gün, 0 belirsiz, birinci kaynakta 1 kodsuz servis planı; ikinci kaynakta yok. Scope değişiminde durma ve yeniden başlatma gerçek ekranda görüldü. İki görünümün farklı olması tek kaynak görünümünün tüm çalışan planı olmadığını kanıtlıyor. Gerçek upstream değişiklik/cancellation, tam liste kapsamı ve uzun süreli kesintisiz çalışma hâlâ açık.
- 0.5.0: iki seçili kaynak için ayrı son gözlem, kodsuz satırların tarih/etiket ile yerel gösterimi, her okumada scope kontrolü ve isteğe bağlı sunucu transfer istemcisi. Sentetik Chrome API, Chromium ve mock HTTP/hash testleri başarılı; gerçek Windows 0.5.0 henüz kurulu/denenmiş değil. Son kullanıcının doğrulanmış kurulu sürümü 0.4.0. Yeni sürümü ancak test bağlantısı hazırken iste.
- Görünür satır gözlemleri `complete:false`. Otomatik tamlık, iptal ve silme kanıtı değil. Kodsuz plan için yapay proje kodu, gerçek çalışma saati veya fatura kaydı üretme. Planlanan saatleri gerçek saatlerle karıştırma. İzinli iki kaynak dışında veri toplama/aktarma yok. Özel ekran görüntüleri, gerçek personel adları, proje kodları ve hesap kimlikleri repoya eklenmedi.

## Sıradaki Hostinger adımı — somut uygulama sırası
1. Mevcut Hostinger hesabının ayrı test Node uygulaması/subdomain ve izole DB kapasitesini, kullanılabilir yetkili aracı ve gerçek paket özelliklerini kontrol et. Önce okuma/kurulum planı; `timewax-test.admtechnics.be` sadece önerilmiş test origin'i, kurulduğu iddia edilmesin. Canlı `team.admtechnics.be`, ana site, mevcut preview, DNS/MX/mail, DB ve mevcut yedek düzeni değişmesin. Kullanıcıdan yalnız gerekli panel adımını iste. Yeni site/test DB için izin al; canlı migration yapma.
2. Sunucu tarafında hazır kod `team-node/src/timewax-reader-preview.mjs`, `/api/timewax-reader/preview`: varsayılan kapalı, HTTPS, tam Chrome extension origin, ayrı preview-only anahtarın SHA-256 özeti, iki izinli kaynak/user ID eşleştirmesi, ayrı mevcut pilot erişim grant'i, 10 dakika içinde gözlem, sınırlı şema ve satır doğrulaması. Dönen sonuç yalnız adet/hash, `stored:false`, `complete:false`. DB plan/finans yazımı yok. README_TR.md ve .env.example ayarlarını incele. Test hesaplarıyla sentetik preview önce çalışmalı; gerçek kapsam aktarımı ancak izin doğrulandıktan sonra. Gerçek anahtar, şifre, cookie veya kullanıcı ID'si sohbet/repo/loglarda paylaşılmasın. Uzantı popup'ındaki ayrı preview anahtarı saklanmaz; normal APK/Timewax oturum yetkisi değildir. Mevcut kuralların CORS/Origin/Authorization uygulamada çalıştığı ayrıca test edilecek.
3. Test ortamı hazır olduğunda 0.5.0'ı kurup iki kaynak görünümünü ayrı oku; yeni kodlu plan gözlemini seç ve yalnız açık kullanıcı eylemiyle test sunucusuna gönder. Chrome optional host permission yalnız önerilen test hostname. Sunucudan gelen sayım ve hash ile eşleşme, `stored:false`; farklı kaynak, yanlış anahtar, stale ve eksik kapsam reddi kontrolü. Kodsuz servis etiketi şu an aktarılmıyor; yalnız yerel. Önizleme testi plan senkronizasyonu değildir.
4. Aktarım kanıtı sonrası yalnız planlama için kalıcı, erişim kontrollü gözlem/plan gösterimini tasarla. Tam olmayan okumada eski kaydı silme; eski/eksik/güncel durumunu açık göster. İki kaynağın gerçekten ayrı ve doğru güncel görünümünü otomatik okuma, viewport/tamlık ve gerçek değişiklik doğrulaması henüz tamamlanmadı. Sonra APK+portal gerçek cihaz testi ve ana sayfa kalan iki işlev kontrolü.
5. PC kapalıyken kaynak okuyucu durur. Hostinger'ın mevcut yönetilen web planında 7/24 Chrome garanti değil. Ayrı VPS/uzak tarayıcı ancak gerçek aktarım ve yetkili normal oturum doğrulandıktan sonra, sahibin açık maliyet onayı ile değerlendirilecek; yeni VPS satın alınmadı. Oturum kapanınca dur; engelleri aşma, çerez/şifre kopyalama yok.

## Diğer açık işler ve güvenlik
- Bestelling gerçek belge metin-regex örnek testi ve toplu ek kapasitesi düzeltmeleri tamamlandı; uygulamanın gerçek mailbox/OAuth/cron, canlı proforma eşleştirmesi ve WhatsApp teslimi ayrı kabul. Ayrıntılar önceki devirde.
- Önceki fiş/iş düzeltme ve yedek korumaları otomatik test edildi; bağlı/imzalı/gönderilmiş belge revizyonları ve gerçek cihaz upgrade kabulü açık. Finans hesaplarına ve onaylı ana sayfaya dokunma.
- Bu devir **kod ve geliştirme notu yedeğidir**, canlı DB/telefon yedeği değildir. Canlı DB veya telefon verisi alınmadı, üretim ortamı değiştirilmedi. Canlıya geçmeden önce ayrı doğrulanmış uygulama/veritabanı yedeği ve rollback şart.
- Eski özel dosya eklerinin bazıları erişilemez olabilir. Gerektiğinde yalnız ilgili orijinali tekrar yüklet. Bu sıradaki Hostinger preview işi için eski görselleri baştan istemek gerekmez.
- Bilgisayar açık olsa da ChatGPT sohbeti arka planda kendiliğinden çalışmaz; kullanıcı yeni konuşma açıp aşağıdaki dosyayı okutunca bu noktadan devam edilir.
