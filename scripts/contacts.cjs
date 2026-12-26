// Profiles, invitation links, QR codes, reusable invitations and private notes
// in real browsers against a disposable relay. Set BASE_RELAY to a build of the
// previous release to open an inbox that release created. Without it the same
// upgrade is rehearsed by removing everything the new client adds.
const {chromium}=require('playwright')
const stopChild=require('./stop-child.cjs')
const {spawn}=require('node:child_process')
const {randomBytes}=require('node:crypto')
const {setTimeout:delay}=require('node:timers/promises')
const os=require('node:os'),fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict')
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'sprigs-contacts-'))
const address='127.0.0.1:'+(process.env.TEST_RELAY_PORT||'18871'),host='http://'+address
const token=randomBytes(32).toString('hex')
const film=path.join(dir,'camera.y4m')
fs.writeFileSync(path.join(dir,'push.json'),'{"simulated":true}',{mode:0o600})
const current=process.env.TEST_RELAY||'build/interop/mobile-relay'
let relay,browser
const errors=[],sent=[]
async function serve(binary){
  await stopChild(relay)
  relay=spawn(binary,['-managed','-push-config',path.join(dir,'push.json'),'-registration','open,manual','-data',path.join(dir,'data'),'-listen',address],
    {env:{...process.env,RELAY_ADMIN:token},stdio:['ignore','ignore','inherit']})
  for(let i=0;i<60;i++){
    if(relay.exitCode===null&&await fetch(host+'/healthz').then(r=>r.ok,()=>false))return
    await delay(100)
  }
  throw Error('Relay did not start')
}
const button=(p,name)=>p.getByRole('button',{name,exact:true})
const click=(p,name)=>button(p,name).click()
const line=(p,text)=>p.locator('.line').filter({hasText:text})
const nav=(p,name)=>p.locator('nav .row').filter({has:p.getByText(name,{exact:true})}).first().click()
const send=async(p,text)=>{await p.fill('#message',text);await p.click('#send');await line(p,text).waitFor()}
const accept='Codes match · Accept'
const state=(p,id='')=>p.evaluate(async id=>{
  const vault=await (await import('/ui/wire.js')).storage(id)
  vault.close()
  return vault.value
},id)
async function watch(context){
  await context.route(/^https?:/,route=>{
    const r=route.request()
    if(new URL(r.url()).origin!==host){errors.push('request outside the relay: '+r.url());return route.abort()}
    sent.push({url:r.url(),headers:JSON.stringify(r.headers()),body:r.postData()||'',path:new URL(r.url()).pathname})
    return route.continue()
  })
}
async function tab(context,url=host+'/ui/'){
  const p=await context.newPage()
  p.setDefaultTimeout(15000)
  p.on('pageerror',e=>{errors.push(e.message);console.error(e)})
  await p.goto(url)
  return p
}
async function visitor(options={}){
  const context=await browser.newContext({locale:'en-GB',viewport:{width:1130,height:860},...options})
  await watch(context)
  return context
}
async function register(p,name){
  await p.fill('#name',name)
  await p.click('#create')
  await p.waitForSelector('#app:not([hidden])')
}
async function person(name,options){
  const p=await tab(await visitor(options))
  await register(p,name)
  return p
}
async function approve(a,b){
  await Promise.all([a,b].map(p=>button(p,accept).waitFor()))
  const code=await a.locator('#history code').innerText()
  assert.match(code,/^([0-9a-f]{4} ){7}[0-9a-f]{4}$/)
  assert.equal(await b.locator('#history code').innerText(),code)
  await click(a,accept)
  assert.equal(await a.isVisible('#message'),false)
  await click(b,accept)
  await Promise.all([a,b].map(p=>p.waitForSelector('#message')))
  return code
}
async function quick(a,b){
  await a.click('#connect')
  await click(a,'Invite someone')
  const code=await a.locator('#history code').innerText()
  await b.click('#connect')
  await b.fill('#content input',code)
  await click(b,'Request connection')
  return approve(a,b)
}
async function pendingReview(p){
  await p.locator('.directoryRow').filter({hasText:'Pending'}).click()
  await p.locator('#content .choice').filter({hasText:'Review an invitation'}).first().click()
}
// The compact layout shows either the list or one chat.
async function menu(p){if(await p.isVisible('#back'))await p.click('#back')}
async function reusable(p,label,uses,span='1 day'){
  await menu(p)
  await p.click('#connect')
  await click(p,'Reusable invitations')
  await click(p,'Create invitation')
  await p.getByLabel('Label, only for you').fill(label)
  await p.getByLabel('How many people can use it').selectOption(String(uses))
  await p.getByLabel('Expires after').selectOption({label:span})
  await click(p,'Create')
  await p.locator('#content .qr').waitFor()
  assert.equal(await p.locator('#content .sharedName').innerText(),'They will see your name: '+await p.locator('#self strong').textContent())
  const code=(await p.locator('#content code').innerText()).replaceAll(' ','')
  assert.match(code,/^[A-HJ-NP-Z2-9]{20}$/)
  return code
}
const claims=()=>sent.filter(r=>r.path==='/v4/contacts'&&r.body.includes('"claim"')||r.path==='/v2/join').length
// One black and white frame in the format Chromium's test camera reads.
async function filmCode(text){
  const {qrcode}=await import(path.resolve(__dirname,'../relay/ui/vendor/qrcode.mjs'))
  const code=qrcode(0,'M')
  code.addData(text,'Byte');code.make()
  const w=640,h=480,n=code.getModuleCount(),scale=Math.floor(400/(n+8)),left=Math.floor((w-n*scale)/2),top=Math.floor((h-n*scale)/2)
  const luma=Buffer.alloc(w*h,235)
  for(let y=0;y<n*scale;y++)for(let x=0;x<n*scale;x++)if(code.isDark(Math.floor(y/scale),Math.floor(x/scale)))luma[(top+y)*w+left+x]=16
  const frame=Buffer.concat([Buffer.from('FRAME\n'),luma,Buffer.alloc(w*h/2,128)])
  fs.writeFileSync(film,Buffer.concat([Buffer.from(`YUV4MPEG2 W${w} H${h} F10:1 Ip A1:1 C420jpeg\n`),...Array(10).fill(frame)]))
}

