/** Official WhatsApp templates, signed webhooks and opt-in text pilot. */
import { createHash, createHmac, timingSafeEqual } from 'node:crypto';
import { nowIso } from './auth.mjs';
import {extractIncoming,processIncoming,deliverAssistantReplies} from './whatsapp-assistant.mjs';

function httpError(status, message) {
  const error = new Error(message);
  error.status = status;
  return error;
}

function equalSecret(actual, expected) {
  if (typeof actual !== 'string' || typeof expected !== 'string') return false;
  const left = Buffer.from(actual);
  const right = Buffer.from(expected);
  return left.length === right.length && timingSafeEqual(left, right);
}

const reminderPrompts = {
  tr: ['İşe kaçta başladınız? Proje ve saatinizi kaydedin.', 'Çalışmanız bitti mi? Bitiş ve mola süresini kaydedin.'],
  nl: ['Hoe laat bent u begonnen? Geef uw project en begintijd door.', 'Bent u klaar? Geef uw eindtijd en pauze door.'],
  ro: ['La ce oră ai început? Trimite proiectul și ora de început.', 'Ai terminat? Trimite ora de sfârșit și pauza.'],
  en: ['What time did you start? Send your project and start time.', 'Have you finished? Send your finish time and break.'],
  fr: ['À quelle heure avez-vous commencé ? Indiquez le projet et l’heure de début.', 'Avez-vous fini ? Indiquez l’heure de fin et la pause.'],
  de: ['Wann hast du angefangen? Sende Projekt und Startzeit.', 'Bist du fertig? Sende Endzeit und Pause.'],
  bg: ['В колко часа започнахте? Изпратете проект и начален час.', 'Приключихте ли? Изпратете краен час и почивка.']
};
export function reminderTemplate(config,user) {
  const locale=user.preferred_language || 'tr';
  if(!Object.hasOwn(reminderPrompts,locale))return null;
  let chosen=config.whatsappLocaleTemplates?.[locale];
  // Preserve the existing single-template configuration only for its own language.
  if(!chosen&&config.whatsappTemplate&&config.whatsappLanguage?.split('_')[0]===locale)
    chosen={name:config.whatsappTemplate,language:config.whatsappLanguage};
  if(!chosen||typeof chosen.name!=='string'||typeof chosen.language!=='string'||
    !/^[a-z0-9_]{1,512}$/.test(chosen.name)||!/^[a-z]{2,3}(?:_[A-Z]{2})?$/.test(chosen.language)||
    chosen.language.split('_')[0]!==locale)return null;
  return {...chosen,prompts:reminderPrompts[locale]};
}
export function buildTemplate(config, user, phase) {
  if (!config.whatsappReady) throw new Error('WhatsApp bağlantısı etkin değil.');
  if (!/^v\d+\.\d+$/.test(config.whatsappGraphVersion) || !/^\d{1,40}$/.test(config.whatsappPhoneId)) throw new Error('WhatsApp bağlantı ayarı geçersiz.');
  if (!['start', 'end'].includes(phase)) throw new Error('Hatırlatma türü geçersiz.');
  if (!/^\+[1-9]\d{7,14}$/.test(user.phone ?? '') || !Number(user.whatsapp_opt_in) || !Number(user.active)) throw new Error('Çalışan bildirim izni veya telefon numarası geçersiz.');
  const selected=reminderTemplate(config,user);
  if(!selected)throw new Error('Çalışanın dili için onaylı WhatsApp şablonu tanımlanmamış.');
  const url = new URL(config.publicUrl);
  if (url.protocol !== 'https:' || url.username || url.password) throw new Error('Portalın HTTPS adresi gerekli.');
  return {
    messaging_product: 'whatsapp', to: user.phone.slice(1), type: 'template',
    template: {
      name: selected.name, language: { code: selected.language },
      components: [{ type: 'body', parameters: [
        { type: 'text', text: user.name },
        { type: 'text', text: selected.prompts[phase === 'start' ? 0 : 1] },
        { type: 'text', text: config.publicUrl },
      ] }],
    },
  };
}

export async function sendWhatsApp(config, user, phase, { fetchImpl = globalThis.fetch } = {}) {
  const payload = buildTemplate(config, user, phase);
  const response = await fetchImpl(`https://graph.facebook.com/${config.whatsappGraphVersion}/${config.whatsappPhoneId}/messages`, {
    method: 'POST', headers: { authorization: `Bearer ${config.whatsappToken}`, 'content-type': 'application/json' },
    body: JSON.stringify(payload), signal: AbortSignal.timeout(10_000), redirect: 'error',
  });
  if (!response.ok) throw new Error('WhatsApp gönderim sonucu doğrulanamadı.');
  const result = await response.json();
  const id = result?.messages?.[0]?.id;
  if (typeof id !== 'string' || !id || id.length > 255) throw new Error('WhatsApp gönderim kimliği okunamadı.');
  return id;
}

// Preserve fail-closed verification. Return only fixed, non-sensitive reason codes.
export function signatureFailure(body, signature, secret) {
  if (!Buffer.isBuffer(body)) return 'raw_body_missing';
  if (!secret) return 'secret_missing';
  if (signature === undefined || signature === null || signature === '') return 'signature_header_missing';
  if (typeof signature !== 'string' || !/^sha256=[a-fA-F0-9]{64}$/.test(signature)) return 'signature_header_invalid';
  const expected = 'sha256=' + createHmac('sha256', secret).update(body).digest('hex');
  return equalSecret(signature.toLowerCase(), expected) ? null : 'hmac_mismatch';
}
export function verifySignature(body, signature, secret) {
  return signatureFailure(body, signature, secret) === null;
}

