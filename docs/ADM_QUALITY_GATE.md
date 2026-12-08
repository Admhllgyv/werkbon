# ADM Technics - toplu kalite kabulü

Aynı test dalı ve aynı commit üzerinden APK + portal paketi. Canlı dal ayrı kalır. Her değişiklikten sonra otomatik testler tamamlanmadan dosya teslim edilmez. Gerçek telefon ve servis sonuçları ayrıca doğrulanır; sentetik test canlı bağlantı kanıtı değildir.

| Alan | Kabul koşulu | Son bilinen durum |
|---|---|---|
| Ayarlar | Tüm ana/alt menüler, geri dönüş, kişisel alanların ayrı ekranları | Yeni CI gerekli |
| Maaş | Aynı tarih düzelt, gelecekteki planı düzenle/iptal et, kapalı ve sıfır maaş, eski tarih, diskten açılış, geçmiş | 47997934043: bir belirsiz düğme seçimi testi başarısız; düzeltildi, yeni test gerekli |
| Kimlik | Aynı adlı iki kişi, yanlış eşleşme, pasif hesap, yalnız hesap bağlama, yetki ve şifre | Sentetik test + gerçek yönetici/çalışan testi gerekli |
| Yedek | Eski ZIP/JSON, tam geri yükle, korunan dosya, eşitleme kilidi, bekleyen işlem | Yeni CI gerekli |
| Werkbon | Gün/hafta/yıl, mola, çakışma, eski kayıt düzenle, fiş, onay, imza, yanlış bağlantı engeli | Sentetik testler + cihaz kabulü |
| Proje | BE/NL ayrımı, geçmiş, pasif, sıralama, aynı kod farklı proje | Sentetik testler + cihaz kabulü |
| Özet | Ücret/maaş/ciro/gider, haftalık-aylık dönem, sıfır/eksik değer | Sentetik testler + gerçek hesap karşılaştırması |
| Timewax | Ana sayfa, Ekip, Bağlantılar ve kişi kartı; eksik kaynak, kapalı yetki, yetki iptali, salt okunur ayrı hafta | APK ekran düzeltmesi; gerçek kaynak halen doğrulanmadı |
| Portal | 3 veya yetkili 4 sekme, yedi dil, gün/hafta/ay, kişisel çalışma varsayılanı | Önceki portal CI başarılı, yeni paket tekrar test edilecek |
| Billit | Sandbox oluşturma, tekrar engeli, bağlantı kesintisi, gerçek kaydın geri okunması, teslim ayrı | Gerçek sandbox testi gerekli; canlı fatura yok |
| WhatsApp ve Bestelling | İzinler, doğru hesap, kaynak, yanlış alıcı engeli; gerçek bağlantı | Gerçek bağlantı gerekli, canlı gönderim yok |
| Paket | Build, team-service, hostinger-node, portal-layout, tested-bundle; aynı commit ve checksum | Yeni CI gerekli |

Gerçek telefon kabulünde mevcut uygulamayı kaldırmadan yedek al; ücret ve ayarları kapat/aç; eski verileri sayısal olarak karşılaştır. Sağlam yedeği doğrula. Canlı portal dağıtımını ancak ayrı onayla yap. Timewax için izinli gerçek salt okunur kaynak gereklidir; kaynak yokken boş plan varmış gibi davranma. WhatsApp/Billit/posta canlı işlemleri ayrı kontrollü testlerdir.

### HTML görsel kabulü
Referans: `ADM_Technics_APK_Prototip_Final(2).html`, SHA256 `19c9656f0f1d617e1fd208790445be836383db48c1d1a6bf40f6514ce1fb382a`. 393x820 Chromium render ile 48000056240 çalıştırmasının 8 ana Android ekranı karşılaştırıldı; Android 208/208, beş aşama başarılı. HTML örnek veri içerir; gerçek tutarlar karşılaştırılmaz. Ortak başlık/alt menü tutarlı (Android üst ayırıcı 1px); yeni fark düzeltmeleri: gün kartları, grafik saat ekseni, Ekip değer rengi, Bestelling görünürlüğü, logo genişliği. Yeni paket için taze görsel ve otomatik kabul şart. Güvenli gerçek işlem kontrolleri/durumları korunur. Timewax canlı kaynağı ve gerçek cihaz ayrı kabul.