async function upgrade(){
  const context=await visitor(),old=await tab(context)
  await register(old,'Alex')
  const friend=await person('Maya')
  const legacy=!!process.env.BASE_RELAY
  await quick(old,friend)
  await send(old,'Written before the update')
  await line(friend,'Written before the update').waitFor()
  await old.fill('#message','Unfinished thought')
  await delay(300)
  const before=await old.evaluate(async()=>(await (await import('/ui/wire.js')).storage()).value)
  await old.goto(host+'/ui/mark.svg')
  if(legacy){
    assert.equal(before.peers.length,1)
    await friend.goto(host+'/ui/mark.svg')
    await serve(current)
  }else await old.evaluate(async()=>{
    sessionStorage.clear()
    await new Promise((resolve,reject)=>{const r=indexedDB.deleteDatabase('sprigs-profiles');r.onsuccess=resolve;r.onerror=reject;r.onblocked=reject})
  })
  await Promise.all([old,friend].map(p=>p.goto(host+'/ui/')))
  await nav(old,'Maya')
  await nav(friend,'Alex')
  assert.equal(await old.inputValue('#message'),'Unfinished thought')
  const after=await state(old)
  assert.deepEqual([after.identity,after.device,after.peers[0].key,after.peers[0].fingerprint],[before.identity,before.device,before.peers[0].key,before.peers[0].fingerprint])
  await send(friend,'Still the same chat')
  await line(old,'Still the same chat').waitFor()
  await old.click('#self')
  await old.locator('#content .choice').first().waitFor()
  assert.deepEqual(await old.locator('#content .profileCard strong').allInnerTexts(),['Alex'])
  assert.deepEqual(await old.evaluate(async()=>(await indexedDB.databases()).map(d=>d.name).sort()),['sprigs-profiles','sprigs-v4'])
  await old.click('#close')
  console.log('PASS '+(legacy?'inbox from the previous release':'original inbox layout')+' opens in place with its keys, chat and draft')
  return [old,friend]
}

