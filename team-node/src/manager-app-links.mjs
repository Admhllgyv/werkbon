const requestIdPattern = /^[a-f0-9]{32}$/;
const screens = {
  leave:{flag:'whatsappLeaveRequestAppLinks',title:'İzin talebi',menu:'İzin talepleri'},
  correction:{flag:'whatsappCorrectionRequestAppLinks',title:'Düzeltme veya iptal talebi',menu:'İade / iptal'},
  signature:{flag:'whatsappSignatureReceivedAppLinks',title:'Müşteri imzası',menu:'İmzalar'},
  work:{flag:'whatsappManagerWorkAppLinks',title:'Yeni çalışma kaydı',menu:'Gelen kayıtlar'},
  missing:{flag:'whatsappManagerMissingAppLinks',title:'Eksik çalışma kaydı',menu:'Eksikler'},
  summary:{flag:'whatsappManagerSummaryAppLinks',title:'Firma özeti',fallback:'Uygulama açılmazsa Werkbon’da Özet bölümüne gidin.'},
};

function portalOrigin(config,screen) {
  if (config[screen.flag] !== true) return null;
  try {
    const url = new URL(config.publicUrl);
    if (url.protocol === 'https:' && url.pathname === '/' && !url.username && !url.password && !url.search && !url.hash)
      return url.origin;
  } catch { /* Keep the shortcut disabled without a canonical HTTPS origin. */ }
  return null;
}

export function managerRequestLink(config, kind, id) {
  const origin = portalOrigin(config,screens[kind]);
  return origin && requestIdPattern.test(id) ? origin + '/open/' + kind + '/' + id : config.publicUrl;
}

// The landing page never looks up a request or accepts credentials.
export function registerManagerAppLinks(app, config) {
  for(const [kind,screen] of Object.entries(screens))app.get('/open/'+kind+'/:id', (req, res, next) => {
    const origin = portalOrigin(config,screen), {id} = req.params;
    if (!origin || !requestIdPattern.test(id)) return next();
    const appLink = 'adm-werkbon://'+kind+'/' + id + '?origin=' + encodeURIComponent(origin);
    res.set('Cache-Control', 'no-store').type('html').send(`<!doctype html>
<html lang="tr">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Werkbon · ${screen.title}</title><link rel="stylesheet" href="/legal.css"></head>
<body><main><h1>${screen.title}</h1>
<p>Kaydı görüntülemek için Werkbon’da yönetici hesabınızla açın.</p>
<nav><a href="${appLink}">Werkbon’da aç</a></nav>
<p>${screen.fallback||'Uygulama açılmazsa Werkbon’da Ekip → '+screen.menu+' bölümüne gidin.'}</p>
</main></body></html>`);
  });
}
