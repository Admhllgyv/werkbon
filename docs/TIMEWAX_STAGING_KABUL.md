# Timewax 0.6.0 — ayrı test ortamı kabulü

**Canlı dağıtım değildir.** Üç aynı kaynak paketini yalnızca beş GitHub Actions işi başarıyla tamamlanan tek `tested-bundle` içinden alın. `BUILD_INFO.txt` ve `SHA256SUMS.txt` ile APK, Node ZIP ve Chrome ZIP'i doğrulayın. APK kimliği ve versionCode 35 aynı; sunucu şeması 31, eski test dağıtımı 30. Aynı isimli eski RC6 ZIP'lerini karıştırmayın.

## 1. Yükseltmeden önce (yalnızca mevcut ayrı Timewax test sitesi)

- [ ] Test site adresi `https://timewax-test.admtechnics.be`; canlı `team.admtechnics.be` ve ana site kesinlikle seçili değil. Ayrı `u..._timewax_test` DB ve kullanıcı kontrolü; otomatik dağıtım, cron ve test yazmaları kapalı. Mevcut preview işlemleri durdurulur.
- [ ] Mevcut şema 30 sunucu dosyaları ve özel ortam ayarları korunur. Yedek arşivi ve parola hiçbir sohbete, GitHub'a veya web kök dizinine konmaz. Mevcut kurulumun **eski** manage.mjs komutu ile şifreli yedek alınır ve doğrulanır; yeni sürüm komutu önce kullanılmaz (db.init migration yapabilir). Özel env dosyasında `ADM_BACKUP_DIR` web kökü dışında kalıcı klasör, `ADM_BACKUP_PASSPHRASE` ayrı güçlü sır, `ADM_OUTBOUND_ENABLED=0`. Komutlar yetkili sunucu kabuğunda:
  ```sh
  node --env-file=/PRIVATE/old-staging.env manage.mjs backup
  node --env-file=/PRIVATE/old-staging.env manage.mjs verify /PRIVATE/actual-backup.admbak
  ```
  Bunlar örnek yol; gerçek yol ve değerler yerel olarak belirlenir. Kabuk erişimi yoksa dur; panelde indirilen SQL dosyası şifreli uygulama yedeği veya doğrulanmış restore yerine geçmez.
- [ ] Ayrı, boş, test amaçlı restore DB ve ona ait özel env ile **eski** sürümden `node --env-file=/PRIVATE/restore-staging.env manage.mjs restore /PRIVATE/actual-backup.admbak`. Arşiv şema 30, kullanıcı/plan/iş/fiş adetleri ve restore başarılı; gerçek sır ve kimlik bilgileri paylaşılmaz. Mevcut DB üzerine restore edilmez. Oturumlar yeniden açılır.
- [ ] Test DB'de aşağıdaki salt okunur sorguların sonucu kaydedilir:
  ```sql
  SELECT DATABASE() AS selected_database;
  SELECT MAX(version) AS schema_version FROM schema_versions;
  SELECT 'timewax_pilot_snapshots' AS table_name, COUNT(*) AS row_count FROM timewax_pilot_snapshots
  UNION ALL SELECT 'entries', COUNT(*) FROM entries
  UNION ALL SELECT 'apk_work', COUNT(*) FROM apk_work
  UNION ALL SELECT 'projects', COUNT(*) FROM projects
  UNION ALL SELECT 'receipts', COUNT(*) FROM receipts;
  ```
  Yanlış DB adı, beklenmeyen şema veya iş kaydı varsa dur; silme yapılmaz.

## 2. Aynı kaynak test paketinin kurulumu

- [ ] Hostinger'da yalnız ayrı test sitesi için yeni iç Node ZIP: Node 24, Express, kök ./, npm run build, server.mjs. Eski DB_NAME/DB_USER/DB_PASSWORD ve HTTPS test URL değişmez. Yeni `ADM_TIMEWAX_OBSERVATION_READER_ENABLED=0` ile ilk başlatma. Outbound/WhatsApp/Bestelling kapalı; gerçek cron yok. Bootstrap şifreleri geri eklenmez.
- [ ] /health, yönetici girişi, şema 31 ve yukarıdaki beş tablo adedi öncesi ile aynı; ayrıca:
  ```sql
  SELECT COUNT(*) AS observation_count FROM timewax_observations;
  ```
  İlk yükseltmede 0 olmalı. Şema 30 uygulaması şema 31 DB açamaz. Hata olursa yeni yazmayı durdur; eski kodu yalnız ayrı doğrulanmış şema 30 restore DB ile çalıştır. Mevcut kayıtları silme veya üzerine yazma.