async function openedLink(alex){
  const code=await reusable(alex,'Gardeners at the lake',2),link=host+'/ui/connect#'+code
  assert.equal(await alex.locator('#content .qr').getAttribute('role'),'img')
  await alex.click('#close')
  const before=claims()
  // A new person. The link must survive registration without being used.
  const context=await visitor({viewport:{width:390,height:844}})
  const lea=await tab(context,link)
  assert.equal(lea.url(),host+'/ui/')
  await lea.getByText('You opened a contact invitation.',{exact:false}).waitFor()
  assert.equal(await lea.evaluate(()=>[location.hash,document.referrer,JSON.stringify(sessionStorage),JSON.stringify(localStorage)].join('')),'{}{}')
  await lea.selectOption('#method','manual')
  await lea.fill('#name','Lea')
  await lea.click('#create')
  await lea.getByText('Send your request code',{exact:false}).waitFor()
  // Waiting for a relay's approval can take days and a new tab.
  await lea.reload()
  const request=(await state(lea)).pendingRequest
  const approval=await fetch(host+'/v3/admin',{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+token},body:JSON.stringify({action:'approve',id:request})})
  assert.equal(approval.status,200)
  await click(lea,'Check approval')
  await lea.getByRole('heading',{name:'Review invitation'}).waitFor()
  assert.match(await lea.innerText('#content'),/127\.0\.0\.1:\d+/)
  assert.equal((await state(lea)).peers.length,0)
  assert.equal(claims(),before,'claimed without consent')
  assert.ok(await lea.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
  // Closing the review keeps it. Nothing is redeemed by reopening the inbox.
  await lea.click('#close')
  await pendingReview(lea)
  assert.equal(claims(),before)
  await click(lea,'Request connection')
  await nav(alex,'Lea')
  await alex.getByText('Through your invitation · Gardeners at the lake').waitFor()
  const first=await approve(alex,lea)
  const sam=await person('Sam')
  await sam.click('#connect')
  await sam.fill('#content input',link)
  await click(sam,'Request connection')
  await click(sam,'Request connection')
  await nav(alex,'Sam')
  const second=await approve(alex,sam)
  assert.notEqual(first,second)
  const peers=(await state(alex)).peers.filter(p=>p.reusable)
  assert.equal(new Set(peers.flatMap(p=>[p.mine,p.theirs,p.key.pub,p.reader,p.writer])).size,10)
  await send(lea,'Only for Alex')
  await alex.locator('.jumpUnread').first().click()
  await line(alex,'Only for Alex').waitFor()
  assert.ok(!JSON.stringify(await state(sam)).includes('Only for Alex'))
  // The relay serves the page for these too. They are scrubbed, but not taken.
  for(const extra of ['?','?other=1']){
    const odd=await tab(await visitor(),host+'/ui/connect'+extra+'#'+code)
    await odd.getByText('isn’t a Sprigs invitation',{exact:false}).waitFor()
    assert.equal(odd.url(),host+'/ui/')
    assert.equal(await odd.evaluate(()=>window.takeInvitation()),'')
    assert.equal(await odd.getByText('You opened a contact invitation.',{exact:false}).count(),0)
    await odd.context().close()
  }
  // Both places are taken.
  const late=await person('Late')
  await late.click('#connect')
  await late.fill('#content input',code)
  await click(late,'Request connection')
  await late.getByText('This invitation has ended',{exact:false}).waitFor()
  assert.equal((await state(late)).peers.length,0)
  await late.click('#close')
  const private_=['Gardeners at the lake']
  for(const guest of [lea,sam])for(const text of private_)assert.ok(!JSON.stringify(await state(guest)).includes(text))
  for(const r of sent)assert.ok(!r.url.includes(code)&&!r.headers.includes(code)&&!private_.some(s=>r.body.includes(s)),'invitation or label left the browser')
  console.log('PASS link removed from the address bar, kept through registration and approval, reviewed first and used by two separate contacts')
  return {lea,sam,late}
}

// Review of 24 December: the first tab holds the exclusive writer lock.
async function heldInbox(alex,guest){
  const code=await reusable(alex,'Second tab',3)
  await alex.click('#close')
  const before=claims(),link=host+'/ui/connect#'+code
  const second=await tab(guest.context(),link)
  await second.getByText('ready to review in the tab',{exact:false}).waitFor()
  assert.equal(second.url(),host+'/ui/')
  await guest.getByRole('heading',{name:'Review invitation'}).waitFor()
  assert.equal((await state(guest)).pendingInvites[0].code,code)
  assert.equal(claims(),before)
  await click(guest,'Discard invitation')
  await second.close()
  assert.equal((await state(guest)).pendingInvites,undefined)
  // A holder that cannot answer must not lose the only copy of the code.
  const silent=await visitor()
  const holder=await tab(silent,host+'/ui/mark.svg')
  await holder.evaluate(()=>new Promise(ready=>{void navigator.locks.request('messenger-store',()=>{ready();return new Promise(()=>{})})}))
  const stranded=await tab(silent,link)
  await stranded.getByText('enter this invitation code',{exact:false}).waitFor()
  assert.equal((await stranded.locator('#status code').innerText()).replaceAll(' ',''),code)
  assert.equal(claims(),before)
  // The tray keeps it for whenever that inbox does open.
  await stranded.close()
  await holder.goto('about:blank')
  const later=await tab(silent)
  await later.getByText('You opened a contact invitation.',{exact:false}).waitFor()
  await register(later,'Later')
  await later.getByRole('heading',{name:'Review invitation'}).waitFor()
  assert.equal((await state(later)).pendingInvites[0].code,code)
  assert.equal(claims(),before)
  await silent.close()
  console.log('PASS a link opened beside a running inbox moves there for review, or stays visible, and claims nothing')
  return code
}

