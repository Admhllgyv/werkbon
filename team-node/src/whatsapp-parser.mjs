// Conservative text parser. All extracted values are proposals, never approvals.
export const normalize = value => String(value??'').toLowerCase().replace(/ı/g,'i').normalize('NFD').replace(/\p{M}/gu,'').trim().replace(/\s+/g,' ');
const months=[
'ocak januari ianuarie january janvier januar януари',
'subat februari februarie february fevrier februar февруари',
'mart maart martie march mars marz март',
'nisan april aprilie avril април',
'mayis mei mai may май',
'haziran juni iunie june juin юни',
'temmuz juli iulie july juillet юли',
'agustos augustus august aout август',
'eylul september septembrie septembre септември',
'ekim oktober octombrie october октомври',
'kasim november noiembrie novembre ноември',
'aralik december decembrie decembre dezember декември'];
const monthMap=Object.fromEntries(months.flatMap((m,i)=>m.split(' ').map(v=>[v,i+1])));
const pattern=Object.keys(monthMap).sort((a,b)=>b.length-a.length).join('|');
export const projectCommand=/^(?:proje|project|proiect|projet|projekt|проект)\s+(.+)$/u;
export function isAmbiguous(input){
  return /\?|\b(?:mesela|eger|if|example|not|niet|nicht|nu|pas|degil|baslamadim|bitirmedim|birakmadim|belki|maybe|misschien)\b|не\s/u.test(normalize(input));
}
export function intentOf(input){
  const s=normalize(input);
  if(isAmbiguous(s))return null;
  if(/izin|verlof|concediu|urlaub|conge|vacation|holiday|tatile|tatil|отпуск|\bleave\b/u.test(s))return 'leave';
  if(/bitirdim|biraktim|bitti|paydos|finished|stopped|gestopt|klaar|terminat|incheiat|fini|termine|fertig|aufgehort|приключих|свърших/u.test(s))return 'end';
  if(/basladim|basliyorum|started|begonnen|am inceput|incep|commence|angefangen|започнах/u.test(s))return 'start';
  return null;
}
export function parseTime(input,standalone=false){
  const s=normalize(input);
  if(isAmbiguous(s)||/\b(?:am|pm)\b/.test(s.replace(/\bam (?:inceput|terminat|incheiat)\b/g,'')))return null;
  const times=[...s.matchAll(/(?<![\d:])(\d{1,2}):(\d{2})(?![\d:])/g)];
  if(times.length>1)return null;
  // Dotted times require an explicit time marker; do not interpret calendar dates as hours.
  const dotted=[...s.matchAll(/(?:^|\s)(?:saat|at|om|la|a|um|в)\s+(\d{1,2})\.(\d{2})(?=\s|$|['’])/gu)];
  if(dotted.length>1||(times.length&&dotted.length))return null;
  const suffix=[...s.matchAll(/(?:^|\s)(\d{1,2})['’]?(?:de|da|te|ta)(?=\s|$)/gu)];
  if(!times.length&&!dotted.length&&suffix.length>1)return null;
  const m=times[0]??dotted[0]??(standalone?s.match(/^(\d{1,2})$/):
    s.match(/(?:^|\s)(?:saat|at|om|la|a|um|в)\s+(\d{1,2})(?=\s|$|['’])/u)??suffix[0]);
  if(!m)return null;
  const h=Number(m[1]),min=Number(m[2]??0);
  return h<=23&&min<=59?String(h).padStart(2,'0')+':'+String(min).padStart(2,'0'):null;
}
export function breakFrom(input){
  const s=normalize(input);
  const m=s.match(/(?:mola|pause|pauze|pauza|break|почивка)\s+(\d{1,3})(?:\s*(?:dk|min|minute|dakika|мин))?(?=$|\s)/u)
    ||s.match(/(?:^|\s)(\d{1,3})\s*(?:dk|min|minute|dakika|мин)\s+(?:mola|pause|pauze|pauza|break|почивка)/u);
  return m&&+m[1]<=720?+m[1]:null;
}
function iso(y,m,d){
  if(y<2000||y>2100||m<1||m>12||d<1||d>31)return null;
  const s=[String(y),String(m).padStart(2,'0'),String(d).padStart(2,'0')].join('-');
  const date=new Date(s+'T12:00:00Z');
  return Number.isFinite(date.getTime())&&date.toISOString().slice(0,10)===s?s:null;
}
function range(from,to){
  return from&&to&&from<=to&&(new Date(to)-new Date(from))<=365*86400000?{startDate:from,endDate:to}:null;
}
export function leaveDates(input,today){
  const s=normalize(input);
  if(isAmbiguous(s))return null;
  const exact=[...s.matchAll(/\b(20\d{2}|2100)-(\d{2})-(\d{2})\b/g)];
  const rangeWords=/\b(?:tot|until|bis|to|arasi|kadar|pana|jusqu|au)\b|(?:до)/u;
  if(exact.length){
    if(exact.length>2||(exact.length===1&&rangeWords.test(s)))return null;
    const dates=exact.map(m=>iso(+m[1],+m[2],+m[3]));
    return range(dates[0],exact.length===2?dates[1]:dates[0]);
  }
  const re=new RegExp('(?:^|[^\\p{L}\\p{N}])(?:(\\d{1,2})\\s+('+pattern+')|('+pattern+')\\s+(\\d{1,2}))(?=$|[^\\p{L}\\p{N}])','gu');
  const matches=[...s.matchAll(re)];
  if(!matches.length||matches.length>2||(matches.length===1&&rangeWords.test(s)))return null;
  const explicit=[...s.matchAll(/\b(20\d{2}|2100)\b/g)];
  if(explicit.length>1)return null;
  const parts=matches.map(m=>({day:Number(m[1]||m[4]),month:monthMap[m[2]||m[3]]}));
  let year=explicit.length?+explicit[0][1]:+today.slice(0,4);
  let from=iso(year,parts[0].month,parts[0].day);
  if(!from)return null;
  if(!explicit.length&&from<today){year++;from=iso(year,parts[0].month,parts[0].day);}
  const end=parts[1]??parts[0];
  return range(from,iso(year+Number(end.month<parts[0].month),end.month,end.day));
}
export function workDay(input,today){
  const s=normalize(input);
  const withoutDottedTime=s.replace(/(?:^|\s)(?:saat|at|om|la|a|um|в)\s+\d{1,2}\.\d{2}(?=\s|$|['’])/gu,' ');
  const withoutClocks=withoutDottedTime.replace(/(?<![\d:])\d{1,2}:\d{2}(?![\d:])/g,' ');
  if(/\b20\d{2}-\d{2}-\d{2}\b|\b\d{1,2}[./-]\d{1,2}\b|\b(?:yarin|tomorrow|morgen|maine|demain)\b|утре/u.test(withoutClocks))return null;
  if(Object.keys(monthMap).some(m=>new RegExp('(?:^|[^\\p{L}])'+m+'(?=$|[^\\p{L}])','u').test(s)))return null;
  if(/\b(?:dun|yesterday|gisteren|ieri|hier|gestern)\b|вчера/u.test(s)){
    const d=new Date(today+'T12:00:00Z');d.setUTCDate(d.getUTCDate()-1);return d.toISOString().slice(0,10);
  }
  return today;
}


// An explicit project clause may follow a work statement, e.g. "Dün 07:00 başladım proje TEST".
// Match a real catalog code/city/name separately. An unknown explicit project must never
// fall back silently to the previously used project.
export function explicitProject(input){
  const match=String(input??'').match(/(?:^|\s)(?:proje|project|proiect|projet|projekt|проект)\s*[:=]?\s+([^;\n]{1,200})$/iu);
  return match?match[1].trim():null;
}
// Explicit two-clock range only. Start/end order is unambiguous in the range format.
export function fullShift(input){
  const s=normalize(input);
  if(isAmbiguous(s)||!/(?:calistim|worked|gewerkt|lucrat|travaille|gearbeitet|работих)/u.test(s))return null;
  const all=[...s.matchAll(/(?<![\d:])(\d{1,2}):(\d{2})(?![\d:])/g)];
  if(all.length!==2)return null;
  const range=s.match(/(?<![\d:])(\d{1,2}:\d{2})\s*(?:-|–|—|ile|to|tot|bis|pana la|a|до)\s*(\d{1,2}:\d{2})(?![\d:])/u);
  if(!range)return null;
  const start=parseTime(range[1],true),end=parseTime(range[2],true);
  if(!start||!end||start>=end)return null;
  return {start,end};
}


// Keep city and company as supplied facts. Never infer their boundary from unlabelled text.
const placeLabels={
  city:['sehir','city','stad','plaats','oras','ville','stadt','град'],
  company:['firma','sirket','company','customer','bedrijf','klant','companie','client','entreprise','societe','kunde','unternehmen','фирма','клиент']
};
export function workLocation(input){
  const fields={},rest=[];
  for(const part of String(input??'').split(/[;\n]/)){
    const match=part.trim().match(/^([^:=]{1,25})\s*[:=]\s*(.*)$/u);
    const key=match&&Object.keys(placeLabels).find(k=>placeLabels[k].includes(normalize(match[1])));
    if(!key){if(part.trim())rest.push(part.trim());continue;}
    const value=match[2].trim();
    if(Object.hasOwn(fields,key)||!value||value.length>(key==='city'?100:200)||!/\p{L}/u.test(value)||/[\u0000-\u001f\u007f]/u.test(value))
      return {invalid:true,statement:''};
    fields[key]=value;
  }
  return {statement:rest.join('; '),...fields};
}
