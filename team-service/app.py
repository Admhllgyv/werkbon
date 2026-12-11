from __future__ import annotations
import asyncio, base64, binascii, contextlib, hashlib, hmac, json, logging, re, secrets, shutil, sqlite3
from datetime import date, datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation
from pathlib import Path
from urllib.parse import urlsplit
from fastapi import FastAPI, Request, Response, HTTPException, Depends
from fastapi.responses import FileResponse, JSONResponse
from fastapi.exceptions import RequestValidationError
from pydantic import BaseModel, ConfigDict, Field
from db import Config, Database, new_id, now_iso, password_hash, password_valid, token_hash, normalize_username, valid_username
from ocr import recognize_image, parse_receipt
from reminders import ZONE, tick, list_reminders, cancel_obsolete

log=logging.getLogger('adm')
STATIC=Path(__file__).parent/'static'

class Input(BaseModel):
    model_config=ConfigDict(extra='forbid')
class Login(Input):
    username:str=Field(max_length=64)
    password:str=Field(max_length=256)
class EntryInput(Input):
    clientId:str=Field(min_length=8,max_length=100)
    workDate:str
    projectId:str
    start:str
    end:str|None=None
    breakMinutes:int=Field(default=0,ge=0,le=720)
    note:str=Field(default='',max_length=2000)
    receiptIds:list[str]=Field(default_factory=list,max_length=20)
    status:str='draft'
    revision:int|None=None
class DayInput(Input):
    workDate:str
class SnoozeInput(DayInput):
    phase:str
    minutes:int
class ReceiptUpload(Input):
    imageBase64:str=Field(max_length=12_000_000)
    mimeType:str=Field(max_length=100)
    fileName:str=Field(default='receipt.jpg',max_length=200)
class ReceiptUpdate(Input):
    revision:int=Field(ge=1)
    amount:float
    receiptDate:str
    projectId:str
    category:str=Field(min_length=1,max_length=100)
class ProjectInput(Input):
    code:str=Field(min_length=1,max_length=80)
    name:str=Field(min_length=1,max_length=200)
    city:str=Field(default='',max_length=100)
class UserInput(Input):
    username:str=Field(min_length=2,max_length=64)
    name:str=Field(min_length=1,max_length=100)
    password:str=Field(min_length=8,max_length=256)
    role:str='employee'
    phone:str=Field(default='',max_length=30)
    projectIds:list[str]=Field(default_factory=list,max_length=500)
    workDays:list[int]=Field(default_factory=lambda:[0,1,2,3,4],max_length=7)
class UserUpdate(Input):
    name:str|None=Field(default=None,min_length=1,max_length=100)
    password:str|None=Field(default=None,min_length=8,max_length=256)
    role:str|None=None
    active:bool|None=None
    phone:str|None=Field(default=None,max_length=30)
    workDays:list[int]|None=Field(default=None,max_length=7)
    whatsappOptIn:bool|None=None
    projectIds:list[str]|None=Field(default=None,max_length=500)
class Assignments(Input):
    workerId:str
    projectIds:list[str]=Field(max_length=500)
class ProfileInput(Input):
    whatsappOptIn:bool
class Revision(Input):
    revision:int=Field(ge=1)
class Rejection(Revision):
    reason:str=Field(min_length=1,max_length=500)
class Acknowledgment(Input):
    entryIds:list[str]=Field(default_factory=list,max_length=1000)
    receiptIds:list[str]=Field(default_factory=list,max_length=1000)

def valid_date(value):
    try:
        d=date.fromisoformat(value)
        if d.isoformat()!=value or not 2000 <= d.year <= 2100: raise ValueError()
        return d
    except (ValueError,TypeError):
        raise HTTPException(422,'Gün YYYY-MM-DD biçiminde geçerli bir tarih olmalı.')

def minute(value):
    if not isinstance(value,str) or not re.fullmatch(r'\d{2}:\d{2}',value):
        raise HTTPException(422,'Saat HH:mm biçiminde olmalı.')
    h,m=map(int,value.split(':'))
    if not 0<=h<=23 or not 0<=m<=59: raise HTTPException(422,'Saat geçersiz.')
    return h*60+m

def require_phone(value):
    value=value.strip()
    if value and not re.fullmatch(r'\+[1-9]\d{7,14}',value):
        raise HTTPException(422,'Telefon ülke koduyla +32… veya +31… biçiminde olmalı.')
    return value

def require_days(value):
    if any(type(x) is not int or x<0 or x>6 for x in value) or len(value)!=len(set(value)):
        raise HTTPException(422,'Çalışma günleri 0 (Pazartesi) ile 6 (Pazar) arasında farklı sayılar olmalı.')
    return json.dumps(sorted(value))

def user_json(conn,u,admin=False):
    result={'id':u['id'],'username':u['username'],'name':u['name'],'role':u['role'],'active':bool(u['active']),
            'phone':u['phone'],'whatsappOptIn':bool(u['whatsapp_opt_in']),'workDays':json.loads(u['work_days'])}
    result['projectIds']=[r[0] for r in conn.execute('SELECT project_id FROM assignments WHERE user_id=?',(u['id'],))]
    return result