async function manageInvites(alex,late,code){
  await alex.click('#connect')
  await click(alex,'Reusable invitations')
  await alex.locator('#content .choice').filter({hasText:'All uses taken'}).waitFor()
  await alex.locator('#content .choice').filter({hasText:'Second tab'}).filter({hasText:'0 of 3 used'}).click()
  alex.once('dialog',d=>d.accept())
  await click(alex,'Revoke invitation')
  await alex.locator('#content .choice').filter({hasText:'Revoked'}).waitFor()
  assert.equal((await state(alex)).invites.find(i=>i.label==='Second tab').code,'')
  await alex.click('#close')
  await late.click('#connect')
  await late.fill('#content input',code)
  await click(late,'Request connection')
  await late.getByText('This invitation has ended',{exact:false}).waitFor()
  await late.click('#close')
  // Other kinds of code are named, never sent to the wrong step.
  const before=sent.length
  await late.click('#connect')
  for(const [text,message] of [['sprigs://relay/abc/def','joining a delivery service'],['https://example.org/other#'+code,'isn’t a Sprigs invitation'],['ABCD','isn’t a Sprigs invitation']]){
    await late.fill('#content input',text)
    await click(late,'Request connection')
    await late.locator('#content [role=alert]').filter({hasText:message}).waitFor()
  }
  assert.ok(!sent.slice(before).some(r=>r.path==='/v4/contacts'&&r.body.includes('claim')))
  await late.fill('#content input','https://chat.example.org/ui/connect#'+code)
  await click(late,'Request connection')
  await late.getByRole('heading',{name:'Invitation on another service'}).waitFor()
  assert.equal(await late.locator('#content a').getAttribute('href'),'https://chat.example.org/ui/connect#'+code)
  assert.equal((await state(late)).pendingInvites,undefined)
  await late.click('#close')
  console.log('PASS invitation list, revocation, service codes and links for another service')
}

async function scanning(alex,late){
  await alex.click('#connect')
  await click(alex,'Invite someone')
  await alex.locator('#history .qr').waitFor()
  assert.equal(await alex.locator('#history .sharedName').innerText(),'They will see your name: Alex')
  const picture=await alex.locator('#history .qr').screenshot()
  const code=(await alex.locator('#history code').innerText()).replaceAll(' ','')
  assert.equal(code.length,12)
  await late.click('#connect')
  await late.evaluate(()=>{navigator.mediaDevices.getUserMedia=async()=>{throw new DOMException('no','NotAllowedError')}})
  await click(late,'Scan QR code')
  await late.getByText('Camera unavailable.',{exact:false}).waitFor()
  await late.setInputFiles('#content input[type=file]',{name:'blank.svg',mimeType:'image/svg+xml',buffer:Buffer.from('nothing')})
  await late.getByText('No QR code found',{exact:false}).waitFor()
  await late.setInputFiles('#content input[type=file]',{name:'invite.png',mimeType:'image/png',buffer:picture})
  await late.getByRole('heading',{name:'Review invitation'}).waitFor()
  assert.equal((await state(late)).pendingInvites[0].code,code)
  await click(late,'Request connection')
  await approve(alex,late)
  // The same drawing, this time through a camera.
  const next=await reusable(alex,'Camera',1)
  await alex.click('#close')
  await filmCode(host+'/ui/connect#'+next)
  const eve=await person('Eve',{permissions:['camera']})
  await eve.click('#connect')
  await eve.evaluate(()=>{
    const open=navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices)
    navigator.mediaDevices.getUserMedia=async options=>window.testStream=await open(options)
  })
  const before=claims()
  // A picture with no invitation keeps the camera running. Then leave it by
  // hand, without ever closing the shared dialog.
  await filmCode('https://example.org/menu')
  await click(eve,'Scan QR code')
  await eve.getByText('isn’t a Sprigs invitation',{exact:false}).waitFor()
  assert.deepEqual(await eve.evaluate(()=>testStream.getTracks().map(t=>t.readyState)),['live'])
  await eve.evaluate(()=>{
    const native=CanvasRenderingContext2D.prototype.drawImage
    window.painted=0
    CanvasRenderingContext2D.prototype.drawImage=function(...args){painted++;return native.apply(this,args)}
  })
  await click(eve,'Enter the code instead')
  assert.ok(await eve.evaluate(()=>document.querySelector('#sheet').open))
  assert.deepEqual(await eve.evaluate(()=>testStream.getTracks().map(t=>t.readyState)),['ended'])
  await delay(400)
  const frames=await eve.evaluate(()=>painted)
  await delay(600)
  assert.equal(await eve.evaluate(()=>painted),frames,'decoder still running')
  // Permission granted after the reader has already moved on.
  await eve.evaluate(()=>{
    const open=navigator.mediaDevices.getUserMedia
    navigator.mediaDevices.getUserMedia=async options=>{
      navigator.mediaDevices.getUserMedia=open
      await new Promise(resolve=>{window.grant=resolve})
      return open(options)
    }
    window.testStream=null
  })
  await click(eve,'Scan QR code')
  await click(eve,'Enter the code instead')
  await eve.evaluate(()=>grant())
  await eve.waitForFunction(()=>window.testStream)
  await eve.waitForFunction(()=>testStream.getTracks().every(t=>t.readyState==='ended'))
  assert.ok(await eve.isVisible('#content input'))
  await filmCode(host+'/ui/connect#'+next)
  await click(eve,'Scan QR code')
  await eve.getByRole('heading',{name:'Review invitation'}).waitFor()
  assert.deepEqual(await eve.evaluate(()=>testStream.getTracks().map(t=>t.readyState)),['ended'])
  assert.equal(claims(),before)
  assert.equal((await state(eve)).pendingInvites[0].code,next)
  await click(eve,'Discard invitation')
  console.log('PASS QR codes read from a picture and a camera, camera stopped, manual entry and denied permission')
}

