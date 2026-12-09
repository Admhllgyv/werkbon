// Self-contained reader for the explicitly selected Agenda tab; no navigation or network.
function readVisiblePlans(sources, requireVisible=false, needScope=false) {
  function inspectAgendaScope(sources) {
    if(location.origin!=='https://apps.timewax.com'||!/^\/calendar\/?$/.test(location.pathname))return null;
    const clean=s=>String(s||'').replace(/\s+/g,' ').trim().replace(/[\u2013\u2014]/g,'-');
    const visible=e=>{
      const r=e.getBoundingClientRect(),css=getComputedStyle(e);
      return r.width>0&&r.height>0&&r.left>=0&&r.top>=0&&r.right<=innerWidth+1&&r.bottom<=innerHeight+1&&css.visibility==='visible'&&css.display!=='none'&&!!e.getClientRects().length;
    };
    const wanted=sources.map(s=>clean('Agenda - '+s));
    const headings=new Set(),periods=new Set();
    const range=/^\d{1,2}\s+[a-z]{3,15}\.?(?:\s+\d{4})?\s*-\s*\d{1,2}\s+[a-z]{3,15}\.?(?:\s+\d{4})?(?:\s+Week\s+\d{1,2}(?:\s*-\s*\d{1,2})?)?$/i;
    const walker=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);
    let n,count=0;
    while(n=walker.nextNode()){
      if(++count>30000)return null;
      if(!/Agenda|\d/.test(n.nodeValue))continue;
      for(let e=n.parentElement,i=0;e&&i<5;i++,e=e.parentElement){
        const r=e.getBoundingClientRect();
        if(r.top<0||r.top>Math.min(260,innerHeight/2)||r.height>100||!visible(e))continue;
        const value=clean(e.innerText||e.textContent);
        if(value.length>160)continue;
        if(wanted.includes(value))headings.add(value);
        if(range.test(value)&&/\b20\d{2}\b/.test(value))periods.add(value.replace(/\s+Week\s+\d{1,2}(?:\s*-\s*\d{1,2})?$/i,''));
      }
    }
    if(headings.size!==1||periods.size!==1)return null;
    // Avoid reloading an editor/dialog. No interaction with provider controls.
    const editing=[...document.querySelectorAll('dialog[open],[role="dialog"],[aria-modal="true"],textarea,[contenteditable="true"]')].some(visible);
    const focused=document.activeElement;
    const safe=!editing&&!(focused&&focused.matches('input,textarea,select,[contenteditable="true"]'));
    const heading=[...headings][0],period=[...periods][0];
    return {key:JSON.stringify([heading,period]),sourceIndex:wanted.indexOf(heading),period,epoch:performance.timeOrigin,safe};
  }

  const fail = message => ({ok:false,message});
  if (location.origin !== 'https://apps.timewax.com' || !/^\/calendar\/?$/.test(location.pathname))
    return fail('Timewax Agenda ekranini acin.');
  if (requireVisible && document.visibilityState !== 'visible') return fail('Timewax sekmesi gorunur degil.');
  if (!Array.isArray(sources) || sources.length !== 2 || new Set(sources).size !== 2 ||
      sources.some(s => typeof s !== 'string' || !/^ADM\s/i.test(s) || s.length > 100))
    return fail('Iki farkli ADM kaynak adini tam olarak girin.');
  const clean = s => s.replace(/\s+/g,' ').trim();
  const rect = (n,i,len) => {
    const r=document.createRange(); r.setStart(n,i); r.setEnd(n,i+len);
    const b=r.getBoundingClientRect();
    if (!b.width || !b.height || b.left<0 || b.right>innerWidth || b.top<0 || b.bottom>innerHeight) return null;
    const hit=document.elementFromPoint(b.left+b.width/2,b.top+b.height/2);
    if (!hit || !n.parentElement.contains(hit)) return null;
    return {x:b.left,right:b.right,y:b.top+b.height/2,h:b.height};
  };
  const walker=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);
  const nodes=[]; let n;
  while (n=walker.nextNode()) {
    if (nodes.length>=30000) return fail('Liste cok buyuk; daha kucuk tarih araligi secin.');
    if (n.nodeValue.trim()) nodes.push(n);
  }
  const same=(a,b)=>Math.abs(a.y-b.y)<=Math.max(2,Math.min(5,Math.min(a.h,b.h)*0.45));
  const headers=['Resources','Datum','Project','Tijd van/tot'].map(label=>nodes.flatMap(n=>{
    const s=n.nodeValue, i=s.indexOf(label);
    if (i<0 || clean(s)!==label) return [];
    const b=rect(n,i,label.length); return b?[b]:[];
  }));
  const layouts=[];
  for(const a of headers[0]) for(const d of headers[1]) for(const p of headers[2]) for(const t of headers[3])
    if(a.x<d.x && d.x<p.x && p.x<t.x && same(a,d) && same(a,p) && same(a,t)) layouts.push({a,d,p,t});
  if(layouts.length!==1) return fail('Resources / Datum / Project / Tijd van/tot sutunlari bulunamadi. Liste gorunumunu ve yatay kaydirmayi kontrol edin.');
  const {a,d,p,t}=layouts[0], matches=[], dates=[], projects=[], uncodedLabels=[];
  for(const n of nodes){
    const s=n.nodeValue;
    for(let k=0;k<sources.length;k++){
      const escaped=sources[k].replace(/[.*+?^${}()|[\]\\]/g,'\\$&');
      const re=new RegExp('(?:^|,\\s*)('+escaped+')(?=\\s*(?:,|$))','gi');
      for(const m of s.matchAll(re)){
        const i=m.index+m[0].length-m[1].length,b=rect(n,i,m[1].length);
        if(b&&b.y>a.y+8&&b.x>=a.x-8&&b.right<=d.x+4) matches.push({...b,source:k});
      }
    }
    for(const m of s.matchAll(/\b(\d{2})-(\d{2})-(\d{4})\b/g)){
      const b=rect(n,m.index,m[0].length),iso=m[3]+'-'+m[2]+'-'+m[1],v=Date.parse(iso+'T00:00:00Z');
      if(b&&b.y>a.y+8&&b.x>=d.x-8&&b.right<=p.x+4&&Number.isFinite(v)&&new Date(v).toISOString().slice(0,10)===iso) dates.push({...b,date:iso});
    }
    // A code-free Project cell can be a real service/absence planning row.
    // Capture only visible text in this column, never other resource details.
    const label=clean(s),first=s.search(/\S/);
    if(first>=0&&label.length<=160&&/[\p{L}\p{N}]/u.test(label)&&!/\b[A-Z]\d{6}\b/i.test(label)){
      const b=rect(n,first,s.trimEnd().length-first);
      if(b&&b.y>a.y+8&&b.x>=p.x-8&&b.right<=t.x+4)uncodedLabels.push({...b,title:label});
    }
    for(const m of s.matchAll(/\b[A-Z]\d{6}\b/gi)){
      const b=rect(n,m.index,m[0].length);
      if(!b||b.y<=a.y+8||b.x<p.x-8||b.right>t.x+4) continue;
      let title=clean(s.slice(m.index+m[0].length)).replace(/^[-\u2013\u2014:\s]+/,'');
      if(!title){
        let e=n.parentElement;
        for(let i=0;e&&i<3;i++,e=e.parentElement){
          const box=e.getBoundingClientRect(),v=clean(e.textContent||'');
          if(box.left>=p.x-8&&box.right<=t.x+4&&box.height<=b.h*2.5&&v.startsWith(m[0])&&v.length<=168){title=clean(v.slice(m[0].length)).replace(/^[-\u2013\u2014:\s]+/,'');if(title)break;}
        }
      }
      if(title.length>160||/\b[A-Z]\d{6}\b/i.test(title)) title='';
      projects.push({...b,code:m[0].toUpperCase(),title});
    }
  }
  const out=new Map(),uncodedOut=new Map();let skipped=0,ambiguous=0;
  for(const date of dates){
    const people=[...new Set(matches.filter(m=>same(m,date)).map(m=>m.source))];
    if(!people.length)continue;
    const hits=projects.filter(m=>same(m,date)),codes=[...new Set(hits.map(m=>m.code))];
    if(!codes.length){
      skipped++;
      const labels=[...new Set(uncodedLabels.filter(m=>same(m,date)).map(m=>m.title))];
      if(labels.length!==1){ambiguous++;continue;}
      const title=labels[0],key=JSON.stringify([date.date,title]),old=uncodedOut.get(key);
      uncodedOut.set(key,{date:date.date,title,people:[...new Set([...(old?.people||[]),...people])].sort()});
      continue;
    }
    if(codes.length!==1){ambiguous++;continue;}
    const titles=[...new Set(hits.map(m=>m.title).filter(Boolean))];
    if(titles.length!==1){ambiguous++;continue;}
    const key=date.date+'|'+codes[0],old=out.get(key);
    if(old&&old.title!==titles[0]) return fail('Ayni tarih ve proje icin farkli adlar var.');
    out.set(key,{date:date.date,code:codes[0],title:titles[0],people:[...new Set([...(old?.people||[]),...people])].sort()});
  }
  const rows=[...out.values()].sort((a,b)=>a.date.localeCompare(b.date)||a.code.localeCompare(b.code));
  const uncoded=[...uncodedOut.values()].sort((a,b)=>a.date.localeCompare(b.date)||a.title.localeCompare(b.title));
  return {ok:true,rows,uncoded,plans:rows.length,personDays:rows.reduce((sum,r)=>sum+r.people.length,0),skipped,ambiguous,complete:false,scope:needScope?inspectAgendaScope(sources):null};
}
