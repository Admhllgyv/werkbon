# ADM Ekip ilk sürüm — geliştirme sözleşmesi

Bu belge geliştirme kapsamıdır; canlı kurulum yapılmış olduğunu belirtmez.
Checkinatwork, otomatik telefon araması ve zorla cihaz alarmı kapsam dışındadır.
4 Türkçe hesap (yönetici dahil), manuel giriş, onay, otomatik fiş okuma ilk sürümdedir.

## Sunucu ve tarayıcı

Hostinger kurulum yolu `team-node/`: Node.js 24, Express, MySQL/MariaDB ve yerel
Tesseract.js OCR. Orijinal fotoğraf ile görüntüleme kopyası aynı InnoDB işleminde
saklanır. Sonlu `cron.mjs` işi her beş dakikada çalıştırılır; web sürecinde sürekli
zamanlayıcı yoktur. Kurulum: `team-node/README_TR.md`.

Önceki bağımsız sunucu alternatifi `team-service/`: Python FastAPI, SQLite,
Tesseract OCR ve aynı mobil arayüz. Kendi sunucusuna Docker ile kurulabilir.
Hiçbir gerçek kullanıcı, telefon veya gizli anahtar depoya konmaz.
Her iki sürüm aynı APK API sözleşmesini kullanır; sunucudaki zamanlama için
telefonun açık olması gerekmez. Canlı Hostinger/WhatsApp kurulumu ayrıca yapılır.
Zaman dilimi Europe/Amsterdam. Başlangıç 07:00 / 07:30 / 08:00 yönetici uyarısı;
bitiş 17:00 / 17:30 / 18:00 yönetici uyarısı. Mesajlar gerçek sağlayıcı bağlanmadıkça gönderilmez.
Kayıt, tatil/çalışmıyorum veya erteleme her gönderimden hemen önce yeniden kontrol edilir.
Gönderim kimlikleri tekrar çalıştırmada tekrar mesaj oluşturmaz. Arama otomasyonu yoktur.

## API v1 (JSON; UTC zaman damgası ve YYYY-MM-DD iş günü ayrı)

Kimlik doğrulama: `Authorization: Bearer <token>`; tarayıcıda HttpOnly oturum çerezi.
Android HTTPS kullanır. Hatalar `{detail: Türkçe mesaj}`; liste yanıtları aşağıdaki nesnelerdir.
POST /api/login `{username,password}` -> `{token,user:{id,username,name,role}}`.
POST /api/logout; GET /api/me -> `{user:{id,username,name,role},settings:{...}}`.
GET /api/projects -> `{projects:[{id,code,name,city}]}` (sadece yetkili projeler).
GET /api/entries -> `{entries:[Entry]}` (çalışan kendisininkileri görür).
POST /api/entries ve PUT /api/entries/{id} -> `{entry:Entry}`.
Entry giriş alanları: `clientId,workDate,projectId,start,end,breakMinutes,note,receiptIds,status`.
Saat biçimi HH:mm; end null olabilir; status `draft` veya `submitted`.
Entry yanıtı ayrıca `id,revision,workerId,workerName,projectCode,projectName,projectCity,createdAt,updatedAt` içerir.
Tamamlanmış kayıtlar aynı güne aittir; geçersiz/geceyi aşan aralık sessizce dönüştürülmez.
POST /api/absence `{workDate}`; DELETE /api/absence/{workDate}.
POST /api/snooze `{workDate,phase:"start"|"end",minutes:30|60|120}`.
GET /api/day-status?date=YYYY-MM-DD -> `{date,off,snoozes,entries}`.
POST /api/receipts `{imageBase64,mimeType,fileName}` -> `{receipt:Receipt}`.
PUT /api/receipts/{id} `{revision,amount,receiptDate,projectId,category}` -> `{receipt:Receipt}`.
Receipt: `id,revision,workerId,amount,receiptDate,projectId,category,ocrText,needsReview,confirmed,status,mimeType`.
GET /api/receipts/{id}/image -> orijinal/düzeltilmiş güvenli görüntü (kimlik doğrulamalı).

## Yönetici

GET /api/admin/users -> `{users:[{id,username,name,role,active,phone,projectIds,workDays,whatsappOptIn}]}`.
POST /api/admin/users `{username,name,password,role,phone,projectIds}`.
PUT /api/admin/users/{id} güncelleme; rol sınırları sunucuda uygulanır.
POST /api/admin/projects `{code,name,city}`; PUT /api/admin/projects/{id}.
POST /api/admin/assignments `{workerId,projectIds}`.
GET /api/admin/pending -> `{entries:[Entry],receipts:[Receipt],alerts:[...]}`.
POST /api/admin/entries/{id}/approve `{revision}` -> `{entry:Entry}`.
POST /api/admin/entries/{id}/reject `{revision,reason}`.
POST /api/admin/receipts/{id}/approve `{revision}`. Görülen revizyon değişmişse onay durur.
GET /api/admin/export?includeImported=true (isteğe bağlı; eski yedeği tamamlamak için) -> `{entries:[Entry],receipts:[Receipt]}` sadece onaylanmış/aktarılmamış.
POST /api/admin/import-ack `{entryIds:[...],receiptIds:[...]}`; idempotent.
Onaylı/aktarılmış satır çalışan tarafından değiştirilemez. Düzeltme önce iade edilir.
GET /api/admin/reminders -> `{reminders:[...],alerts:[...]}`.
POST /api/admin/reminders/{id}/resolve `{}`.

## APK bağlama

Onaylı satırlar yerel çalışan/proje ile kullanıcı tarafından eşleştirilir.
İçe aktarım yalnızca yerel kayıt başarıyla yazıldıktan sonra sunucuya bildirilir.
WorkEntry.sourceId=`team:<id>`; Expense.id=`team_<id>` tekrar eklemeyi engeller.
Kaynak kimliği normal JSON yedeğine dahil edilir; API oturum sırrı yedeğe alınmaz.
Yerel çalışan, tarih veya proje eşleşmesi belirsizse otomatik kayıt yapılmaz.
Mevcut aynı çalışan/aralık çakışması kullanıcıya gösterilir.

## Doğrulama

Başlangıç/bitiş kaydı gelince henüz gönderilmemiş hatırlatmalar iptal olur.
Tatilde iki hatırlatma türü de durur; aktif çalışma kapatılmadan tatil seçilemez.
Erteleme cevap sayılır; tekrar mesajı erteleme bitmeden gelmez. Yeni ilk soru,
normal 07.00/17.00 tetik saati ile erteleme bitişinden daha geç olanıdır.
İkinci soru bundan 30 dakika, yönetici uyarısı 60 dakika sonradır.
OCR sonucu tutar/tarih taslağıdır; kullanıcı doğrulamasından önce gider sayılmaz.
Gerçek WhatsApp veya telefon mesajı test sırasında gönderilmez.

Rol değerleri `admin` ve `employee`. WhatsApp ilk bağlantısı, onaylı hatırlatma şablonundan çalışan sayfasına bağlantı verir; serbest sohbet çözümlemesi ve otomatik arama içermez.