async function notes(alex,lea){
  await nav(alex,'Lea')
  await alex.click('#info')
  await click(alex,'Add private note')
  const note='Allergic to surprises, met at the lake'
  await alex.getByLabel('Private note').fill(note)
  await click(alex,'Save')
  await alex.locator('#sheet').waitFor({state:'hidden'})
  await send(alex,'After the note')
  await line(lea,'After the note').waitFor()
  await alex.reload()
  await nav(alex,'Lea')
  await alex.click('#info')
  assert.equal(await alex.locator('#content .note').innerText(),note)
  await alex.click('#close')
  assert.ok(!JSON.stringify(await state(lea)).includes(note))
  // Encryption would hide a leak from the relay, so check every queued event.
  const events=await alex.evaluate(async note=>{
    const net=await import('/ui/wire.js'),chat=await import('/ui/conversations.js')
    const copy=structuredClone((await net.storage()).value)
    const c=copy.peers.find(p=>p.note===note)
    chat.send(copy,c,'main','Hello')
    chat.group(copy,'Lake',[c])
    chat.offer(c,'ABCDEFGHJKLM')
    return JSON.stringify([copy.peers.map(p=>p.out),copy.groups.map(g=>g.members)])
  },note)
  assert.ok(events.includes('Hello')&&!events.includes('Allergic'))
  for(const r of sent)assert.ok(!r.body.includes('Allergic'))
  console.log('PASS private note survives a restart and stays out of messages, groups, linked copies and requests')
}