def entry_json(conn,row):
    user=conn.execute('SELECT name FROM users WHERE id=?',(row['user_id'],)).fetchone()
    project=conn.execute('SELECT * FROM projects WHERE id=?',(row['project_id'],)).fetchone()
    return {'id':row['id'],'clientId':row['client_id'],'workerId':row['user_id'],'workerName':user['name'],
            'workDate':row['work_date'],'projectId':row['project_id'],'projectCode':project['code'],
            'projectName':project['name'],'projectCity':project['city'],'start':row['start'],'end':row['end'],
            'breakMinutes':row['break_minutes'],'note':row['note'],'status':row['status'],'revision':row['revision'],
            'rejectionReason':row['rejection_reason'],'createdAt':row['created_at'],'updatedAt':row['updated_at'],
            'approvedAt':row['approved_at'],'importedAt':row['imported_at'],
            'receiptIds':[r[0] for r in conn.execute('SELECT receipt_id FROM entry_receipts WHERE entry_id=?',(row['id'],))]}

def receipt_json(conn,row):
    user=conn.execute('SELECT name FROM users WHERE id=?',(row['user_id'],)).fetchone()
    project=conn.execute('SELECT * FROM projects WHERE id=?',(row['project_id'],)).fetchone() if row['project_id'] else None
    # Classification comes from the original OCR evidence and survives reloads without a schema change.
    # Stored/manual amount, date, confirmation and approval are never replaced by a fresh proposal.
    evidence=parse_receipt(row['ocr_text'] or '')
    bank=bool(evidence.get('bankTransaction',False))
    return {'id':row['id'],'workerId':row['user_id'],'workerName':user['name'],
            'amount':row['amount_cents']/100 if row['amount_cents'] is not None else None,
            'receiptDate':row['receipt_date'],'projectId':row['project_id'],
            'projectCode':project['code'] if project else '', 'projectName':project['name'] if project else '',
            'projectCity':project['city'] if project else '', 'category':row['category'],'ocrText':row['ocr_text'],
            'needsReview':bool(row['needs_review']),'confirmed':bool(row['confirmed']),
            'bankTransaction':bank,'bankPending':bool(evidence.get('bankPending',False)),
            'bankIncoming':bool(evidence.get('bankIncoming',False)),
            'warnings':evidence.get('warnings',[]) if bank else [],
            'status':row['status'],'revision':row['revision'],'mimeType':row['mime_type'],'createdAt':row['created_at'],'updatedAt':row['updated_at']}

def get_user(request:Request):
    header=request.headers.get('authorization','')
    token=header[7:] if header.startswith('Bearer ') else request.cookies.get('adm_session','')
    if not token or len(token)>256: raise HTTPException(401,'Lütfen giriş yapın.')
    with request.app.state.db.connect() as c:
        user=c.execute('SELECT u.* FROM users u JOIN sessions s ON s.user_id=u.id WHERE s.hash=? AND s.expires_at>? AND u.active=1',
                       (token_hash(token),now_iso())).fetchone()
    if user is None: raise HTTPException(401,'Oturum süresi doldu. Yeniden giriş yapın.')
    return dict(user)

def get_admin(user=Depends(get_user)):
    if user['role']!='admin': raise HTTPException(403,'Bu işlem yöneticiye ait.')
    return user

def allowed_project(c,user,project_id,worker_id=None):
    project=c.execute('SELECT * FROM projects WHERE id=? AND active=1',(project_id,)).fetchone()
    if not project: raise HTTPException(422,'Proje bulunamadı.')
    target=worker_id or user['id']
    if user['role']!='admin' and not c.execute('SELECT 1 FROM assignments WHERE user_id=? AND project_id=?',(target,project_id)).fetchone():
        raise HTTPException(403,'Bu proje hesabınıza atanmadı.')
    return project

def owned(c,table,entity_id,user):
    row=c.execute('SELECT * FROM '+table+' WHERE id=?',(entity_id,)).fetchone()
    if not row or (row['user_id']!=user['id'] and user['role']!='admin'):
        raise HTTPException(404,'Kayıt bulunamadı.')
    return row

def assign(c,uid,project_ids):
    for pid in project_ids:
        if not c.execute('SELECT 1 FROM projects WHERE id=? AND active=1',(pid,)).fetchone():
            raise HTTPException(422,'Atanacak proje bulunamadı.')
    c.execute('DELETE FROM assignments WHERE user_id=?',(uid,))
    c.executemany('INSERT INTO assignments(user_id,project_id) VALUES(?,?)',[(uid,pid) for pid in set(project_ids)])

