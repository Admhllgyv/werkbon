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
function projectForEntry(e) { return findProject(e.projectId) || {name:e.projectName,code:e.projectCode,city:e.projectCity}; }
function ownEntries() { return state.entries.filter(e=>e.workerId===state.user.id); }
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
    const count=id==='admin'?(state.pending.entries?.length||0)+(state.pending.receipts?.length||0):0;
    const active=state.page===id||(state.page==='receipts'&&id==='calendar');
    return el('button',{type:'button',class:'nav-item'+(active?' active':''),'data-tab':id,'aria-current':active?'page':null,onClick:()=>{state.page=id;render();app.querySelector('.staff-page').scrollTop=0;}},
      icon(symbol),el('span',{},label,count?el('b',{class:'nav-count'},count>99?'99+':count):null));
  })));
  app.classList.add('staff-layout');
  app.replaceChildren(header,main,nav);
  main.scrollTop=scroll;
}
function pageHeading(title,subtitle,actionNode) {
  return el('div',{class:'page-heading'},el('div',{},el('p',{class:'eyebrow'},'ADM TECHNICS'),el('h1',{},title),subtitle?el('p',{},subtitle):null),actionNode);
}
async function changeDate(date) {
  state.date=date;state.day=await api('/api/day-status?date='+encodeURIComponent(date));render();
}
function dateNavigation() {
  return el('div',{class:'date-nav'},iconButton('back','Önceki gün',()=>changeDate(addDays(state.date,-1))),
    el('button',{type:'button',class:'text-button day-label',onClick:e=>action(e.currentTarget,()=>changeDate(todayISO()))},state.date===todayISO()?'Bugün':dateLabel(state.date,{day:'numeric',month:'short'})),
    iconButton('chevron','Sonraki gün',()=>changeDate(addDays(state.date,1))));
}
function renderToday(main) {
  const entries=ownEntries().filter(e=>e.workDate===state.date);
  const completed=entries.filter(e=>e.end);const open=entries.filter(e=>!e.end);
  const total=completed.reduce((sum,e)=>sum+workMinutes(e),0);
  main.append(pageHeading(state.date===todayISO()?'Merhaba, '+state.user.name.split(' ')[0]:dateLabel(state.date,{day:'numeric',month:'long'}),dateLabel(state.date),dateNavigation()));
  const hero=el('section',{class:'card hero'},el('div',{class:'hero-top'},el('div',{},el('p',{class:'eyebrow'},'KAYITLI ÇALIŞMA'),el('div',{class:'hero-value'},duration(total))),el('span',{class:'hero-icon'},icon('clock'))),
    el('div',{class:'hero-foot'},el('span',{},el('strong',{},entries.length), ' çalışma kaydı'),el('span',{class:'status outline'},state.day.off?'Çalışılmayan gün':open.length?'Çalışma açık':entries.length?'Gün tamamlandı':'Saatini bildirebilirsin')));
  const left=el('div',{class:'stack'},hero);
  left.append(button('Çalışma ekle',()=>entryDialog(null,state.date),'primary full','plus'));
  const entriesCard=el('section',{class:'card'},heading('Günün çalışmaları',null,'folder'));
  if(entries.length) entries.forEach(e=>entriesCard.append(entryCard(e)));
  else entriesCard.append(empty('Henüz kayıt yok','Projeni ve başlangıç saatini kaydet. İşin bitince aynı kaydı tamamlayabilirsin.','clock'));
  left.append(entriesCard);
  const latest = (state.report.records||[]).filter(r=>r.workDate===state.date);
  const ownMinutes = latest.reduce((sum,r)=>sum+workMinutes(r),0);
  const card=el('section',{class:'card card-pad'},heading('Günlük özetim',null,'clock'));
  card.append(el('div',{class:'stats-strip'},stat('Toplam süre',duration(ownMinutes)),
    stat('Saatlik ücret',state.report.rateCents===null?'Henüz eşitlenmedi':money(state.report.rateCents/100)),
    stat('Tahmini hakediş',latest.every(r=>r.rateCents!==null)?money(latest.reduce((v,r)=>v+workMinutes(r)*r.rateCents/6000,0)):'Ücret bekleniyor')));
  main.append(el('div',{class:'grid grid-main'},left,card));
}
function quickButton(label,symbol,fn) {
  const b=el('button',{type:'button',class:'quick-button'},icon(symbol),label);b.addEventListener('click',()=>action(b,fn));return b;
}
function reminderRow(title,subtitle,symbol,value) {
  return el('div',{class:'reminder-row'},el('span',{class:'reminder-symbol'},icon(symbol)),el('div',{},el('strong',{},title),el('p',{},subtitle)),el('span',{class:'reminder-time'},value));
}
function entryCard(e,admin=false) {
  const p=projectForEntry(e);
  const row=el('article',{class:'entry'},el('div',{class:'entry-head'},el('div',{class:'entry-title'},
    el('span',{class:'entry-icon'},icon('folder')),el('div',{},el('h3',{},p.city?p.city+' · '+p.name:p.name || 'Proje'),
      el('p',{},admin?(e.workerName+' · '+dateLabel(e.workDate,{day:'numeric',month:'short'})):(p.code || 'Çalışma kaydı')))),badge(e.status)));
  row.append(el('div',{class:'entry-time'},el('strong',{},e.start || '—'),'–',el('strong',{},e.end || 'Açık'),el('span',{class:'dot'},'·'),(e.breakMinutes||0)+' dk mola',
    e.end?el('strong',{},duration(workMinutes(e))):null));
  if(e.note)row.append(el('div',{class:'entry-note'},e.note));
  if(e.rejectionReason||e.rejectReason||e.reason)row.append(notice(e.rejectionReason||e.rejectReason||e.reason,'amber'));
  const actions=el('div',{class:'entry-actions'});
  if(admin&&e.status==='submitted') {
    actions.append(button('Düzelt',()=>entryDialog(e,e.workDate,true),'','edit'),button('İade et',()=>rejectDialog(e),'','back'),
      button('Onayla',async()=>{await api('/api/admin/entries/'+encodeURIComponent(e.id)+'/approve','POST',{revision:e.revision});await refresh();toast('Çalışma onaylandı. Werkbon aktarımı bekleniyor.');},'primary','check'));
  } else if(['draft','rejected'].includes(e.status)) actions.append(button(e.end?'Düzenle':'Bitişi gir',()=>entryDialog(e,e.workDate),'soft',e.end?'edit':'check'));
  if(e.receiptIds?.length)actions.prepend(el('span',{class:'small muted push-left'},e.receiptIds.length+' fiş bağlı'));
  if(actions.childNodes.length)row.append(actions);
  return row;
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
function snoozeDialog(phase) {
  showModal(phase==='start'?'Henüz başlamadım':'Çalışmam devam ediyor',body=>{
    body.append(el('p',{class:'muted'},'Ne kadar sonra tekrar hatırlatalım? Bu süre içinde tekrar mesajı gönderilmez.'));
    const actions=el('div',{class:'stack mt-18'});
    for(const n of [30,60,120])actions.append(button(n===30?'30 dakika sonra':(n/60)+' saat sonra',async()=>{
      await api('/api/snooze','POST',{workDate:state.date,phase,minutes:n});closeModal();await refresh();toast('Hatırlatma '+n+' dakika ertelendi.');
    },n===60?'primary':'','clock'));
    body.append(actions);
  });
}

function renderHistory(main) {
  main.append(pageHeading('Saatlerim','APK ile eşitlenen bütün çalışmaların ve site üzerinden gönderdiğin saatlerin.'));
  const start=field('İlk gün','rangeStart','date',state.rangeStart);
  const end=field('Son gün','rangeEnd','date',state.rangeEnd);
  start.input.addEventListener('change',()=>{state.rangeStart=start.input.value;render();});
  end.input.addEventListener('change',()=>{state.rangeEnd=end.input.value;render();});
  main.append(el('div',{class:'filter-row'},start.wrap,end.wrap,
    button('Bu hafta',()=>{state.rangeStart=mondayOf(todayISO());state.rangeEnd=addDays(state.rangeStart,6);render();},'small','calendar'),
    button('Tümü',()=>{state.rangeStart='';state.rangeEnd='';render();},'small','list')));
  const rows=(state.report?.records||[]).filter(e=>
    (!state.rangeStart||e.workDate>=state.rangeStart)&&(!state.rangeEnd||e.workDate<=state.rangeEnd));
  const pending=rows.filter(e=>e.status==='submitted').length;
  const approved=rows.filter(e=>['approved','imported'].includes(e.status)).length;
  main.append(el('div',{class:'stats-strip'},
    stat('Toplam süre',duration(rows.reduce((sum,e)=>sum+workMinutes(e),0))),
    stat('Kontrol bekleyen',pending),stat('Onaylı/İşlenmiş',approved)));
  if(!rows.length){
    main.append(el('section',{class:'card mt-18'},
      empty('Bu aralıkta kayıt yok','Başka bir tarih aralığı seçebilir veya yeni çalışma ekleyebilirsin.','calendar')));
    return;
  }
  for(const date of [...new Set(rows.map(e=>e.workDate))].sort().reverse()){
    const items=rows.filter(e=>e.workDate===date).sort((a,b)=>a.start.localeCompare(b.start));
    main.append(el('div',{class:'section-label'},dateLabel(date),
      el('small',{},duration(items.reduce((sum,e)=>sum+workMinutes(e),0)))));
    const box=el('section',{class:'card'});
    for(const entry of items){
      const item=el('article',{class:'entry'});
      item.append(el('div',{class:'entry-head'},el('div',{class:'entry-title'},
        el('span',{class:'entry-icon'},icon('folder')),
        el('div',{},el('h3',{},(entry.projectCity||entry.projectName)+' · '+entry.projectName),
          el('p',{},entry.projectCode+' · '+entry.start+'–'+entry.end+
            ' · '+entry.breakMinutes+' dk mola'))),badge(entry.status)));
      item.append(el('div',{class:'entry-actions'},
        el('strong',{},duration(workMinutes(entry)))));
      box.append(item);
    }
    main.append(box);
  }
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

function renderAdmin(main) {
  if(state.user.role!=='admin'){state.page='today';renderToday(main);return;}
  main.append(pageHeading('Ekip yönetimi','Gelen kayıtları kontrol et, onayladıklarını Werkbon’a aktar.'));
  main.append(el('div',{class:'segmented','aria-label':'Yönetim bölümleri'},[['pending','Onaylar'],['users','Ekip'],['projects','Projeler'],['reminders','Hatırlatma']].map(([id,label])=>
    el('button',{type:'button',class:state.adminView===id?'active':'','aria-pressed':state.adminView===id,onClick:()=>{state.adminView=id;render();}},label))));
  if(state.adminView==='pending')renderApprovals(main);
  if(state.adminView==='users')renderUsers(main);
  if(state.adminView==='projects')renderProjects(main);
  if(state.adminView==='reminders')renderReminders(main);
}
function renderApprovals(main) {
  const entries=state.pending.entries||[],receipts=state.pending.receipts||[];
  main.append(el('div',{class:'section-label'},'Çalışma saatleri',el('small',{},entries.length+' kayıt')));
  main.append(el('section',{class:'card'},entries.length?entries.map(e=>entryCard(e,true)):empty('Saat kayıtları kontrol edildi','Yeni gönderilen çalışmalar burada görünecek.','check')));
  main.append(el('div',{class:'section-label'},'Fişler ve masraflar',el('small',{},receipts.length+' belge')));
  main.append(receipts.length?el('div',{class:'receipt-grid'},receipts.map(r=>receiptTile(r,true))):el('section',{class:'card'},empty('Bekleyen fiş yok','Çalışanlar fiş bilgilerini doğruladığında burada görünecek.','receipt')));
}
function rejectDialog(entry) {
  showModal('Düzeltme iste',body=>{
    const reason=field('Çalışan neyi düzeltmeli?','reason','textarea','',{required:true,attrs:{maxlength:500,placeholder:'Örneğin: Bitiş saatini kontrol eder misin?'}});
    const error=el('div',{}),submit=el('button',{type:'submit',class:'button primary'},'Düzeltme için geri gönder');
    const form=el('form',{},reason.wrap,error,el('div',{class:'modal-actions'},submit));
    form.addEventListener('submit',async e=>{
      e.preventDefault();if(!form.reportValidity())return;submit.disabled=true;
      try{await api('/api/admin/entries/'+encodeURIComponent(entry.id)+'/reject','POST',{revision:entry.revision,reason:reason.input.value.trim()});closeModal();await refresh();toast('Kayıt açıklamanla birlikte iade edildi.');}
      catch(e){formError(error,e);}finally{submit.disabled=false;}
    });body.append(form);
  });
}
function renderUsers(main) {
  main.append(el('div',{class:'admin-title'},el('h2',{},'Çalışan hesapları'),button('Hesap ekle',()=>userDialog(),'small primary','plus')));
  main.append(el('section',{class:'card'},state.users.map(u=>el('article',{class:'entry'},
    el('div',{class:'entry-head'},el('div',{class:'entry-title'},el('span',{class:'user-avatar'},initials(u.name)),el('div',{},el('h3',{},u.name),el('p',{},u.username+' · '+(u.role==='admin'?'Yönetici ve çalışan':'Çalışan')))),badge(u.active?'approved':'draft',u.active?'Etkin':'Pasif')),
    el('p',{class:'entry-note'},(u.projectIds?.length||0)+' proje · '+(u.workDays||[0,1,2,3,4]).map(d=>DAY_LABELS[d]).join(', ')),
    el('p',{class:'small muted mt-6'},u.whatsappOptIn?'WhatsApp hatırlatmalarını kabul etti':'WhatsApp hatırlatma tercihi kapalı'),
    el('div',{class:'entry-actions'},button('Düzenle',()=>userDialog(u),'','edit'))))));
}
function userDialog(user=null) {
  showModal(user?'Hesabı düzenle':'Yeni çalışan hesabı',(body)=>{
    const form=el('form',{}),grid=el('div',{class:'form-grid'}),error=el('div',{class:'modal-form-error'});
    const name=field('Ad soyad','name','text',user?.name||'',{required:true,wide:true,attrs:{maxlength:100,autocomplete:'off'}});
    const username=field('Kullanıcı adı','username','text',user?.username||'',{required:true,attrs:{minlength:3,maxlength:50,autocomplete:'off',autocapitalize:'none',spellcheck:'false',readOnly:!!user}});
    const role=field('Yetki','role','select',user?.role||'employee',{options:[{value:'employee',label:'Çalışan'},{value:'admin',label:'Yönetici'}]});
    const password=field(user?'Yeni şifre (boşsa değişmez)':'İlk giriş şifresi','password','password','',{required:!user,wide:true,hint:'En az 12 karakter. Şifreyi yalnızca ilgili kişiye ilet.',attrs:{minlength:12,autocomplete:'new-password'}});
    const phone=field('WhatsApp numarası','phone','tel',user?.phone||'',{wide:true,hint:'Ülke koduyla: +32… veya +31…',attrs:{autocomplete:'off',placeholder:'+32'}});
    grid.append(name.wrap,username.wrap,role.wrap,password.wrap,phone.wrap);
    const selectedDays=new Set(user?.workDays||[0,1,2,3,4]);
    const dayInputs=DAY_LABELS.map((label,i)=>{const input=el('input',{type:'checkbox',checked:selectedDays.has(i),value:i});return {input,wrap:el('label',{class:'day-choice'},label,input)};});
    grid.append(el('div',{class:'field wide'},el('span',{class:'field-label'},'Hatırlatma günleri'),el('div',{class:'day-picker'},dayInputs.map(d=>d.wrap))));
    const selected=new Set(user?.projectIds||[]);
    const projects=sortedProjects(state.projects).map(p=>{const box=checkbox(projectLabel(p),selected.has(p.id));return {id:p.id,...box};});
    grid.append(el('div',{class:'field wide'},el('span',{class:'field-label'},'Görebileceği projeler'),
      projects.length?el('div',{class:'project-select-list'},projects.map(x=>x.wrap)):el('p',{class:'hint'},'Henüz proje yok. Projeyi oluşturduktan sonra bu hesaba atayabilirsin.')));
    const active=checkbox('Hesap etkin',user?.active??true,'Pasif hesap giriş yapamaz ve hatırlatma almaz.');
    if(user)grid.append(el('div',{class:'wide'},active.wrap));
    form.append(grid,el('p',{class:'inline-meta'},'WhatsApp hatırlatma iznini çalışan kendi hesabından verir.'),error);
    const submit=el('button',{class:'button primary',type:'submit'},icon('check'),user?'Değişiklikleri kaydet':'Hesabı oluştur');
    form.append(el('div',{class:'modal-actions'},submit));
    form.addEventListener('submit',async e=>{
      e.preventDefault();if(!form.reportValidity())return;
    const payload={name:name.input.value.trim(),role:role.input.value,phone:phone.input.value.trim(),projectIds:projects.filter(p=>p.input.checked).map(p=>p.id),workDays:dayInputs.filter(x=>x.input.checked).map(x=>Number(x.input.value))};
      if(user)payload.active=active.input.checked;else payload.username=username.input.value.trim();
      if(password.input.value)payload.password=password.input.value;
      submit.disabled=true;
      try{await api('/api/admin/users'+(user?'/'+encodeURIComponent(user.id):''),user?'PUT':'POST',payload);password.input.value='';closeModal();await refresh();toast(user?'Hesap güncellendi.':'Çalışan hesabı oluşturuldu.');}
      catch(e){formError(error,e);}finally{submit.disabled=false;}
    });body.append(form);
  },true);
}
function renderProjects(main) {
  main.append(el('div',{class:'admin-title'},el('h2',{},'Projeler'),button('Proje ekle',()=>projectDialog(),'small primary','plus')));
  main.append(el('section',{class:'card'},state.projects.length?sortedProjects(state.projects).map(p=>el('article',{class:'entry'},
    el('div',{class:'entry-head'},el('div',{class:'entry-title'},el('span',{class:'entry-icon'},icon('folder')),el('div',{},el('h3',{},p.city||p.name),el('p',{},p.name+' · '+p.code)))),
    el('div',{class:'entry-actions'},button('Düzenle',()=>projectDialog(p),'','edit')))):empty('İlk projeyi ekle','Şehir, proje adı ve kodu yeterli. Sonra çalışanlara atayabilirsin.','folder')));
}
function projectDialog(project=null) {
  showModal(project?'Projeyi düzenle':'Yeni proje',body=>{
    const city=field('Şehir','city','text',project?.city||'',{required:true,wide:true,attrs:{maxlength:100}});
    const name=field('Proje adı','name','text',project?.name||'',{required:true,wide:true,attrs:{maxlength:150}});
    const code=field('Proje kodu','code','text',project?.code||'',{required:true,wide:true,attrs:{maxlength:80}});
    const error=el('div',{class:'modal-form-error'}),submit=el('button',{type:'submit',class:'button primary'},icon('check'),'Projeyi kaydet');
    const form=el('form',{},el('div',{class:'form-grid'},city.wrap,name.wrap,code.wrap),error,el('div',{class:'modal-actions'},submit));
    form.addEventListener('submit',async e=>{
      e.preventDefault();if(!form.reportValidity())return;submit.disabled=true;
      try{await api('/api/admin/projects'+(project?'/'+encodeURIComponent(project.id):''),project?'PUT':'POST',{city:city.input.value.trim(),name:name.input.value.trim(),code:code.input.value.trim()});closeModal();await refresh();toast('Proje kaydedildi. Ekip bölümünden çalışanlara atayabilirsin.');}
      catch(e){formError(error,e);}finally{submit.disabled=false;}
    });body.append(form);
  });
}
function renderReminders(main) {
  const alerts=(state.reminders.alerts||[]).filter(a=>!a.resolved&&!a.resolvedAt&&a.status!=='resolved');
  const info=state.settings.whatsappConfigured?
    'WhatsApp hatırlatması, çalışanın saatini bildireceği güvenli sayfayı açar. Kayıt girildiğinde bekleyen hatırlatma iptal olur.':
    'WhatsApp bağlantısı kurulmadı. Aşağıdaki kayıtlar gönderilmiş mesaj anlamına gelmez; canlı gönderim kapalıdır.';
  main.append(notice(info,state.settings.whatsappConfigured?'':'amber'));
  const reminderTimes=phase=>{
    const preview=state.settings.reminderPreview?.[phase];
    if(Array.isArray(preview))return preview.map(event=>event.time).join(' / ')||'Gönderim aralığı dışında';
    const values=state.settings.reminderSchedule?.[phase];
    return Array.isArray(values)&&values.length===3&&values.every(value=>typeof value==='string'&&/^\d{2}:\d{2}$/.test(value))
      ? values.join(' / ') : 'Sunucu sürümünü güncelleyin';
  };
  const rules=el('section',{class:'card card-pad mt-16'},el('h2',{},'Hatırlatma düzeni'),
    reminderRow('Sabah',state.settings.reminderPreview?'Ön bildirim · soru · yanıt yoksa tekrar':'İlk mesaj · tekrar · yönetici uyarısı','clock',reminderTimes('start')),
    reminderRow('Akşam',state.settings.reminderPreview?'Ön bildirim · soru · yanıt yoksa tekrar':'İlk mesaj · tekrar · yönetici uyarısı','calendar',reminderTimes('end')),
    el('p',{class:'inline-meta'},'Saat dilimi: Belçika / Hollanda. Çalışılmayan günlerde ve erteleme süresince mesaj gönderilmez.'));
  main.append(rules,el('div',{class:'section-label'},'İlgilenmeni bekleyen kayıtlar',el('small',{},alerts.length+' uyarı')));
  const alertCard=el('section',{class:'card'});
  if(!alerts.length)alertCard.append(empty('Açık uyarı yok','İkinci hatırlatmadan sonra hâlâ eksik kalan saatler burada görünür.','check'));
  for(const a of alerts) {
    const user=state.users.find(u=>u.id===(a.workerId||a.userId))||{};
    const phone=telephoneHref(a.phone||user.phone);
    const deliveryIssue=['uncertain','failed'].includes(a.status);
    const description=deliveryIssue?(a.detail||'Hatırlatma iletimi kontrol edilmeli.'):(a.phase==='start'?'Başlangıç bilgisi eksik':a.phase==='end'?'Bitiş bilgisi eksik':a.message||'Kayıt kontrolü gerekiyor');
    alertCard.append(el('article',{class:'entry'},el('div',{class:'entry-head'},el('div',{},el('h3',{},a.workerName||user.name||'Çalışan'),
      el('p',{},(a.workDate?dateLabel(a.workDate,{day:'numeric',month:'long'})+' · ':'')+description)),badge('rejected',deliveryIssue?'İletim kontrolü':'Kontrol gerekli')),
      el('div',{class:'entry-actions'},phone?el('a',{class:'button small',href:phone},icon('phone'),'Ara'):null,
        button('İlgilenildi',async()=>{await api('/api/admin/reminders/'+encodeURIComponent(a.id)+'/resolve','POST',{});await refresh();toast('Uyarı kapatıldı.');},'small','check'))));
  }
  main.append(alertCard,el('div',{class:'section-label'},'Hatırlatma geçmişi'));
  const records=(state.reminders.reminders||[]).slice().reverse().slice(0,40);
  main.append(el('section',{class:'card'},records.length?records.map(r=>{
    const user=state.users.find(u=>u.id===(r.workerId||r.userId))||{};
    return el('article',{class:'entry'},el('div',{class:'entry-head'},el('div',{},el('h3',{},r.workerName||user.name||'Çalışan'),
      el('p',{},(r.workDate||'')+' · '+(r.phase==='start'?'Başlangıç':'Bitiş')+(r.stage?' · '+r.stage:''))),badge(r.status)));
  }):empty('Henüz hatırlatma kaydı yok','Yalnızca eksik saatler için, çalışma günlerinde hatırlatma planlanır.','bell')));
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
function renderWorkerProjects(main) {
  main.append(pageHeading('Projeler','ADM TECHNICS tarafından APK üzerinden paylaşılan bütün projeler.'));
  const search=field('Şehir, proje kodu veya adla ara','q','search','',{wide:true,attrs:{placeholder:'Örnek: Groningen, E260315'}});
  const result=el('section',{class:'card'});
  const show=()=>{
    const q=search.input.value.toLocaleLowerCase('tr').trim();
    const matches=sortedProjects(state.projects).filter(p=>
      [p.code,p.name,p.city].some(x=>String(x||'').toLocaleLowerCase('tr').includes(q)));
    const nodes=matches.map(p=>el('article',{class:'entry'},
      el('div',{class:'entry-head'},el('div',{class:'entry-title'},
        el('span',{class:'entry-icon'},icon('folder')),
        el('div',{},el('h3',{},p.city||p.name),el('p',{},p.code+' · '+p.name))))));
    result.replaceChildren(...(nodes.length?nodes:[empty('Proje bulunamadı','Arama kelimesini kontrol et.','folder')]));
  };
  search.input.addEventListener('input',show);
  main.append(search.wrap,result);show();
}
function renderEarnings(main) {
  main.append(pageHeading('Saatlerim ve kazancım','Haftalık ve aylık çalışma dökümün. Başka çalışanların ücretleri gösterilmez.'));
  const records=state.report?.records||[];
  const valid=records.filter(r=>r.end && !['rejected','cancelled'].includes(r.status));
  if(state.report?.rateCents==null)main.append(notice('APK saatlik ücretin henüz eşitlenmedi; çalışma saatlerin görünür ama kazanç hesaplanmaz.','amber'));
  const current=todayISO(),week=mondayOf(current),month=current.slice(0,7);
  const sumMinutes=items=>items.reduce((total,row)=>total+workMinutes(row),0);
  const earnings=items=>items.some(row=>row.rateCents==null)?'Ücret bekleniyor':
    money(items.reduce((total,row)=>total+Math.round(workMinutes(row)*row.rateCents/60)/100,0));
  const summary=(name,items)=>{
    const card=el('section',{class:'card card-pad'});
    card.append(heading(name,null,'calendar'));
    card.append(el('div',{class:'stats-strip'},stat('Saat',duration(sumMinutes(items))),
      stat('Tahmini kazanç',earnings(items)),stat('Kayıt',items.length)));
    return card;
  };
  main.append(el('div',{class:'grid grid-main'},
    summary('Bu hafta',valid.filter(r=>r.workDate>=week && r.workDate<=addDays(week,6))),
    summary('Bu ay',valid.filter(r=>r.workDate.slice(0,7)===month))));
  let period='weekly';
  const selector=el('div',{class:'segmented','aria-label':'Dönem'});
  const output=el('div',{class:'stack'});
  const draw=()=>{
    [...selector.children].forEach((btn,i)=>btn.className===(i===(period==='weekly'?0:1)?'active':''));
    const groups=new Map();
    for(const row of valid){
      const key=period==='weekly'?mondayOf(row.workDate):row.workDate.slice(0,7);
      if(!groups.has(key))groups.set(key,[]);
      groups.get(key).push(row);
    }
    output.replaceChildren();
    for(const [key,items] of [...groups.entries()].sort(([a],[b])=>b.localeCompare(a))){
      const title=period==='weekly'?dateLabel(key,{day:'numeric',month:'short'})+' haftası':key;
      const card=el('section',{class:'card card-pad'});
      card.append(heading(title,duration(sumMinutes(items))+' · '+earnings(items),'calendar'));
      for(const row of items){
        const detail=el('div',{},
          el('h3',{},(row.projectCity||row.projectName)+' · '+row.projectName),
          el('p',{},row.projectCode+' · '+dateLabel(row.workDate,{day:'numeric',month:'short'})+
            ' · '+row.start+'–'+row.end+' · '+row.breakMinutes+' dk mola'));
        const titleRow=el('div',{class:'entry-title'},
          el('span',{class:'entry-icon'},icon('clock')),detail);
        const item=el('article',{class:'entry'},
          el('div',{class:'entry-head'},titleRow),
          el('div',{class:'entry-actions'},badge(row.status),el('strong',{},duration(workMinutes(row)))));
        card.append(item);
      }
      output.append(card);
    }
    if(!groups.size)output.append(empty('Henüz kayıt yok','Saatlerin girildikçe burada görünür.','clock'));
  };
  for(const [id,title] of [['weekly','Haftalık'],['monthly','Aylık']]){
    selector.append(el('button',{type:'button',onClick:()=>{period=id;draw();}},title));
  }
  main.append(selector,output);
  draw();
}

window.addEventListener('online',()=>{if(state.user&&!closeCurrentModal)refresh().catch(e=>toast(e.message,true));});
setInterval(()=>{if(state.user&&!document.hidden&&!closeCurrentModal)refresh().catch(()=>{});},60000);
boot();
