const leaveIdPattern = /^[a-f0-9]{32}$/;

function portalOrigin(config) {
  if (config.whatsappLeaveRequestAppLinks !== true) return null;
  try {
    const url = new URL(config.publicUrl);
    if (url.protocol === 'https:' && url.pathname === '/' && !url.username && !url.password && !url.search && !url.hash)
      return url.origin;
  } catch { /* Leave the link disabled when the canonical HTTPS origin is missing. */ }
  return null;
}

export function managerLeaveLink(config, id) {
  const origin = portalOrigin(config);
  return origin && leaveIdPattern.test(id) ? origin + '/open/leave/' + id : config.publicUrl;
}

// The landing page never looks up a request or accepts credentials.
export function registerLeaveAppLinks(app, config) {
  app.get('/open/leave/:id', (req, res, next) => {
    const origin = portalOrigin(config), {id} = req.params;
    if (!origin || !leaveIdPattern.test(id)) return next();
    const appLink = 'adm-werkbon://leave/' + id + '?origin=' + encodeURIComponent(origin);
    res.set('Cache-Control', 'no-store').type('html').send(`<!doctype html>
<html lang="tr">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Werkbon · İzin talebi</title><link rel="stylesheet" href="/legal.css"></head>
<body><main><h1>İzin talebi</h1>
<p>Talebi görüntülemek için Werkbon’da yönetici hesabınızla açın.</p>
<nav><a href="${appLink}">Werkbon’da aç</a></nav>
<p>Uygulama açılmazsa Werkbon’da Ekip → İzin talepleri bölümüne gidin.</p>
</main></body></html>`);
  });
}