async function separateProfiles(alex,lea){
  const a=await state(alex)
  await alex.click('#self')
  await click(alex,'Add profile')
  await alex.waitForSelector('#setup:not([hidden])')
  await click(alex,'Back to Alex')
  await alex.waitForSelector('#app:not([hidden])')
  assert.deepEqual(await alex.evaluate(async()=>(await indexedDB.databases()).length),2)
  // An invitation can move to another profile, including one not created yet.
  const code=await reusable(lea,'For the work profile',1)
  await lea.click('#close')
  await alex.click('#connect')
  await alex.fill('#content input',host+'/ui/connect#'+code)
  await click(alex,'Request connection')
  await click(alex,'Use another profile')
  await click(alex,'Create a new profile')
  await alex.getByText('You opened a contact invitation.',{exact:false}).waitFor()
  await alex.selectOption('#method','open')
  await register(alex,'A. Work')
  await alex.getByRole('heading',{name:'Review invitation'}).waitFor()
  await click(alex,'Request connection')
  await menu(lea)
  await lea.locator('nav .row').filter({hasText:'A. Work'}).first().click()
  await approve(lea,alex)
  await send(alex,'From work')
  const id=await alex.evaluate(()=>sessionStorage.getItem('sprigs-profile'))
  assert.match(id,/^[0-9a-f]{32}$/)
  const work=await state(alex,id),home=await state(alex)
  for(const key of ['identity','device'])assert.notEqual(work[key].pub,home[key].pub)
  assert.deepEqual([home.identity,home.device],[a.identity,a.device])
  assert.equal(home.pendingInvites,undefined)
  assert.equal(work.peers.length,1)
  assert.ok(!JSON.stringify(work).includes('Allergic')&&!JSON.stringify(home).includes('From work'))
  assert.equal(await alex.locator('nav .contact').count(),1)
  // Two tabs can run two profiles. A third tab for a busy one offers a choice.
  const personal=await tab(alex.context(),host+'/ui/mark.svg')
  await personal.evaluate(()=>sessionStorage.setItem('sprigs-profile','default'))
  await personal.goto(host+'/ui/')
  await nav(personal,'Lea')
  const busy=await tab(alex.context())
  await busy.getByText('This inbox is open in another tab.').waitFor()
  await busy.close()
  // Every page needs about 40 files, and everyone here shares one address. A new
  // process counts from zero. The message shows that both are connected again.
  await serve(current)
  await send(lea,'Hello work')
  await line(alex,'Hello work').waitFor()
  assert.equal(await line(personal,'Hello work').count(),0)
  const names=await alex.evaluate(async()=>{
    const out=[]
    for(const {name} of await indexedDB.databases()){
      const db=await new Promise(resolve=>{const r=indexedDB.open(name);r.onsuccess=()=>resolve(r.result)})
      for(const store of db.objectStoreNames){
        const all=db.transaction(store).objectStore(store)
        const [keys,values]=await Promise.all(['getAllKeys','getAll'].map(f=>new Promise(resolve=>{const r=all[f]();r.onsuccess=()=>resolve(r.result)})))
        out.push(JSON.stringify(keys),...values.map(v=>v instanceof Uint8Array?new TextDecoder().decode(v):''))
        // The wrapping key must not leave the browser.
        for(const v of values)if(v instanceof CryptoKey)out.push(v.extractable?'EXTRACTABLE':'')
      }
      db.close()
    }
    return out.join('\n')
  })
  for(const text of ['A. Work','Alex','Lea','EXTRACTABLE'])assert.ok(!names.includes(text),text+' stored in plain text')
  // Move an invitation to a profile that is already open in another tab, with
  // a second one and an alert waiting there. None may replace another.
  const one=await reusable(lea,'First of two',1)
  await lea.click('#close')
  const two=await reusable(lea,'Second of two',1)
  await lea.click('#close')
  const before=claims()
  await personal.evaluate(async([id,code])=>{
    const profiles=await import('/ui/profiles.js')
    await Promise.all([profiles.handOver(id,{invite:code}),profiles.handOver(id,{alert:'0'.repeat(36)})])
  },[id,one])
  const mover=await tab(alex.context(),host+'/ui/mark.svg')
  await personal.click('#connect')
  await personal.fill('#content input',host+'/ui/connect#'+two)
  await click(personal,'Request connection')
  await click(personal,'Use another profile')
  await personal.locator('#content .choice').filter({hasText:'A. Work'}).click()
  await personal.getByText('ready to review in the tab',{exact:false}).waitFor()
  await alex.getByRole('heading',{name:'Review invitation'}).waitFor()
  assert.deepEqual((await state(alex,id)).pendingInvites.map(i=>i.code).sort(),[one,two].sort())
  assert.deepEqual(await alex.evaluate(async id=>(await import('/ui/profiles.js')).waiting(id),id),{invites:[],alert:''})
  assert.equal((await state(alex)).pendingInvites,undefined)
  assert.equal(claims(),before)
  await alex.click('#close')
  for(let i=0;i<2;i++){
    await alex.locator('.directoryRow').filter({hasText:'Pending'}).click()
    await alex.locator('#content .choice').filter({hasText:'Review'}).first().click()
    await click(alex,'Discard invitation')
    await alex.locator('#sheet').waitFor({state:'hidden'})
  }
  await mover.close()
  await click(personal,'Open Alex')
  await personal.waitForSelector('#app:not([hidden])')
  await nav(personal,'Lea')
  console.log('PASS separate identities, keys, storage and relay sessions, two open profiles, and invitations moved to new and open profiles')
  return {id,personal}
}

