// Small, read-only startup diagnostic; does not access credentials or user data.
(() => {
  let startupError = '';
  const short = value => String(value ?? '').slice(0, 180);
  window.addEventListener('error', event => {
    if (event.target && event.target !== window) {
      if (event.target.tagName === 'SCRIPT') {
        startupError = 'JavaScript dosyası yüklenemedi: ' + new URL(event.target.src, location.href).pathname;
      }
    } else {
      startupError = short(event.message || event.error?.message || 'Bilinmeyen JavaScript hatası');
    }
  }, true);
  window.addEventListener('unhandledrejection', event => {
    startupError = short(event.reason?.message || event.reason || 'Başlatma isteği reddedildi');
  });
  document.addEventListener('DOMContentLoaded', () => {
    window.setTimeout(async () => {
      const loading = document.querySelector('#app .initial-loading');
      if (!loading) return;
      const checks = await Promise.all(['staff-ui.js', 'app.js', 'styles.css', 'format.mjs'].map(async name => {
        try {
          const response = await fetch('/' + name, {method: 'HEAD', cache: 'no-store'});
          return name + ': HTTP ' + response.status + ', ' + (response.headers.get('content-type') || 'MIME belirtilmedi');
        } catch (_error) {
          return name + ': erişim başarısız';
        }
      }));
      if (!loading.isConnected) return;
      const panel = document.createElement('section');
      panel.className = 'startup-diagnostic';
      const title = document.createElement('h2');
      title.textContent = 'Giriş ekranı başlatılamadı';
      const intro = document.createElement('p');
      intro.textContent = 'Bu bir teşhis ekranıdır. Hostinger ayarlarını değiştirme; aşağıdaki bilgilerin ekran görüntüsünü gönder.';
      const detail = document.createElement('pre');
      detail.textContent = (startupError ? 'Tarayıcı hatası: ' + startupError : 'Tarayıcı henüz belirgin bir hata bildirmedi.') + '\n' + checks.join('\n');
      panel.append(title, intro, detail);
      loading.append(panel);
    }, 5000);
  });
})();
