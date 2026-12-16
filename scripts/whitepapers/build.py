"""Build the portable static library. No website generator or remote services needed."""
from html import escape as esc
from pathlib import Path
import shutil
from art import diagram

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
OUT = ROOT / 'docs/papers'
for folder in ['assets','refs','pdf']:
    (OUT / folder).mkdir(parents=True,exist_ok=True)
for path in ['web/mark.svg', 'relay/ui/legal/credits.txt', 'web/fonts/dm-sans-latin.woff2',
             'web/fonts/newsreader-latin.woff2', 'web/fonts/dm-sans-OFL.txt','web/fonts/newsreader-OFL.txt']:
    shutil.copyfile(ROOT/path, OUT/'assets'/Path(path).name)
groups = ['People and conversations','Inside the apps','Independent networks','Deployment and stewardship']
entries = []
for i,path in enumerate(sorted(HERE.glob('*.txt'))):
    num, slug=path.stem.split('-',1)
    assert int(num)==i+1
    front,body,close,refs=[block.splitlines() for block in path.read_text().strip().split('\n\n')]
    assert len(front)==6 and len(close)==6
    entries.append((num,slug,front,body,close,refs))

def header(title,desc,home=False):
    a='papers/' if home else ''
    index='index.html' if home else '../index.html'
    return f'''<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>{esc(title)} · Sprigs</title><meta name="description" content="{esc(desc,quote=True)}">
<link rel="icon" href="{a}assets/mark.svg"><link rel="stylesheet" href="{a}assets/papers.css">
<script defer src="{a}assets/papers.js"></script></head><body>
<a class="skip" href="#read">Skip to content</a><header class="wrap"><a class="word" href="{index}"><img width="39" height="39" alt="" src="{a}assets/mark.svg">Sprigs</a>
<span class="tag">White papers</span><a class="index" href="{index}#papers">{'Browse the collection' if home else '← All papers'}</a></header>'''

def foot(prefix=''):
    return f'''<footer class="wrap"><span>© 2026 Sprigs contributors · <a href="https://creativecommons.org/licenses/by/4.0/">CC BY 4.0</a></span><a href="{prefix}assets/credits.txt">Licenses and credits</a></footer></body></html>'''

def page(num,part):
    return f'''<div class="printhead"><span>Sprigs &nbsp; / &nbsp; White paper {num}</span><span>16 December 2026 &nbsp; · &nbsp; {part} / 3</span></div>'''

def sources(refs):
    links=''
    for item in refs:
        url,title=item.split('|')
        if not url.startswith('https://'):
            f=url.replace('/','-')+'.txt'
            shutil.copyfile(ROOT/url,OUT/'refs'/f)
            link=f'refs/{f}'
        else: link=url
        links+=f'<li><a href="{esc(link)}">{esc(title)}</a><small>{esc(url)}</small></li>'
    return '<aside class="refs"><h3>Sources and further reading</h3><ol>'+links+'</ol></aside>'

def calculator(slug):
    if slug=='lora':
        fields='<label>Sealed bytes<input id="bytes" type="number" value="208" min="1" max="1048576"></label><label>Spreading factor<select id="sf">'+''.join(f'<option>{i}</option>' for i in range(7,13))+'</select></label>'
        title='Estimate radio airtime'
    elif slug=='hosting':
        fields='<label>Daily devices<input type="number" id="users" min="1" max="1000000" value="100"></label><label>Active minutes per day<input id="minutes" type="number" min="1" max="1440" value="30"></label>'
        title='Estimate monthly reads'
    else:return ''
    return f'<form class="calc" hidden><h3>{title}</h3>{fields}<output aria-live="polite"></output></form>'

