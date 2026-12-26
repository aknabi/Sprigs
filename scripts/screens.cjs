// Regressions found by looking at populated phone screens. Each part names what
// its reader saw. See docs/TESTING.md.
require('./harness.cjs')(18881,async kit=>{
  const {assert,delay,click,button,person,stored,pair,say,line,request,oneTime}=kit
  const phone={viewport:{width:390,height:844},isMobile:true,hasTouch:true,permissions:['notifications','microphone']}
  const away=async p=>{if(await p.locator('#sheet').isVisible())await p.click('#close');if(await p.isVisible('#back'))await p.click('#back')}
  const setting=async(p,name)=>{await away(p);await p.click('#settings');await p.locator('#content button').filter({hasText:name}).first().click()}
  const listed=p=>p.evaluate(async()=>(await (await import('/ui/profiles.js')).list()).profiles)
  const cards=async p=>{
    await away(p);await p.click('#self');await p.locator('.profileCard').first().waitFor()
    return p.locator('.profileCard').evaluateAll(all=>Object.fromEntries(all.map(c=>[c.querySelector('strong').textContent,c.querySelector('.facts').textContent])))
  }
  const own=(p,name)=>p.waitForFunction(name=>document.querySelector('#self strong')?.textContent===name,name)
  const add=async(p,name)=>{
    await cards(p);await click(p,'Add profile')
    await p.waitForSelector('#setup:not([hidden])');await p.fill('#name',name);await p.click('#create')
    await p.waitForSelector('#app:not([hidden])');await own(p,name)
    for(let i=0;i<50&&!(await listed(p)).some(x=>x.name===name&&x.invites);i++)await delay(100)
    return p.evaluate(()=>sessionStorage.getItem('sprigs-profile'))
  }
  const go=async(p,name)=>{await cards(p);await p.locator('.profileCard').filter({hasText:name}).locator('.choice').click();await own(p,name);await delay(400)}
  const quietOf=text=>/Quiet[^·]*/.exec(text)?.[0].trim()||''
  const at=ms=>new Date(ms).toLocaleTimeString('en-GB',{hour:'2-digit',minute:'2-digit'})
  const stays=async(p,want,when)=>{
    const seen=await cards(p)
    for(const [name,text] of Object.entries(want))assert.equal(quietOf(seen[name]),text,name+' '+when)
  }

  // Every card shows the quiet time of its own profile, whichever one is open.
  const maya=await person('Ada',phone)
  const until=async(p,id='')=>at((await stored(p,id)).quiet.timed.until)
  await setting(maya,'Quiet time');await click(maya,'For 1 hour');await maya.getByText(/^Quiet until/).first().waitFor()
  const one='Quiet until '+await until(maya)
  const bob=await add(maya,'Bob')
  await stays(maya,{Ada:one,Bob:''},'while Bob, who has none, is open')
  await setting(maya,'Quiet time');await click(maya,'For 4 hours');await maya.getByText(/^Quiet until/).first().waitFor()
  const four='Quiet until '+await until(maya,bob)
  assert.notEqual(one,four)
  await stays(maya,{Ada:one,Bob:four},'while Bob is open')
  await go(maya,'Ada')
  await stays(maya,{Ada:one,Bob:four},'while Ada is open')
  const cy=await add(maya,'Cy')
  await stays(maya,{Ada:one,Bob:four,Cy:''},'while Cy is open')
  await maya.reload();await maya.waitForSelector('#app:not([hidden])');await delay(400)
  await stays(maya,{Ada:one,Bob:four,Cy:''},'after a reload')
  // A weekly time begins and ends by the clock, also on a card nobody opened since.
  await setting(maya,'Quiet time');await click(maya,'Add a time')
  await maya.getByLabel('From').fill('03:00');await maya.getByLabel('To',{exact:true}).fill('05:00');await click(maya,'Save')
  await maya.locator('#content .choice').waitFor()
  await go(maya,'Bob')
  const clock=async(p,h)=>p.evaluate(h=>{window.realNow??=Date.now;const d=new Date(window.realNow());d.setDate(d.getDate()+2);d.setHours(h,0,0,0);const shift=d-window.realNow();Date.now=()=>window.realNow()+shift},h)
  await clock(maya,2);await stays(maya,{Ada:'',Bob:'',Cy:''},'before a weekly time')
  await clock(maya,4);await stays(maya,{Ada:'',Bob:'',Cy:'Quiet until 05:00'},'during a weekly time of Cy')
  await clock(maya,6);await stays(maya,{Ada:'',Bob:'',Cy:''},'after it')
  await maya.reload();await maya.waitForSelector('#app:not([hidden])');await delay(400)
  // Turned off for good, and until turned off.
  await setting(maya,'Quiet time');await click(maya,'End quiet time now');await maya.getByText('Not quiet now').waitFor()
  await go(maya,'Ada')
  await stays(maya,{Ada:one,Bob:''},'after Bob ended his')
  await setting(maya,'Quiet time');await click(maya,'Until I turn it off');await maya.locator('.sharedName').getByText('Quiet until you turn it off').waitFor()
  await go(maya,'Bob')
  await stays(maya,{Ada:'Quiet until you turn it off',Bob:''},'with one that has no end')
  // An entry of an earlier release says nothing about quiet time. That isn't "none",
  // and never the time of the profile that is open.
  const forgetQuiet=(p,id)=>p.evaluate(async id=>{
    // Through the page's own list, as an earlier release would have left it.
    const db=await new Promise(r=>{const q=indexedDB.open('sprigs-profiles',1);q.onsuccess=()=>r(q.result)})
    const get=k=>new Promise(r=>{const q=db.transaction('list').objectStore('list').get(k);q.onsuccess=()=>r(q.result)})
    const key=await get('key'),data=await get('index'),source=await (await fetch('/ui/profiles.js')).text()
    const aad=new TextEncoder().encode(/aad=[^']*'([^']+)'/.exec(source)[1])
    const value=JSON.parse(new TextDecoder().decode(await crypto.subtle.decrypt({name:'AES-GCM',iv:data.slice(0,12),additionalData:aad},key,data.slice(12))))
    delete value.profiles.find(p=>p.id===id).quiet
    const iv=crypto.getRandomValues(new Uint8Array(12)),sealed=new Uint8Array(await crypto.subtle.encrypt({name:'AES-GCM',iv,additionalData:aad},key,new TextEncoder().encode(JSON.stringify(value))))
    const out=new Uint8Array(12+sealed.length);out.set(iv);out.set(sealed,12)
    await new Promise(r=>{const tx=db.transaction('list','readwrite');tx.oncomplete=r;tx.objectStore('list').put(out,'index')})
    db.close()
  },id)
  await forgetQuiet(maya,'')
  await setting(maya,'Quiet time');await click(maya,'For 12 hours');await maya.getByText(/^Quiet until/).first().waitFor()
  assert.equal((await cards(maya)).Ada.includes('Quiet time unknown until you open it'),true)
  await go(maya,'Ada')
  await stays(maya,{Ada:'Quiet until you turn it off'},'once opened')
  // What comes late names a device. It reaches neither a new identity in the same
  // place nor a profile that is gone.
  const late=await maya.evaluate(async id=>{
    const m=await import('/ui/profiles.js'),old=(await m.list()).profiles.find(p=>p.id===id).device
    const try_=()=>m.summarize(id,old,{alerts:'off',invites:[],quiet:{plans:[],timed:{since:1,until:null}}}).then(()=>'written',()=>'refused')
    await m.remember(id,'Cy','another device')
    const fresh=(await m.list()).profiles.find(p=>p.id===id)
    const replaced=await try_()
    await m.remove(id)
    return [fresh.quiet===undefined,replaced,await try_(),(await m.list()).profiles.some(p=>p.id===id)]
  },cy)
  assert.deepEqual(late,[true,'refused','refused',false])
  console.log('PASS every profile card keeps its own quiet time: both ways, scheduled, ended, reloaded, unknown, replaced and gone')

  // Who a message goes out as, in full, at the size it was drawn for.
  await away(maya)
  const jonas=await person('Jonas',{permissions:['microphone']})
  await maya.evaluate(async()=>{const m=await import('/ui/profiles.js'),p=(await m.list()).profiles.find(p=>p.id==='');await m.decorate('',p.device,{label:'Friends and family',accent:'teal',symbol:'leaf',photo:''},Date.now())})
  await maya.reload();await maya.waitForSelector('#app:not([hidden])')
  const phoneCode=async p=>{
    await away(p);await p.click('#connect');await p.locator('#content').getByRole('button',{name:'Invite someone',exact:true}).click()
    await p.locator('#history .qr').waitFor();return (await p.locator('#history code').innerText()).replaceAll(' ','')
  }
  kit.oneTime=phoneCode
  await pair(maya,jonas)
  const cue=p=>p.evaluate(()=>{
    const box=n=>n.getBoundingClientRect(),icon=box(document.querySelector('#heading .sender .portrait')),text=document.querySelector('#heading .sender>span:last-child'),head=box(document.querySelector('#heading'))
    const t=box(text)
    return {icon:[Math.round(icon.width),Math.round(icon.height)],text:text.textContent,cut:text.scrollHeight>text.clientHeight+1||text.scrollWidth>text.clientWidth+1,
      inside:t.right<=head.right+1&&t.bottom<=box(document.querySelector('header.bar')).bottom+1,wide:document.documentElement.scrollWidth>innerWidth,
      header:Math.round(box(document.querySelector('header.bar')).height),buttons:[...document.querySelectorAll('header.bar>.icon')].filter(b=>b.offsetWidth).map(b=>Math.round(Math.min(box(b).width,box(b).height)))}
  })
  const whole=async(p,want,when)=>{
    const c=await cue(p)
    assert.equal(c.text,want,when);assert.deepEqual(c.icon,[18,18],when)
    assert.deepEqual([c.cut,c.inside,c.wide],[false,true,false],when+' '+JSON.stringify(c))
    assert.ok(c.buttons.every(n=>n>=44),when)
    // The same words for a screen reader, whatever fits.
    assert.ok((await p.locator('#heading').evaluate(n=>n.textContent)).includes(want),when)
    return c
  }
  // 195 and 260 are 390 at 200 % and 150 % zoom.
  for(const width of [390,360,320,260,195]){
    await maya.setViewportSize({width,height:844});await delay(150)
    await whole(maya,'as Ada · Friends and family',width+' px')
  }
  await maya.setViewportSize({width:390,height:844})
  assert.deepEqual((await cue(jonas)).icon,[18,18],'desktop')
  // The longest name.
  const long=await person('Maximiliane Alexandra Schmidt-Rottenburg',{...phone,locale:'de-DE'})
  const theirs=await phoneCode(jonas);await away(long);await long.click('#connect');await long.fill('#content input',theirs);await click(long,'Kontakt anfragen')
  await long.getByRole('button',{name:'Codes stimmen überein · Annehmen'}).click();await click(jonas,'Codes match · Accept');await long.waitForSelector('#composer:not([hidden])')
  for(const width of [390,320,195]){
    await long.setViewportSize({width,height:844});await delay(150)
    await whole(long,'als Maximiliane Alexandra Schmidt-Rottenburg','German, '+width+' px')
  }
  // In a group, beside a long topic name.
  await long.setViewportSize({width:390,height:844})
  await jonas.click('#connect');await click(jonas,'New group');await jonas.getByLabel('Group name').fill('Nachbarschaft und Gemeinschaftsgarten am Fluss')
  const secure=jonas.getByLabel('Chat while the owner is offline');if(await secure.count()&&await secure.isChecked())await secure.uncheck()
  await jonas.locator('#content label').filter({hasText:'Ada'}).locator('input').check();await click(jonas,'Invite');await jonas.locator('#sheet').waitFor({state:'hidden'})
  await away(maya);await maya.locator('.directoryRow').filter({hasText:'Pending'}).click();await maya.locator('#content .choice').filter({hasText:'Nachbarschaft'}).click();await click(maya,'Join group')
  await maya.waitForSelector('#composer:not([hidden])')
  await maya.click('#newTopic');await maya.locator('#content input').first().fill('Wer gießt im August die Tomaten und Bohnen?');await maya.locator('#content .primary').click()
  for(const width of [390,320,260]){
    await maya.setViewportSize({width,height:844});await delay(150)
    await whole(maya,'as Ada · Friends and family','group, '+width+' px')
  }
  await maya.setViewportSize({width:390,height:844})
  await kit.shot(maya,'sender-group')
  await away(maya);await maya.locator('nav .contact').filter({hasText:'Jonas'}).first().locator('.row').first().click()
  await jonas.locator('nav .contact').filter({hasText:'Ada'}).first().locator('.row').first().click()
  console.log('PASS the sender cue keeps its size and says everything: narrow, enlarged, long, German and in a group')

  // A received voice message gets its real bars the first time it is played.
  const shape=p=>p.locator('.line.spoken').last().locator('.bars i').evaluateAll(b=>b.map(i=>i.style.height).join())
  const flat=s=>new Set(s.split(',')).size===1
  // With `id`, the recording gets this one instead of a random one.
  const speak=async(p,ms,id)=>{
    await p.locator('#send').click();await p.locator('#voice').getByText('Recording',{exact:true}).waitFor();await delay(ms)
    await p.evaluate(id=>{if(id){window.realID=crypto.randomUUID;crypto.randomUUID=()=>id}},id);await click(p,'Stop')
    await p.locator('#voice .voice').waitFor();await p.evaluate(()=>{if(window.realID)crypto.randomUUID=window.realID.bind(crypto)});await p.locator('#voice').getByRole('button',{name:'Send',exact:true}).click();await p.locator('#voice').waitFor({state:'hidden'})
  }
  await speak(jonas,2600)
  const got=maya.locator('.line.spoken').last();await got.waitFor()
  assert.ok(flat(await shape(maya)),'unknown before it was fetched')
  assert.equal(await got.locator('.time').innerText(),'')
  // Another speed was chosen before. It holds.
  await got.getByRole('button',{name:'Speed 1×'}).click()
  await got.evaluate(n=>{window.sameNode=n})
  await got.getByRole('button',{name:'Play voice message'}).click()
  await got.getByRole('button',{name:'Pause'}).waitFor()
  assert.ok(await maya.evaluate(()=>window.sameNode.isConnected),'nothing was drawn again')
  const heard=await shape(maya)
  assert.ok(!flat(heard),'its bars appear without a reload')
  assert.equal(await jonas.locator('.line.spoken').last().locator('.bars i').count(),40)
  assert.equal(heard,await shape(jonas),'the same bars as its sender sees')
  assert.match(await got.locator('.time').innerText(),/^0:0\d \/ 0:02$/)
  await got.getByRole('button',{name:'Speed 1.5×'}).waitFor()
  await got.getByRole('button',{name:'Pause'}).click()
  // Seeking uses the length that was just learned.
  const range=got.getByRole('slider',{name:'Position in the voice message'})
  assert.ok(Math.abs(await range.evaluate(n=>Number(n.max))-2.6)<.5)
  await range.evaluate(n=>{n.value=Number(n.max)/2;n.dispatchEvent(new Event('input'))})
  await maya.waitForFunction(()=>[...document.querySelectorAll('.line.spoken .bars i')].filter(b=>b.classList.contains('played')).length>=15)
  const played=await got.locator('.bars i.played').count()
  assert.ok(played>=17&&played<=23,'half is half: '+played)
  // Drawn again while it is still being stored, or if storing it is refused.
  await maya.reload();await maya.waitForSelector('#app:not([hidden])');if(await maya.locator('nav .contact').first().isVisible())await maya.locator('nav .contact').first().locator('.row').first().click()
  await got.waitFor();assert.equal(await shape(maya),heard,'kept for next time')
  await speak(jonas,1500);await maya.waitForFunction(()=>document.querySelectorAll('.line.spoken').length===2)
  await maya.evaluate(()=>{const put=IDBObjectStore.prototype.put;window.allow=()=>{IDBObjectStore.prototype.put=put};IDBObjectStore.prototype.put=function(){throw new DOMException('no','QuotaExceededError')}})
  await got.getByRole('button',{name:'Play voice message'}).click();await maya.waitForFunction(()=>new Set([...document.querySelectorAll('.line.spoken')].at(-1).querySelectorAll('.bars i').values().map(b=>b.style.height)).size>1)
  await maya.evaluate(()=>window.allow())
  await say(jonas,'Drawn again');await line(maya,'Drawn again').waitFor()
  assert.ok(!flat(await shape(maya)),'also when it could not be stored')

  // A sender chooses the ID of a message. The same one in another chat shares nothing.
  const kim=await person('Kim',{permissions:['microphone']})
  await pair(maya,kim)
  const taken=(await stored(maya)).peers.find(p=>p.name==='Jonas').lines.find(l=>l.file).id
  await speak(kim,1200,taken);await maya.locator('.line.spoken').waitFor()
  const open=async name=>{await away(maya);await maya.locator('nav .contact').filter({hasText:name}).first().locator('.row').first().click();await maya.locator('.line.spoken').first().waitFor()}
  await open('Jonas')
  await maya.locator('.line.spoken').first().getByRole('button',{name:'Play voice message'}).click()
  await maya.locator('.line.spoken').first().getByRole('button',{name:'Pause'}).waitFor()
  await open('Kim')
  assert.ok(flat(await shape(maya)),'the bars of another chat')
  assert.equal(await maya.locator('.line.spoken').getByRole('button',{name:'Pause'}).count(),0,'the sound of another chat')
  assert.equal(await maya.locator('.line.spoken .time').innerText(),'')
  const twin=await maya.evaluate(async()=>{
    const vault=await (await import('/ui/wire.js')).storage(),v=vault.value
    vault.close()
    return v.peers.map(p=>[p.name,p.lines.filter(l=>l.file).map(l=>l.id)])
  })
  assert.equal(new Set(twin.flatMap(t=>t[1])).size,2,'two chats really hold the same ID')
  console.log('PASS a received voice message shows its bars, length and position at its first play, stored or not')
},{seconds:170})