- [ ] Chrome 0.6.0 iç ZIP'i aynı unpacked uzantı klasörüne çıkar. Önce eski klasörün özel kopyası; chrome://extensions/ üzerinde aynı uzantıyı yeniden yükle, kimliğini doğrula. Tanılama dosyaları yeni paketin parçası değildir. Eski preview çalışmaya devam eder, 0.6.0 kayıt düğmesi ayrıca görünür.
- [ ] Telefon testinden önce mevcut APK'nın özel yedeğini al. Tercihen ayrı test telefonu; uygulamayı kaldırma, mevcut canlı APK'yı test portalına bağlayıp gerçek çalışma verilerini test DB'ye eşitleme. Yeni APK'ya sentetik hesapla yalnız test bağlantısı; canlı Billit/mesaj/e-posta gönderimi yok.

## 3. Manuel sentetik kayıt kabulü

- [ ] Ayrı sentetik test kaynak eşlemesi, etkin test hesabı ve mevcut pilot grant. Gerçek kaynak etiketine sahte plan kaydetme. Her kaynak için ayrı `two_` + 64 hex rastgele anahtar; yalnız SHA256 hash özel env'de. `twr_` preview anahtarı farklı kalır.
- [ ] `ADM_TIMEWAX_OBSERVATION_READER_MAPPINGS` JSON: yalnız `source,userId,tokenHash`; tam mevcut preview eşlemesi ile aynı source/userId. `ADM_TIMEWAX_OBSERVATION_READER_ORIGIN` gerçek chrome-extension origin; `ADM_TIMEWAX_OBSERVATION_TEST_DB_NAME` tam ayrı test DB. Kayıt flag'i en son açılır. Sırlar yalnız yetkili panel ve popup arasında; paylaşılmaz.
- [ ] Sentetik gözlem kabul, exact tekrar (yeni kayıt yok), aynı zaman farklı içerik reddi, yanlış token/origin/kaynak/eskimiş gözlem reddi. Sonuçta yalnız `timewax_observations` artar; diğer beş tablo aynı kalır. Ayrı test eşlemesi üzerinden test et; test verisini gerçek çalışan kaynağı ile karıştırma.
- [ ] Sentetik çalışan kendi planını portalda; yönetici izinli sentetik hesapları APK'da görür. Erişim kapatınca yeni GET reddedilir. Kodsuz, son okumada görünmeyen, eski ve doğrulanmamış günler gösterilir; saatler uydurulmaz. İzin yoksa ilk Timewax sekmesi görünmez. Kendi ADM takvimi bağımsızdır.
- [ ] Şifreli v31 backup/verify ve ayrı boş test restore; gözlem adetleri ve plan projeksiyonu aynı. Gerçek kayıt başlamadan sentetik kapsam ve erişimler ayrılır; eski test kayıtları gerçek kaynak ekranına karışmaz.

## 4. Yetkili gerçek kaynak testi (ayrı açık izin)

- [ ] Sadece işletmenin yetkili kaynakları ve belirtilen iki test eşlemesi. Timewax normal oturumu açık; hiçbir şifre/cookie aktarımı yok. Otomatik okuma durmuşken ilk çalışan Agenda görünümü Şimdi oku, ayrı kayıt anahtarı, Planı kaydet · yalnız test. Aynı görünüm tekrar kayıt duplicate; diğer çalışan kendi Agenda görünümünde bağımsız okunur. Yanıt SHA256 ve adetler doğrulanır. İzinli test kullanıcısında APK/portal planı karşılaştırılır. Eksik satır iptal değildir. Test kayıtları gerçek iş defterine yazılmaz.
- [ ] Uzun süreli otomatik kayıt açılmaz. Mevcut limit 500 örtüşen / 5000 kapsam başına gözlem; otomatik silme yok. Kalıcı otomasyon için saklama/özetleme politikası, tam kapsam yetkilendirmesi, yük testleri ve gerçek kaynak sürekliliği ayrıca gereklidir.
- [ ] Fiziksel APK yükseltme ve doğrudan Werkbon düzenle/sil kabulü (issue #4) ayrıca açık. Herhangi bir canlı dağıtım, gerçek fatura/mesaj veya ek ücretli hizmet için ayrı onay gerekir.

Her adımda yalnız gerekli tek ekran veya işlem kullanıcıdan istenir. Başarılı CI, gerçek Hostinger/Chrome/telefon kabulü yerine geçmez.