def make(i):
    num,slug,front,body,close,refs=entries[i]
    title,status,dek,lead,caption,finding=map(esc,front)
    n,s,f,*_=entries[(i+1)%len(entries)]
    rows=[row.split('|') for row in body[3:-1]]
    assert all(len(row)==len(rows[0]) for row in rows)
    table='<thead><tr>'+''.join('<th scope="col">'+esc(t)+'</th>' for t in rows[0])+'</tr></thead><tbody>'
    for row in rows[1:]:
        table+='<tr><th scope="row">'+esc(row[0])+'</th>'+''.join(f'<td data-title="{esc(k)}">{esc(v)}</td>' for k,v in zip(rows[0][1:],row[1:]))+'</tr>'
    steps=''
    for row in close[2:-1]:
        k,v=row.split('|')
        steps+=f'<li><strong>{esc(k)}</strong> {esc(v)}</li>'
    html=header(front[0],front[2])+f'''
<main class="wrap reader" id="read"><nav aria-label="On this page"><b>Paper {num}</b>
<a href="#overview">Overview</a><a href="#detail">{esc(body[0])}</a><a href="#practice">{esc(close[0])}</a><a href="#sources">Sources</a>
<a class="pdf" download href="pdf/{slug}.pdf">Download PDF ↓</a></nav>
<article>
<section id="overview">{page(num,1)}<div class="kicker">{num} &nbsp; / &nbsp; {status}</div>
<h1>{title}</h1><p class="dek">{dek}</p><p>{lead}</p>
<figure><div class="visual">{diagram(slug,front[4])}</div><figcaption><b>Fig. {num}</b> {caption}</figcaption></figure>
<p class="finding">{finding}</p></section>
<section id="detail">{page(num,2)}<div class="kicker">Design &amp; behavior</div>
<h2>{esc(body[0])}</h2><p>{esc(body[1])}</p><p>{esc(body[2])}</p>
<table>{table}</tbody></table><p>{esc(body[-1])}</p>{calculator(slug)}</section>
<section id="practice">{page(num,3)}<div class="kicker">In practice</div>
<h2>{esc(close[0])}</h2><p>{esc(close[1])}</p><ol class="steps">{steps}</ol>
<p class="limit">{esc(close[-1])}</p><div id="sources">{sources(refs)}</div>
<div class="fine">Sprigs 0.4.0-alpha.1 · 16 December 2026 · Use synthetic test data only.<br>© 2026 Sprigs contributors · CC BY 4.0 · https://creativecommons.org/licenses/by/4.0/</div></section>
<a href="{s}.html" class="next"><b>Next &nbsp; / &nbsp; {n}</b>{esc(f[0])} →</a></article></main>'''+foot()
    (OUT/(slug+'.html')).write_text(html)

def home():
    html=header('White papers','An illustrated guide to Sprigs, encrypted messaging and independent networks.',True)
    html+='''<main class="wrap" id="read"><section class="hero"><div><div class="kicker">Field notes &nbsp; / &nbsp; Volume 01</div><h1>Sprigs white papers</h1>
<p class="dek">How a conversation travels from one person to another, and what it takes to keep it private when the network changes.</p>
<a class="start" href="papers/sprigs.html">Start with Sprigs &nbsp; →</a></div>
<svg viewBox="0 0 400 320" aria-hidden="true"><g fill="none" stroke="#382f25" stroke-width="2">'''
    for i in range(5):
        y=36+i*62
        html+=f'<path d="M37 160 H98 C180 160 167 {y} 240 {y} H348"/><circle cx="348" cy="{y}" r="11" fill="#faf7ef"/>'
    for i in range(3):
        html+=f'<path stroke="#d44f12" d="M{110+i*14} 85 Q{180+i*14} 160 {110+i*14} 235"/>'
    html+='''<circle cx="52" cy="160" r="32" fill="#d64e0e" stroke="none"/><path d="M37 169Q37 146 69 143Q66 172 42 173L33 182M40 172L59 153" fill="#fff5df" stroke="#fff5df" stroke-width="3"/><path stroke="#d64e0e" d="M40 172L59 153"/><circle cx="348" cy="98" r="11" fill="#d64e0e" stroke="none"/><circle cx="348" cy="222" r="11" fill="#215c51" stroke="none"/></g></svg></section>
<div class="bar" id="papers"><strong>PAPER_COUNT papers · PAGE_COUNT pages</strong><span>16 December 2026 &nbsp; / &nbsp; Alpha research</span></div>'''
    html=html.replace('PAPER_COUNT',str(len(entries))).replace('PAGE_COUNT',str(len(entries)*3))
    for group,g in enumerate(groups):
        html+=f'<section class="collection"><h2>{g}</h2><div>'
        end=4*group+4 if group<len(groups)-1 else len(entries)
        for num,slug,front,*_ in entries[4*group:end]:
            html+=f'<div class="entry"><a href="papers/{slug}.html"><b>{num}</b><span>{esc(front[0])}<small>{esc(front[1])}</small></span></a><a class="get" download href="papers/pdf/{slug}.pdf" aria-label="Download {esc(front[0])} as PDF">PDF ↓</a></div>'
        html+='</div></section>'
    html+='<p class="notice">These papers distinguish tested alpha behavior from proposed designs. Use invented messages and identities until independent security review is complete.</p></main>'+foot('papers/')
    (OUT.parent/'index.html').write_text(html)

for idx in range(len(entries)):make(idx)
home()
