# ADM TECHNICS — Ekip servisi (ilk pilot)

Bu klasör çalışan girişi, saat kaydı, gerçek fotoğraf OCR işlemi, yönetici onayı ve APK aktarımını sağlar. Kaynak kod hazır olması canlı hizmetin açıldığı anlamına gelmez. Sunucu/HTTPS alan adı ve gerçek kullanıcılar kurulmadan çalışanlar bağlanamaz. WhatsApp hesabı/şablonu ayrıca bağlanır. Checkinatwork, otomatik arama, zorla cihaz alarmı yoktur.

## İlk sürümde çalışan akış

- Kullanıcı adı/şifreyle dört veya daha fazla hesap; yönetici kendi saatini de girer.
- Çalışana atanmış proje listesi; şehir/proje adı, gün, başlangıç, bitiş, mola ve açıklama.
- Başlangıç ve bitiş bağımsız kaydedilir. Yönetici onayı bekleyen kayıt hatırlatma için eksik sayılmaz.
- Gün içinde farklı projeler için çakışmayan çalışma aralıkları. Geceyi aşan çalışma açıkça iki güne ayrılmalıdır.
- Fiş fotoğrafı: JPEG/PNG/WEBP, 8 MB ve 16 megapiksel üst sınırı. Yerel Tesseract gerçek metin okur. Etiketli toplam ve tarihi önerir; KDV/ara toplam, negatif/iade toplamı, çelişkili tutar/tarih ve yabancı para birimi otomatik kabul edilmez. Kullanıcı tutar, tarih ve projeyi doğrular. Orijinal fotoğraf ile yönü düzeltilmiş OCR görseli birlikte saklanır. `/api/receipts/{id}/image?original=true` asıl görüntüyü döndürür.
- Saat ve giderler ayrı ayrı yönetici onayı alır. Fiş güncellemesi ve onayı beklenen revision değerini zorunlu tutar; yönetici görmeden değişen tutar onaylanamaz. Onaydan önce APK'ya aktarılmaz.
- API aktarımı onaylandı/aktarıldı ayrımını korur; tekrar ACK güvenlidir. `includeImported=true` eski APK yedeğine döndükten sonra onaylı geçmişi yeniden alır. APK kendi kaynak kimliğiyle mükerrer satır eklemez.
- Sunucuya çalışma ücretleri, banka veya Billit anahtarları yüklenmez.

## Hatırlatma kuralları

Zaman dilimi **Europe/Amsterdam**; yaz/kış saati otomatik.

| Durum | İlk soru | İkinci soru | Yönetici panelinde eksik kayıt uyarısı |
|---|---|---|---|
| Başlangıç eksik | 07.00 | 07.30 | 08.00 |
| Bitiş eksik | 17.00 | 17.30 | 18.00 |

- Yönetici uyarısı paneldedir; push, otomatik arama veya yönetici WhatsApp mesajı değildir. Paneldeki telefon bağlantısı yöneticinin arama ekranını açar.
- Daha önce elle girilen başlangıç/bitiş yeni soruları durdurur. Gönderimden hemen önce durum tekrar okunur.
- `Bugün çalışmıyorum` her iki türü durdurur. Çalışma kaydı olan gün bu şekilde gizlenemez.
- `Henüz başlamadım` / `Devam ediyorum` 30, 60 veya 120 dakika ertelenebilir. Erteleme bitişi (en erken ilgili normal 07.00/17.00 tetik saati) yeni ilk soru zamanı olur; ikinci soru +30 dakika, yönetici uyarısı +60 dakika. Eski 08.00/18.00 saati nedeniyle hemen uyarı oluşmaz.
- Çalışma günleri kişi bazında seçilir (varsayılan Pazartesi–Cuma). İzin/tatil günleri ayrıca işaretlenir.
- Geç açılan sunucu geçmiş soruları art arda yollamaz: 07.45'te yalnızca ikinci aşama, 18.10'da yalnızca yönetici uyarısı. 21.00–07.00 arasında mesaj göndermez.
- Tek bir kaydın veya gönderimin tekrarı tek mesaj üretir. Gönderimin sonucu belirsizse otomatik yeniden göndermez; yöneticide incelenecek durum bırakır.
- WhatsApp bağlı değilse panel `WhatsApp bağlı değil; mesaj gönderilmedi` gösterir. Çalışan mesaj tercihini hesabından kendisi açar; yönetici onun yerine açık yapamaz.

## WhatsApp pilot bağlantısı

Bu sürüm onaylı WhatsApp şablonuyla **güvenli çalışan sayfasına bağlantı** gönderir. Serbest WhatsApp metni veya WhatsApp'tan atılan fotoğraf henüz kayda çevrilmez; çalışan bağlantıyı açıp formdan kaydeder. Tüm manuel girişler ve şablon bağlantıları aynı veritabanına gider. Bu sınır çalışanlara ilk kurulumda açıkça anlatılmalıdır.

Şablonda üç metin değişkeni beklenir: çalışan adı, başlangıç/bitiş sorusu, portalın HTTPS adresi. Meta hesabında bu üç alanlı Türkçe şablon onaylanmalı; ad ve dil `.env` ile eşleşmelidir. Çalışan içi kullanım uygunluğu, hesap ve mesaj şablonları sağlayıcı/Meta tarafında netleşmeden canlı gönderim açılmaz.

`ADM_OUTBOUND_ENABLED=0` varsayılandır. Gerçek gönderim için 1, numara kimliği, token, şablon adı ve HTTPS adresi gereklidir. Tokenlar yalnızca sunucu ortamında tutulur; APK veya GitHub'a konmaz.

