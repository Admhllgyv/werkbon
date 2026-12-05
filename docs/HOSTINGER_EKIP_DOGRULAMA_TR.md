# Hostinger Ekip 1.0 — doğrulama kaydı

4 Aralık 2026.

## Tamamlanan yerel doğrulama

Node.js 24.22.3 ve izole, gerçek MariaDB 11.8.9 üzerinde **286 test geçti**.
Başarısız veya atlanan test yok.

| Bölüm | Test sayısı |
| --- | ---: |
| API, oturumlar, yetkiler, revizyonlu onay, eşzamanlı işlemler | 26 |
| Hatırlatma, saat dilimi, cron eşzamanlılığı, WhatsApp durum bildirimi | 32 |
| OCR metin ayrıştırma, gerçek görüntü işleme ve çalışma sınırları | 208 |
| Şifreli yedekleme ve tam geri yükleme | 13 |
| Ayarlar, parola ve bağlantı doğrulama | 5 |
| Gerçek sunucu giriş dosyasıyla açılış ve yeniden başlatma | 2 |
| **Toplam** | **286** |

## Kontrol edilen kritik durumlar

- Çalışanın yetkisiz proje, başka çalışan kaydı, yönetici sayfası ve başka fiş görseline erişememesi.
- Çakışan saatlerin eşzamanlı gönderiminde yalnızca uygun kaydın kabul edilmesi.
- Aynı istemci kimliğinin ikinci kayıt oluşturmaması; farklı içerikle tekrar kullanımının reddi.
- Onaydan önce kayıt değişmişse eski revizyonun onaylanamaması.
- Onaylı/aktarılmış satırın çalışan tarafından değiştirilememesi.
- Aktarım bildiriminin idempotent olması ve toplu bildirimin hata halinde tamamen geri alınması.
- Oturum kapatma, parola/rol değişimi ve hesabı pasifleştirmenin oturumu iptal etmesi.
- Aynı anda iki yönetici yetkisi kaldırılırken son etkin yöneticinin korunması.
- OCR sırasında oturumu iptal edilen hesabın fotoğraf kaydı oluşturamaması.
- Fotoğrafların orijinal/düzeltilmiş kopyalarının tek işlemde kaydedilmesi ve içerik özetinin denetlenmesi.
- Fiş ve banka ekranındaki tutar/tarihin öneri olarak kalması, elle düzeltilen tutarın sonraki OCR yorumuyla değişmemesi.
- Kullanıcının sağladığı üç başarısız banka örneğinin son Node/WASM işlem hattında doğru okunması.
  Özel görüntüler ve ham OCR çıktısı depoya veya dağıtım paketine eklenmedi.
- OCR zaman aşımı, eksik/bozuk model, meşgul işlem, bütün EXIF yönleri ve geçersiz resim sınırları.
- Elle girilmiş saat, çalışılmayan gün ve ertelemenin hatırlatmayı durdurması/ötelemesi.
- Amsterdam yaz/kış saati geçişleri; UTC sunucu saatinden doğru çalışma günü çıkarılması.
- Aynı cron eşzamanlı çalıştığında aynı mesajın iki kez gönderilmemesi.
- Sağlayıcı cevabından önce gelen imzalı webhook bilgisinin korunması.
- Belirsiz gönderimlerin otomatik tekrar edilmemesi; eski bildirimin yeni teslim durumunu geriye götürmemesi.
- Hatalı şifre, bozuk/kesilmiş arşiv, yanlış tablo/sütun veya eksik fotoğrafla geri yüklemenin reddi.
- Geri yüklemenin dolu veritabanının üstüne yazmaması; hata halinde tüm eklemelerin geri alınması.
- Şifreli yedekten orijinal fotoğraf baytları, kimlikler, manuel tutarlar ve aktarım durumlarının birebir dönmesi.
- Eşzamanlı kayıt eklenirken tutarlı yedek alınması.
- Geri yükleme sırasında gönderimlerin kapalı olması ve eski bekleyen mesajların yeniden gönderilmemesi.
- Yeniden açılışın ilk yönetici hesabını veya parolasını sıfırlamaması.

Kilitli npm bağımlılıklarına uygulanan `npm audit --omit=dev` sorgusu bu kontrolde
bildirilmiş güvenlik açığı bulmadı. Bu sonuç, ileride yeni açık bulunmayacağı anlamına gelmez.

## Henüz canlı ortamda doğrulanmayanlar

- Kullanıcının Hostinger hesabında gerçek dağıtım, alan adı/SSL, gerçek veritabanı bağlantısı.
- O hesabın CPU/bellek sınırları altında OCR performansı. Yerel üç örnek yaklaşık 1–2 saniyede işlendi;
  uygulama her OCR işini en geç 45 saniyede sonlandırıp geçerli fotoğrafı korur.
- Hostinger cron'unun gerçek tetiklenmesi ve hesap dışı yedek kopyasının kurulması.
- Resmi WhatsApp hesabı, şablon onayı ve gerçek mesaj teslimi. Testler sahte sağlayıcı kullandı.
- Telefonda yeni sunucu adresine bağlanarak uçtan uca kullanıcı kabul testi.

Bu çalışma Android kaynak kodunu değiştirmedi. Mevcut Werkbon 2.2.2 ekip API'si
korundu. GitHub iş akışı, Node/MariaDB testlerinin yanı sıra mevcut Python, portal
ve Android kontrollerini de çalıştırır.

## Kaynaklar

- [Hostinger Node.js dağıtım ayarları](https://www.hostinger.com/support/how-to-deploy-a-nodejs-website-in-hostinger/)
- [Hostinger Node.js sınırları](https://www.hostinger.com/support/hostinger-node-js-limits-for-web-and-cloud-plans/)
- [Hostinger MySQL bağlantısı](https://www.hostinger.com/support/connecting-a-hostinger-mysql-database-to-a-node-js-application/)
- [Hostinger cron kurulumu](https://www.hostinger.com/support/how-to-run-cron-jobs-for-node-js-websites-at-hostinger/)
