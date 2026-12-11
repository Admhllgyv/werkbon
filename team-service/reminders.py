"""Idempotent local-time reminder planning. External delivery is explicitly opt-in."""
from datetime import datetime, time, timedelta, timezone
from zoneinfo import ZoneInfo
import json, logging, re, urllib.request, urllib.error
from db import Database, now_iso, new_id

ZONE = ZoneInfo('Europe/Amsterdam')
PHASES = {'start': (7, 0), 'end': (17, 0)}
logger = logging.getLogger('adm.reminders')


def as_utc(value):
    if value.tzinfo is None:
        raise ValueError('Zaman damgası zaman dilimi içermeli.')
    return value.astimezone(timezone.utc)


def phase_missing(conn, user, day, phase, instant):
    if not user['active'] or day.weekday() not in json.loads(user['work_days']):
        return False
    if conn.execute('SELECT 1 FROM absences WHERE user_id=? AND work_date=?', (user['id'],day.isoformat())).fetchone():
        return False
    snooze = conn.execute('SELECT until_at FROM snoozes WHERE user_id=? AND work_date=? AND phase=?',
                          (user['id'],day.isoformat(),phase)).fetchone()
    if snooze and datetime.fromisoformat(snooze['until_at']) > instant:
        return False
    rows=conn.execute('SELECT start,end FROM entries WHERE user_id=? AND work_date=?', (user['id'],day.isoformat())).fetchall()
    if phase == 'start':
        return not any(x['start'] for x in rows)
    return not rows or any(not x['end'] for x in rows)


def current_stage(day, phase, instant, base=None):
    due=base.astimezone(ZONE) if base else datetime.combine(day,time(*PHASES[phase]),tzinfo=ZONE)
    elapsed=(instant.astimezone(ZONE)-due).total_seconds()
    if elapsed < 0:
        return None
    if elapsed < 1800:
        return 1, due
    if elapsed < 3600:
        return 2, due+timedelta(minutes=30)
    return 3, due+timedelta(minutes=60)


def schedule_for(conn, user_id, day, phase, instant):
    row=conn.execute('SELECT until_at FROM snoozes WHERE user_id=? AND work_date=? AND phase=?',
                     (user_id,day.isoformat(),phase)).fetchone()
    normal=datetime.combine(day,time(*PHASES[phase]),tzinfo=ZONE)
    base=max(datetime.fromisoformat(row['until_at']),normal) if row else None
    cycle=row['until_at'] if row else 'initial'
    return current_stage(day,phase,instant,base), cycle


def cancel_obsolete(conn, user_id, day):
    """Called in the same transaction as a user answer; don't declare network in-flight cancelled."""
    user=conn.execute('SELECT * FROM users WHERE id=?',(user_id,)).fetchone()
    instant=datetime.now(timezone.utc)
    work_date=datetime.fromisoformat(day).date()
    for phase in PHASES:
        if not phase_missing(conn,user,work_date,phase,instant):
            conn.execute("UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE user_id=? AND work_date=? AND phase=? AND status IN ('pending','waiting_setup','no_consent','alert')",
                         (now_iso(),user_id,day,phase))


def plan(db: Database, instant=None):
    instant=as_utc(instant or datetime.now(timezone.utc))
    local=instant.astimezone(ZONE); day=local.date(); stamp=instant.isoformat()
    with db.transaction() as conn:
        if not 7 <= local.hour < 21:
            conn.execute("UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE work_date=? AND status IN ('pending','waiting_setup','no_consent')",(stamp,day.isoformat()))
            return
        # Never backfill a burst of yesterday's reminders after a restart.
        conn.execute("UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE work_date<? AND status IN ('pending','waiting_setup','no_consent')",(stamp,day.isoformat()))
        users=conn.execute('SELECT * FROM users WHERE active=1').fetchall()
        for user in users:
            for phase in PHASES:
                current,cycle=schedule_for(conn,user['id'],day,phase,instant)
                if current is None:
                    continue
                stage,due=current
                if not phase_missing(conn,user,day,phase,instant):
                    conn.execute("UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE user_id=? AND work_date=? AND phase=? AND status IN ('pending','waiting_setup','no_consent','alert')",(stamp,user['id'],day.isoformat(),phase))
                    continue
                # Only one currently useful reminder; old unsent reminders are superseded.
                conn.execute("UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE user_id=? AND work_date=? AND phase=? AND (stage<? OR cycle!=?) AND status IN ('pending','waiting_setup','no_consent')",(stamp,user['id'],day.isoformat(),phase,stage,cycle))
                state='alert' if stage==3 else 'pending'
                conn.execute('INSERT OR IGNORE INTO reminders(id,user_id,work_date,phase,stage,due_at,cycle,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?)',
                             (new_id(),user['id'],day.isoformat(),phase,stage,due.astimezone(timezone.utc).isoformat(),cycle,state,stamp,stamp))


def reminder_dict(row):
    value={'id':row['id'],'workerId':row['user_id'],'workerName':row['name'],'phone':row['phone'],
           'workDate':row['work_date'],'phase':row['phase'],'stage':row['stage'],'dueAt':row['due_at'],
           'status':row['status'],'resolved':bool(row['resolved']),'detail':row['detail'],
           'messageId':row['message_id']}
    value['message']=('WhatsApp mesajı teslim edilemedi; gönderimi kontrol edin.' if row['status']=='failed' else
                      'WhatsApp gönderim sonucu belirsiz; durumu kontrol edin.' if row['status']=='uncertain' else
                      'Başlangıç saati eksik.' if row['phase']=='start' else 'Bitiş saati eksik.')
    return value


