// Real network, independent browser storage, optional Swift transport. No test
// hooks in the client. Only sample identities in a disposable relay directory.
const {chromium}=require('playwright')
const {spawn}=require('node:child_process')
const {randomBytes}=require('node:crypto')
const {createInterface}=require('node:readline')
const {setTimeout:delay}=require('node:timers/promises')
const os=require('node:os'),fs=require('node:fs'),assert=require('node:assert/strict')
const dir=fs.mkdtempSync(os.tmpdir()+'/managed-chat-')
const address='127.0.0.1:'+(process.env.TEST_RELAY_PORT||'18861')
const host='http://'+address
const token=randomBytes(32).toString('hex')
const relay=spawn(process.env.TEST_RELAY||'build/interop/mobile-relay',['-managed','-registration','open,trusted','-data',dir,'-listen',address],{env:{...process.env,RELAY_ADMIN:token},stdio:['ignore','ignore','inherit']})
const errors=[]
let browser,swift
const button=(p,name)=>p.getByRole('button',{name,exact:true})
const click=(p,name)=>button(p,name).click()
const line=(p,body)=>p.locator('.line').filter({hasText:body})
const nav=(p,name)=>p.locator('nav .row').filter({hasText:name}).first().click()
const send=async(p,text)=>{await p.fill('#message',text);await p.click('#send');await line(p,text).waitFor()}
async function person(name,width=1130){
  const page=await browser.newPage({locale:'en-GB',viewport:{width,height:820}})
  page.setDefaultTimeout(15500)
  page.on('pageerror',err=>{errors.push(err.message);console.error(err.message)})
  page.on('response',resp=>{if(resp.status()>=400)console.error('relay',resp.status(),new URL(resp.url()).pathname)})
  await page.goto(host+'/ui/')
  await page.fill('#name',name)
  await page.click('#create')
  await page.waitForSelector('#app')
  return page
}
async function request(p,code){
  await p.click('#connect')
  await p.fill('#content input',code)
  await click(p,'Request connection')
}
async function pair(a,b){
  await a.click('#connect')
  await click(a,'Invite someone')
  const code=await a.innerText('code')
  await request(b,code)
  const approve='Codes match · Accept'
  await Promise.all([a,b].map(p=>button(p,approve).waitFor()))
  assert.equal(await a.innerText('code'),await b.innerText('code'))
  await click(a,approve)
  assert.equal(await a.isVisible('#message'),false)
  await click(b,approve)
  await Promise.all([a,b].map(p=>p.waitForSelector('#message')))
}
async function apple(a){
  swift=spawn(process.env.SPRIGS_SWIFT_PEER,['managed',host],{stdio:['pipe','pipe','inherit']})
  const lines=createInterface({input:swift.stdout})[Symbol.asyncIterator]()
  async function ask(command){
    if(command)swift.stdin.write(command+'\n')
    const {value}=await lines.next()
    assert.ok(value&&value!=='failed')
    return value.split('|')
  }
  await request(a,(await ask())[0])
  async function until(f){
    for(let i=0;i<35;i++){
      const v=await ask('sync')
      if(f(v))return v
      await delay(250)
    }
    throw Error('Swift sync timed out')
  }
  const v=await until(v=>v[1]==='Alex')
  await button(a,'Codes match · Accept').waitFor()
  assert.equal(await a.innerText('code'),v[0])
  await ask('approve')
  await click(a,'Codes match · Accept')
  await until(v=>v[2]==='yes')
  await ask('send')
  await nav(a,'Drinks')
  await line(a,'Thursday at seven?').waitFor()
  await send(a,'See you then')
  await until(v=>v[4]==='See you then')
  await a.reload()
  await nav(a,'Drinks')
  await line(a,'See you then').waitFor()
  assert.equal((await ask('restart'))[4],'See you then')
  console.log('PASS Swift and browser exchange encrypted topic messages, match safety codes and reload')
}
async function run(){
  browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']})
  for(let i=0;i<40;i++){try{if((await fetch(host+'/healthz')).ok)break}catch{}await delay(100)}
  const a=await person('Alex')
  if(process.env.SPRIGS_SWIFT_PEER)await apple(a)
  const b=await person('Maya'),c=await person('Sam',390)
  await pair(a,b)
  await send(a,'Tuesday works well')
  await line(b,'Tuesday works well').waitFor()
  await b.click('#newTopic')
  await b.fill('#content input','Jobs')
  await click(b,'Create topic')
  await send(b,'Coffee to prepare?')
  await nav(a,'Jobs')
  await line(a,'Coffee to prepare?').waitFor()
  await a.fill('#message','Draft to finish')
  await a.waitForTimeout(300)
  await a.reload()
  await nav(a,'Maya')
  assert.equal(await a.inputValue('#message'),'Draft to finish')
  await a.fill('#message','')
  const content=randomBytes(32000)
  await a.setInputFiles('#file',{name:'sample.bin',mimeType:'application/octet-stream',buffer:content})
  await line(b,'sample.bin').click()
  const file=b.waitForEvent('download')
  await click(b,'Download')
  assert.deepEqual(fs.readFileSync(await (await file).path()),content)
  await line(a,'sample.bin').click()
  await click(a,'Recall for everyone')
  await line(b,'Message recalled').waitFor()
  console.log('PASS browser approval, topic, persisted draft, attachment bytes and recall')
  await pair(a,c)
  await a.click('#connect')
  await click(a,'New group')
  await a.fill('#content input:not([type=checkbox])','Book club')
  await a.getByLabel('Maya').check()
  await click(a,'Invite')
  await nav(b,'Book club')
  await click(b,'Join group')
  await a.click('#info')
  await click(a,'Invite Sam')
  await c.click('#back')
  await nav(c,'Book club')
  await click(c,'Join group')
  await send(c,'Chapter four')
  await line(a,'Chapter four').waitFor()
  await nav(b,'Book club')
  await line(b,'Chapter four').waitFor()
  assert.equal(await b.locator('nav').getByText('Sam').count(),0)
  assert.equal(await c.locator('nav').getByText('Maya').count(),0)
  assert.equal(await c.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true)
  await send(b,'Page eighty')
  await line(c,'Page eighty').waitFor()
  if(process.env.SCREEN_DIR){
    await a.screenshot({path:process.env.SCREEN_DIR+'/connected.png'})
    await c.screenshot({path:process.env.SCREEN_DIR+'/compact.png'})
  }
  const admin=await browser.newPage()
  await admin.goto(host+'/ui/admin.html')
  await admin.fill('#secret',token)
  await click(admin,'Unlock')
  await admin.waitForSelector('#devices .item')
  await click(admin,'Create invitation')
  await admin.locator('#result').filter({hasText:/[\w-]{43}/}).waitFor()
  await click(admin,'Lock')
  await admin.waitForSelector('#signin')
  const spool=fs.readFileSync(dir+'/spool.json','utf8')
  for(const sample of ['Tuesday works well','Jobs','Chapter four','Book club','sample.bin'])assert.ok(!spool.includes(sample))
  assert.deepEqual(errors,[])
  console.log('PASS owner adds a member, mobile and desktop group replies, no new DM edge, operator invitation')
}
const timeout=setTimeout(()=>{swift?.kill();relay.kill();process.exit(2)},135000)
run().catch(async e=>{
  console.error(e)
  for(const c of browser?.contexts()||[])for(const p of c.pages()){
    if(p.url()===host+'/ui/')console.error((await p.locator('body').innerText()).slice(-220))
  }
  process.exitCode=1
}).finally(async()=>{
  clearTimeout(timeout)
  swift?.kill()
  await browser?.close()
  relay.kill()
  fs.rmSync(dir,{recursive:true,force:true})
})
