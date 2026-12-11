// Self-contained startup bundle: avoids Hostinger serving .mjs as text/plain.
const TZ = 'Europe/Amsterdam';
const DAY_LABELS = ['Pzt', 'Sal', 'Çar', 'Per', 'Cum', 'Cmt', 'Paz'];
const STATUS = {
  draft: ['Tamamlanacak', 'neutral'],
  submitted: ['Onay bekliyor', 'amber'],
  rejected: ['Düzeltme istendi', 'danger'],
  approved: ['Onaylandı', 'green'],
  imported: ['Werkbon’a aktarıldı', 'green'],
  pending: ['Sırada', 'neutral'],
  queued: ['Sırada', 'neutral'],
  waiting_setup: ['Bağlantı bekleniyor', 'neutral'],
  no_consent: ['Bildirim izni kapalı', 'neutral'],
  dispatching: ['Gönderiliyor', 'neutral'],
  accepted: ['Gönderim alındı', 'neutral'],
  sent: ['Gönderildi', 'green'],
  delivered: ['İletildi', 'green'],
  read: ['Okundu', 'green'],
  alert: ['Eksik kayıt', 'amber'],
  uncertain: ['Sonuç doğrulanamadı', 'amber'],
  skipped: ['Gerek kalmadı', 'neutral'],
  cancelled: ['İptal edildi', 'neutral'],
  failed: ['Gönderilemedi', 'danger'],
  disabled: ['Bağlantı bekleniyor', 'neutral'],
  not_configured: ['Bağlantı bekleniyor', 'neutral'],
  blocked: ['Bağlantı bekleniyor', 'amber'],
  resolved: ['Çözüldü', 'green']
};
function todayISO(now = new Date()) {
  const p = new Intl.DateTimeFormat('en-CA', {timeZone: TZ, year:'numeric', month:'2-digit', day:'2-digit'}).formatToParts(now);
  const value = type => p.find(x => x.type === type).value;
  return value('year') + '-' + value('month') + '-' + value('day');
}
function localTime(now = new Date()) {
  return new Intl.DateTimeFormat('en-GB', {timeZone:TZ, hour:'2-digit', minute:'2-digit', hour12:false}).format(now);
}
function dateLabel(iso, options = {day:'numeric', month:'long', weekday:'long'}) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(iso || '')) return 'Tarih belirtilmedi';
  return new Intl.DateTimeFormat('tr-TR', {...options, timeZone:'UTC'}).format(new Date(iso + 'T12:00:00Z'));
}
function addDays(iso, amount) {
  const d = new Date(iso + 'T12:00:00Z');
  d.setUTCDate(d.getUTCDate() + amount);
  return d.toISOString().slice(0, 10);
}
function mondayOf(iso) {
  const d = new Date(iso + 'T12:00:00Z');
  return addDays(iso, -((d.getUTCDay() + 6) % 7));
}
function minutes(value) {
  if (!/^\d{2}:\d{2}$/.test(value || '')) return null;
  const [h,m] = value.split(':').map(Number);
  return h < 24 && m < 60 ? h * 60 + m : null;
}
function workMinutes(entry) {
  const start = minutes(entry.start), end = minutes(entry.end);
  if (start === null || end === null) return 0;
  return Math.max(0, end - start - Number(entry.breakMinutes || 0));
}
function duration(value) {
  const rounded = Math.round(Math.max(0, Number(value) || 0));
  const h = Math.floor(rounded / 60), m = rounded % 60;
  const [hour,min]=({tr:['sa','dk'],nl:['u','min'],ro:['h','min'],en:['h','min'],fr:['h','min'],de:['Std.','Min.'],bg:['ч','мин']})[staffLocale()]||['h','min'];
  return h+' '+hour+(m?' '+m+' '+min:'');
}
function money(value) {
  if (value === null || value === undefined || value === '') return 'Tutar okunamadı';
  const amount = Number(value);
  return Number.isFinite(amount) ? new Intl.NumberFormat(staffLocale(), {style:'currency', currency:'EUR'}).format(amount) : 'Tutar okunamadı';
}
function parseAmount(value) {
  const raw = String(value).trim();
  if (!/^\d+(?:[.,]\d{1,2})?$/.test(raw)) return null;
  const amount = Number(raw.replace(',', '.'));
  return Number.isFinite(amount) && amount > 0 ? amount : null;
}
function projectLabel(project) {
  const place = project.city ? project.city + ' · ' : '';
  return place + (project.name || project.projectName || '') + (project.code ? ' · ' + project.code : '');
}
function sortedProjects(projects) {
  return [...projects].sort((a,b) => (a.city || a.name || '').localeCompare(b.city || b.name || '', 'tr') || (a.name || '').localeCompare(b.name || '', 'tr'));
}
function initials(name) {
  return String(name || '').trim().split(/\s+/).slice(0,2).map(p=>p[0] || '').join('').toLocaleUpperCase('tr-TR');
}
function telephoneHref(phone) {
  const clean = String(phone || '').replace(/[\s()-]/g, '');
  return /^\+?\d{7,15}$/.test(clean) ? 'tel:' + clean : null;
}
function newClientId() {
  return crypto.randomUUID();
}


