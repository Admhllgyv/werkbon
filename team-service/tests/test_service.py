import base64,io,tempfile,unittest
from datetime import datetime,timezone
from pathlib import Path
from PIL import Image,ImageDraw,ImageFont
from fastapi.testclient import TestClient
from app import create_app
from db import Config,Database,new_id,now_iso
from ocr import parse_receipt
from reminders import ZONE,tick,plan,deliver
P='Test-only-password-123!'

def image_bytes():
 im=Image.new('RGB',(1000,700),'white')
 font=ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',44)
 ImageDraw.Draw(im).multiline_text((70,50),'ADM TEST SHOP\n04.12.2026\n\nSubtotaal 10,00\nBTW 2,10\nTOTAAL 12,10\n',font=font,fill='black',spacing=16)
 out=io.BytesIO();im.save(out,'PNG');return out.getvalue()

class API(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.app=create_app(Config(Path(self.tmp.name),secure_cookies=False));self.db=self.app.state.db
  self.aid=self.db.create_admin('owner','Owner',P)
  self.c=TestClient(self.app,headers={'X-Requested-With':'XMLHttpRequest'})
  self.admin=self.login('owner');self.token=self.admin
  self.pid=self.req('post','/api/admin/projects',{'code':'TEST','name':'Test','city':'Groningen'}).json()['project']['id']
  self.uid=self.req('post','/api/admin/users',{'username':'employee','name':'Çalışan','password':P,'role':'employee','phone':'+32470000001','projectIds':[self.pid]}).json()['user']['id']
  self.token=self.login('employee')
 def tearDown(self):self.c.close();self.tmp.cleanup()
 def login(self,name):
  r=self.c.post('/api/login',json={'username':name,'password':P});self.assertEqual(r.status_code,200,r.text);return r.json()['token']
 def req(self,method,path,body=None,admin=False):
  kw={'headers':{'Authorization':'Bearer '+(self.admin if admin else self.token)}}
  if body is not None:kw['json']=body
  return getattr(self.c,method)(path,**kw)
 def body(self,**changes):
  b={'clientId':'client-id-001','workDate':'2026-12-07','projectId':self.pid,'start':'07:00','end':'17:00','breakMinutes':30,'receiptIds':[],'note':'','status':'submitted'};b.update(changes);return b
 def make(self,**kw):
  r=self.req('post','/api/entries',self.body(**kw));self.assertEqual(r.status_code,200,r.text);return r.json()['entry']
 def test_shared_phone_unicode_username_and_simple_password(self):
  added=self.req('post','/api/admin/users',{'username':'Örnek İşçi','name':'Synthetic account','password':'abcdefgh','phone':'+32470000001'},True)
  self.assertEqual(added.status_code,200,added.text)
  self.assertNotEqual(added.json()['user']['id'],self.uid)
  logged=self.c.post('/api/login',json={'username':'örnek işçi','password':'abcdefgh'})
  self.assertEqual(logged.status_code,200,logged.text)

 def test_approval_export_ack_recovery(self):
  e=self.make();self.assertEqual(self.req('get','/api/admin/export',admin=True).json()['entries'],[])
  self.assertEqual(self.req('post',f"/api/admin/entries/{e['id']}/approve",{'revision':1}).status_code,403)
  self.assertEqual(self.req('post',f"/api/admin/entries/{e['id']}/approve",{'revision':1},True).status_code,200)
  self.assertEqual(len(self.req('get','/api/admin/export',admin=True).json()['entries']),1)
  for _ in range(2):self.assertEqual(self.req('post','/api/admin/import-ack',{'entryIds':[e['id']]},True).status_code,200)
  self.assertEqual(self.req('get','/api/admin/export',admin=True).json()['entries'],[])
  self.assertEqual(len(self.req('get','/api/admin/export?includeImported=true',admin=True).json()['entries']),1)
  self.assertEqual(self.req('put',f"/api/entries/{e['id']}",self.body(revision=1)).status_code,409)
 def test_submission_idempotency(self):
  e=self.make();self.assertEqual(e['id'],self.make()['id'])
  self.assertEqual(self.req('post','/api/entries',self.body(end='18:00')).status_code,409)
 def test_time_validation_and_overlap(self):
  for fields in ({'end':'06:00'},{'start':'25:00'},{'end':'07:10'}):self.assertEqual(self.req('post','/api/entries',self.body(**fields)).status_code,422)
  self.make()
  self.assertEqual(self.req('post','/api/entries',self.body(clientId='client-id-002',start='16:00',end='18:00')).status_code,409)
  self.make(clientId='client-id-003',start='18:00',end='19:00',breakMinutes=0)
 def test_unassigned_project_forbidden(self):
  pid=self.req('post','/api/admin/projects',{'code':'NO','name':'Other'},True).json()['project']['id']
  self.assertEqual(self.req('post','/api/entries',self.body(projectId=pid)).status_code,403)
 def test_revision_and_rejection(self):
  e=self.make()
  self.assertEqual(self.req('put',f"/api/entries/{e['id']}",self.body(revision=99)).status_code,409)
  r=self.req('post',f"/api/admin/entries/{e['id']}/reject",{'revision':1,'reason':'Mola eksik'},True).json()['entry'];self.assertEqual(r['revision'],2)
  r=self.req('put',f"/api/entries/{e['id']}",self.body(revision=2,breakMinutes=45));self.assertEqual(r.status_code,200,r.text)
 def test_foreign_entry_not_exposed(self):
  e=self.req('post','/api/entries',self.body(),True).json()['entry']
  self.assertEqual(self.req('put',f"/api/entries/{e['id']}",self.body(revision=1)).status_code,404)
  self.assertEqual(self.req('get','/api/entries').json()['entries'],[])
 def test_employee_cannot_admin(self):
  self.assertEqual(self.req('get','/api/admin/pending').status_code,403)
  self.assertEqual(self.req('get','/api/admin/users').status_code,403)
 def test_day_off_cannot_hide_work(self):
  self.assertEqual(self.req('post','/api/absence',{'workDate':'2026-12-07'}).status_code,200)
  self.assertTrue(self.req('get','/api/day-status?date=2026-12-07').json()['off'])
  self.assertEqual(self.req('post','/api/entries',self.body()).status_code,409)
  self.req('delete','/api/absence/2026-12-07');self.make()
  self.assertEqual(self.req('post','/api/absence',{'workDate':'2026-12-07'}).status_code,409)
 def test_snooze_input(self):
  day=datetime.now(ZONE).date().isoformat()
  self.assertEqual(self.req('post','/api/snooze',{'workDate':day,'phase':'end','minutes':60}).status_code,200)
  self.assertEqual(self.req('post','/api/snooze',{'workDate':day,'phase':'end','minutes':5}).status_code,422)
 def test_consent_owned_by_employee(self):
  self.assertEqual(self.req('put',f'/api/admin/users/{self.uid}',{'whatsappOptIn':True},True).status_code,403)
  self.assertEqual(self.req('put','/api/profile',{'whatsappOptIn':True}).status_code,200)
  self.assertTrue(self.req('get','/api/me').json()['user']['whatsappOptIn'])
  self.req('put',f'/api/admin/users/{self.uid}',{'phone':'+32470000002'},True)
  self.assertFalse(self.req('get','/api/me').json()['user']['whatsappOptIn'])
 def test_deactivation_revokes_token_last_admin_protected(self):
  self.req('put',f'/api/admin/users/{self.uid}',{'active':False},True)
  self.assertEqual(self.req('get','/api/me').status_code,401)
  self.assertEqual(self.req('put',f'/api/admin/users/{self.aid}',{'active':False},True).status_code,409)
 def test_csrf_origin_cookie_session(self):
  login=self.c.post('/api/login',json={'username':'owner','password':P})
  self.assertIn('HttpOnly',login.headers['set-cookie']);self.assertIn('Max-Age=604800',login.headers['set-cookie'])
  bad=self.c.post('/api/admin/projects',json={'code':'A','name':'B'},headers={'Origin':'https://evil.example'})
  self.assertEqual(bad.status_code,403)
  with TestClient(self.app) as other:
   other.cookies.update(self.c.cookies);self.assertEqual(other.post('/api/logout').status_code,403)
 def test_login_throttle(self):
  self.c.cookies.clear()
  for _ in range(10):self.assertEqual(self.c.post('/api/login',json={'username':'unknown','password':'wrong'}).status_code,401)
  self.assertEqual(self.c.post('/api/login',json={'username':'owner','password':P}).status_code,429)
 def test_ocr_real_image_confirmation_and_export(self):
  raw=image_bytes();data={'imageBase64':base64.b64encode(raw).decode(),'mimeType':'image/png','fileName':'receipt.png'}
  r=self.req('post','/api/receipts',data);self.assertEqual(r.status_code,200,r.text);rec=r.json()['receipt'];rid=rec['id']
  self.assertIn('TOTAAL',rec['ocrText'].upper());self.assertEqual(rec['amount'],12.1);self.assertEqual(rec['receiptDate'],'2026-12-04');self.assertFalse(rec['confirmed'])
  self.assertEqual(self.req('post',f'/api/admin/receipts/{rid}/approve',{'revision':1},True).status_code,409)
  r=self.req('put',f'/api/receipts/{rid}',{'revision':1,'amount':12.1,'receiptDate':'2026-12-04','projectId':self.pid,'category':'Malzeme'});self.assertEqual(r.status_code,200,r.text)
  image=self.req('get',f'/api/receipts/{rid}/image',admin=True);self.assertEqual(image.status_code,200);self.assertEqual(image.headers['content-type'],'image/jpeg')
  original=self.req('get',f'/api/receipts/{rid}/image?original=true');self.assertEqual(original.content,raw)
  self.assertEqual(self.req('post',f'/api/admin/receipts/{rid}/approve',{'revision':1},True).status_code,409)
  self.assertEqual(self.req('post',f'/api/admin/receipts/{rid}/approve',{'revision':2},True).status_code,200)
  self.assertEqual(self.req('get','/api/admin/export',admin=True).json()['receipts'][0]['amount'],12.1)
 def test_invalid_images_not_saved(self):
  for raw in ('!!!!',base64.b64encode(b'not an image').decode()):self.assertEqual(self.req('post','/api/receipts',{'imageBase64':raw,'mimeType':'image/jpeg'}).status_code,422)
 def test_bank_evidence_survives_reload_without_overwriting_manual_confirmation(self):
  from unittest.mock import patch
  text='Detail\nVoorbeeldwinkel\n3 december 2026\n€ -16,17\nIn behandeling\nBedrag splitsen\nIk herken deze verrichting niet\nDetails van de verrichting\nBETALING DEBIT MASTERCARD VOORBEELDWINKEL'
  def recognize(source,target):
   target.write_bytes(source.read_bytes())
   return parse_receipt(text)
  data={'imageBase64':base64.b64encode(image_bytes()).decode(),'mimeType':'image/png','fileName':'synthetic-bank.png'}
  with patch('app.recognize_image',side_effect=recognize):
   response=self.req('post','/api/receipts',data)
  self.assertEqual(response.status_code,200,response.text)
  receipt=response.json()['receipt'];rid=receipt['id']
  self.assertEqual(receipt['amount'],16.17);self.assertEqual(receipt['receiptDate'],'2026-12-03')
  self.assertTrue(receipt['bankTransaction']);self.assertTrue(receipt['bankPending']);self.assertFalse(receipt['bankIncoming'])
  self.assertFalse(receipt['confirmed']);self.assertTrue(any('beklemede' in w for w in receipt['warnings']))
  self.assertEqual(self.req('get','/api/admin/export',admin=True).json()['receipts'],[])
  self.assertEqual(self.req('post',f'/api/admin/receipts/{rid}/approve',{'revision':1},True).status_code,409)
  changed=self.req('put',f'/api/receipts/{rid}',{'revision':1,'amount':12.34,'receiptDate':'2026-12-02','projectId':self.pid,'category':'Diğer'})
  self.assertEqual(changed.status_code,200,changed.text)
  reloaded=next(r for r in self.req('get','/api/receipts').json()['receipts'] if r['id']==rid)
  self.assertEqual(reloaded['amount'],12.34);self.assertEqual(reloaded['receiptDate'],'2026-12-02')
  self.assertTrue(reloaded['confirmed']);self.assertTrue(reloaded['bankPending']);self.assertTrue(reloaded['bankTransaction'])
  self.assertTrue(any('beklemede' in w for w in reloaded['warnings']))
 def test_signed_webhook_is_idempotent_and_cannot_regress_delivery(self):
  import hashlib,hmac,json
  secret='test-only-webhook-secret'
  cfg=Config(Path(self.tmp.name),secure_cookies=False,whatsapp_app_secret=secret)
  receiver=create_app(cfg)
  with self.db.transaction() as c:
   c.execute('INSERT INTO reminders(id,user_id,work_date,phase,stage,due_at,status,message_id,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?)',(new_id(),self.uid,'2026-12-07','start',1,now_iso(),'accepted','test-message',now_iso(),now_iso()))
  with TestClient(receiver) as client:
   for state in ['read','sent','read']:
    data={'entry':[{'changes':[{'value':{'statuses':[{'id':'test-message','status':state,'timestamp':'123'}]}}]}]}
    body=json.dumps(data).encode();sig='sha256='+hmac.new(secret.encode(),body,hashlib.sha256).hexdigest()
    r=client.post('/webhooks/whatsapp',content=body,headers={'Content-Type':'application/json','X-Hub-Signature-256':sig});self.assertEqual(r.status_code,200,r.text)
  with self.db.connect() as c:
   self.assertEqual(c.execute("SELECT status FROM reminders WHERE message_id='test-message'").fetchone()[0],'read')
   self.assertEqual(c.execute('SELECT COUNT(*) FROM webhook_events').fetchone()[0],2)
 def test_noauth_traversal_bad_webhook(self):
  self.c.cookies.clear();self.assertEqual(self.c.get('/api/me').status_code,401)
  self.assertNotEqual(self.c.get('/%2e%2e/db.py').status_code,200)
  self.assertEqual(self.c.post('/webhooks/whatsapp',json={'entry':[]}).status_code,403)

class OCR(unittest.TestCase):
 def test_total_ignores_tax_subtotal_change(self):
  r=parse_receipt('04/12/2026\nSubtotaal 100,00\nBTW 21,00\nTOTAAL EUR 121,00\nCash 200,00\nChange 79,00');self.assertEqual(r['amount'],121);self.assertEqual(r['receiptDate'],'2026-12-04')
 def test_ambiguous_values_and_dates(self):
  r=parse_receipt('TOTAL 12.00\nTOTAL 18.00\n04-12-2026\n05-12-2026');self.assertIsNone(r['amount']);self.assertIsNone(r['receiptDate'])
 def test_thousands_and_invalid_date(self):
  r=parse_receipt('Totaal te betalen 1.234,56\n31/02/2026');self.assertEqual(r['amount'],1234.56);self.assertIsNone(r['receiptDate'])
 def test_other_currency_is_not_eur(self):self.assertIsNone(parse_receipt('TOTAL USD 50.00')['amount'])
 def test_negative_credit_rejected(self):
  for text in ['TOTAL -42,80','TOTAL\n-42,80','TOTAL −42,80']:self.assertIsNone(parse_receipt(text)['amount'])
 def test_no_total_never_largest_number(self):self.assertIsNone(parse_receipt('BTW 21,00\nBank 0000\nAmount 999,00')['amount'])
 def test_next_line_tax_not_total(self):self.assertIsNone(parse_receipt('TOTAL\nBTW 21,00')['amount'])

class Reminders(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.db=Database(Config(Path(self.tmp.name),secure_cookies=False));self.uid=self.db.create_admin('owner','Owner',P);self.pid=new_id();self.sent=[]
  with self.db.transaction() as c:
   c.execute('UPDATE users SET phone=?,whatsapp_opt_in=1 WHERE id=?',('+32470000001',self.uid));c.execute('INSERT INTO projects(id,code,name,city) VALUES(?,?,?,?)',(self.pid,'TEST','Test','Test'))
 def tearDown(self):self.tmp.cleanup()
 def when(self,t,day='2026-12-07'):return datetime.fromisoformat(day+'T'+t).replace(tzinfo=ZONE)
 def sender(self,u,p):self.sent.append((u['id'],p));return 'message-'+str(len(self.sent))
 def work(self,start='06:45',end=None):
  with self.db.transaction() as c:
   eid=new_id();c.execute('INSERT INTO entries(id,client_id,user_id,work_date,project_id,start,end,break_minutes,note,status,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)',(eid,eid,self.uid,'2026-12-07',self.pid,start,end,0,'','draft',now_iso(),now_iso()))
 def rows(self):
  with self.db.connect() as c:return [dict(r) for r in c.execute('SELECT * FROM reminders')]
 def test_stages_idempotent(self):
  for t in ['07:00','07:00','07:30','08:00']:tick(self.db,self.when(t),self.sender)
  self.assertEqual(len(self.sent),2);self.assertEqual(len(self.rows()),3);self.assertEqual(self.rows()[-1]['status'],'alert')
 def test_early_draft_suppresses_start_and_end(self):
  self.work(end='16:30')
  for t in ['07:00','17:00']:tick(self.db,self.when(t),self.sender)
  self.assertEqual(self.sent,[])
 def test_manual_save_cancels_queued(self):
  plan(self.db,self.when('07:00'));self.work();deliver(self.db,self.when('07:00'),self.sender)
  self.assertEqual(self.sent,[]);self.assertEqual(self.rows()[0]['status'],'cancelled')
 def test_off_day_suppresses_both(self):
  with self.db.transaction() as c:c.execute('INSERT INTO absences VALUES(?,?,?)',(self.uid,'2026-12-07',now_iso()))
  for t in ['07:00','18:00']:tick(self.db,self.when(t),self.sender)
  self.assertEqual(self.rows(),[])
 def test_restart_no_burst(self):
  tick(self.db,self.when('07:45'),self.sender);self.assertEqual(len(self.sent),1);self.assertEqual(self.rows()[0]['stage'],2)
  tick(self.db,self.when('18:10'),self.sender);self.assertEqual(len(self.sent),1)
 def test_snooze_resets_baseline(self):
  until=self.when('09:00').astimezone(timezone.utc).isoformat()
  with self.db.transaction() as c:c.execute('INSERT INTO snoozes VALUES(?,?,?,?)',(self.uid,'2026-12-07','start',until))
  tick(self.db,self.when('08:50'),self.sender);self.assertEqual(self.sent,[])
  tick(self.db,self.when('09:00'),self.sender);self.assertEqual(self.rows()[0]['stage'],1)
  tick(self.db,self.when('09:30'),self.sender);tick(self.db,self.when('10:00'),self.sender)
  self.assertEqual(len(self.sent),2);self.assertEqual(self.rows()[-1]['status'],'alert')
 def test_early_end_snooze_cannot_prompt_before_seventeen(self):
  self.work()
  until=self.when('09:30').astimezone(timezone.utc).isoformat()
  with self.db.transaction() as c:c.execute('INSERT INTO snoozes VALUES(?,?,?,?)',(self.uid,'2026-12-07','end',until))
  tick(self.db,self.when('09:30'),self.sender);self.assertEqual(self.sent,[])
  tick(self.db,self.when('17:00'),self.sender);self.assertEqual(len(self.sent),1)
 def test_snooze_new_cycle_not_same_message(self):
  tick(self.db,self.when('07:00'),self.sender)
  with self.db.transaction() as c:c.execute('INSERT INTO snoozes VALUES(?,?,?,?)',(self.uid,'2026-12-07','start',self.when('08:00').astimezone(timezone.utc).isoformat()))
  tick(self.db,self.when('08:00'),self.sender);self.assertEqual(len(self.sent),2)
 def test_quiet_hours_and_unplanned_weekend(self):
  tick(self.db,self.when('07:00','2026-12-06'),self.sender);tick(self.db,self.when('22:00'),self.sender);self.assertEqual(self.sent,[]);self.assertEqual(self.rows(),[])
 def test_weekend_work_schedule(self):
  with self.db.transaction() as c:c.execute('UPDATE users SET work_days=? WHERE id=?',('[6]',self.uid))
  tick(self.db,self.when('07:00','2026-12-06'),self.sender);self.assertEqual(len(self.sent),1)
 def test_summer_winter_timezone(self):
  self.assertEqual(self.when('07:00','2026-07-06').astimezone(timezone.utc).hour,5);self.assertEqual(self.when('07:00').astimezone(timezone.utc).hour,6)
  tick(self.db,self.when('07:00','2026-07-06'),self.sender);self.assertEqual(len(self.sent),1)
 def test_delivery_problem_message_not_missing_hours(self):
  from reminders import list_reminders
  tick(self.db,self.when('07:00'),self.sender)
  for status in ['failed','uncertain']:
   with self.db.transaction() as c:c.execute('UPDATE reminders SET status=?',(status,))
   with self.db.connect() as c:alert=list_reminders(c)['alerts'][0]
   self.assertIn('WhatsApp',alert['message']);self.assertNotIn('saati eksik',alert['message'])
 def test_unconfigured_never_claims_sent(self):
  tick(self.db,self.when('07:00'));self.assertEqual(self.rows()[0]['status'],'waiting_setup')
 def test_no_consent_no_send_and_timeout_no_retry(self):
  with self.db.transaction() as c:c.execute('UPDATE users SET whatsapp_opt_in=0 WHERE id=?',(self.uid,))
  tick(self.db,self.when('07:00'),self.sender);self.assertEqual(self.sent,[])
  with self.db.transaction() as c:c.execute('UPDATE users SET whatsapp_opt_in=1 WHERE id=?',(self.uid,))
  attempts=[]
  def fail(u,p):attempts.append(1);raise TimeoutError()
  tick(self.db,self.when('07:01'),fail);tick(self.db,self.when('07:02'),fail);self.assertEqual(len(attempts),1);self.assertEqual(self.rows()[0]['status'],'uncertain')


class Backup(unittest.TestCase):
 def test_backup_manifest_and_database_snapshot(self):
  from manage import backup,inspect_backup
  import zipfile
  with tempfile.TemporaryDirectory() as tmp:
   cfg=Config(Path(tmp)/'data');db=Database(cfg);db.create_admin('owner','Owner',P)
   output=Path(tmp)/'backup.zip'
   self.assertEqual(backup(cfg,output),1)
   manifest=inspect_backup(output);self.assertEqual(manifest['format'],'adm-team-backup-1')
   with self.assertRaises(ValueError):backup(cfg,output)
   tampered=Path(tmp)/'bad.zip'
   with zipfile.ZipFile(output) as source,zipfile.ZipFile(tampered,'w') as dest:
    dest.writestr('manifest.json',source.read('manifest.json'));dest.writestr('adm.sqlite3',b'wrong database')
   with self.assertRaises(ValueError):inspect_backup(tampered)

if __name__=='__main__':unittest.main()
