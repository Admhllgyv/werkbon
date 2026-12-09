// One-time diagnostic on the local ADM Timewax 0.5.0 extension popup only.
// Adds a temporary button. Does not read Timewax, store keys or modify the extension files.
(() => {
  if (location.protocol !== 'chrome-extension:' ||
      location.pathname !== '/popup.html' ||
      location.hostname !== chrome.runtime.id ||
      chrome.runtime.getManifest().name !== 'ADM Timewax - Okuma Testi' ||
      chrome.runtime.getManifest().version !== '0.5.0' ||
      PREVIEW_ORIGIN !== 'https://timewax-test.admtechnics.be') {
    throw new Error('Yalniz ADM Timewax 0.5.0 uzanti sayfasinda calistirin.');
  }
  const panel = document.getElementById('transferPanel');
  const input = document.getElementById('transferKey');
  const status = document.getElementById('transferStatus');
  if (document.getElementById('admSyntheticProbe')) return;
  const btn = document.createElement('button');
  btn.id = 'admSyntheticProbe';
  btn.textContent = 'Ornek baglantiyi test et';
  panel.open = true;
  panel.appendChild(btn);
  btn.addEventListener('click', async () => {
    if (btn.disabled) return;
    let key = input.value.trim();
    btn.disabled = true;
    try {
      validatePreviewKey(key);
      const allowed = await chrome.permissions.request({origins:[PREVIEW_ORIGIN+'/*']});
      if (!allowed) throw new Error('Test sunucusu izni verilmedi.');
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
      status.textContent = 'BASARILI: '+receipt.plans+' plan, '+receipt.personDays+
        ' kisi-gun. Kayit yok. SHA256 dogrulandi.';
    } catch (e) {
      status.textContent = 'HATA: '+(e.message || 'Baglanti basarisiz.');
    } finally {
      input.value = '';
      key = '';
      btn.disabled = false;
    }
  });
})();