def list_reminders(conn):
    rows=conn.execute('SELECT r.*,u.name,u.phone FROM reminders r JOIN users u ON u.id=r.user_id ORDER BY r.work_date DESC,r.due_at DESC LIMIT 300').fetchall()
    reminders=[reminder_dict(r) for r in rows]
    return {'reminders':reminders,'alerts':[r for r in reminders if not r['resolved'] and r['status'] in ('alert','uncertain','failed')]}


def send_whatsapp(config, user, phase):
    """Approved template with 3 body variables: name, prompt, authenticated-portal URL."""
    if not config.whatsapp_ready:
        raise RuntimeError('WhatsApp bağlantısı etkin değil.')
    if not re.fullmatch(r'v\d+\.\d+',config.whatsapp_graph_version):
        raise RuntimeError('Geçersiz API sürümü.')
    phone=re.sub(r'[^0-9]','',user['phone'])
    if not 8 <= len(phone) <= 15:
        raise RuntimeError('Telefon numarası geçersiz.')
    prompt='İşe kaçta başladınız? Proje ve saatinizi kaydedin.' if phase=='start' else 'Çalışmanız bitti mi? Bitiş ve mola süresini kaydedin.'
    payload={'messaging_product':'whatsapp','to':phone,'type':'template','template':{
        'name':config.whatsapp_template,'language':{'code':config.whatsapp_language},
        'components':[{'type':'body','parameters':[{'type':'text','text':user['name']},{'type':'text','text':prompt},{'type':'text','text':config.public_url}]}]}}
    request=urllib.request.Request('https://graph.facebook.com/'+config.whatsapp_graph_version+'/'+config.whatsapp_phone_id+'/messages',
        data=json.dumps(payload).encode(),headers={'Authorization':'Bearer '+config.whatsapp_token,'Content-Type':'application/json'},method='POST')
    with urllib.request.urlopen(request,timeout=10) as response:
        result=json.load(response)
    return result['messages'][0]['id']


def unique_reminder_phone(conn, user):
    if not user['phone']:
        return False
    rows = conn.execute('SELECT id FROM users WHERE phone=? LIMIT 2', (user['phone'],)).fetchall()
    return len(rows) == 1 and rows[0]['id'] == user['id']


def deliver(db: Database, instant=None, sender=None):
    instant=as_utc(instant or datetime.now(timezone.utc))
    local=instant.astimezone(ZONE)
    day=local.date()
    if not 7 <= local.hour < 21: return
    with db.connect() as c:
        ids=[r[0] for r in c.execute("SELECT id FROM reminders WHERE work_date=? AND stage<3 AND status IN ('pending','waiting_setup','no_consent')",(day.isoformat(),))]
    for reminder_id in ids:
        with db.transaction() as c:
            row=c.execute('SELECT * FROM reminders WHERE id=?',(reminder_id,)).fetchone()
            user=c.execute('SELECT * FROM users WHERE id=?',(row['user_id'],)).fetchone()
            current,cycle=schedule_for(c,user['id'],day,row['phase'],instant)
            if not phase_missing(c,user,day,row['phase'],instant) or not current or row['stage']!=current[0] or row['cycle']!=cycle:
                c.execute("UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE id=?",(instant.isoformat(),reminder_id)); continue
            if not user['whatsapp_opt_in'] or not unique_reminder_phone(c,user):
                c.execute("UPDATE reminders SET status='no_consent',detail='Telefon ve çalışan bildirim tercihi gerekli.',updated_at=? WHERE id=?",(instant.isoformat(),reminder_id)); continue
            if sender is None and not db.config.whatsapp_ready:
                c.execute("UPDATE reminders SET status='waiting_setup',detail='WhatsApp bağlı değil; mesaj gönderilmedi.',updated_at=? WHERE id=?",(instant.isoformat(),reminder_id)); continue
            # Persist the claim before any remote side effect. A crash/timeout is never blindly retried.
            changed=c.execute("UPDATE reminders SET status='dispatching',detail='',updated_at=? WHERE id=? AND status IN ('pending','waiting_setup','no_consent')",(instant.isoformat(),reminder_id)).rowcount
            if not changed: continue
        try:
            # User's state is rechecked as close as possible to the outbound send.
            with db.transaction() as c:
                user=c.execute('SELECT * FROM users WHERE id=?',(row['user_id'],)).fetchone()
                if not phase_missing(c,user,day,row['phase'],instant) or not user['whatsapp_opt_in'] or not user['active'] or not unique_reminder_phone(c,user):
                    c.execute("UPDATE reminders SET status='cancelled',resolved=1,updated_at=? WHERE id=?",(instant.isoformat(),reminder_id)); continue
            message_id=(sender or (lambda u,p:send_whatsapp(db.config,u,p)))(dict(user),row['phase'])
            with db.transaction() as c:
                c.execute("UPDATE reminders SET status='accepted',message_id=?,detail='Sağlayıcı isteği aldı; teslim ayrıca izlenir.',updated_at=? WHERE id=?",(message_id,now_iso(),reminder_id))
        except Exception as exc:
            # Don't log response content/tokens. Ambiguous acceptance needs review, not duplicate sends.
            with db.transaction() as c:
                c.execute("UPDATE reminders SET status='uncertain',detail='Gönderim sonucu doğrulanamadı; otomatik tekrar yapılmadı.',updated_at=? WHERE id=?",(now_iso(),reminder_id))
            logger.warning('Reminder delivery requires review (%s)',type(exc).__name__)
    with db.transaction() as c:
        cutoff=(instant-timedelta(minutes=2)).isoformat()
        c.execute("UPDATE reminders SET status='uncertain',detail='Kesilen gönderimin durumu doğrulanmalı.',updated_at=? WHERE status='dispatching' AND updated_at<?",(now_iso(),cutoff))


def tick(db, instant=None, sender=None):
    plan(db,instant)
    deliver(db,instant,sender)