def create_app(config:Config|None=None):
    cfg=config or Config.from_env(); database=Database(cfg)
    @contextlib.asynccontextmanager
    async def lifespan(app):
        async def runner():
            while True:
                try: await asyncio.to_thread(tick,database)
                except Exception: log.exception('Hatırlatma döngüsü tamamlanamadı.')
                await asyncio.sleep(30)
        task=asyncio.create_task(runner()) if cfg.scheduler_enabled else None
        yield
        if task:
            task.cancel()
            with contextlib.suppress(asyncio.CancelledError): await task
    app=FastAPI(title='ADM TECHNICS Ekip',docs_url=None,redoc_url=None,openapi_url=None,lifespan=lifespan)
    app.state.db=database; app.state.config=cfg

    @app.middleware('http')
    async def protections(request,call_next):
        if request.method in ('POST','PUT','PATCH','DELETE'):
            origin=request.headers.get('origin')
            expected=cfg.public_url or str(request.base_url).rstrip('/')
            if origin and urlsplit(origin).netloc!=urlsplit(expected).netloc:
                return JSONResponse({'detail':'Bu kaynaktan işlem kabul edilmiyor.'},403)
            if request.cookies.get('adm_session') and not request.headers.get('authorization') and request.headers.get('x-requested-with')!='XMLHttpRequest':
                return JSONResponse({'detail':'İstek doğrulanamadı. Sayfayı yenileyin.'},403)
            buf=bytearray()
            async for chunk in request.stream():
                buf.extend(chunk)
                if len(buf)>12_000_000:
                    return JSONResponse({'detail':'Dosya en fazla 8 MB olmalı.'},413)
            request._body=bytes(buf)
        response=await call_next(request)
        response.headers['X-Content-Type-Options']='nosniff'
        response.headers['Referrer-Policy']='same-origin'
        response.headers['X-Frame-Options']='DENY'
        response.headers['Content-Security-Policy']="default-src 'self'; img-src 'self' data: blob:; style-src 'self'; script-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'none'"
        if request.url.path.startswith('/api/'):
            response.headers['Cache-Control']='no-store'
        return response

    @app.exception_handler(RequestValidationError)
    async def validation_handler(request,exc):
        names={'username':'kullanıcı adı','password':'şifre','name':'ad','workDate':'çalışma günü',
               'start':'başlangıç','end':'bitiş','breakMinutes':'mola','revision':'kayıt sürümü',
               'receiptDate':'fiş tarihi','amount':'tutar','projectId':'proje','imageBase64':'fotoğraf',
               'workDays':'çalışma günleri','phone':'telefon','category':'gider türü'}
        fields=list(dict.fromkeys(names.get(str(e['loc'][-1]),'form alanları') for e in exc.errors()))[:4]
        return JSONResponse({'detail':'Eksik veya geçersiz bilgi: '+', '.join(fields)+'.'},422)

    @app.exception_handler(sqlite3.IntegrityError)
    async def integrity_handler(request,exc):
        return JSONResponse({'detail':'Kayıt zaten var veya ilişkili bilgi eksik.'},409)

    @app.get('/health')
    def health(): return {'status':'ok','service':'adm-team','version':'1.0.0','ocrAvailable':bool(shutil.which('tesseract')),'whatsappConfigured':cfg.whatsapp_ready}

    @app.post('/api/login')
    def login(payload:Login,request:Request,response:Response):
        ip=request.client.host if request.client else 'unknown'
        cutoff=(datetime.now(timezone.utc)-timedelta(minutes=15)).isoformat()
        with database.transaction() as c:
            c.execute('DELETE FROM login_attempts WHERE created_at<?',(cutoff,))
            failures=c.execute('SELECT COUNT(*) FROM login_attempts WHERE ip=?',(ip,)).fetchone()[0]
            if failures>=10: raise HTTPException(429,'Çok sayıda giriş denemesi. 15 dakika sonra tekrar deneyin.')
            row=c.execute('SELECT * FROM users WHERE username=? COLLATE NOCASE',(normalize_username(payload.username),)).fetchone()
            good=row and row['active'] and password_valid(payload.password,row['password_hash'])
            if not good:
                # Commit this attempt before returning an authentication error.
                c.execute('INSERT INTO login_attempts(ip,created_at) VALUES(?,?)',(ip,now_iso()))
            else:
                c.execute('DELETE FROM login_attempts WHERE ip=?',(ip,))
                token=secrets.token_urlsafe(48)
                expires=(datetime.now(timezone.utc)+timedelta(days=cfg.session_days)).isoformat()
                c.execute('DELETE FROM sessions WHERE expires_at<?',(now_iso(),))
                c.execute('INSERT INTO sessions(hash,user_id,expires_at) VALUES(?,?,?)',(token_hash(token),row['id'],expires))
                data=user_json(c,row)
        if not good: raise HTTPException(401,'Kullanıcı adı veya şifre yanlış.')
        response.set_cookie('adm_session',token,httponly=True,secure=cfg.secure_cookies,samesite='strict',max_age=cfg.session_days*86400,path='/')
        return {'token':token,'user':data}

    @app.post('/api/logout')
    def logout(request:Request,response:Response,user=Depends(get_user)):
        auth=request.headers.get('authorization','')
        token=auth[7:] if auth.startswith('Bearer ') else request.cookies.get('adm_session','')
        with database.transaction() as c: c.execute('DELETE FROM sessions WHERE hash=?',(token_hash(token),))
        response.delete_cookie('adm_session',path='/')
        return {'ok':True}

    @app.get('/api/me')
    def me(user=Depends(get_user)):
        with database.connect() as c: data=user_json(c,user)
        return {'user':data,'settings':{'whatsappConfigured':cfg.whatsapp_ready,'timezone':'Europe/Amsterdam',
               'workdays':json.loads(user['work_days']),'startReminder':'07:00','endReminder':'17:00','retryMinutes':30,'automaticCalling':False,'ocrAvailable':bool(shutil.which('tesseract'))}}

    @app.put('/api/profile')
    def profile(payload:ProfileInput,user=Depends(get_user)):
        with database.transaction() as c:
            if payload.whatsappOptIn and not user['phone']: raise HTTPException(422,'Yöneticiniz önce telefon numaranızı tanımlamalı.')
            c.execute('UPDATE users SET whatsapp_opt_in=? WHERE id=?',(int(payload.whatsappOptIn),user['id']))
            database.audit(c,user['id'],'whatsapp_consent',user['id'],{'enabled':payload.whatsappOptIn})
            return {'user':user_json(c,c.execute('SELECT * FROM users WHERE id=?',(user['id'],)).fetchone())}

    @app.get('/api/projects')
    def projects(user=Depends(get_user)):
        with database.connect() as c:
            rows=c.execute('SELECT p.* FROM projects p WHERE p.active=1'+('' if user['role']=='admin' else ' AND p.id IN (SELECT project_id FROM assignments WHERE user_id=?)')+' ORDER BY p.city COLLATE NOCASE,p.name COLLATE NOCASE',() if user['role']=='admin' else (user['id'],)).fetchall()
        return {'projects':[dict(x) for x in rows]}

    @app.get('/api/entries')
    def entries(user=Depends(get_user)):
        with database.connect() as c:
            rows=c.execute('SELECT * FROM entries WHERE user_id=? ORDER BY work_date DESC,start DESC LIMIT 1000',(user['id'],)).fetchall()
            return {'entries':[entry_json(c,r) for r in rows]}

    def save_entry(payload,user,entry_id=None):
        day=valid_date(payload.workDate); begin=minute(payload.start)
        finish=minute(payload.end) if payload.end else None
        if payload.status not in ('draft','submitted'): raise HTTPException(422,'Kayıt durumu geçersiz.')
        if finish is not None and (finish<=begin or finish-begin<=payload.breakMinutes):
            raise HTTPException(422,'Bitiş başlangıçtan sonra olmalı; mola çalışma süresinden az olmalı. Geceyi aşan çalışmayı günlere ayırın.')
        if payload.status=='submitted' and finish is None: raise HTTPException(422,'Göndermek için bitiş saati gerekli.')
        stamp=now_iso()
        with database.transaction() as c:
            old=owned(c,'entries',entry_id,user) if entry_id else None
            worker_id=old['user_id'] if old else user['id']
            if old and old['status'] in ('approved','imported'): raise HTTPException(409,'Onaylanmış veya aktarılmış kayıt değiştirilemez.')
            if old and payload.revision!=old['revision']: raise HTTPException(409,'Kayıt değişti. Güncel kaydı yeniden açın.')
            if old and old['client_id']!=payload.clientId: raise HTTPException(409,'Kayıt kimliği değiştirilemez.')
            allowed_project(c,user,payload.projectId,worker_id)
            if c.execute('SELECT 1 FROM absences WHERE user_id=? AND work_date=?',(worker_id,day.isoformat())).fetchone():
                raise HTTPException(409,'Bu gün çalışılmıyor olarak işaretli. Önce bu işareti kaldırın.')
            if old is None:
                duplicate=c.execute('SELECT * FROM entries WHERE user_id=? AND client_id=?',(worker_id,payload.clientId)).fetchone()
                if duplicate:
                    fields=(duplicate['work_date'],duplicate['project_id'],duplicate['start'],duplicate['end'],duplicate['break_minutes'],duplicate['note'])
                    if fields!=(payload.workDate,payload.projectId,payload.start,payload.end,payload.breakMinutes,payload.note):
                        raise HTTPException(409,'Aynı gönderim kimliği farklı bilgilerle kullanıldı.')
                    return {'entry':entry_json(c,duplicate)}
            others=c.execute('SELECT * FROM entries WHERE user_id=? AND work_date=? AND id!=?',(worker_id,payload.workDate,entry_id or '')).fetchall()
            for other in others:
                end_other=minute(other['end']) if other['end'] else 1440
                if begin<end_other and minute(other['start'])<(finish if finish is not None else 1440):
                    raise HTTPException(409,'Bu çalışanın aynı gün çakışan çalışma kaydı var.')
            for rid in set(payload.receiptIds):
                receipt=c.execute('SELECT * FROM receipts WHERE id=? AND user_id=?',(rid,worker_id)).fetchone()
                if not receipt: raise HTTPException(422,'Fiş bu çalışana ait değil.')
                if payload.status=='submitted' and not receipt['confirmed']: raise HTTPException(422,'Göndermeden önce fiş tutarı ve tarihi doğrulanmalı.')
                linked=c.execute('SELECT entry_id FROM entry_receipts WHERE receipt_id=?',(rid,)).fetchone()
                if linked and linked['entry_id']!=entry_id: raise HTTPException(409,'Fiş başka bir kayda bağlı.')
            eid=entry_id or new_id()
            if old:
                c.execute('UPDATE entries SET work_date=?,project_id=?,start=?,end=?,break_minutes=?,note=?,status=?,revision=revision+1,rejection_reason=?,updated_at=? WHERE id=?',
                          (payload.workDate,payload.projectId,payload.start,payload.end,payload.breakMinutes,payload.note,payload.status,'',stamp,eid))
                c.execute('DELETE FROM entry_receipts WHERE entry_id=?',(eid,))
            else:
                c.execute('INSERT INTO entries(id,client_id,user_id,work_date,project_id,start,end,break_minutes,note,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)',
                          (eid,payload.clientId,worker_id,payload.workDate,payload.projectId,payload.start,payload.end,payload.breakMinutes,payload.note,payload.status,stamp,stamp))
            c.executemany('INSERT INTO entry_receipts(entry_id,receipt_id) VALUES(?,?)',[(eid,rid) for rid in set(payload.receiptIds)])
            cancel_obsolete(c,worker_id,payload.workDate)
            database.audit(c,user['id'],'entry_saved',eid,{'status':payload.status})
            return {'entry':entry_json(c,c.execute('SELECT * FROM entries WHERE id=?',(eid,)).fetchone())}

    @app.post('/api/entries')
    def create_entry(payload:EntryInput,user=Depends(get_user)): return save_entry(payload,user)
    @app.put('/api/entries/{entry_id}')
    def update_entry(entry_id:str,payload:EntryInput,user=Depends(get_user)): return save_entry(payload,user,entry_id)

    @app.post('/api/absence')
    def absence(payload:DayInput,user=Depends(get_user)):
        day=valid_date(payload.workDate).isoformat()
        with database.transaction() as c:
            if c.execute('SELECT 1 FROM entries WHERE user_id=? AND work_date=?',(user['id'],day)).fetchone():
                raise HTTPException(409,'Çalışma kaydı olan gün çalışılmıyor olarak işaretlenemez.')
            c.execute('INSERT OR IGNORE INTO absences(user_id,work_date,created_at) VALUES(?,?,?)',(user['id'],day,now_iso()))
            cancel_obsolete(c,user['id'],day)
            database.audit(c,user['id'],'day_off',day)
        return {'ok':True}
    @app.delete('/api/absence/{work_date}')
    def clear_absence(work_date:str,user=Depends(get_user)):
        valid_date(work_date)
        with database.transaction() as c: c.execute('DELETE FROM absences WHERE user_id=? AND work_date=?',(user['id'],work_date))
        return {'ok':True}
    @app.post('/api/snooze')
    def snooze(payload:SnoozeInput,user=Depends(get_user)):
        day=valid_date(payload.workDate)
        if day!=datetime.now(ZONE).date(): raise HTTPException(422,'Erteleme yalnızca bugün için kullanılabilir.')
        if payload.phase not in ('start','end') or payload.minutes not in (30,60,120): raise HTTPException(422,'Erteleme süresi veya türü geçersiz.')
        until=(datetime.now(timezone.utc)+timedelta(minutes=payload.minutes)).isoformat()
        with database.transaction() as c:
            c.execute('INSERT INTO snoozes(user_id,work_date,phase,until_at) VALUES(?,?,?,?) ON CONFLICT(user_id,work_date,phase) DO UPDATE SET until_at=excluded.until_at',
                      (user['id'],day.isoformat(),payload.phase,until))
            cancel_obsolete(c,user['id'],day.isoformat())
        return {'ok':True,'until':until}
    @app.get('/api/day-status')
    def day_status(date:str,user=Depends(get_user)):
        valid_date(date)
        with database.connect() as c:
            return {'date':date,'off':bool(c.execute('SELECT 1 FROM absences WHERE user_id=? AND work_date=?',(user['id'],date)).fetchone()),
                    'snoozes':[{'phase':r['phase'],'until':r['until_at']} for r in c.execute('SELECT * FROM snoozes WHERE user_id=? AND work_date=?',(user['id'],date))],
                    'entries':[entry_json(c,r) for r in c.execute('SELECT * FROM entries WHERE user_id=? AND work_date=? ORDER BY start',(user['id'],date))]}

    @app.get('/api/receipts')
    def receipts(user=Depends(get_user)):
        with database.connect() as c: return {'receipts':[receipt_json(c,r) for r in c.execute('SELECT * FROM receipts WHERE user_id=? ORDER BY created_at DESC LIMIT 500',(user['id'],))]}
    @app.post('/api/receipts')
    def upload_receipt(payload:ReceiptUpload,user=Depends(get_user)):
        if payload.mimeType not in ('image/jpeg','image/png','image/webp'): raise HTTPException(422,'JPEG, PNG veya WEBP fotoğraf gönderin.')
        try: raw=base64.b64decode(payload.imageBase64,validate=True)
        except (binascii.Error,ValueError): raise HTTPException(422,'Fotoğraf verisi okunamadı.')
        if not raw or len(raw)>8_000_000: raise HTTPException(413,'Fotoğraf en fazla 8 MB olmalı.')
        rid=new_id(); source=cfg.receipts_dir/(rid+'.upload'); target=cfg.receipts_dir/(rid+'.jpg')
        source.write_bytes(raw)
        try: result=recognize_image(source,target)
        except ValueError as exc:
            target.unlink(missing_ok=True); raise HTTPException(422,str(exc))
        finally:
            if target.is_file() and source.is_file(): source.rename(cfg.receipts_dir/(rid+'.original'))
            else: source.unlink(missing_ok=True)
        try:
            with database.transaction() as c:
                cents=round(result['amount']*100) if result['amount'] is not None else None
                c.execute('INSERT INTO receipts(id,user_id,amount_cents,receipt_date,ocr_text,filename,mime_type,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?)',
                          (rid,user['id'],cents,result['receiptDate'],result['ocrText'],target.name,'image/jpeg',now_iso(),now_iso()))
                item=receipt_json(c,c.execute('SELECT * FROM receipts WHERE id=?',(rid,)).fetchone())
                item['warnings']=result.get('warnings',[])
                database.audit(c,user['id'],'receipt_uploaded',rid)
            return {'receipt':item}
        except Exception:
            target.unlink(missing_ok=True); (cfg.receipts_dir/(rid+'.original')).unlink(missing_ok=True); raise
    @app.put('/api/receipts/{receipt_id}')
    def update_receipt(receipt_id:str,payload:ReceiptUpdate,user=Depends(get_user)):
        valid_date(payload.receiptDate)
        try: amount=Decimal(str(payload.amount))
        except InvalidOperation: raise HTTPException(422,'Tutar geçersiz.')
        if not amount.is_finite() or amount<=0 or amount>1_000_000 or amount.as_tuple().exponent < -2:
            raise HTTPException(422,'Tutar pozitif ve en fazla iki ondalık basamaklı olmalı.')
        with database.transaction() as c:
            old=owned(c,'receipts',receipt_id,user)
            if old['status'] in ('approved','imported'): raise HTTPException(409,'Onaylanmış fiş değiştirilemez.')
            if old['revision']!=payload.revision: raise HTTPException(409,'Fiş değişti. Güncel fişi yeniden açın.')
            allowed_project(c,user,payload.projectId,old['user_id'])
            c.execute("UPDATE receipts SET amount_cents=?,receipt_date=?,project_id=?,category=?,confirmed=1,needs_review=0,status='submitted',revision=revision+1,updated_at=? WHERE id=?",
                      (int(amount*100),payload.receiptDate,payload.projectId,payload.category.strip(),now_iso(),receipt_id))
            database.audit(c,user['id'],'receipt_confirmed',receipt_id)
            return {'receipt':receipt_json(c,c.execute('SELECT * FROM receipts WHERE id=?',(receipt_id,)).fetchone())}
    @app.get('/api/receipts/{receipt_id}/image')
    def receipt_image(receipt_id:str,original:bool=False,user=Depends(get_user)):
        with database.connect() as c: row=owned(c,'receipts',receipt_id,user)
        path=cfg.receipts_dir/row['filename']
        mime=row['mime_type']
        if original:
            candidate=cfg.receipts_dir/(receipt_id+'.original')
            if candidate.is_file():
                from PIL import Image
                with Image.open(candidate) as im: mime=Image.MIME.get(im.format,'application/octet-stream')
                path=candidate
        if not path.is_file(): raise HTTPException(404,'Fiş fotoğrafı bulunamadı.')
        return FileResponse(path,media_type=mime,headers={'Cache-Control':'no-store'})

    @app.get('/api/admin/users')
    def users(admin=Depends(get_admin)):
        with database.connect() as c: return {'users':[user_json(c,u,True) for u in c.execute('SELECT * FROM users ORDER BY name')]}
    @app.post('/api/admin/users')
    def create_user(payload:UserInput,admin=Depends(get_admin)):
        if payload.role not in ('admin','employee'): raise HTTPException(422,'Rol geçersiz.')
        if not valid_username(normalize_username(payload.username)): raise HTTPException(422,'Kullanıcı adı geçersiz.')
        uid=new_id()
        with database.transaction() as c:
            c.execute('INSERT INTO users(id,username,name,password_hash,role,phone,work_days,created_at) VALUES(?,?,?,?,?,?,?,?)',
                      (uid,normalize_username(payload.username),payload.name.strip(),password_hash(payload.password),payload.role,require_phone(payload.phone),require_days(payload.workDays),now_iso()))
            assign(c,uid,payload.projectIds); database.audit(c,admin['id'],'user_created',uid)
            return {'user':user_json(c,c.execute('SELECT * FROM users WHERE id=?',(uid,)).fetchone(),True)}
    @app.put('/api/admin/users/{user_id}')
    def update_user(user_id:str,payload:UserUpdate,admin=Depends(get_admin)):
        with database.transaction() as c:
            old=c.execute('SELECT * FROM users WHERE id=?',(user_id,)).fetchone()
            if not old: raise HTTPException(404,'Çalışan bulunamadı.')
            data=payload.model_dump(exclude_none=True)
            role=data.get('role',old['role']); active=data.get('active',bool(old['active']))
            if role not in ('admin','employee'): raise HTTPException(422,'Rol geçersiz.')
            if old['role']=='admin' and old['active'] and (role!='admin' or not active):
                if c.execute("SELECT COUNT(*) FROM users WHERE role='admin' AND active=1").fetchone()[0]<=1:
                    raise HTTPException(409,'Son etkin yönetici kaldırılamaz.')
            if data.get('whatsappOptIn') is True and user_id!=admin['id']:
                raise HTTPException(403,'Çalışan kendi bildirim tercihini hesabından açmalı.')
            values={'name':data.get('name',old['name']).strip(),'role':role,'active':int(active),
                    'phone':require_phone(data.get('phone',old['phone'])),
                    'work_days':require_days(data['workDays']) if 'workDays' in data else old['work_days'],
                    'whatsapp_opt_in':int(data.get('whatsappOptIn',bool(old['whatsapp_opt_in']))),
                    'password_hash':password_hash(data['password']) if 'password' in data else old['password_hash']}
            if values['phone']!=old['phone']: values['whatsapp_opt_in']=0
            c.execute('UPDATE users SET name=?,role=?,active=?,phone=?,work_days=?,whatsapp_opt_in=?,password_hash=? WHERE id=?',(*values.values(),user_id))
            if 'projectIds' in data: assign(c,user_id,data['projectIds'])
            if 'password' in data or not active or role!=old['role']: c.execute('DELETE FROM sessions WHERE user_id=?',(user_id,))
            database.audit(c,admin['id'],'user_updated',user_id)
            return {'user':user_json(c,c.execute('SELECT * FROM users WHERE id=?',(user_id,)).fetchone(),True)}
    @app.post('/api/admin/assignments')
    def assignments(payload:Assignments,admin=Depends(get_admin)):
        with database.transaction() as c:
            if not c.execute('SELECT 1 FROM users WHERE id=?',(payload.workerId,)).fetchone(): raise HTTPException(404,'Çalışan bulunamadı.')
            assign(c,payload.workerId,payload.projectIds)
            database.audit(c,admin['id'],'assignments_updated',payload.workerId)
        return {'ok':True}
    @app.post('/api/admin/projects')
    def create_project(payload:ProjectInput,admin=Depends(get_admin)):
        pid=new_id()
        with database.transaction() as c:
            c.execute('INSERT INTO projects(id,code,name,city) VALUES(?,?,?,?)',(pid,payload.code.strip(),payload.name.strip(),payload.city.strip()))
            database.audit(c,admin['id'],'project_created',pid)
            return {'project':dict(c.execute('SELECT * FROM projects WHERE id=?',(pid,)).fetchone())}
    @app.put('/api/admin/projects/{project_id}')
    def update_project(project_id:str,payload:ProjectInput,admin=Depends(get_admin)):
        with database.transaction() as c:
            if not c.execute('SELECT 1 FROM projects WHERE id=?',(project_id,)).fetchone(): raise HTTPException(404,'Proje bulunamadı.')
            c.execute('UPDATE projects SET code=?,name=?,city=? WHERE id=?',(payload.code.strip(),payload.name.strip(),payload.city.strip(),project_id))
            database.audit(c,admin['id'],'project_updated',project_id)
            return {'project':dict(c.execute('SELECT * FROM projects WHERE id=?',(project_id,)).fetchone())}
    @app.get('/api/admin/pending')
    def pending(admin=Depends(get_admin)):
        with database.connect() as c:
            return {'entries':[entry_json(c,r) for r in c.execute("SELECT * FROM entries WHERE status='submitted' ORDER BY work_date,start")],
                    'receipts':[receipt_json(c,r) for r in c.execute("SELECT * FROM receipts WHERE status='submitted' ORDER BY receipt_date")],
                    'alerts':list_reminders(c)['alerts']}
    @app.post('/api/admin/entries/{entry_id}/approve')
    def approve(entry_id:str,payload:Revision,admin=Depends(get_admin)):
        with database.transaction() as c:
            row=owned(c,'entries',entry_id,admin)
            if row['revision']!=payload.revision: raise HTTPException(409,'Kayıt değişti. Yeniden kontrol edin.')
            if row['status'] in ('approved','imported'): return {'entry':entry_json(c,row)}
            if row['status']!='submitted' or not row['end']: raise HTTPException(409,'Yalnızca tamamlanıp gönderilmiş kayıt onaylanabilir.')
            c.execute("UPDATE entries SET status='approved',approved_by=?,approved_at=?,updated_at=? WHERE id=?",(admin['id'],now_iso(),now_iso(),entry_id))
            database.audit(c,admin['id'],'entry_approved',entry_id,{'revision':payload.revision})
            return {'entry':entry_json(c,c.execute('SELECT * FROM entries WHERE id=?',(entry_id,)).fetchone())}
    @app.post('/api/admin/entries/{entry_id}/reject')
    def reject(entry_id:str,payload:Rejection,admin=Depends(get_admin)):
        with database.transaction() as c:
            row=owned(c,'entries',entry_id,admin)
            if row['revision']!=payload.revision or row['status']!='submitted': raise HTTPException(409,'Kayıt değişti veya aktarım sürecine girdi.')
            c.execute("UPDATE entries SET status='rejected',rejection_reason=?,revision=revision+1,updated_at=? WHERE id=?",(payload.reason.strip(),now_iso(),entry_id))
            database.audit(c,admin['id'],'entry_rejected',entry_id,{'reason':payload.reason.strip()})
            return {'entry':entry_json(c,c.execute('SELECT * FROM entries WHERE id=?',(entry_id,)).fetchone())}
    @app.post('/api/admin/receipts/{receipt_id}/approve')
    def approve_receipt(receipt_id:str,payload:Revision,admin=Depends(get_admin)):
        with database.transaction() as c:
            row=owned(c,'receipts',receipt_id,admin)
            if row['revision']!=payload.revision: raise HTTPException(409,'Fiş değişti. Yeniden kontrol edin.')
            if row['status'] in ('approved','imported'): return {'receipt':receipt_json(c,row)}
            if not row['confirmed'] or row['amount_cents'] is None or not row['receipt_date'] or not row['project_id']:
                raise HTTPException(409,'Fiş tutarı, tarihi ve projesi doğrulanmalı.')
            c.execute("UPDATE receipts SET status='approved',approved_by=?,updated_at=? WHERE id=?",(admin['id'],now_iso(),receipt_id))
            database.audit(c,admin['id'],'receipt_approved',receipt_id)
            return {'receipt':receipt_json(c,c.execute('SELECT * FROM receipts WHERE id=?',(receipt_id,)).fetchone())}
    @app.get('/api/admin/export')
    def export(includeImported:bool=False,admin=Depends(get_admin)):
        statuses="('approved','imported')" if includeImported else "('approved')"
        with database.connect() as c:
            return {'entries':[entry_json(c,r) for r in c.execute('SELECT * FROM entries WHERE status IN '+statuses+' ORDER BY work_date,start')],
                    'receipts':[receipt_json(c,r) for r in c.execute('SELECT * FROM receipts WHERE status IN '+statuses+' ORDER BY receipt_date')]}
    @app.post('/api/admin/import-ack')
    def acknowledge(payload:Acknowledgment,admin=Depends(get_admin)):
        with database.transaction() as c:
            for table,ids in [('entries',payload.entryIds),('receipts',payload.receiptIds)]:
                for entity_id in set(ids):
                    row=owned(c,table,entity_id,admin)
                    if row['status'] not in ('approved','imported'): raise HTTPException(409,'Onaylanmamış kayıt aktarılmış işaretlenemez.')
                    c.execute("UPDATE "+table+" SET status='imported',imported_at=COALESCE(imported_at,?),updated_at=? WHERE id=?",(now_iso(),now_iso(),entity_id))
                    database.audit(c,admin['id'],'import_ack',entity_id)
        return {'ok':True}
    @app.get('/api/admin/reminders')
    def reminders(admin=Depends(get_admin)):
        with database.connect() as c: return list_reminders(c)
    @app.post('/api/admin/reminders/{reminder_id}/resolve')
    def resolve(reminder_id:str,admin=Depends(get_admin)):
        with database.transaction() as c:
            if not c.execute('SELECT 1 FROM reminders WHERE id=?',(reminder_id,)).fetchone(): raise HTTPException(404,'Uyarı bulunamadı.')
            c.execute('UPDATE reminders SET resolved=1,updated_at=? WHERE id=?',(now_iso(),reminder_id))
            database.audit(c,admin['id'],'reminder_resolved',reminder_id)
        return {'ok':True}

    @app.get('/webhooks/whatsapp')
    def webhook_verify(request:Request):
        params=request.query_params
        if not cfg.whatsapp_verify_token or params.get('hub.mode')!='subscribe' or not hmac.compare_digest(params.get('hub.verify_token',''),cfg.whatsapp_verify_token):
            raise HTTPException(403,'Doğrulama başarısız.')
        return Response(params.get('hub.challenge',''),media_type='text/plain')
    @app.post('/webhooks/whatsapp')
    async def webhook(request:Request):
        body=await request.body()
        expected='sha256='+hmac.new(cfg.whatsapp_app_secret.encode(),body,hashlib.sha256).hexdigest()
        if not cfg.whatsapp_app_secret or not hmac.compare_digest(request.headers.get('x-hub-signature-256',''),expected):
            raise HTTPException(403,'İmza doğrulanamadı.')
        try: data=json.loads(body)
        except ValueError: raise HTTPException(422,'JSON okunamadı.')
        with database.transaction() as c:
            for entry in data.get('entry',[]):
                for change in entry.get('changes',[]):
                    for status in change.get('value',{}).get('statuses',[]):
                        mid=status.get('id'); state=status.get('status')
                        eid=str(mid)+':'+str(state)+':'+str(status.get('timestamp',''))
                        if not mid or state not in ('sent','delivered','read','failed'): continue
                        inserted=c.execute('INSERT OR IGNORE INTO webhook_events(event_id,received_at) VALUES(?,?)',(eid,now_iso())).rowcount
                        if inserted:
                            current=c.execute('SELECT status FROM reminders WHERE message_id=?',(mid,)).fetchone()
                            if current:
                                order={'accepted':0,'sent':1,'delivered':2,'read':3}
                                advances=state in order and order[state] > order.get(current['status'],-1)
                                failure=state=='failed' and current['status'] not in ('delivered','read')
                                if advances or failure:
                                    c.execute('UPDATE reminders SET status=?,updated_at=? WHERE message_id=?',(state,now_iso(),mid))
            # Text/media entry is deliberately not parsed in this pilot: authenticated portal is the entry channel.
        return {'ok':True}

    @app.get('/')
    def index():
        page=STATIC/'index.html'
        if not page.exists(): return {'service':'ADM TECHNICS Ekip','status':'Arayüz hazırlanıyor.'}
        return FileResponse(page,media_type='text/html',headers={'Cache-Control':'no-cache'})
    @app.get('/{asset_path:path}')
    def assets(asset_path:str):
        path=(STATIC/asset_path).resolve()
        if not path.is_relative_to(STATIC.resolve()) or not path.is_file() or path.suffix not in ('.js','.mjs','.css','.png','.jpg','.svg','.webmanifest','.ico'):
            raise HTTPException(404,'Sayfa bulunamadı.')
        return FileResponse(path,media_type='text/javascript' if path.suffix=='.mjs' else None)
    return app

app=create_app()