const app = document.getElementById('app');
const modalRoot = document.getElementById('modal-root');
const notices = document.getElementById('notifications');
const state = {
  user:null, settings:{}, projects:[], entries:[], receipts:[], users:[],
  pending:{entries:[],receipts:[],alerts:[]}, reminders:{reminders:[],alerts:[]},
  day:{off:false,entries:[],snoozes:[]}, report:{rateCents:null,records:[]}, calendar:{leaves:[],absences:[]},signatures:[],periodSignatures:[],calendarCountry:'both', page:'calendar', adminView:'pending',
  date:todayISO(), timewaxDate:todayISO(), rangeStart:mondayOf(todayISO()), rangeEnd:todayISO(), loading:false
};
let fieldNumber = 0, refreshNumber = 0, closeCurrentModal = null;
const paths = {
  home:['M3 10 12 3l9 7','M5 9v12h5v-7h4v7h5V9'],
  clock:['M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0','M12 7v5l3 2'],
  plus:['M12 5v14','M5 12h14'],
  check:['m5 12 4 4L19 6'],
  close:['m6 6 12 12','M6 18 18 6'],
  chevron:['m9 5 7 7-7 7'],
  back:['m15 5-7 7 7 7'],
  calendar:['M5 5h14a2 2 0 0 1 2 2v13H3V7a2 2 0 0 1 2-2','M7 3v4','M17 3v4','M3 11h18','M7 15h2','M13 15h2'],
  receipt:['M5 3h14v18l-3-2-4 2-4-2-3 2V3','M9 8h6','M9 12h6'],
  folder:['M3 7V5h7l2 3h9v12H3V7'],
  camera:['M4 7h3l2-3h6l2 3h3v14H4V7','M16 13a4 4 0 1 1-8 0 4 4 0 0 1 8 0'],
  photo:['M3 3h18v18H3z','m3 17 6-6 4 4 3-3 5 5','M8 7h.01'],
  upload:['M12 16V3','m7 8 5-5 5 5','M4 15v6h16v-6'],
  group:['M9 8a3 3 0 1 1-6 0 3 3 0 0 1 6 0','M21 8a3 3 0 1 1-6 0 3 3 0 0 1 6 0','M1 21v-3a5 5 0 0 1 10 0v3','M13 21v-3a5 5 0 0 1 10 0v3'],
  person:['M16 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0','M4 21v-2a8 8 0 0 1 16 0v2'],
  bell:['M18 8a6 6 0 0 0-12 0c0 7-3 7-3 10h18c0-3-3-3-3-10','M10 21h4'],
  coffee:['M4 8h12v8a4 4 0 0 1-4 4H8a4 4 0 0 1-4-4V8','M16 9h3a3 3 0 0 1 0 6h-3','M7 3v2','M12 3v2'],
  info:['M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0','M12 11v6','M12 7h.01'],
  warning:['m12 3 10 18H2L12 3','M12 9v5','M12 17h.01'],
  logout:['M9 3H4v18h5','M9 12h12','m17 8 4 4-4 4'],
  edit:['m14 4 6 6','m4 14 12-12 6 6-12 12H4v-6'],
  refresh:['M20 7v5h-5','M4 17v-5h5','M5 8a8 8 0 0 1 14-3l1 7','M19 16a8 8 0 0 1-14 3l-1-7'],
  shield:['m12 3 8 3v6c0 5-8 9-8 9S4 17 4 12V6l8-3','m8 12 3 3 5-6'],
  phone:['M7 3H3c0 10 8 18 18 18v-4l-5-2-2 2a15 15 0 0 1-7-7l2-2-2-5'],
  pause:['M8 5v14','M16 5v14'],
  play:['m8 4 12 8-12 8V4'],
  coins:['M3 6a9 3 0 1 0 18 0 9 3 0 1 0-18 0','M3 6v5c0 1.7 4 3 9 3s9-1.3 9-3V6','M3 11v5c0 1.7 4 3 9 3s9-1.3 9-3v-5'],
  list:['M9 6h12','M9 12h12','M9 18h12','M3 6h.01','M3 12h.01','M3 18h.01']
};
function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg','svg');
  svg.setAttribute('viewBox','0 0 24 24'); svg.setAttribute('aria-hidden','true');
  for (const d of paths[name] || paths.info) {
    const p = document.createElementNS(svg.namespaceURI,'path'); p.setAttribute('d',d); svg.append(p);
  }
  return svg;
}
function el(tag, attrs, ...children) {
  const n = document.createElement(tag);
  for (const [k,v] of Object.entries(attrs || {})) {
    if (v === null || v === undefined || v === false) continue;
    if (k === 'class') n.className = v;
    else if (k.startsWith('on')) n.addEventListener(k.slice(2).toLowerCase(),v);
    else if (k === 'text') n.textContent = v;
    else if (['value','checked','disabled','selected','required','readOnly','multiple'].includes(k)) n[k] = v;
    else n.setAttribute(k, v === true ? '' : v);
  }
  for (const child of children.flat(Infinity)) {
    if (child === null || child === undefined || child === false) continue;
    n.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return n;
}
function toast(message,error=false) {
  const n=el('div',{class:'toast'+(error?' error':'')},icon(error?'warning':'check'),el('span',{},message));
  notices.append(n); setTimeout(()=>n.remove(),error?8000:4500);
}
async function api(path, method='GET', payload) {
  const response = await fetch(path,{method,credentials:'same-origin',cache:'no-store',headers:{
    Accept:'application/json',...(method !== 'GET'?{'Content-Type':'application/json','X-Requested-With':'XMLHttpRequest'}:{})
  },body:payload===undefined?undefined:JSON.stringify(payload)});
  let data;
  try { data=await response.json(); } catch { data={}; }
  if (!response.ok) {
    if(response.status===401 && path!=='/api/login') { state.user=null; closeModal(); renderLogin('Oturumun sona erdi. Yeniden giriş yapabilirsin.'); }
    const detail=Array.isArray(data.detail)?data.detail.map(v=>v.msg || 'Alanı kontrol edin').join(' · '):data.detail;
    const error=new Error(typeof detail==='string'?detail:'İşlem tamamlanamadı. Bağlantını kontrol edip yeniden dene.');
    error.status=response.status;throw error;
  }
  return data;
}
async function action(btn, fn) {
  if(btn.disabled)return;
  btn.disabled=true; btn.setAttribute('aria-busy','true');
  try { await fn(); } catch(e) { toast(e.message || 'İşlem tamamlanamadı.',true); }
  finally { btn.disabled=false; btn.removeAttribute('aria-busy'); }
}
function button(text, fn, style='', symbol) {
  const b=el('button',{type:'button',class:'button '+style},symbol?icon(symbol):null,text);
  b.addEventListener('click',()=>action(b,fn)); return b;
}
function iconButton(name,label,fn) {
  const b=el('button',{type:'button',class:'icon-button','aria-label':label,title:label},icon(name));
  b.addEventListener('click',()=>action(b,fn)); return b;
}
function badge(status, custom) {
  const spec=STATUS[status] || [String(status||'Taslak'),'neutral'];
  const key=['draft','submitted','rejected','approved','imported','cancelled'].includes(status)?status:null;
  return el('span',{class:'status '+spec[1]},custom || (key?st(key):spec[0]));
}
function notice(text,kind='') { return el('div',{class:'notice '+kind},icon(kind==='danger'||kind==='amber'?'warning':'info'),el('span',{},text)); }
function empty(title,description,symbol='list') {
  return el('div',{class:'empty'},el('span',{class:'empty-icon'},icon(symbol)),el('h3',{},title),el('p',{},description));
}
function heading(title,subtitle,symbol,actionNode) {
  return el('div',{class:'card-heading'},el('div',{},el('div',{class:'card-title'},symbol?icon(symbol):null,el('h2',{},title)),subtitle?el('p',{class:'card-subtitle'},subtitle):null),actionNode);
}
function field(label,name,type,value='',opts={}) {
  const id='field-'+(++fieldNumber);
  const attrs={id,name,type,value,required:opts.required,...opts.attrs};
  let input;
  if(type==='select') input=el('select',{...attrs,type:null},(opts.options||[]).map(o=>el('option',{value:o.value,selected:String(o.value)===String(value),disabled:o.disabled},o.label)));
  else if(type==='textarea') input=el('textarea',{...attrs,type:null,rows:3},value);
  else input=el('input',attrs);
  const wrap=el('div',{class:'field '+(opts.wide?'wide':'')},el('label',{for:id},label),input,opts.hint?el('span',{class:'hint'},opts.hint):null);
  return {wrap,input};
}
function checkbox(label,checked,description='') {
  const input=el('input',{type:'checkbox',checked});
  const wrap=el('label',{class:'checkbox-row'},input,el('div',{},el('span',{},label),description?el('p',{class:'muted'},description):null));
  return {input,wrap};
}
function projectOptions(existing=null,customer=null) {
  const available=sortedProjects(state.projects.filter(p=>customer===null||staffCustomerKey(p)===customer));
  const items=available.map(p=>({value:p.id,label:staffProjectTitle(p),p}));
  // Distinguish genuinely identical labels without exposing codes in ordinary choices.
  const counts=new Map();
  for(const item of items){const key=item.label.toLocaleLowerCase();counts.set(key,(counts.get(key)||0)+1);}
  const options=items.map(({value,label,p})=>({value,label:counts.get(label.toLocaleLowerCase())>1?[label,p.code!==p.customerName?p.code:''].filter(Boolean).join(' · '):label}));
  if(existing?.projectId&&!options.some(o=>o.value===existing.projectId)){
    options.push({value:existing.projectId,label:staffProjectTitle(existing)+' · '+st('historicalProject')});
  }
  return [{value:'',label:st('chooseProject')},...options];
}
function findProject(id) { return state.projects.find(p=>p.id===id); }
function ownReceipts() { return state.receipts.filter(r=>r.workerId===state.user.id); }
function ownDayReceipts(day=null) {
  return ownReceipts().filter(r=>!day||r.receiptDate===day||(!r.receiptDate&&r.createdAt?.slice(0,10)===day))
    .sort((a,b)=>(b.createdAt||'').localeCompare(a.createdAt||''));
}

function showModal(title,build,large=false,subtitle='') {
  closeModal();
  const active=document.activeElement;
  const staff=app.classList.contains('staff-layout');
  const body=el('div',{class:'modal-body'});
  const backdrop=el('div',{class:staff?'modal-backdrop staff-modal-backdrop':'modal-backdrop'});
  const id='dialog-'+(++fieldNumber);
  const heading=el('h2',{id},title);
  const modal=el('section',{class:'modal'+(large?' large':''),role:'dialog','aria-modal':'true','aria-labelledby':id,tabindex:'-1'},
    el('div',{class:'modal-head'},subtitle?el('div',{class:'modal-heading'},heading,el('p',{},subtitle)):heading,
      iconButton('close',st('close'),()=>closeModal())),body);
  backdrop.append(modal); modalRoot.append(backdrop); document.body.style.overflow='hidden';app.inert=true;
  const keyHandler=e=>{
    if(e.key==='Escape'){e.preventDefault();closeModal();}
    if(e.key==='Tab') {
      const nodes=[...modal.querySelectorAll('button:not(:disabled),input:not(:disabled),select:not(:disabled),textarea:not(:disabled),a[href],summary')];
      if(!nodes.length){e.preventDefault();modal.focus();return;}
      const first=nodes[0],last=nodes[nodes.length-1];
      if(e.shiftKey && (document.activeElement===first||document.activeElement===modal)){e.preventDefault();last.focus();}
      else if(!e.shiftKey && document.activeElement===last){e.preventDefault();first.focus();}
    }
  };
  document.addEventListener('keydown',keyHandler);
  backdrop.addEventListener('click',e=>{if(e.target===backdrop)closeModal();});
  closeCurrentModal=()=>{document.removeEventListener('keydown',keyHandler);backdrop.remove();document.body.style.overflow='';app.inert=false;if(active?.isConnected)active.focus();};
  build(body,modal);
  if(staff){
    const actions=body.querySelector(':scope > .modal-actions, :scope > form > .modal-actions');
    if(actions){
      const form=actions.closest('form');
      if(form){
        form.id=id+'-form';
        for(const submit of actions.querySelectorAll('button[type="submit"]'))submit.setAttribute('form',form.id);
      }
      actions.classList.add('staff-sheet-footer');
      modal.append(actions);
    }
    modal.focus({preventScroll:true});
  }
  else setTimeout(()=>{if(modal.isConnected)(modal.querySelector('input,select,textarea')||modal).focus({preventScroll:true});},30);
}
function closeModal(){if(closeCurrentModal){const fn=closeCurrentModal;closeCurrentModal=null;fn();}}
function formError(target,error) {
  target.replaceChildren(notice(error.message || String(error),'danger')); target.setAttribute('role','alert');
  if(target.closest('.staff-modal-backdrop'))target.scrollIntoView({block:'nearest'});
}

function renderLogin(error='') {
  app.classList.remove('staff-layout');
  const user=field('Kullanıcı adı','username','text','',{required:true,attrs:{autocomplete:'username',autocapitalize:'none',spellcheck:'false'}});
  const password=field('Şifre','password','password','',{required:true,attrs:{autocomplete:'current-password'}});
  const err=el('div',{class:'field-error',role:'alert'},error);
  const submit=el('button',{class:'button primary full',type:'submit'},icon('shield'),'Giriş yap');
  const form=el('form',{},user.wrap,password.wrap,err,submit);
  form.addEventListener('submit',async e=>{
    e.preventDefault();if(!form.reportValidity()||submit.disabled)return;submit.disabled=true;
    try { await api('/api/login','POST',{username:user.input.value.trim(),password:password.input.value});password.input.value='';await boot(); }
    catch(e){err.textContent=e.message;}finally{submit.disabled=false;}
  });
  app.replaceChildren(el('div',{class:'login-screen'},
    el('section',{class:'login-brand'},el('img',{src:'/adm-logo.png',alt:'ADM TECHNICS',class:'login-logo'}),
      el('div',{class:'eyebrow'},'EKİP ÇALIŞMA ALANI'),el('h1',{},'İşine odaklan. Saatin kayıtlı olsun.'),
      el('p',{},'Projen, çalışma saatin ve fişlerin. Gününü birkaç dokunuşla tamamla.'),
      el('div',{class:'login-feature'},icon('clock'),'Saatini istediğin anda bildir'),
      el('div',{class:'login-feature'},icon('camera'),'Fişini fotoğrafla ekle'),
      el('div',{class:'login-feature'},icon('check'),'Kayıtlarının durumunu takip et')),
    el('main',{id:'main',class:'login-main',tabindex:'-1'},el('div',{class:'login-card'},el('h2',{},'Çalışma alanına giriş'),
      el('p',{},'Sana verilen kullanıcı adı ve şifreyi kullan.'),form,
      el('div',{class:'login-help'},'Hesabın yoksa veya şifreni unuttuysan ADM TECHNICS yöneticinle iletişime geç.'),legalLinks()))));
}

async function boot() {
  try {
    const data=await api('/api/me');state.user=data.user;state.settings=data.settings||{};
    state.page=state.settings.timewaxAvailable===true?'timewax':'calendar';state.timewaxDate=todayISO();
    await refresh(false);render();
  } catch(e) { if(!state.user)renderLogin();else toast(e.message,true); }
}
async function refresh(renderAfter=true) {
  const revision=++refreshNumber;
  // Fetch only the displayed month plus its boundary weeks; immutable history can grow over time.
  const from=mondayOf(state.date.slice(0,7)+'-01'),to=addDays(mondayOf(addDays(staffMonthShift(state.date,1),-1)),6);
  const calls=[
    api('/api/projects'),api('/api/entries'),api('/api/worker-report'),api('/api/day-status?date='+encodeURIComponent(state.date)),
    api('/api/calendar?start='+state.date.slice(0,4)+'-01-01&end='+state.date.slice(0,4)+'-12-31'),
    api('/api/signatures?from='+from+'&to='+to),
    api('/api/receipts'),api('/api/period-signatures?from='+from+'&to='+to),api('/api/me'),
    api('/api/correction-requests').catch(e=>{if(e.status===404)return {requests:[]};throw e;})
  ];
  const values=await Promise.all(calls); if(revision!==refreshNumber)return;
  state.projects=values[0].projects||[];state.entries=values[1].entries||[];state.report=values[2]||{rateCents:null,records:[]};state.day=values[3];state.calendar=values[4]||{leaves:[],absences:[]};state.signatures=values[5]?.signatures||[];state.receipts=values[6]?.receipts||[];state.periodSignatures=values[7]?.signatures||[];
  if(values[8]?.user?.id===state.user?.id)state.settings=values[8].settings||{};
  state.staffCorrections=values[9].requests||[];
  if(state.page==='timewax'){closeModal();if(state.settings.timewaxAvailable!==true)state.page='calendar';}
  if(renderAfter)render();
}
function render() {
  if(!state.user){renderLogin();return;}
  const user=state.user;
  const previous=app.querySelector('.staff-page');
  const scroll=previous?.dataset.page===state.page?previous.scrollTop:0;
  document.documentElement.lang=staffLocale();
  const header=el('header',{class:'app-header'},el('div',{class:'header-inner'},
    el('div',{class:'brand'},el('img',{src:'/adm-logo.png',alt:'ADM TECHNICS'}),el('span',{class:'brand-divider'}),el('div',{},el('p',{class:'brand-title'},st('team')),el('p',{class:'brand-note'},st('workspace')))),
    el('div',{class:'header-actions'},
      el('button',{class:'profile-button',type:'button','aria-label':st('profile'),onClick:profileDialog},el('span',{class:'avatar'},initials(user.name)),el('span',{class:'profile-name'},user.name)),
      iconButton('refresh',st('refresh'),()=>refresh()),
      iconButton('logout',st('logout'),async()=>{await api('/api/logout','POST',{});state.user=null;closeModal();renderLogin();}))));
  const main=el('main',{id:'main',class:'page-shell staff-page','data-page':state.page,tabindex:'-1'});
  if(state.page==='hours')state.page='calendar';
  const pages={calendar:staffCalendar,weekly:staffWeekly,monthly:staffMonthly,timewax:staffTimewax};
  if(state.page==='receipts'){
    main.append(button(st('calendar'),()=>{state.page='calendar';render();},'small','back'));
    renderReceipts(main);
  }else (pages[state.page]||staffCalendar)(main);
  const tabs=[['calendar',st('calendar'),'calendar'],['weekly',st('weekly'),'list'],['monthly',st('monthly'),'calendar']];
  if(state.settings.timewaxAvailable===true)tabs.unshift(['timewax','Timewax','calendar']);
  const nav=el('nav',{class:'bottom-nav','aria-label':st('mainMenu')},el('div',{class:'nav-inner'+(tabs.length===4?' timewax-nav':'')},tabs.map(([id,label,symbol])=>{
    const active=state.page===id||(state.page==='receipts'&&id==='calendar');
    return el('button',{type:'button',class:'nav-item'+(active?' active':''),'data-tab':id,'aria-current':active?'page':null,onClick:()=>{state.page=id;render();app.querySelector('.staff-page').scrollTop=0;}},
      icon(symbol),el('span',{},label));
  })));
  app.classList.add('staff-layout');
  app.replaceChildren(header,main,nav);
  main.scrollTop=scroll;
}
function pageHeading(title,subtitle,actionNode) {
  return el('div',{class:'page-heading'},el('div',{},el('p',{class:'eyebrow'},'ADM TECHNICS'),el('h1',{},title),subtitle?el('p',{},subtitle):null),actionNode);
}
function entryDialog(entry=null,date=state.date,admin=false,returnToDay=false) {
  if(!state.projects.length&&!entry?.projectId){toast(st('noProject'),true);return;}
  showModal(entry?(entry.end?st('editWork'):st('finishWork')):st('newWork'),(body)=>{
    const form=el('form',{}),grid=el('div',{class:returnToDay?'form-grid staff-work-form':'form-grid'}),error=el('div',{class:'modal-form-error'});
    const clientId=entry?.clientId||newClientId();
    const workDate=field(st('workDay'),'workDate','date',entry?.workDate||date,{required:true,wide:true,attrs:{max:todayISO()}});
    // A previous site is not today's assignment. Require an explicit project choice for new work.
    const defaultProject=entry?.projectId || '';
    const existingProject=findProject(defaultProject);
    const oldCustomer=existingProject?staffCustomerKey(existingProject):(entry?.projectCustomerName||entry?.customerName||'');
    const customerOptions=[...new Set(state.projects.map(staffCustomerKey))].sort((a,b)=>a.localeCompare(b,staffLocale()));
    if(oldCustomer&&!customerOptions.includes(oldCustomer))customerOptions.push(oldCustomer);
    const customer=field(st('customerChoice'),'customer','select',oldCustomer,{required:true,wide:true,options:[{value:'',label:st('chooseCustomer')},...customerOptions.map(value=>({value,label:value===STAFF_UNLINKED_CUSTOMER?st('unlinkedCustomer'):value}))]});
    const project=field(st('project'),'projectId','select',defaultProject,{required:true,wide:true,options:oldCustomer?projectOptions(entry,oldCustomer):[{value:'',label:st('chooseCustomerFirst')}]});
    project.input.value=defaultProject;
    project.input.disabled=!oldCustomer;
    customer.input.addEventListener('change',()=>{
      const key=customer.input.value;
      project.input.replaceChildren(...(key?projectOptions(null,key):[{value:'',label:st('chooseCustomerFirst')}]).map(o=>el('option',{value:o.value},o.label)));
      project.input.value='';project.input.disabled=!key;updatePolicy();
    });
    const policyHint=el('div',{class:'staff-project-policy wide','aria-live':'polite'});
    const updatePolicy=()=>{
      const selected=findProject(project.input.value);
      const old=entry&&entry.projectId===project.input.value?entry:null;
      const p=selected||old;
      policyHint.replaceChildren();
      if(!p)return;
      const customer=p.customerName||p.projectCustomerName;
      if(customer)policyHint.append(el('div',{class:'staff-customer-label'},customer));
      const required=p.signatureRequired;
      policyHint.append(notice(st(required===true?'signatureRequired':required===false?'signatureOptional':'signatureUnknown'),required===true?'amber':''));
    };
    project.input.addEventListener('change',updatePolicy);updatePolicy();
    // Personal defaults apply to new drafts only.
    const d=state.settings?.workDefaults,begin=minutes(d?.start),finish=minutes(d?.end);
    const validDefaults=d&&typeof d.start==='string'&&typeof d.end==='string'&&begin!==null&&finish!==null&&
      Number.isInteger(d.breakMinutes)&&d.breakMinutes>=0&&d.breakMinutes<=720&&finish>begin+d.breakMinutes;
    const defaults=validDefaults?d:{start:'07:00',end:'15:45',breakMinutes:45};
    const start=field(st('start'),'start','time',entry?.start||defaults.start,{required:true,attrs:{step:60}});
    const end=field(st('end'),'end','time',entry?entry.end||'':defaults.end,{attrs:{step:60}});
    const previousBreak=Number(entry?entry.breakMinutes??45:defaults.breakMinutes);
    const breakChoices=[...new Set([...Array.from({length:145},(_,i)=>i*5),previousBreak])].filter(v=>Number.isInteger(v)&&v>=0&&v<=720).sort((a,b)=>a-b);
    const breakLabel=new Intl.NumberFormat(staffLocale(),{style:'unit',unit:'minute',unitDisplay:'long'});
    const pause=field(st('break'),'breakMinutes','select',previousBreak,{required:true,options:breakChoices.map(value=>({value,label:breakLabel.format(value)}))});
    const total=el('strong',{},'—');
    const totalBox=el('div',{class:'computed-total','aria-live':'polite'},total);
    const totalWrap=el('div',{class:'field'},el('span',{class:'field-label'},st('netWork')),totalBox);
    const note=field(st('optionalNote'),'note','textarea',entry?.note||'',{wide:true,attrs:{maxlength:1000,placeholder:st('workNote')}});
    const estimated=el('strong',{},'—');
    const estimateWrap=el('div',{class:'field wide'},el('span',{class:'field-label'},st('earnings')),el('div',{class:'computed-total'},estimated));
    const calculate=()=>{
      const a=minutes(start.input.value),b=minutes(end.input.value),net=a!==null&&b!==null?b-a-Number(pause.input.value):null;
      total.textContent=net!==null&&net>0?duration(net):st('open');
      const rate=state.report?.rateCents;
      estimated.textContent=net!==null&&net>0&&Number.isFinite(rate)?money(Math.round(net*rate/60)/100):'—';
    };
    [start.input,end.input,pause.input].forEach(n=>{n.addEventListener('input',calculate);n.addEventListener('change',calculate);});calculate();
    if(!returnToDay)grid.append(workDate.wrap);
    grid.append(customer.wrap,project.wrap,policyHint,start.wrap,end.wrap,pause.wrap,totalWrap,estimateWrap,note.wrap);
    form.append(grid);
    if(entry?.receiptIds?.length) form.append(el('p',{class:'inline-meta'},entry.receiptIds.length+' bağlı fiş korunacak.'));
    const save=el('button',{class:'button',type:'submit','data-action':'draft'},icon('clock'),entry?.end?st('saveDraft'):st('saveStart'));
    const submit=el('button',{class:'button primary',type:'submit','data-action':'submitted'},icon('check'),admin?st('save'):st('send'));
    // New/open shifts have an explicit start-only action; the visible suggested end is never persisted by it.
    if(!entry?.end)save.dataset.action='start-only';
    const actions=el('div',{class:'modal-actions'},
      returnToDay?button(st('cancel'),()=>staffDayDialog(date,staffDayHolidays(date)),'','back'):null,
      admin?null:save,submit);
    form.append(error,actions);
    form.addEventListener('submit',async evt=>{
      evt.preventDefault();if(!form.reportValidity()||!customer.input.value||!project.input.value)return;
      const startOnly=!admin&&evt.submitter?.dataset.action==='start-only';
      const status=admin?'submitted':startOnly?'draft':(evt.submitter?.dataset.action||'submitted');
      const a=minutes(start.input.value),b=startOnly?null:minutes(end.input.value),breakMinutes=Number(pause.input.value);
      if(status==='submitted'&&b===null){formError(error,st('missingEnd'));end.input.focus();return;}
      if(b!==null&&(a===null||b<=a||breakMinutes>=b-a)){formError(error,st('badWork'));return;}
      const payload={clientId,workDate:returnToDay?date:workDate.input.value,projectId:project.input.value,start:start.input.value,end:startOnly?null:end.input.value||null,breakMinutes,note:note.input.value.trim(),receiptIds:entry?.receiptIds||[],status};
      if(entry)payload.revision=entry.revision;
      save.disabled=true;submit.disabled=true;
      try {
        await api('/api/entries'+(entry?'/'+encodeURIComponent(entry.id):''),entry?'PUT':'POST',payload);
        closeModal();if(returnToDay)state.date=payload.workDate;await refresh();toast(status==='submitted'?st('workSent'):st('workSaved'));
        if(returnToDay)staffDayDialog(payload.workDate,staffDayHolidays(payload.workDate));
      } catch(e){formError(error,e);}finally{save.disabled=false;submit.disabled=false;}
    });body.append(form);
  },false,returnToDay?staffSheetDate(date):'');
}
function stat(label,value) { return el('div',{class:'stat'},el('p',{},label),el('strong',{},value)); }

function renderReceipts(main,day=null) {
  main.append(pageHeading(st('receipts'),st('receiptIntro')));
  if(state.settings.ocrAvailable===false)main.append(el('div',{class:'mb-20'},notice(st('receiptNoOcr'),'amber')));
  main.append(el('section',{class:'card'},el('div',{class:'upload-area'},el('div',{class:'upload-icon'},icon('camera')),
    el('div',{},el('h2',{},st('receipts')),el('p',{},st('receiptHint')))),
    el('div',{class:'upload-actions button-row'},button(st('cameraPhoto'),()=>chooseReceipt(true,day),'primary','camera'),button(st('choosePhoto'),()=>chooseReceipt(false,day),'','photo'))));
  const receipts=ownDayReceipts(day);
  main.append(el('div',{class:'stats-strip'},stat(st('receiptTotal'),money(receipts.filter(r=>['approved','imported'].includes(r.status)&&r.confirmed&&Number.isFinite(r.amount)).reduce((n,r)=>n+r.amount,0)))));
  main.append(el('div',{class:'section-label'},st('receipts'),el('small',{},receipts.length)));
  if(!receipts.length){main.append(el('section',{class:'card'},empty(st('receiptEmpty'),st('receiptHint'),'receipt')));return;}
  main.append(el('div',{class:'receipt-grid'},receipts.map(r=>receiptTile(r,false,day))));
}
function receiptTile(r,admin=false,day=null) {
  const image=el('img',{src:'/api/receipts/'+encodeURIComponent(r.id)+'/image',alt:'Fiş fotoğrafı',loading:'lazy'});
  const imageButton=el('button',{type:'button',class:'receipt-image-button','aria-label':st('view'),onClick:()=>receiptDialog(r,admin,day)},image);
  const p=findProject(r.projectId);
  const card=el('article',{class:'receipt-tile'},imageButton,el('div',{class:'receipt-tile-body'},el('strong',{},money(r.amount)),
    el('p',{},r.receiptDate?staffDate(r.receiptDate,{day:'numeric',month:'long'}):st('date')),
    r.bankTransaction?el('p',{},r.bankPending?'Banka işlemi · görüntüde beklemede':'Banka işlem görüntüsü'):null,
    admin?el('p',{},r.workerName||state.users.find(u=>u.id===r.workerId)?.name||'Çalışan'):null,
    el('p',{},staffProjectTitle(p||r)),
    badge(r.status || (r.confirmed?'submitted':'draft')),
    button(['approved','imported','cancelled'].includes(r.status)?st('view'):st('checkReceipt'),()=>receiptDialog(r,admin,day),'small', 'receipt')));
  return card;
}
function chooseReceipt(camera=false,day=null) {
  const input=el('input',{type:'file',accept:'image/jpeg,image/png,image/webp',class:'file-input',capture:camera?'environment':null});
  document.body.append(input);
  input.addEventListener('change',async()=>{
    const file=input.files?.[0];input.remove();if(!file)return;
    if(file.size>8*1024*1024){toast('Fotoğraf 8 MB’dan küçük olmalı. Daha küçük bir fotoğraf seç.',true);return;}
    if(!['image/jpeg','image/png','image/webp'].includes(file.type)){toast('JPG, PNG veya WebP biçiminde fotoğraf seç.',true);return;}
    showModal(st('receiptReading'),body=>body.append(el('div',{class:'empty'},el('span',{class:'spinner'}),el('h3',{},st('amountDate')),el('p',{},st('readingHint')))));
    try {
      const base64=await new Promise((resolve,reject)=>{const reader=new FileReader();reader.onload=()=>resolve(String(reader.result).split(',')[1]);reader.onerror=()=>reject(new Error('Fotoğraf okunamadı.'));reader.readAsDataURL(file);});
      const data=await api('/api/receipts','POST',{imageBase64:base64,mimeType:file.type,fileName:file.name});
      await refresh();receiptDialog(data.receipt,false,day,true);
    }catch(e){closeModal();toast(e.message,true);}
  },{once:true});
  input.addEventListener('cancel',()=>input.remove(),{once:true});input.click();
}
function receiptDialog(receipt,admin=false,day=null,newlyUploaded=false) {
  const locked=['approved','imported','cancelled'].includes(receipt.status);
  const dayEditor=Boolean(day&&!admin);
  const title=st(locked?'receiptDetail':dayEditor?(newlyUploaded?'addReceipt':'editReceipt'):'checkReceipt');
  showModal(title,body=>{
    const photo=el('img',{class:'receipt-preview',src:'/api/receipts/'+encodeURIComponent(receipt.id)+'/image',alt:st('receiptDetail'),
      loading:dayEditor?'lazy':null});
    if(!dayEditor)body.append(photo);
    const hasProposal=Number.isFinite(receipt.amount)&&receipt.amount>0&&Boolean(receipt.receiptDate);
    if(!locked&&!receipt.confirmed)body.append(notice(hasProposal?st('receiptOcrHint'):st('receiptNoOcr'),hasProposal?'':'amber'));
    for(const warning of (receipt.warnings||[]))body.append(notice(warning,'amber'));
    const form=el('form',{}),grid=el('div',{class:'form-grid'}),error=el('div',{class:'modal-form-error'});
    const amount=field(st('amount'),'amount','text',receipt.amount===null||receipt.amount===undefined?'':String(receipt.amount).replace('.',','),{required:true,attrs:{inputmode:'decimal',placeholder:'Örn. 42,80',disabled:locked}});
    const date=field(st('date'),'receiptDate','date',receipt.receiptDate||(newlyUploaded?day:'')||'',{required:true,attrs:{disabled:locked}});
    const project=field(st('project'),'projectId','select',receipt.projectId||'',{required:true,wide:true,options:projectOptions(receipt),attrs:{disabled:locked}});
    const category=field(st('category'),'category','select',receipt.category||'Malzeme',{required:true,wide:true,options:['Malzeme','Parking','Eten','Hotel','Diğer'].map(v=>({value:v,label:st(({Malzeme:'material',Parking:'parking',Eten:'food',Hotel:'hotel','Diğer':'other'})[v])})),attrs:{disabled:locked}});
    if(receipt.category&&!['Malzeme','Parking','Eten','Hotel','Diğer'].includes(receipt.category)){category.input.append(el('option',{value:receipt.category,selected:true},receipt.category));}
    if(dayEditor){
      category.wrap.classList.remove('wide');
      date.wrap.classList.add('wide');
      grid.append(project.wrap,amount.wrap,category.wrap,date.wrap);
    }else grid.append(amount.wrap,date.wrap,project.wrap,category.wrap);
    form.append(grid);
    if(dayEditor)form.append(el('details',{class:'receipt-photo-disclosure'},
      el('summary',{class:'button'},icon('photo'),st('receiptPhoto')),photo));
    if(receipt.ocrText)form.append(el('details',{},el('summary',{},st('photoText')),el('pre',{class:'ocr-text'},receipt.ocrText)));
    if(!locked){
      const submit=el('button',{class:'button primary',type:'submit'},icon('check'),admin?st('confirm'):st('confirmSend'));
      const returnToReceipts=()=>day?staffDayReceipts(day):closeModal();
      form.append(error,el('div',{class:'modal-actions'},button(st('later'),returnToReceipts),submit,
        !admin&&receipt.status==='draft'&&!receipt.confirmed?button(st('delete'),()=>staffConfirmRemoval(day,st('delete'),
          '/api/receipts/'+encodeURIComponent(receipt.id),receipt.revision,returnToReceipts),'danger','close'):null));
      form.addEventListener('submit',async evt=>{
        evt.preventDefault();if(!form.reportValidity())return;
        const value=parseAmount(amount.input.value);
        if(value===null){formError(error,st('noAmount'));return;}
        submit.disabled=true;
        try {
          const updated=await api('/api/receipts/'+encodeURIComponent(receipt.id),'PUT',{revision:receipt.revision,amount:value,receiptDate:date.input.value,projectId:project.input.value,category:category.input.value});
          if(admin)await api('/api/admin/receipts/'+encodeURIComponent(receipt.id)+'/approve','POST',{revision:updated.receipt.revision});
          closeModal();await refresh();if(day)staffDayReceipts(day);
          toast(admin?'Fiş onaylandı. Werkbon aktarımı bekleniyor.':st('uploaded'));
        }catch(e){
          if(e.status===409){closeModal();await refresh();toast(e.message,true);}
          else formError(error,e);
        }finally{submit.disabled=false;}
      });
    } else {
      if(!admin)staffCorrectionControls(form,'receipt',receipt,()=>receiptDialog(receipt,false,day),()=>day?staffDayReceipts(day):closeModal());
      form.append(el('div',{class:'modal-actions'},button(st('close'),()=>day?staffDayReceipts(day):closeModal(),'primary')));
    }
    body.append(form);
  },false,dayEditor?staffSheetDate(day):'');
}

function legalLinks() {
  const language=staffLocale();
  const labels=({tr:['Gizlilik politikası','Veri silme'],nl:['Privacyverklaring','Gegevens verwijderen'],ro:['Politică de confidențialitate','Ștergerea datelor'],en:['Privacy policy','Data deletion'],fr:['Politique de confidentialité','Suppression des données'],de:['Datenschutz','Datenlöschung'],bg:['Политика за поверителност','Изтриване на данни']})[language] || ['Privacy policy','Data deletion'];
  const anchor=['tr','nl','en'].includes(language)?language:'en';
  return el('div',{class:'legal-links'},
    el('a',{href:'/privacy.html#'+anchor,target:'_blank',rel:'noopener'},labels[0]),
    el('a',{href:'/data-deletion.html#'+anchor,target:'_blank',rel:'noopener'},labels[1]));
}
function profileDialog() {
  const staff=state.user.role!=='admin';
  showModal(st(staff?'profile':'lang'),body=>{
    body.append(el('div',{class:'entry-title mb-20'},el('span',{class:'user-avatar'},initials(state.user.name)),
      el('div',{},el('h3',{},state.user.name),el('p',{class:'small muted'},state.user.username))),
      notice(st('accountInfo')));
    const defaults=state.settings.workDefaults;
    const row=(key,label,value)=>el('p',{class:'staff-profile-detail','data-profile-field':key},el('span',{},label),el('strong',{},value));
    const rate=state.report?.rateCents;
    if(staff){
      // The projects endpoint already limits this list to the signed-in employee's current grants.
      const customers=[...new Set(state.projects.map(project=>project.customerName).filter(Boolean))]
        .sort((a,b)=>a.localeCompare(b,staffLocale()));
      body.append(el('section',{class:'card staff-profile-details'},
        row('rate',st('ownHourlyRate'),Number.isFinite(rate)?money(rate/100):'—'),
        row('shift',st('profileDefaultShift'),defaults?.start&&defaults?.end?defaults.start+' – '+defaults.end:'—'),
        row('break',st('break'),Number.isInteger(defaults?.breakMinutes)?duration(defaults.breakMinutes):'—'),
        row('customers',st('profileCustomers'),customers.join(', ')||'—'),
        row('timewax','Timewax',st(state.settings.timewaxAvailable===true?'profileAvailable':'profileUnavailable'))));
    }
    const language=field(st('lang'),'preferredLanguage','select',staffLocale(),{options:Object.entries(STAFF_LANGS).map(([value,label])=>({value,label}))});
    body.append(language.wrap,button(st('switchLanguage'),async()=>{
      const response=await api('/api/profile','PUT',{preferredLanguage:language.input.value});state.user=response.user;closeModal();render();
    },'primary full','check'));
    const consent=checkbox(st('consent'),!!state.user.whatsappOptIn,st('consentHint'));
    body.append(legalLinks(),consent.wrap,button(st('save'),async()=>{
      const result=await api('/api/profile','PUT',{whatsappOptIn:consent.input.checked});state.user=result.user;closeModal();render();
    },'full','check'));

  });
}
window.addEventListener('online',()=>{if(state.user&&!closeCurrentModal)refresh().catch(e=>toast(e.message,true));});
setInterval(()=>{if(state.user&&!document.hidden&&!closeCurrentModal)refresh().catch(()=>{});},60000);
boot();
