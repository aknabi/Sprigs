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
// Whether the newest copy of a message still counts as unread, as stored.
const unread=(p,text)=>stored(p).then(value=>{
  let found
  const look=v=>{
    if(!v||typeof v!=='object')return
    if(v.body===text&&'unread' in v)found=!!v.unread
    for(const x of Object.values(v))look(x)
  }
  look(value)
  return found
})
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
  const question=alex.locator('.line',{hasText:'Are you there?'})
  await question.waitFor({state:'attached'})
  // Its chat is open behind the code, scrolled to the end. Nobody has seen it.
  const atEnd=()=>alex.evaluate(()=>{const h=document.getElementById('history');return h.clientHeight>0&&h.scrollHeight-h.scrollTop-h.clientHeight<60})
  assert.ok(await atEnd())
  const waiting=async when=>{await delay(400);assert.equal(await unread(alex,'Are you there?'),true,'read '+when)}
  await waiting('behind the code')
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
  await alex.evaluate(()=>document.dispatchEvent(new Event('visibilitychange')))
  await waiting('behind the ended code')
  await click(alex,'Done')
  await alex.getByRole('heading',{name:'Invite as Alex'}).waitFor()
  await waiting('behind the invitations')
  // A reusable one shows its limits, never its private label.
  await click(alex,'New reusable invitation')
  await alex.getByLabel('Label, only for you').fill('Landlord')
  await click(alex,'Create')
  await click(alex,'Show QR code only')
  await alex.locator('#present .qr').waitFor()
  const reusable=await showing(alex)
  assert.match(reusable.text[1],/^For up to 5 people · until /)
  assert.ok(!reusable.page.includes('Landlord')&&!reusable.page.includes(secret))
  await waiting('behind another code')
  // Uncovered at last, and read.
  await alex.keyboard.press('Escape')
  await alex.getByRole('heading',{name:'Reusable invitation'}).or(alex.locator('#sheet[open]')).first().waitFor()
  await waiting('behind the details')
  await alex.click('#close')
  await question.waitFor()
  for(let i=0;i<40&&await unread(alex,'Are you there?');i++)await delay(50)
  assert.equal(await unread(alex,'Are you there?'),false)
  assert.equal(await alex.title(),'Sprigs')
  await alex.click('#connect')
  await click(alex,'Reusable invitations')
  await alex.locator('#content .choice').filter({hasText:'Landlord'}).click()
  await click(alex,'Show QR code only')
  await alex.locator('#present .qr').waitFor()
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
  const old=(await listed(alex)).profiles.find(p=>p.id==='')
  await alex.evaluate(async()=>(await import('/ui/profiles.js')).remove(''))
  await click(alex,'Save')
  await alex.getByText('Nothing was done.',{exact:false}).waitFor()
  assert.deepEqual((await listed(alex)).profiles.map(p=>p.id),[id])
  await alex.click('#close')
  // Another identity with the same name takes the same place, while this page
  // still shows the first one. No action meant for that one may reach it.
  const again=device=>alex.evaluate(async device=>{const m=await import('/ui/profiles.js');await m.remember('','Alex',device)},device)
  await again(old.device)
  for(const act of ['Edit look · Alex','Show QR · Alex','open']){
    await alex.evaluate(()=>{document.getElementById('notice').textContent=''})
    await profiles(alex)
    const target=card(alex,'Alex')
    if(act==='open'){
      await alex.evaluate(async()=>(await import('/ui/profiles.js')).remove(''))
      await again('three')
      await target.locator('.choice').click()
    }else if(act.startsWith('Edit')){
      await alex.getByRole('button',{name:act}).click()
      await alex.getByLabel('Private label').fill('LABEL_A')
      await alex.evaluate(async()=>(await import('/ui/profiles.js')).remove(''))
      await again('three')
      await click(alex,'Save')
    }else{
      await alex.evaluate(async()=>(await import('/ui/profiles.js')).remove(''))
      await again('three')
      await alex.getByRole('button',{name:act}).click()
    }
    await alex.getByText('Nothing was done.',{exact:false}).waitFor()
    assert.deepEqual((await listed(alex)).profiles.find(p=>p.id===''),{id:'',name:'Alex',device:'three'})
    assert.equal(await alex.evaluate(()=>sessionStorage.getItem('sprigs-profile')),id)
    assert.equal(await alex.evaluate(()=>sessionStorage.getItem('sprigs-share')),null)
    await alex.waitForFunction(()=>document.querySelectorAll('.profileCard').length===2)
    await alex.click('#close')
    await again(old.device)
  }
  // Direct calls, also without an erasure in between.
  const refused=await alex.evaluate(async old=>{
    const m=await import('/ui/profiles.js'),out=[]
    await m.decorate('',old.device,{label:'Old look'})
    await m.summarize('',old.device,{alerts:'open',invites:[Date.now()+60000]})
    await m.remember('','Alex','three')
    for(const act of [()=>m.decorate('',old.device,{label:'LABEL_A'}),()=>m.summarize('',old.device,{alerts:'open',invites:[]}),
      ()=>m.handOver('',{invite:'ABCDEFGHJKLM'},old.device),()=>m.choose(old,true)])out.push(await act().then(()=>'done',e=>e.message))
    await m.badge('',7,old.device)
    sessionStorage.setItem('sprigs-share','default/'+old.device)
    out.push(m.wantsToShare('')===old.device&&'three'!==old.device,sessionStorage.getItem('sprigs-share'))
    return out
  },old)
  assert.deepEqual(refused,['gone','gone','gone','gone',true,null])
  const after=await listed(alex)
  assert.deepEqual(after.profiles.find(p=>p.id===''),{id:'',name:'Alex',device:'three'})
  assert.ok(!after.trays?.[''])
  // Listed by the release before, so nobody knows its invitations yet.
  await profiles(alex)
  assert.equal(await card(alex,'Alex').locator('.facts').innerText(),'Alerts and invitations unknown until you open it')
  await alex.click('#close')
  console.log('PASS honest facts for closed profiles, and nothing done to an erased or replaced one')
}
// Reading a picture can take longer than the next tap.
async function pictures(){
  const p=await person('Mia')
  await p.evaluate(()=>{
    const real=window.createImageBitmap.bind(window)
    window.waiting=[]
    window.createImageBitmap=async file=>{
      await new Promise(resolve=>window.waiting.push(resolve))
      return real(file)
    }
  })
  const draw=color=>p.evaluate(color=>{
    const c=document.createElement('canvas');c.width=c.height=64
    const g=c.getContext('2d');g.fillStyle=color;g.fillRect(0,0,64,64)
    return c.toDataURL('image/png').split(',')[1]
  },color).then(s=>({name:'p.png',mimeType:'image/png',buffer:Buffer.from(s,'base64')}))
  const [red,blue]=[await draw('#f00'),await draw('#00f')]
  const input=p.locator('#content input[type=file]')
  const pick=async(file,n)=>{await input.setInputFiles(file);await p.waitForFunction(n=>window.waiting.length===n,n)}
  const finish=n=>p.evaluate(n=>window.waiting[n](),n)
  const edit=async()=>{await profiles(p);await p.getByRole('button',{name:'Edit look · Mia'}).click();await p.evaluate(()=>{window.waiting.length=0})}
  const color=()=>p.evaluate(async()=>{
    const {profiles}=await (await import('/ui/profiles.js')).list(),src=profiles[0].look?.photo
    if(!src)return ''
    const img=new Image();img.src=src;await img.decode()
    const c=document.createElement('canvas');c.width=c.height=1
    const g=c.getContext('2d');g.drawImage(img,0,0,1,1)
    const [r,,b]=g.getImageData(0,0,1,1).data
    return r>200?'red':b>200?'blue':'other'
  })
  // Saving at once waits for the picture.
  await edit()
  await pick(red,1)
  await click(p,'Save')
  assert.equal(await color(),'')
  await finish(0)
  await p.locator('.profileCard').waitFor()
  assert.equal(await color(),'red')
  await p.click('#close')
  // The newer of two pictures counts, whichever is read first.
  await edit()
  await pick(red,1);await pick(blue,2)
  await finish(1)
  await p.waitForFunction(()=>true)
  await finish(0)
  await click(p,'Save')
  await p.locator('.profileCard').waitFor()
  assert.equal(await color(),'blue')
  await p.click('#close')
  // So does removing it after choosing another one.
  await edit()
  await pick(red,1)
  await click(p,'Remove photo')
  await finish(0)
  await click(p,'Save')
  await p.locator('.profileCard').waitFor()
  assert.equal(await color(),'')
  await p.click('#close')
  // And removing it while saving already waits.
  await edit()
  await pick(red,1);await finish(0)
  await p.locator('.lookPreview img').waitFor()
  await pick(blue,2)
  await click(p,'Save')
  await click(p,'Remove photo')
  await finish(1)
  await p.locator('.profileCard').waitFor()
  assert.equal(await color(),'')
  await p.click('#close')
  // Saved, then left while the picture is still being read. A later choice stays,
  // and nothing opens by itself.
  await edit()
  await pick(red,1)
  await p.getByLabel('Private label').fill('Older')
  await click(p,'Save')
  await p.click('#close')
  await profiles(p)
  await p.getByRole('button',{name:'Edit look · Mia'}).click()
  await p.getByLabel('Private label').fill('Newer')
  await click(p,'Save')
  await card(p,'Newer').waitFor()
  await p.click('#close')
  await finish(0)
  await delay(500)
  assert.equal((await listed(p)).profiles[0].look.label,'Newer')
  assert.equal(await color(),'')
  assert.ok(!await p.locator('#sheet').isVisible())
  assert.equal(await p.locator('#self strong').innerText(),'Newer')
  // Without a later choice, it is saved quietly.
  await profiles(p)
  await p.getByRole('button',{name:'Edit look · Newer'}).click()
  await p.evaluate(()=>{window.waiting.length=0})
  await pick(blue,1)
  await click(p,'Save')
  await p.click('#close')
  await finish(0)
  await p.locator('#self img').waitFor()
  assert.equal(await color(),'blue')
  assert.ok(!await p.locator('#sheet').isVisible())
  console.log('PASS the last picture choice wins, whatever is read first')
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
// Two guests of one reusable invitation never learn of each other. Long unique
// names can't turn up by chance inside a key, plain or as base64 at any offset.
async function strangers(){
  const names=['Guest-canary-one-4f1c9e77d2ab','Guest-canary-two-b80a63e5c914']
  const forms=text=>[text,...[0,1,2].map(n=>Buffer.from('x'.repeat(n)+text).toString('base64').slice(n&&4,-4))]
  const carries=(where,text)=>forms(text).some(f=>where.includes(f)||where.includes(f.replaceAll('+','-').replaceAll('/','_')))
  assert.ok(carries(Buffer.from('ab'+names[0]+'cd').toString('base64'),names[0]))
  const host=await person('Host-canary')
  await host.click('#connect')
  await click(host,'Reusable invitations')
  await click(host,'Create invitation')
  await host.getByLabel('Label, only for you').fill('Label-canary-5d02e8b7')
  await click(host,'Create')
  const code=(await host.locator('#content code').innerText()).replaceAll(' ','')
  await host.click('#close')
  const seen=[[],[]],guests=[]
  for(const [i,name] of names.entries()){
    const p=await person(name)
    p.on('response',r=>void r.text().then(text=>seen[i].push(text),()=>{}))
    await p.click('#connect')
    await p.fill('#content input',code)
    await click(p,'Request connection')
    guests.push(p)
    await click(p,'Codes match · Accept')
    const row=host.locator('nav .contact').filter({hasText:name})
    await row.first().click()
    await click(host,'Codes match · Accept')
    await p.waitForSelector('#composer:not([hidden])')
    await p.fill('#message','Text from '+name)
    await p.click('#send')
    await host.locator('.line',{hasText:'Text from '+name}).waitFor()
  }
  // Give a leak time to arrive.
  await delay(2500)
  for(const [i,p] of guests.entries()){
    const everything=[JSON.stringify(await stored(p)),await p.locator('body').innerText(),...seen[i]].join('\n')
    assert.ok(carries(everything,names[i])&&carries(everything,'Host-canary'),'the check sees what is there')
    for(const text of [names[1-i],'Label-canary-5d02e8b7'])assert.ok(!carries(everything,text),text+' reached '+names[i])
  }
  console.log('PASS guests of one invitation get neither each other’s names and messages nor its label')
}
// The badge adds up all profiles. A count found before this profile knew its own
// device must still arrive.
async function counted(){
  const ann=await person('Ann',{permissions:['notifications']}),ben=await person('Ben')
  await ann.click('#connect')
  await click(ann,'Invite someone')
  const code=(await ann.locator('#history code').innerText()).replaceAll(' ','')
  await ben.click('#connect')
  await ben.fill('#content input',code)
  await click(ben,'Request connection')
  for(const p of [ann,ben])await click(p,'Codes match · Accept')
  await ann.waitForSelector('#composer:not([hidden])')
  await ann.click('#settings')
  await click(ann,'Turn on alerts and badges')
  await ann.waitForFunction(()=>!document.getElementById('sheet').open||document.getElementById('content').textContent.includes('Turn off'))
  // Something covers the chat, so the message stays unread.
  if(!await ann.locator('#sheet').isVisible())await ann.click('#info')
  await ben.fill('#message','One for the badge')
  await ben.click('#send')
  await ann.waitForFunction(()=>document.title.startsWith('(1) '))
  const [{device}]=(await listed(ann)).profiles
  const count=async()=>(await listed(ann)).profiles[0].unread
  // A count left from before must be replaced after opening, without a new message.
  await ann.evaluate(async device=>(await import('/ui/profiles.js')).badge('',99,device),device)
  assert.equal(await count(),99)
  await ann.reload()
  await ann.waitForSelector('#app:not([hidden])')
  for(let i=0;i<50&&await count()!==1;i++)await delay(100)
  assert.equal(await count(),1)
  assert.match(await ann.title(),/^\(1\) /)
  console.log('PASS the unread count reaches the shared badge again after opening')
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
  await pictures()
  await small()
  await refused()
  await strangers()
  await counted()
  assert.deepEqual(errors,[])
}
const timeout=setTimeout(()=>{relay?.kill();console.error('Timed out');process.exit(2)},180000)
run().catch(e=>{console.error(e);process.exitCode=1}).finally(async()=>{
  clearTimeout(timeout)
  await browser?.close()
  await stopChild(relay)
  fs.rmSync(dir,{recursive:true,force:true})
})
