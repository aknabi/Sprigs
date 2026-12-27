// Standalone and optional Compose tests with disposable WebAuthn authenticators.
const {chromium}=require('playwright')
const {spawn}=require('node:child_process')
const assert=require('node:assert/strict')
const fs=require('node:fs'),os=require('node:os')
const stopChild=require('./stop-child.cjs')
const {watch,describe,guard,shown,pick}=require('./page-start.cjs')
const {hostNetworkReady}=require('./host-network.cjs')
guard('admin-passkey.cjs')
const actions=['addKey','beginJoin','beginLogin','beginRecover','beginStep','bootstrap','cancelGrant','changeRole','endSession','finish','logout','newAdmin','options','removeAdmin','removeKey','renameKey','rotateRecovery']
const {setTimeout:delay}=require('node:timers/promises')
const dir=fs.mkdtempSync(os.tmpdir()+'/sprigs-keys-')
const remote=process.argv.includes('--https')
const domain='manage.example.test'
const port=remote?process.env.SPRIGS_ADMIN_PORT:'19483'
const admin='http://127.0.0.1:'+port
const site=remote?'https://'+domain:'http://localhost:'+port
const watched=new Map()
const errors=()=>[...watched.values()].flatMap(page=>page.errors)
// Fails at once if a script is missing, instead of waiting for its controls.
const open=(p,url)=>watched.get(p).open(url)
let browser,relay,secret
async function start(){
 relay=spawn(process.env.TEST_RELAY||'build/test-relay',['-managed','-registration','invite','-public-url','https://chat.example.test','-listen','127.0.0.1:19482','-admin-listen','127.0.0.1:'+port,'-data',dir,'-operator-file',dir+'/operator'],{env:{...process.env,RELAY_ADMIN:''},stdio:['ignore','ignore','inherit']})
 for(let i=0;i<100;i++){
  if(relay.exitCode!==null)throw Error('Relay stopped')
  if(await fetch(admin+'/admin').then(r=>r.ok).catch(()=>false))return
  await delay(50)
 }
 throw Error('Relay did not start')
}
const stop=()=>stopChild(relay)
const button=(p,name)=>p.getByRole('button',{name,exact:true})
async function click(p,name){await button(p,name).click()}
const dashboard=p=>p.waitForSelector('#panel:not([hidden]) #refresh:enabled')
const state=p=>p.evaluate(()=>snapshot?.security)
async function screen(p,label){
 await p.evaluate(()=>document.fonts.ready)
 assert.ok(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth&&[...document.querySelectorAll('dialog[open]')].every(e=>e.scrollWidth<=e.clientWidth+1)),label+' overflows')
 if(process.env.SCREEN_DIR)await p.screenshot({path:process.env.SCREEN_DIR+'/'+label+'.png',fullPage:true})
}
async function page(width=390,locale='en-GB'){
 const p=await browser.newPage({locale,viewport:{width,height:844},isMobile:width<600,hasTouch:width<600})
 p.setDefaultTimeout(5500)
 watched.set(p,watch(p,[admin,site]))
 p.on('response',async r=>{
  if([admin,site].includes(new URL(r.url()).origin)&&r.url().endsWith('/v3/console')&&r.status()>=400){
    const action=r.request().postDataJSON()?.action
    if(action!=='beginJoin')console.log('Console reply',pick(actions,action,'another action'),Number(r.status()))
  }
 })
 await p.route('**/*',route=>[site,admin].includes(new URL(route.request().url()).origin)?route.continue():route.abort())
 const cdp=await p.context().newCDPSession(p)
 await cdp.send('WebAuthn.enable')
 const {authenticatorId}=await cdp.send('WebAuthn.addVirtualAuthenticator',{options:{protocol:'ctap2',transport:'internal',hasResidentKey:true,hasUserVerification:true,isUserVerified:true,automaticPresenceSimulation:true}})
 p.userVerified=flag=>cdp.send('WebAuthn.setUserVerified',{authenticatorId,isUserVerified:flag})
 return p
}
async function privateStatus(){
 return fetch(admin+'/v3/admin',{method:'POST',headers:{Authorization:'Bearer '+secret,'Content-Type':'application/json'},body:'{"action":"status"}'})
}
async function bootstrap(){
 const p=await page(1180)
 await open(p,admin+'/admin')
 await p.fill('#secret',secret);await p.click('#unlock')
 await dashboard(p)
 await click(p,'Set up passkeys')
 await p.fill('#adminName','Alex')
 if(remote){
  await p.check('#phoneAccess')
  await p.fill('#adminDomain',domain)
  await p.check('#adminTerms')
  await screen(p,'connect-iphone')
 }
 await click(p,'Get setup link')
 const link=await p.locator('#dialog a.consoleLink').getAttribute('href')
 if(remote){
  const image=p.locator('.joinQR')
  assert.ok(await image.isVisible())
  if(process.env.ZXING_JAR){
   const data=await image.getAttribute('src')
   const decoded=require('node:child_process').execFileSync('java',['-cp',process.env.ZXING_JAR,__dirname+'/ReadAdminQr.java'],{input:Buffer.from(data.split(',')[1],'base64')})
   assert.ok(decoded.toString()===link,'QR must decode to the one-time link')
   console.log('PASS QR enrollment link decoded with ZXing')
  }
 }
 assert.equal(new URL(link).origin,site)
 await p.close()
 return link
}
async function finish(p,needsCode=true){
 await click(p,'Create passkey')
 await click(p,'Confirm passkey')
 await dashboard(p)
 assert.equal(await p.evaluate(()=>localStorage.length+sessionStorage.length),0)
 if(!needsCode)return
 const code=await p.innerText('output.dialogCode')
 assert.equal(code.length,43)
 assert.ok(await p.isHidden('#close'))
 await p.keyboard.press('Escape')
 assert.ok(await p.isVisible('#savedCode'))
 assert.ok(await p.getByRole('button',{name:'Continue'}).isDisabled())
 await p.check('#savedCode');await click(p,'Continue')
 return code
}
async function join(p,link,label,needsCode=true){
 await open(p,link)
 await p.fill('#keyName',label)
 assert.equal(new URL(p.url()).hash,'')
 if(label==='My iPhone')await screen(p,'create-passkey')
 return finish(p,needsCode)
}
async function security(p){
 if(await p.locator('#menu').isVisible())await p.click('#menu')
 await click(p,'Administrators')
}
async function closeLink(p){
 const link=await p.locator('#dialog a.consoleLink').getAttribute('href')
 await p.click('#close')
 return link
}
async function signedRequest(p,data){
 return p.evaluate(async data=>{
  const r=await fetch('/v3/admin',{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+token},body:JSON.stringify(data)})
  return r.status
 },data)
}
async function lockPage(p){
 await p.locator('#lock:visible,#lockCompact:visible').click()
 await p.waitForSelector('#gate:not([hidden])')
}
// Use a real passkey challenge and proof. This reserved test endpoint fails
// server validation after confirmation, without contacting any provider.
async function testNotificationWithPasskey(p){
 await p.context().grantPermissions(['notifications'],{origin:site})
 const replies=[]
 const observe=r=>{
  if(!r.url().endsWith('/v3/admin'))return
  const cmd=r.request().postDataJSON()
  if(cmd.action==='testWebPush')replies.push(r.status())
 }
 p.on('response',observe)
 await p.evaluate(()=>{
  Notification.requestPermission=async()=>{throw Error('already allowed')}
  PushManager.prototype.subscribe=async()=>({
    endpoint:'https://test.invalid/dashboard',
    unsubscribe:async()=>{window.withdrawn=(window.withdrawn||0)+1;return true}
  })
  const get=navigator.credentials.get.bind(navigator.credentials)
  navigator.credentials.get=async()=>{
   navigator.credentials.get=get
   throw new DOMException('Cancel','NotAllowedError')
  }
 })
 const test='Send test notification'
 await click(p,test)
 await p.getByText('No test was sent.',{exact:false}).waitFor()
 await p.waitForFunction(()=>window.withdrawn===1&&!alertAttempt?.controller&&!flight)
 assert.deepEqual(replies,[428])
 await click(p,test)
 await p.getByText('delivery service is unavailable',{exact:false}).waitFor()
 await p.waitForFunction(()=>window.withdrawn===2&&!alertAttempt?.controller&&!flight)
 assert.deepEqual(replies,[428,428,409])
 assert.ok(await p.isHidden('#dialog'))
 await p.click('#refresh')
 await dashboard(p)
 await p.getByText('delivery service is unavailable',{exact:false}).waitFor()
 assert.ok(!(await p.innerText('#webAlerts')).includes('test.invalid'))
 await screen(p,'test-after-passkey')
 p.off('response',observe)
 console.log('PASS existing notification permission, cancelled passkey, verified retry and visible relay error after refresh')
}
async function run(){
 if(remote)secret=fs.readFileSync(0,'utf8').trim()
 else {await start();secret=fs.readFileSync(dir+'/operator','utf8').trim()}
 const args=['--no-sandbox','--no-proxy-server']
 if(remote){
  const pin=process.env.TEST_ADMIN_SPKI
  assert.match(pin,/^[A-Za-z0-9+/]{43}=$/,'Expected the ephemeral dashboard certificate pin')
  args.push('--host-resolver-rules=MAP '+domain+' '+process.env.SPRIGS_HTTPS_BIND,
    '--ignore-certificate-errors-spki-list='+pin)
  // The container may have been replaced a moment ago.
  await hostNetworkReady()
 }
 browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args})
 const link=await bootstrap()
 const owner=await page()
 const original=await join(owner,link,'My iPhone')
 assert.equal((await privateStatus()).status,403)
 assert.equal(await signedRequest(owner,{action:'cleanup'}),428)
 for(const action of ['enableWebPush','disableWebPush','testWebPush']){
  assert.equal(await signedRequest(owner,{action,webRevision:0}),428)
 }
 assert.equal(await owner.evaluate(()=>!!snapshot.registry.console),false)
 await click(owner,'Manage alerts')
 await click(owner,'Enable browser notifications')
 await owner.fill('#contactEmail','alerts@example.org')
 await click(owner.locator('dialog'),'Enable browser notifications')
 await owner.waitForSelector('dialog',{state:'hidden'})
 await dashboard(owner)
 await button(owner,'Send test notification').waitFor()
 const publicKey=await owner.evaluate(()=>snapshot.alertKey)
 assert.equal(publicKey.length,87)
 console.log('PASS owner passkey confirmation enables browser notifications')
 await testNotificationWithPasskey(owner)
 const reuse=await page()
 await open(reuse,link)
 await click(reuse,'Create passkey')
 await reuse.waitForSelector('#signinError:not(:empty)')
 await reuse.close()
 console.log('PASS resident passkey, confirmation, single-use enrollment and retirement of the owner token')
 if(!remote){await stop();await start()}
 else {
  const loggedOut=owner.waitForResponse(r=>r.url().endsWith('/v3/console')&&r.request().postDataJSON().action==='logout')
  await lockPage(owner)
  assert.equal((await loggedOut).status(),200)
 }
 await open(owner,site+'/admin')
 await button(owner,'Sign in with a passkey').waitFor()
 await screen(owner,'passkey-login')
 await click(owner,'Sign in with a passkey');await dashboard(owner)
 assert.equal(await owner.evaluate(()=>snapshot.alertKey),publicKey)
 await security(owner)
 await click(owner,'Invite administrator')
 await owner.fill('#newName','Petra')
 await owner.selectOption('#newRole','viewer')
 await screen(owner,'invite-admin')
 await click(owner,'Create setup link')
 const viewer=await page(320)
 const viewerCode=await join(viewer,await closeLink(owner),'Tablet')
 assert.equal(await signedRequest(viewer,{action:'invite'}),403)
 await security(viewer)
 assert.equal(await button(viewer,'Invite administrator').count(),0)
 await screen(viewer,'viewer-phone')
 await owner.click('#refresh')
 await owner.getByText('Petra',{exact:true}).waitFor()
 await screen(owner,'team-phone')
 await owner.setViewportSize({width:1220,height:900})
 await screen(owner,'team-desktop')
 await owner.locator('.securityRow').filter({hasText:'Petra · Tablet'}).getByRole('button',{name:'End session'}).click()
 await owner.locator('#dialog').getByRole('button',{name:'End session'}).click()
 await owner.waitForSelector('#dialog:not([open])',{state:'attached'})
 assert.equal(await signedRequest(viewer,{action:'status'}),403)
 await lockPage(viewer)
 await click(viewer,'Sign in with a passkey');await dashboard(viewer)
 await owner.locator('.securityRow').filter({hasText:'Petra'}).first().getByRole('button',{name:'Manage'}).click()
 await owner.selectOption('#adminRole','registrar')
 await click(owner,'Change role')
 await owner.waitForSelector('#dialog:not([open])',{state:'attached'})
 assert.equal(await signedRequest(viewer,{action:'status'}),403)
 await lockPage(viewer);await click(viewer,'Sign in with a passkey');await dashboard(viewer)
 assert.equal(await signedRequest(viewer,{action:'invite'}),201)
 assert.equal(await signedRequest(viewer,{action:'cleanup'}),403)
 console.log('PASS two administrators, signed role changes, session revocation and server-side authorization')
 await click(owner,'Add passkey')
 await owner.locator('#dialog').getByRole('button',{name:'Add passkey'}).click()
 const second=await page()
 await join(second,await closeLink(owner),'Second device',false)
 await owner.click('#refresh')
 await owner.locator('.securityRow').filter({hasText:'Second device'}).first().getByRole('button',{name:'Manage'}).click()
 await click(owner,'Remove passkey')
 await owner.locator('#dialog').getByRole('button',{name:'Remove passkey'}).click()
 await owner.waitForSelector('#dialog:not([open])',{state:'attached'})
 assert.equal(await signedRequest(second,{action:'status'}),403)
 await second.close()
 const recovery=await page()
 await open(recovery,site+'/admin');await click(recovery,'Use recovery code')
 await recovery.fill('#recoveryCode',original)
 const next=await finish(recovery)
 assert.notEqual(next,original)
 assert.equal(await signedRequest(owner,{action:'status'}),403)
 await open(owner,site+'/admin');await click(owner,'Use recovery code')
 await owner.fill('#recoveryCode',original);await click(owner,'Create passkey')
 await owner.waitForSelector('#signinError:not(:empty)')
 await owner.close()
 await security(recovery)
 await recovery.locator('.securityRow').filter({hasText:'Petra'}).first().getByRole('button',{name:'Manage'}).click()
 await click(recovery,'Remove administrator')
 await recovery.locator('#dialog').getByRole('button',{name:'Remove administrator'}).click()
 await recovery.waitForSelector('#dialog:not([open])',{state:'attached'})
 assert.equal(await signedRequest(viewer,{action:'status'}),403)
 await lockPage(recovery)
 if(remote){
  fs.writeFileSync(process.env.TEST_RECOVERY,next,{mode:0o600})
  assert.notEqual(next,viewerCode)
 }
 assert.deepEqual(errors(),[])
 console.log('PASS device removal, recovery rotation, replay refusal and administrator removal')
}
run().catch(async e=>{
 console.error(describe(e,'admin-passkey.cjs'))
 if(browser)for(const ctx of browser.contexts())for(const p of ctx.pages()){
  console.error(await shown(p))
 }
 console.error(errors());process.exitCode=1
}).finally(async()=>{await browser?.close();await stop();fs.rmSync(dir,{recursive:true,force:true})})
