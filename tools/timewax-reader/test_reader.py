from pathlib import Path
from playwright.sync_api import sync_playwright
reader=(Path(__file__).parent / 'reader.js').read_text()
rows=[]
for i in [7,8,9,10,11,15]:
    rows.append(('ADM Synthetic A, ADM Synthetic B',f'{i:02}-12-2026','E123456 Synthetic site' if i!=11 else 'E123457 Other synthetic site'))
rows += [rows[0],('Other worker','12-12-2026','E999999 Private'),('ADM Synthetic B','18-12-2026','Afwezig'),('','25-12-2026','Feestdag'),('ADM Synthetic A','31-02-2026','E123456 Invalid date')]
html='''<style>body{margin:0;font:14px Arial}table{border-collapse:collapse;table-layout:fixed;width:980px}td,th{text-align:left;padding:5px;border:1px solid #ccc;white-space:nowrap;overflow:hidden}th:nth-child(1){width:310px}th:nth-child(2){width:100px}th:nth-child(3){width:300px}th:nth-child(4){width:100px}</style><table><tr><th>Resources</th><th>Datum</th><th>Project</th><th>Tijd van/tot</th></tr>'''+''.join('<tr>'+''.join(f'<td>{x}</td>' for x in (*r,'07:00 - 17:00'))+'</tr>' for r in rows)+'</table><div style="position:absolute;left:1050px;top:50px">ADM Synthetic A</div>'
with sync_playwright() as pw:
    browser=pw.chromium.launch(executable_path='/usr/bin/chromium',headless=True,args=['--no-sandbox'])
    page=browser.new_page(viewport={'width':1360,'height':800})
    page.set_content(html)
    def run(sources=['ADM Synthetic A','ADM Synthetic B'],path='/calendar/'):
        return page.evaluate('({reader,sources,path})=>{const location={origin:"https://apps.timewax.com",pathname:path};return eval(reader+";readVisiblePlans(sources)")}', {'reader':reader,'sources':sources,'path':path})
    r=run()
    assert r['ok'],r
    assert (r['plans'],r['personDays'],r['skipped'],r['ambiguous'],r['complete'])==(6,12,1,0,False),r
    assert all(x['code']!='E999999' for x in r['rows'])
    assert r['uncoded']==[{'date':'2026-12-18','title':'Afwezig','people':[1]}],r
    assert not run(['ADM Synthetic A','ADM Synthetic A'])['ok']
    assert not run(path='/planningboard/')['ok']
    print('Chromium: 6 plans / 12 person-days; duplicate, unrelated resource, nonproject, invalid date, wrong page and invalid source checks passed.')
    # Simulate the visibility flag only in this synthetic fixture. The real
    # Chrome background-tab lifecycle is a separate device acceptance test.
    page.evaluate("Object.defineProperty(document,'visibilityState',{configurable:true,get:()=> 'hidden'})")
    result=page.evaluate('({reader,sources})=>{const location={origin:"https://apps.timewax.com",pathname:"/calendar/"};return {visibility:document.visibilityState,result:eval(reader+";readVisiblePlans(sources,false)"),strict:eval(reader+";readVisiblePlans(sources,true)")}}',{'reader':reader,'sources':['ADM Synthetic A','ADM Synthetic B']})
    assert result['visibility']=='hidden',result
    assert result['result']['ok'] and result['result']['plans']==6 and result['result']['personDays']==12,result
    assert not result['strict']['ok'],result
    print('Chromium fixture: simulated hidden flag permits 6/12 without foreground guard; actual hidden-tab lifecycle not tested.')
    scoped='<h2 style="margin:8px 0">Agenda - ADM Synthetic B</h2><div style="padding:8px"><span>7 dec. – 3 jan. 2027</span> <span>Week 50 – 53</span></div>'+html
    page.set_content(scoped)
    def scoped_read():
        return page.evaluate('({reader,sources})=>{const location={origin:"https://apps.timewax.com",pathname:"/calendar/"};return eval(reader+";readVisiblePlans(sources,false,true)")}',{'reader':reader,'sources':['ADM Synthetic A','ADM Synthetic B']})
    first=scoped_read()
    assert first['ok'] and first['plans']==6 and first['scope']['safe'],first
    page.evaluate("document.querySelector('h2').textContent='Agenda - ADM Synthetic A'")
    second=scoped_read();assert second['scope']['key']!=first['scope']['key'],second
    assert first['scope']['sourceIndex']==1 and second['scope']['sourceIndex']==0
    assert first['scope']['period']==second['scope']['period']
    page.evaluate("document.querySelector('h2').textContent='Agenda - Other resource'")
    assert scoped_read()['scope'] is None
    page.evaluate("document.querySelector('h2').textContent='Agenda - ADM Synthetic B'")
    page.evaluate("document.body.insertAdjacentHTML('beforeend','<textarea style=position:absolute;left:1050px;top:200px>Unsaved</textarea>')")
    assert not scoped_read()['scope']['safe']
    print('Chromium fixture: split period label, exact selected resource, missing scope and editing guard passed.')
    browser.close()
