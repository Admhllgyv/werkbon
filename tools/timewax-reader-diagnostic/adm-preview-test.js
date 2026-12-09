'use strict';
(() => {
  const input = document.getElementById('key');
  const status = document.getElementById('status');
  const button = document.getElementById('run');
  const identity = document.getElementById('identity');
  if (location.protocol !== 'chrome-extension:' ||
      location.pathname !== '/adm-preview-test.html' ||
      location.hostname !== chrome.runtime.id ||
      chrome.runtime.getManifest().name !== 'ADM Timewax - Okuma Testi' ||
      chrome.runtime.getManifest().version !== '0.5.0' ||
      typeof sendPreview !== 'function' ||
      typeof validatePreviewKey !== 'function' ||
      PREVIEW_ORIGIN !== 'https://timewax-test.admtechnics.be') {
    status.textContent = 'HATA: Yalniz ADM Timewax 0.5.0 uzantisinda acin.';
    return;
  }
  identity.textContent = 'ADM Timewax 0.5.0 - ' + chrome.runtime.id;
  status.textContent = 'Hazir.';
  button.disabled = false;
  button.addEventListener('click', async () => {
    if (button.disabled) return;
    let key = input.value.trim();
    button.disabled = true;
    try {
      validatePreviewKey(key);
      const allowed = await chrome.permissions.request({origins:[PREVIEW_ORIGIN+'/*']});
      if (!allowed) throw Error('Test sunucusu izni verilmedi.');
      status.textContent = 'Baglanti kontrol ediliyor...';
      const now = new Date();
      const date = now.toISOString().slice(0,10);
      const receipt = await sendPreview({
        version:1, complete:false, observedAt:now.toISOString(),
        sources:['ADM Test A','ADM Test B'], ambiguous:0, skipped:0,
        rows:[
          {date,code:'E000001',title:'ADM Test Plan A',people:[0]},
          {date,code:'E000002',title:'ADM Test Plan B',people:[1]}
        ]
      },key);
      status.textContent = 'BASARILI: '+receipt.plans+' plan / '+receipt.personDays+
        ' kisi-gun. Kayit yok. SHA256 dogrulandi.';
    } catch (e) {
      status.textContent = 'HATA: '+(e.message || 'Baglanti basarisiz.');
    } finally {
      input.value = '';
      key = '';
      button.disabled = false;
    }
  });
})();
