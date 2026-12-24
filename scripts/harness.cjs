// A disposable relay and real browsers for one suite. Every request outside the
// relay and every uncaught page error fails the run.
const {chromium}=require('playwright')
const stopChild=require('./stop-child.cjs')
const {spawn}=require('node:child_process')
const {randomBytes}=require('node:crypto')
const {setTimeout:delay}=require('node:timers/promises')
const os=require('node:os'),fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict')

module.exports=function suite(port,run,{seconds=180,args=[]}={}){
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'sprigs-suite-'))
  const address='127.0.0.1:'+(process.env.TEST_RELAY_PORT||port),host='http://'+address
  const errors=[],sent=[]
  let relay,browser
  const kit={host,sent,delay,assert,dir,
    button:(p,name)=>p.getByRole('button',{name,exact:true}),
    click:(p,name)=>kit.button(p,name).click(),
    // The profile as stored, decrypted by the page itself.
    stored:(p,id='')=>p.evaluate(async id=>{
      const vault=await (await import('/ui/wire.js')).storage(id)
      vault.close()
      return vault.value
    },id),
    async person(name,options={}){
      const context=await browser.newContext({locale:'en-GB',viewport:{width:1130,height:860},...options})
      await context.route(/^https?:/,route=>{
        const r=route.request()
        if(new URL(r.url()).origin!==host){errors.push('request outside the relay');return route.abort()}
        sent.push(r.url()+JSON.stringify(r.headers())+(r.postData()||''))
        return route.continue()
      })
      const p=await context.newPage()
      p.setDefaultTimeout(15000)
      p.on('pageerror',e=>{errors.push(e.stack||e.message);console.error(e)})
      await p.goto(host+'/ui/')
      await p.waitForSelector('#setup:not([hidden])')
      await p.fill('#name',name)
      await p.click('#create')
      await p.waitForSelector('#app:not([hidden])')
      return p
    },
    async request(p,code){
      if(await p.isVisible('#back'))await p.click('#back')
      await p.click('#connect')
      await p.fill('#content input',code)
      await kit.click(p,'Request connection')
    },
    async oneTime(p){
      if(await p.isVisible('#back'))await p.click('#back')
      await p.click('#connect')
      await kit.click(p,'Invite someone')
      await p.locator('#history .qr').waitFor()
      return (await p.locator('#history code').innerText()).replaceAll(' ','')
    },
    async pair(a,b){
      await kit.request(b,await kit.oneTime(a))
      for(const p of [a,b])await kit.click(p,'Codes match · Accept')
      for(const p of [a,b])await p.waitForSelector('#composer:not([hidden])')
    },
    async say(p,text){await p.fill('#message',text);await p.click('#send');await kit.line(p,text).waitFor()},
    line:(p,text)=>p.locator('.line').filter({hasText:text}),
    shot:(p,name)=>process.env.SCREEN_DIR&&p.screenshot({path:process.env.SCREEN_DIR+'/'+name+'.png'}),
    fits:p=>p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth&&[...document.querySelectorAll('dialog[open]')].every(d=>d.scrollWidth<=d.clientWidth))
  }
  const timeout=setTimeout(()=>{relay?.kill();console.error('Timed out');process.exit(2)},seconds*1000)
  void (async()=>{
    relay=spawn(process.env.TEST_RELAY||'build/interop/mobile-relay',['-managed','-registration','open','-data',path.join(dir,'data'),'-listen',address],
      {env:{...process.env,RELAY_ADMIN:randomBytes(32).toString('hex')},stdio:['ignore','ignore','inherit']})
    for(let i=0;i<60&&!await fetch(host+'/healthz').then(r=>r.ok,()=>false);i++)await delay(100)
    browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox','--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream',...args]})
    await run(kit)
    assert.deepEqual(errors,[])
  })().catch(e=>{console.error(e);process.exitCode=1}).finally(async()=>{
    clearTimeout(timeout)
    await browser?.close()
    await stopChild(relay)
    fs.rmSync(dir,{recursive:true,force:true})
  })
}
