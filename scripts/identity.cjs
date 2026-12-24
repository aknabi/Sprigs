// Profile cards, private looks and presenting one invitation, in real browsers
// against a disposable relay.
const {chromium}=require('playwright')
const stopChild=require('./stop-child.cjs')
const {spawn}=require('node:child_process')
const {randomBytes}=require('node:crypto')
const {setTimeout:delay}=require('node:timers/promises')
const os=require('node:os'),fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict')
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'sprigs-identity-'))
const address='127.0.0.1:'+(process.env.TEST_RELAY_PORT||'18873'),host='http://'+address
let relay,browser
const errors=[],sent=[]
const secret='Night shift',hidden='SECRET-CAMERA-PLACE'
const button=(p,name)=>p.getByRole('button',{name,exact:true})
const click=(p,name)=>button(p,name).click()
const stored=(p,id='')=>p.evaluate(async id=>{
  const vault=await (await import('/ui/wire.js')).storage(id)
  vault.close()
  return vault.value
},id)
const listed=p=>p.evaluate(async()=>(await import('/ui/profiles.js')).list())
async function person(name,options={}){
  const context=await browser.newContext({locale:'en-GB',viewport:{width:1130,height:860},...options})
  await context.route(/^https?:/,route=>{
    const r=route.request()
    if(new URL(r.url()).origin!==host){errors.push('request outside the relay');return route.abort()}
    sent.push(r.url()+JSON.stringify(r.headers())+(r.postData()||''))
    return route.continue()
  })
  const p=await context.newPage()
  p.setDefaultTimeout(15000)
  p.on('pageerror',e=>errors.push(e.message))
  await p.goto(host+'/ui/')
  await join(p,name)
  return p
}
async function join(p,name){
  await p.waitForSelector('#setup:not([hidden])')
  await p.fill('#name',name)
  await p.click('#create')
  await p.waitForSelector('#app:not([hidden])')
}
const card=(p,name)=>p.locator('.profileCard').filter({has:p.locator('strong',{hasText:name})})
async function profiles(p){
  await p.click('#self')
  await p.locator('.profileCard').first().waitFor()
}
// A real picture with a comment, where cameras also keep places and names.
async function picture(p){
  const bytes=Buffer.from(await p.evaluate(()=>{
    const c=document.createElement('canvas');c.width=900;c.height=500
    const g=c.getContext('2d');g.fillStyle='#2a6';g.fillRect(0,0,900,500)
    return c.toDataURL('image/jpeg').split(',')[1]
  }),'base64')
  const text=Buffer.from(hidden),mark=Buffer.from([255,254,0,text.length+2])
  return Buffer.concat([bytes.subarray(0,2),mark,text,bytes.subarray(2)])
}
async function looks(alex,lea){
  await profiles(alex)
  assert.match(await card(alex,'Alex').innerText(),/✓ Open now/)
  assert.match(await card(alex,'Alex').locator('.facts').innerText(),/Alerts off · no active invitations/)
  await alex.getByRole('button',{name:'Edit look · Alex'}).click()
  await alex.getByLabel('Private label').fill(secret)
  await alex.getByRole('radio',{name:'Teal'}).check()
  await alex.getByRole('radio',{name:'Briefcase'}).check()
  const file=await picture(alex)
  assert.ok(file.includes(hidden))
  await alex.locator('#content input[type=file]').setInputFiles({name:'me.jpg',mimeType:'image/jpeg',buffer:file})
  await alex.locator('.lookPreview img').waitFor()
  await alex.locator('#content input[type=file]').setInputFiles({name:'bad.jpg',mimeType:'image/jpeg',buffer:Buffer.from('not a picture')})
  await alex.getByText('This picture can’t be used.',{exact:false}).waitFor()
  await click(alex,'Save')
  await card(alex,secret).waitFor()
  assert.match(await card(alex,secret).innerText(),/Contacts see Alex/)
  const [entry]=(await listed(alex)).profiles
  assert.deepEqual([entry.look.label,entry.look.accent,entry.look.symbol],[secret,'teal','work'])
  const photo=Buffer.from(entry.look.photo.split(',')[1],'base64')
  assert.ok(!photo.includes(hidden)&&photo.length<36000,'photo keeps its metadata')
  await alex.click('#close')
  assert.match(await alex.innerText('#self'),/^Night shift\s+Alex$/)
  // Connect and chat, so names travel and every request is recorded.
  await alex.click('#connect')
  await click(alex,'Invite someone')
  const code=(await alex.locator('#history code').innerText()).replaceAll(' ','')
  await lea.click('#connect')
  await lea.fill('#content input',code)
  await click(lea,'Request connection')
  for(const p of [alex,lea]){
    await click(p,'Codes match · Accept')
  }
  await alex.waitForSelector('#composer:not([hidden])')
  const where=alex.locator('#heading .where')
  assert.match(await where.innerText(),/Main\s*as Alex · Night shift/)
  await alex.fill('#message','Hello from work')
  await alex.click('#send')
  await lea.locator('.line',{hasText:'Hello from work'}).waitFor()
  assert.match(await lea.locator('#heading .where').innerText(),/as Lea$/)
  assert.ok(!(await lea.locator('body').innerText()).includes(secret))
  const state=JSON.stringify(await stored(alex))
  for(const text of [secret,'teal',entry.look.photo.slice(40,90)]){
    assert.ok(!state.includes(text),'the look is stored inside the profile')
    assert.ok(!sent.some(r=>r.includes(text)||r.includes(Buffer.from(text).toString('base64').slice(0,-3))),'the look left this browser')
  }
  await alex.reload()
  await alex.waitForSelector('#app:not([hidden])')
  await alex.locator('#self .portrait img').waitFor()
  console.log('PASS private label, colour, symbol and cleaned photo stay on the device beside the shared name')
}
const creates=()=>sent.filter(r=>r.includes('/v2/invite')||r.includes('"action":"create"')).length
// What the browser itself gives a screen reader. Unlike Playwright's snapshot,
// this leaves out everything a modal dialog makes inert.
async function exposed(p){
  const session=await p.context().newCDPSession(p)
  const {nodes}=await session.send('Accessibility.getFullAXTree')
  await session.detach()
  return nodes.filter(n=>!n.ignored).map(n=>[n.role?.value,n.name?.value,n.description?.value,n.value?.value].filter(Boolean).join(' ')).join('\n')
}
const showing=async p=>({text:(await p.locator('#present').innerText()).split('\n').filter(Boolean),tree:await p.locator('#present').ariaSnapshot(),page:await exposed(p),title:await p.title()})
async function presents(alex,lea){
  await profiles(alex)
  await click(alex,'Add profile')
  await join(alex,'A. Reader')
  const id=await alex.evaluate(()=>sessionStorage.getItem('sprigs-profile'))
  await profiles(alex)
  assert.equal(await alex.locator('.profileCard').count(),2)
  assert.equal(await alex.locator('[aria-current=true]').count(),1)
  // Ask for the other profile's code. It opens that profile and creates nothing.
  const before=creates()
  await alex.getByRole('button',{name:'Show QR · '+secret}).click()
  await alex.getByRole('heading',{name:'Invite as Alex'}).waitFor()
  await delay(500)
  assert.equal(creates(),before,'opening the screen created an invitation')
  await alex.reload()
  await alex.waitForSelector('#app:not([hidden])')
  await delay(300)
  assert.ok(!await alex.locator('#sheet').isVisible(),'a reload repeats the wish')
  await alex.locator('nav .contact').filter({hasText:'Lea'}).first().click()
  await alex.waitForSelector('#composer:not([hidden])')
  await profiles(alex)
  await alex.getByRole('button',{name:'Show QR · '+secret}).click()
  await click(alex,'New one-time code')
  await alex.locator('#present .qr').waitFor()
  const shown=await showing(alex)
  assert.equal(shown.text[0],'Alex')
  assert.match(shown.text[1],/^For one person · until /)
  assert.deepEqual(shown.text.slice(2),['Done'])
  assert.equal(shown.title,'Sprigs')
  // The whole page offers assistive technology nothing else.
  if(process.env.SHOW_TREE)console.log(shown.page)
  for(const text of [secret,'Lea','A. Reader','Hello','Profiles','unread'])assert.ok(!shown.page.includes(text),text+' is exposed beside the code')
  assert.equal((shown.tree.match(/- /g)||[]).length,5,shown.tree)
  const box=await alex.locator('#present').boundingBox()
  assert.deepEqual([box.x,box.y,box.width,box.height],[0,0,1130,860])
  if(process.env.SCREEN_DIR)await alex.screenshot({path:process.env.SCREEN_DIR+'/present.png'})
  // Late events: a message, and an invitation that arrives through another tab.
  await lea.fill('#message','Are you there?')
  await lea.click('#send')
  await alex.locator('.line',{hasText:'Are you there?'}).waitFor({state:'attached'})
  await alex.evaluate(async()=>{
    const m=await import('/ui/profiles.js')
    await m.handOver('',{invite:'ABCDEFGHJKLM'})
    new BroadcastChannel('sprigs-invitations').postMessage({type:'tray',profile:'',nonce:'1'})
  })
  for(let i=0;i<60&&!(await stored(alex)).pendingInvites;i++)await delay(100)
  assert.deepEqual((await showing(alex)).text,shown.text,'a late event covered the code')
  assert.equal(await alex.title(),'Sprigs')
  // The code works, and ends here as soon as someone has used it.
  const text=await alex.locator('#present .qr').screenshot()
  await lea.click('#connect')
  await click(lea,'Scan QR code')
  await lea.locator('#content input[type=file]').setInputFiles({name:'code.png',mimeType:'image/png',buffer:text})
  await click(lea,'Request connection')
  await alex.getByText('This invitation can’t be used anymore.').waitFor()
  assert.equal(await alex.locator('#present .qr').count(),0)
  await click(alex,'Done')
  await alex.getByRole('heading',{name:'Invite as Alex'}).waitFor()
  // A reusable one shows its limits, never its private label.
  await click(alex,'New reusable invitation')
  await alex.getByLabel('Label, only for you').fill('Landlord')
  await click(alex,'Create')
  await click(alex,'Show QR code only')
  await alex.locator('#present .qr').waitFor()
  const reusable=await showing(alex)
  assert.match(reusable.text[1],/^For up to 5 people · until /)
  assert.ok(!reusable.page.includes('Landlord')&&!reusable.page.includes(secret))
  // It ends by itself, also when the page only notices later.
  await alex.evaluate(()=>{const now=Date.now;Date.now=()=>now()+90000000;document.dispatchEvent(new Event('visibilitychange'))})
  await alex.getByText('This invitation can’t be used anymore.').waitFor()
  await alex.reload()
  await alex.waitForSelector('#app:not([hidden])')
  console.log('PASS one invitation presented alone, for the chosen profile, until it is used or expires')
  return id
}
async function cards(alex,id){
  // From the other profile this count is only an upper limit.
  await alex.evaluate(async id=>(await import('/ui/profiles.js')).switchTo(id),id)
  await alex.waitForFunction(()=>document.querySelector('#self strong')?.textContent==='A. Reader')
  await profiles(alex)
  const facts=()=>card(alex,secret).locator('.facts').innerText()
  assert.match(await facts(),/^Alerts off · up to 1 active invitation$/)
  assert.match(await card(alex,'A. Reader').locator('.facts').innerText(),/no active invitations$/)
  await alex.click('#close')
  await alex.evaluate(()=>{const now=Date.now;Date.now=()=>now()+90000000})
  await profiles(alex)
  assert.match(await facts(),/no active invitations$/)
  if(process.env.SCREEN_DIR)await alex.screenshot({path:process.env.SCREEN_DIR+'/cards.png'})
  // Erased elsewhere while its editor is open. Saving must not bring it back.
  await alex.getByRole('button',{name:'Edit look · '+secret}).click()
  await alex.evaluate(async()=>(await import('/ui/profiles.js')).remove(''))
  await click(alex,'Save')
  await alex.getByText('Not saved.',{exact:false}).waitFor()
  assert.deepEqual((await listed(alex)).profiles.map(p=>p.id),[id])
  console.log('PASS honest facts for closed profiles, and no look for an erased one')
}
async function small(){
  const p=await person('Jürgen Müller-Lüdenscheidt',{locale:'de-DE',viewport:{width:320,height:640},colorScheme:'dark'})
  await profiles(p)
  const fits=()=>p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth&&[...document.querySelectorAll('dialog[open]')].every(d=>d.scrollWidth<=d.clientWidth))
  assert.ok(await fits())
  if(process.env.SCREEN_DIR)await p.screenshot({path:process.env.SCREEN_DIR+'/cards-de.png'})
  await p.getByRole('button',{name:/^Aussehen/}).click()
  assert.ok(await fits())
  if(process.env.SCREEN_DIR)await p.screenshot({path:process.env.SCREEN_DIR+'/look-de.png'})
  await click(p,'Zurück')
  await p.getByRole('button',{name:/^QR zeigen/}).click()
  await click(p,'Neuer Einmalcode')
  await p.locator('#present .qr').waitFor()
  assert.ok(await fits())
  assert.ok((await p.locator('#present .qr').boundingBox()).width>=230)
  if(process.env.SCREEN_DIR)await p.screenshot({path:process.env.SCREEN_DIR+'/present-de.png'})
  await p.keyboard.press('Escape')
  await p.getByRole('heading',{name:'Einladen als Jürgen Müller-Lüdenscheidt'}).waitFor()
  console.log('PASS German cards, editor and code at 320 pixels in the dark, closed by keyboard')
}
// The relay may refuse a file when many people share one address.
async function refused(){
  const context=await browser.newContext({locale:'en-GB'})
  await context.route('**/ui/qr.js',route=>route.fulfill({status:429}),{times:1})
  const p=await context.newPage()
  p.setDefaultTimeout(15000)
  await p.goto(host+'/ui/connect#ABCDEFGHJKLM')
  await p.getByText('Sprigs couldn’t load completely.').waitFor()
  assert.equal(p.url(),host+'/ui/')
  await click(p,'Try again')
  await p.waitForSelector('#setup:not([hidden])')
  assert.equal(p.url(),host+'/ui/')
  await p.getByText('You opened a contact invitation.',{exact:false}).waitFor()
  console.log('PASS a refused file offers another try and keeps the invitation')
}
async function run(){
  relay=spawn(process.env.TEST_RELAY||'build/interop/mobile-relay',['-managed','-registration','open','-data',path.join(dir,'data'),'-listen',address],
    {env:{...process.env,RELAY_ADMIN:randomBytes(32).toString('hex')},stdio:['ignore','ignore','inherit']})
  for(let i=0;i<60&&!await fetch(host+'/healthz').then(r=>r.ok,()=>false);i++)await delay(100)
  browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox','--use-fake-device-for-media-stream']})
  const alex=await person('Alex'),lea=await person('Lea')
  await looks(alex,lea)
  const id=await presents(alex,lea)
  await cards(alex,id)
  await small()
  await refused()
  assert.deepEqual(errors,[])
}
const timeout=setTimeout(()=>{relay?.kill();console.error('Timed out');process.exit(2)},180000)
run().catch(e=>{console.error(e);process.exitCode=1}).finally(async()=>{
  clearTimeout(timeout)
  await browser?.close()
  await stopChild(relay)
  fs.rmSync(dir,{recursive:true,force:true})
})