`/webhooks/whatsapp` GET doğrulama ve imzalı POST teslim durumlarını destekler. `WHATSAPP_APP_SECRET` ile HMAC-SHA256 doğrulanır. Sağlayıcının isteği alması `accepted`, teslim `delivered`, okuma `read` olarak ayrılır. Aynı webhook bir kez işlenir. Webhook tek başına çalışma saati oluşturmaz.

## Yerelde çalıştırma

Python 3.12+, Tesseract ve İngilizce Latin OCR modeli gereklidir. Testte kullanılan sürümler requirements dosyalarında sabitlenmiştir.

```sh
python -m venv .venv
. .venv/bin/activate
pip install -r requirements-test.txt
export ADM_DATA_DIR=/guvenli/adm-team-data
export ADM_INSECURE_LOCAL_COOKIES=1
python manage.py bootstrap --username yonetici --name Adem
uvicorn app:app --host 127.0.0.1 --port 8080
```

Bootstrap şifreyi gizli olarak sorar; argümanda veya kaynakta şifre yoktur. En az 12 karakter gerekir. İlk yönetici bir kez oluşturulur, diğer kullanıcılar/projeler panelden eklenir. Şifreler scrypt ile, oturum anahtarları yalnızca SHA-256 özetiyle tutulur. Oturum varsayılan 7 gündür (`ADM_SESSION_DAYS`, 1–30). Şifre, etkinlik veya rol değişimi oturumları iptal eder.

`/health` içinde `ocrAvailable` kontrol edilmelidir. Tesseract eksikse fotoğraf korunur ancak alanlar boş ve kontrol gerekli gelir; bu durumda otomatik OCR hazır sayılmaz.

## HTTPS sunucuya kurulum

```sh
cp .env.example .env
# .env içindeki alan adını ve gereken ortam değerlerini düzenleyin.
docker compose up --build -d
docker compose exec team python manage.py bootstrap --username yonetici --name Adem
```

- Servis yalnızca sunucunun 127.0.0.1:8080 portuna açılır. Önüne TLS sertifikalı Nginx/Caddy gibi ters vekil gerekir.
- `ADM_PUBLIC_URL` gerçek HTTPS adresi olmalıdır. Üretimde `ADM_INSECURE_LOCAL_COOKIES=0` kalır. Android yalnızca HTTPS bağlantısını kabul eder.
- Bu Python/Docker uygulaması Hostinger Website Builder içine kopyalanarak çalışmaz; Docker/Python çalıştırabilen sunucu gerekir. Alan adı bu sunucuya yönlendirilebilir. Mevcut tanıtım sitesi ayrı kalabilir.
- Mevcut **Unlimited Web Hosting** paketini kullanma alternatifi de araştırıldı: güncel Hostinger belgeleri Node.js, MySQL ve cron desteği bildiriyor. Bunun için bu Python sunucusu desteklenen yapıya uyarlanmalıdır; 2.2.1 bunu henüz yapmaz. Yeni paket alınmadan önce hesaptaki Web App seçeneği kontrol edilmelidir. [Hostinger değerlendirmesi ve kaynakları](../docs/WERKBON_2_2_1_FIS_TR.md#hostinger-için-sonraki-adım).
- Tek uvicorn worker kullanılır. İç zamanlayıcı `ADM_SCHEDULER_ENABLED=1` ile 30 saniyede bir kontrol eder. Ayrı zamanlayıcı gerekiyorsa iç döngüyü kapatıp `python manage.py reminder-tick` çalıştırın; ikisini birlikte işletmeyin.
- HTTPS vekilinde gövde boyutu 12 MB ile sınırlandırılmalıdır. Servis de aynı sınırı uygular.
- Veriler `team-data` Docker hacmindedir. Kapsayıcıyı yenilemek verileri silmez; hacmi kaldırmak veriyi siler.

## Yedekleme ve geri yükleme

```sh
python manage.py backup --output /yedekler/adm-2026-12-04.zip
python manage.py verify-backup --input /yedekler/adm-2026-12-04.zip
```

Yedek, SQLite snapshot ve kayıtların fotoğraflarını SHA-256 manifestiyle içerir. Çalışan servisten tutarlı SQLite snapshot alınır. Dosya izinleri 0600'dır; arşiv şifrelenmiş değildir. İkinci güvenli depoya kopyalama ve düzenli işletim sistemi zamanlaması ayrıca kurulmalıdır. Bu komut tek başına otomatik dış yedek sağlamaz.

Geri yüklemeden önce hizmet durdurulur, mevcut veri klasörünün kopyası alınır ve `verify-backup` başarılı olmalıdır. Doğrulanan `adm.sqlite3` ve `receipts/` yeni veri klasörüne açılır; eski `-wal`/`-shm` dosyaları taşınmaz. Geri yüklenen veritabanında `DELETE FROM sessions` ile eski oturumlar iptal edilir; veri dizini servise bağlanıp yeniden başlatılır. APK'da onaylı geçmiş tekrar alınabilir. İlk canlı kurulumda bir geri yükleme denemesi yapılmalıdır.

## Doğrulama

```sh
python -m unittest discover -s tests -v
```

Testler gerçek fotoğraf fixture'ını Tesseract'a gönderir; ağ mesajı göndermez. Kapsam: yetki ve kayıt sahipliği, onay/ACK/geçmiş tekrar alma, çakışma/revizyon, izin günü, erteleme, manuel giriş sonrası susma, yaz/kış saati, geç sunucu başlangıcı, tekrar gönderim, rıza, oturum ve OCR belirsizliği. Canlı WhatsApp, alan adı/TLS, gerçek telefon bildirimi, gerçek kullanıcı fişleri ve sunucu yedek görevi bu yerel testlerin dışında kalır.
