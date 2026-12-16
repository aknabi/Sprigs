// Run from the repository root after python3 scripts/whitepapers/build.py
const {chromium}=require('playwright')
const fs=require('node:fs'),path=require('node:path')
const base='http://127.0.0.1:8082/'
const assert=require('node:assert/strict')
;(async()=>{
 const b=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']})
 try{
 const p=await b.newPage(), violations=[]
 await p.route('**/*',r=>{if(r.request().url().startsWith(base+'docs/'))return r.fulfill({path:new URL(r.request().url()).pathname.slice(1)}); violations.push(r.request().url());return r.abort()})
 p.on('pageerror',e=>violations.push(e.message))
 const papers=fs.readdirSync('docs/papers').filter(s=>s.endsWith('.html')).map(s=>'docs/papers/'+s)
 const shots='build/papers'
 fs.mkdirSync(shots,{recursive:true})
 for(const file of ['docs/index.html',...papers]){
   const slug=path.basename(file,'.html')
   await p.goto(base+file)
   await p.evaluate(()=>document.fonts.ready)
   for(const width of [320,390,768,1280]){
    await p.setViewportSize({width,height:900})
    assert(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),file+' overflows at '+width)
    if((width===390||width===1280)&&['index','lora','directory','sprigs','push','resilience','foundation'].includes(slug))await p.screenshot({path:shots+'/'+slug+width+'.png'})
   }
   if(slug==='index')continue
   if(slug==='hosting'||slug==='lora'){
     assert((await p.locator('output').innerText()).includes(slug==='hosting'?'5,400,000':'0.47'))
     if(slug==='lora'){await p.selectOption('#sf','12');assert((await p.locator('output').innerText()).includes('10.99'))}
   }
   await p.locator('.visual').screenshot({path:shots+'/fig-'+slug+'.png'})
   await p.emulateMedia({media:'print'})
   await p.evaluate(()=>{for(const a of document.querySelectorAll('a[href]'))if(a.href.startsWith('http:'))a.removeAttribute('href')})
   const sizes=await p.evaluate(()=>Array.from(document.querySelectorAll('article section'),s=>Math.round(s.getBoundingClientRect().height/96*25.4)))
   assert(sizes.length===3&&sizes.every(n=>n<296),'Unexpected print overflow in '+slug)
   console.log(slug,sizes)
   const pdf=await p.pdf({path:'docs/papers/pdf/'+slug+'.pdf',preferCSSPageSize:true,printBackground:true,tagged:true,outline:true})
   // Chromium can split a section despite its measured CSS height. Check the actual output.
   const pageObjects=pdf.toString('latin1').match(/(?:^|<<)\/Type \/Page\b/gm)||[]
   assert.equal(pageObjects.length,3,slug+' printed page count')
   await p.emulateMedia({media:'screen'})
 }
 assert.deepEqual(violations,[])
 }finally{await b.close()}
})().catch(err=>{console.error(err);process.exitCode=1})
