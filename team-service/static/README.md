# ADM Ekip çalışan arayüzü

Türkçe, mobil öncelikli, derleme gerektirmeyen arayüz. FastAPI sunucusuyla aynı origin üzerinden çalışır.

- Tarayıcı oturumu sunucunun HttpOnly çerezini kullanır. API tokenı localStorage veya sessionStorage'a yazılmaz.
- Kişiye özel çalışma ve fiş verileri yalnızca kimlik doğrulamalı API üzerinden alınır.
- Kullanıcı metinleri DOM text düğümleriyle gösterilir; HTML olarak yorumlanmaz.
- Yönetici düğmeleri kolaylık sağlar; yetkilendirme her API isteğinde sunucu tarafından uygulanır.
- WhatsApp mesajı bu sayfayı açan bir bağlantı içerir. Serbest WhatsApp metni veya sesli mesaj bu ilk sürümde saat kaydına çevrilmez.
- Resmî bildirim, otomatik telefon araması veya cihazı zorla çaldırma yoktur. Eksik kayıt uyarısındaki Ara düğmesi normal telefon arama ekranını açar.
- Yeni kayıt kimliği aynı açık formdaki tekrar denemelerde korunur.
- Fiş yüklemesi JPG/PNG/WebP içindir. OCR önerileri kullanıcı doğrulamasından sonra gönderilir.
- Kamera ve kayıt fotoğrafı sunucuya yüklenir; orijinal görüntü kimlik doğrulamalı olarak gösterilir.

Kontroller:

```sh
node --check static/app.js
node --test static/tests/format.test.mjs
```

Tarayıcıdaki gerçek çalışma için önce sunucu kurulmalı ve yönetici hesabı güvenli CLI komutuyla oluşturulmalıdır. Arayüzde varsayılan veya demo giriş bilgisi bulunmaz.