async function alerts(work,id,personal,lea){
  const context=work.context()
  await context.grantPermissions(['notifications'],{origin:host})
  const targets={},addresses=new Map()
  await context.route('**/v3/capabilities',async route=>route.fulfill({json:{...await (await route.fetch()).json(),push:['web']}}))
  await context.route('**/v3/push',async route=>{
    const r=route.request()
    if(r.method()==='GET')return route.fulfill({json:{key:Buffer.alloc(65,4).toString('base64url')}})
    if(r.method()==='POST'){
      const url=r.postDataJSON().token
      targets[r.headers()['x-device']]=url
      return route.continue({postData:JSON.stringify({provider:'simulated',token:url.split('/').at(-1)})})
    }
    return route.continue()
  })
  for(const p of [work,personal]){
    await p.evaluate(()=>{
      PushManager.prototype.subscribe=async()=>({endpoint:'https://test.invalid/'+crypto.randomUUID().replaceAll('-','')+'AAAAAAAAAAA',unsubscribe:async()=>true})
    })
    const cdp=await context.newCDPSession(p)
    cdp.on('ServiceWorker.workerRegistrationUpdated',({registrations})=>{for(const r of registrations)if(!r.isDeleted)addresses.set(r.scopeURL,r.registrationId)})
    await cdp.send('ServiceWorker.enable')
    p.cdp=cdp
    await p.click('#settings')
    await click(p,'Get alerts with this tab closed')
    await p.locator('#sheet').waitFor({state:'hidden'})
  }
  assert.equal(new Set(Object.values(targets)).size,2,'profiles share a push address')
  const scope=host+'/ui/profile/'+id+'/'
  assert.ok(addresses.has(scope)&&addresses.has(host+'/ui/'))
  // Close only the work inbox. Its worker must write its own profile and must
  // not use the tab that is showing the personal one.
  await work.goto(host+'/ui/mark.svg')
  await menu(lea)
  await nav(lea,'A. Work')
  await send(lea,'Meeting moved')
  await delay(700)
  await personal.cdp.send('ServiceWorker.deliverPushMessage',{origin:host,registrationId:addresses.get(scope),data:''})
  const shown=url=>personal.evaluate(async url=>{
    const regs=await navigator.serviceWorker.getRegistrations()
    return (await regs.find(r=>r.scope===url).getNotifications()).map(n=>[n.title,n.body])
  },url)
  for(let i=0;i<80&&!(await shown(scope)).length;i++)await delay(100)
  assert.deepEqual(await shown(scope),[['Sprigs','New message']])
  assert.deepEqual(await shown(host+'/ui/'),[])
  assert.equal(await line(personal,'Meeting moved').count(),0)
  let worker
  for(const w of context.serviceWorkers())if(await w.evaluate(()=>self.registration.scope).catch(()=>'')===scope)worker=w
  assert.ok(worker)
  const asked=worker.evaluate(async()=>{
    const [item]=await self.registration.getNotifications({tag:'inbox'})
    let address
    const opened=new Promise(resolve=>{self.clients.openWindow=async url=>{
      address=url
      resolve(url)
      for(let i=0;i<100;i++){
        const found=(await self.clients.matchAll({includeUncontrolled:true,type:'window'})).find(c=>c.url===url+'?alert-test')
        if(found)return found
        await new Promise(r=>setTimeout(r,50))
      }
    }})
    const click=new NotificationEvent('notificationclick',{notification:item})
    click.waitUntil=task=>{self.clickTask=task}
    self.dispatchEvent(click)
    return opened
  })
  assert.equal(await asked,host+'/ui/','alert reused another profile or exposed an ID')
  // A new window starts with the last used profile, here the personal one.
  const fresh=await tab(context,host+'/ui/?alert-test')
  await fresh.locator('.line.arrival').filter({hasText:'Meeting moved'}).waitFor()
  assert.equal(await fresh.evaluate(()=>sessionStorage.getItem('sprigs-profile')),id)
  assert.equal(await personal.innerText('#self strong'),'Alex')
  assert.equal(await line(personal,'Meeting moved').count(),0)
  console.log('PASS separate push addresses, and a closed profile’s alert opens that profile without touching the other')
  // Removing one profile leaves the other alone.
  await fresh.click('#self')
  await click(fresh,'Remove this profile from this browser')
  assert.ok(await button(fresh,'Erase profile').isDisabled())
  // Open one invitation of each kind, then fail to reach the relay.
  await fresh.click('#close')
  await reusable(fresh,'Left behind',3)
  await fresh.click('#close')
  await fresh.click('#connect')
  await click(fresh,'Invite someone')
  const open=(await fresh.locator('#history code').innerText()).replaceAll(' ','')
  await fresh.route('**/v4/contacts',route=>route.request().postData().includes('revoke')?route.abort():route.continue())
  await fresh.route('**/v2/cancel',route=>route.abort())
  await fresh.click('#self')
  await click(fresh,'Remove this profile from this browser')
  await fresh.fill('#content input','A. Work')
  await click(fresh,'Erase profile')
  await fresh.getByText('Nothing has been erased.',{exact:false}).waitFor()
  assert.match(await fresh.innerText('#content'),/Not revoked: 2\./)
  assert.equal((await state(fresh,id)).name,'A. Work')
  await fresh.unroute('**/v4/contacts')
  await fresh.unroute('**/v2/cancel')
  // A relay rolled back to an older release doesn’t know this path. Its next
  // update would accept the code again, so this confirms nothing.
  await fresh.route('**/v4/contacts',route=>route.fulfill({status:404}))
  await click(fresh,'Try again')
  await fresh.getByText('Not revoked: 1.',{exact:false}).waitFor()
  assert.equal((await state(fresh,id)).name,'A. Work')
  await fresh.unroute('**/v4/contacts')
  await click(fresh,'Try again')
  await fresh.getByText('This inbox is open in another tab.').waitFor()
  const left=await personal.evaluate(async()=>[(await indexedDB.databases()).map(d=>d.name).sort(),(await navigator.serviceWorker.getRegistrations()).map(r=>r.scope)])
  assert.deepEqual(left,[['sprigs-profiles','sprigs-v4'],[host+'/ui/']])
  await send(lea,'Nobody home').catch(()=>{})
  await personal.click('#self')
  await personal.locator('#content .choice').first().waitFor()
  assert.equal(await personal.locator('#content .choice').count(),1)
  await personal.click('#close')
  await personal.click('#connect')
  await personal.fill('#content input',open)
  await click(personal,'Request connection')
  await personal.getByText('This invitation doesn’t work here.',{exact:false}).waitFor()
  await personal.click('#close')
  console.log('PASS erasing waits until the relay confirms every revoked invitation')
  console.log('PASS erasing one profile removes only its keys, history and alerts')
}

