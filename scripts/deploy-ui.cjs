// Run from the isolated Compose test. The private token comes in through stdin.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const fs=require('node:fs')
const {randomBytes}=require('node:crypto')
const {watch,describe,guard}=require('./page-start.cjs')
guard('deploy-ui.cjs')
const token=fs.readFileSync(0,'utf8').trim()
const origin='http://127.0.0.1:'+process.env.SPRIGS_ADMIN_PORT
const remote=process.argv.includes('--https')
const restored=process.argv.includes('--restored')
const button=(p,name)=>p.getByRole('button',{name,exact:true}).click()
const check=async(p,id)=>{
  await p.evaluate(()=>document.fonts.ready)
  assert.ok(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),id+' overflows')
  if(process.env.SCREEN_DIR)await p.screenshot({path:process.env.SCREEN_DIR+'/'+id+'.png',fullPage:true})
}
async function delivery(){
 const url='http://127.0.0.1:'+process.env.SPRIGS_CLIENT_PORT
 const call=async(path,method,headers,body,want=200)=>{
  const response=await fetch((path==='/v3/admin'?origin:url)+path,{method,headers,body,redirect:'error'})
  assert.equal(response.status,want,method+' '+path)
  return response
 }
 const control=async(route,data,want)=>{
  const headers={'Content-Type':'application/json'}
  if(route==='admin')headers.Authorization='Bearer '+token
  return (await call('/v3/'+route,'POST',headers,JSON.stringify(data),want)).json()
 }
 const {enroll,peer}=require('./pilot-devices.cjs')(control,call)
 const code='ABCDEFGHJKLM'
 const sender=await peer(code,await enroll(1),'invite')
 const recipient=await peer(code,await enroll(2),'join')
 const bytes=randomBytes(1024)
 await call('/v1/envelopes/'+randomBytes(16).toString('hex'),'PUT',sender.write,bytes,201)
 assert.deepEqual(Buffer.from(await (await call('/v1/envelopes','GET',recipient.read)).arrayBuffer()),bytes)
 console.log('PASS two invited devices, pairing and opaque delivery through Compose')
}
async function run(){
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']})
 const pages=[]
 try{
  const open=async(locale='en-GB',width=1210)=>{
   const p=await browser.newPage({locale,viewport:{width,height:820}})
   p.setDefaultTimeout(7500)
   const page=watch(p,[origin])
   pages.push(page)
   await p.route('**/*',route=>new URL(route.request().url()).origin===origin?route.continue():route.abort())
   await page.open(origin+'/admin')
   await p.fill('#secret',token)
   await p.click('#unlock')
   return p
  }
  const p=await open()
  if(!restored){
   await p.waitForSelector('#setup:not([hidden])')
   await p.fill('#relayName','Cedar House')
   if(remote){
    await p.fill('#relayHost','https://bad.example.test/path')
    await p.check('#terms')
    await button(p,'Continue')
    await p.waitForSelector('#setup [role=alert]:visible')
    await p.fill('#relayHost','chat.example.test')
   }
   await check(p,remote?'domain':'local')
   await button(p,'Continue')
   assert.equal(await p.inputValue('#deviceMax'),'10')
   assert.equal(await p.inputValue('#joinMethod'),'invite')
   await check(p,'access')
   await p.click('#setup summary')
   await p.fill('#storage','1024')
   await p.fill('#target','1000')
   await check(p,'advanced')
   await button(p,'Continue')
   await button(p,'Back')
   assert.equal(await p.inputValue('#storage'),'1024')
   await button(p,'Continue')
   await check(p,remote?'review-https':'review-local')
   if(remote){
    await p.setViewportSize({width:390,height:844})
    await check(p,'review-phone')
    await p.setViewportSize({width:1210,height:820})
   }
   const other=await open('de-DE',320)
   await other.waitForSelector('#setup:not([hidden])')
   if(remote){await other.fill('#relayHost','chat.example.test');await other.check('#terms')}
   await check(other,'phone-de')
   await button(other,'Weiter')
   await other.click('#setup summary')
   await check(other,'phone-de-limits')
   await button(other,'Weiter')
   await check(other,'phone-de-review')
   await other.click('#setup .setupHead button')
   assert.equal(await other.innerText('#setup'),'')
   await other.close()
   await button(p,'Start relay')
  }
  await p.waitForSelector('#panel:not([hidden])')
  assert.equal(await p.innerText('#title'),'Cedar House')
  assert.ok(await p.isHidden('#setup'))
  assert.equal(await p.evaluate(()=>localStorage.length+sessionStorage.length),0)
  const command=async(action,settings={})=>{
   const res=await fetch(origin+'/v3/admin',{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+token},body:JSON.stringify({action,settings})})
   return [res.status,await res.json().catch(()=>({}))]
  }
  const [http,status]=await command('status')
  assert.equal(http,200)
  assert.equal(status.registry.policy.transferGiB,1000)
  assert.equal(status.mediaLimit,1024**3)
  assert.equal(status.mediaTransferLimit,50*1024**3)
  assert.equal(status.publicURL,remote?'https://chat.example.test':'')
  assert.equal(status.tls,remote)
  assert.equal(status.isolated,true)
  assert.ok(!status.registry.installation)
  assert.equal((await command('initialize'))[0],400)
  if(!restored){
   await check(p,'complete')
   const [created,entry]=await command('invite')
   assert.equal(created,201)
   assert.ok(entry.ticket)
   if(!remote)await delivery()
  }else{
    assert.equal(Object.keys(status.registry.invitations).length,1)
    if(!remote){
      assert.equal(Object.keys(status.registry.devices).length,2)
      assert.equal(status.queued,1)
    }
  }
  if(process.argv.includes('--enable-web')){
   assert.deepEqual(status.push.methods,[])
   const enable='Enable browser notifications'
   await button(p,'Manage alerts')
   await button(p,enable)
   await p.fill('#contactEmail','alerts@example.org')
   await button(p.locator('dialog'),enable)
   await p.waitForSelector('dialog',{state:'hidden'})
   await p.getByRole('button',{name:'Send test notification'}).waitFor()
   const [,enabled]=await command('status')
   assert.deepEqual(enabled.push.methods,['web'])
   assert.deepEqual(enabled.registry.invitations,status.registry.invitations)
   assert.deepEqual(enabled.registry.policy,status.registry.policy)
   console.log('PASS upgraded existing relay with browser notifications off, then enabled and preserved invitations and settings')
  }
  await button(p,'Lock')
  await p.waitForSelector('#gate:not([hidden])')
  assert.deepEqual(pages.flatMap(page=>page.errors),[])
  console.log('PASS',remote?'https':'loopback',restored?'restored settings and invitation':'browser wizard, responsive layout, access policy, storage, monthly targets, lockout')
 }finally{await browser.close()}
}
run().catch(e=>{console.error(describe(e,'deploy-ui.cjs'));process.exitCode=1})