export function extractStatuses(body) {
  const statuses = [];
  if (!body || !Array.isArray(body.entry)) return statuses;
  for (const entry of body.entry) {
    if (!entry || !Array.isArray(entry.changes)) continue;
    for (const change of entry.changes) {
      if (!change?.value || !Array.isArray(change.value.statuses)) continue;
      for (const value of change.value.statuses) {
        if (statuses.length >= 1000) throw httpError(413, 'Bildirim çok fazla kayıt içeriyor.');
        if (!value || typeof value.id !== 'string' || !value.id || value.id.length > 255 || !['sent', 'delivered', 'read', 'failed'].includes(value.status)) continue;
        const stamp = value.timestamp;
        if (stamp !== undefined && (typeof stamp !== 'string' || !/^\d{1,20}$/.test(stamp))) continue;
        statuses.push({ id: value.id, state: value.status, timestamp: stamp ?? '' });
      }
    }
  }
  return statuses;
}

export async function reconcileReceivedStatuses(c, messageId) {
  const order = { accepted: 0, sent: 1, delivered: 2, read: 3 };
  const current = await c.one('SELECT status FROM reminders WHERE message_id=?', [messageId]);
  if (!current) return;
  let state = current.status;
  const events = await c.query('SELECT state FROM webhook_events WHERE message_id=? ORDER BY received_at,event_id LIMIT 1000', [messageId]);
  for (const event of events) {
    const advances = Object.hasOwn(order, event.state) && order[event.state] > (order[state] ?? -1)
      && !(state === 'failed' && event.state === 'sent');
    const failure = event.state === 'failed' && !['delivered', 'read'].includes(state);
    if (advances || failure) state = event.state;
  }
  if (state !== current.status) await c.execute('UPDATE reminders SET status=?,updated_at=? WHERE message_id=?', [state, nowIso(), messageId]);
}

export async function applyStatuses(db, statuses) {
  await db.transaction(async c => {
    await c.one("SELECT id FROM application_locks WHERE id='domain' FOR UPDATE");
    const received = new Set();
    for (const status of statuses) {
      const eventId = createHash('sha256').update(JSON.stringify([status.id, status.state, status.timestamp])).digest('hex');
      await c.execute('INSERT IGNORE INTO webhook_events(event_id,message_id,state,provider_timestamp,received_at) VALUES(?,?,?,?,?)', [eventId, status.id, status.state, status.timestamp, nowIso()]);
      received.add(status.id);
    }
    for (const id of received) await reconcileReceivedStatuses(c, id);
  });
}

/** Express JSON parsing must retain the original Buffer in req.rawBody via its verify option. */
export function registerWhatsAppWebhooks(app, db, config, {saveEntry,assistantSender}={}) {
  app.get('/webhooks/whatsapp', (request, response) => {
    if (!config.whatsappVerifyToken || request.query['hub.mode'] !== 'subscribe' || !equalSecret(request.query['hub.verify_token'], config.whatsappVerifyToken)) {
      throw httpError(403, 'Doğrulama başarısız.');
    }
    const challenge = request.query['hub.challenge'];
    if (typeof challenge !== 'string' || challenge.length > 2000) throw httpError(422, 'Doğrulama bilgisi geçersiz.');
    response.type('text/plain').send(challenge);
  });
  // Opt-in diagnostic mode. Never log payloads, phone numbers, IDs, secrets,
  // message text or exception details. Rate-limit unauthenticated failure logs.
  const lastInvalidSignatureLog=new Map();
  app.post('/webhooks/whatsapp', async (request, response) => {
    const diagnostics=config.whatsappDiagnostics===true?{}:undefined;
    const signature=request.headers['x-hub-signature-256'];
    const rejection=signatureFailure(request.rawBody,signature,config.whatsappAppSecret);
    if(rejection){
      // A fixed set of reason categories is independently rate-limited.
      if(diagnostics&&Date.now()-(lastInvalidSignatureLog.get(rejection)||0)>=60000){
        lastInvalidSignatureLog.set(rejection,Date.now());
        console.info('[ADM WA] '+JSON.stringify({
          stage:'signature_rejected',reason:rejection,
          raw_body_present:Buffer.isBuffer(request.rawBody),
          signature_header_present:signature!==undefined,
          legacy_signature_header_present:request.headers['x-hub-signature']!==undefined,
          secret_has_expected_format:/^[a-fA-F0-9]{32}$/.test(config.whatsappAppSecret||'')
        }));
      }
      throw httpError(403, 'İmza doğrulanamadı.');
    }
    let stage='apply_statuses';
    try{
      const statuses=extractStatuses(request.body);
      if(diagnostics)diagnostics.status_events=statuses.length;
      await applyStatuses(db,statuses);
      stage='assistant_not_ready';
      if(config.whatsappAssistantReady){
        stage='extract_incoming';
        const events=extractIncoming(request.body,config.whatsappPhoneId,undefined,diagnostics);
        stage='process_incoming';
        const keys=await processIncoming(db,config,events,saveEntry,undefined,diagnostics);
        stage='deliver_reply';
        await deliverAssistantReplies(db,config,{keys,sender:assistantSender,limit:1});
        stage='complete';
      }
      response.json({ ok: true });
    }catch(error){
      if(diagnostics)diagnostics.failed=1;
      throw error;
    }finally{
      if(diagnostics)console.info('[ADM WA] '+JSON.stringify({stage,...diagnostics}));
    }
  });
}