async function german(){
  const p=await person('Jürgen',{locale:'de-DE',viewport:{width:320,height:700}})
  await p.click('#connect')
  await click(p,'Mehrfach nutzbare Einladungen')
  await click(p,'Einladung erstellen')
  await click(p,'Erstellen')
  await p.locator('#content .qr').waitFor()
  assert.ok(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth&&document.querySelector('#sheet').scrollWidth<=document.querySelector('#sheet').clientWidth))
  if(process.env.SCREEN_DIR)await p.screenshot({path:process.env.SCREEN_DIR+'/invite-de.png'})
  console.log('PASS German invitation screens at 320 pixels')
}
async function run(){
  await filmCode(host)
  await serve(process.env.BASE_RELAY||current)
  browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',
    args:['--no-sandbox','--use-fake-device-for-media-stream','--use-file-for-fake-video-capture='+film]})
  const [alex,maya]=await upgrade()
  const {lea,sam,late}=await openedLink(alex)
  const code=await heldInbox(alex,sam)
  await manageInvites(alex,late,code)
  await scanning(alex,late)
  await notes(alex,lea)
  if(process.env.SCREEN_DIR){
    await reusable(alex,'Book club',5)
    await alex.screenshot({path:process.env.SCREEN_DIR+'/invite.png'})
    await alex.click('#close')
  }
  const {id,personal}=await separateProfiles(alex,lea)
  // The relay allows one address 600 page files a minute, and all these people
  // share one. A new process starts counting again.
  await serve(current)
  await alerts(alex,id,personal,lea)
  await serve(current)
  await german()
  assert.deepEqual(errors,[])
}
const timeout=setTimeout(()=>{relay?.kill();console.error('Timed out');process.exit(2)},300000)
run().catch(async e=>{
  console.error(e)
  for(const c of browser?.contexts()||[])for(const p of c.pages())console.error('--- '+(await p.locator('body').innerText().catch(()=>'')).slice(-260))
  process.exitCode=1
}).finally(async()=>{
  clearTimeout(timeout)
  await browser?.close()
  await stopChild(relay)
  fs.rmSync(dir,{recursive:true,force:true})
})
