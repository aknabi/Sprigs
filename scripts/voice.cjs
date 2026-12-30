// Voice messages in real browsers: recording for review, playing, writing out on the
// device, keeping and cleanup. The microphone is Chromium's test tone. See docs/TESTING.md.
require('./harness.cjs')(18879,async kit=>{
  const {assert,delay,click,button,person,stored,pair,say,line,sent,shot}=kit
  // Every microphone this page opened, and a recognizer that is made up. It answers
  // only if it is asked to stay on the device.
  const setup=(status,deaf)=>`
    window.mics=[]
    const real=navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices)
    navigator.mediaDevices.getUserMedia=async o=>{if(window.slowMic)await window.slowMic;const s=await real(o);window.mics.push(s);return s}
    window.heard=[]
    // Holds one step of the work until the test lets it go on.
    window.stops={}
    window.stopAt=name=>{window.stops[name]=new Promise(r=>{window.go=()=>{delete window.stops[name];r()}});window.reached=''}
    const step=async name=>{if(window.stops[name]){window.reached=name;await window.stops[name]}}
    window.contexts=[]
    window.AudioContext=class extends AudioContext{
      constructor(...a){super(...a);window.contexts.push(this)}
      async decodeAudioData(d){await step('decode');return super.decodeAudioData(d)}
      async resume(){await step('resume');return super.resume()}
    }
    const read=OfflineAudioContext.prototype.decodeAudioData
    OfflineAudioContext.prototype.decodeAudioData=async function(d){const first=window.stops.review;if(first)await first;return read.call(this,d)}
    window.SpeechRecognition=class extends EventTarget{
      static async available(o){window.heard.push(['available',o.processLocally]);await step('available');return o.processLocally?${JSON.stringify(status)}:'available'}
      static async install(){window.heard.push(['install']);return true}
      get processLocally(){return this.local||false}
      set processLocally(v){this.local=v}
      start(track){
        // As a browser that takes a track refuses anything else.
        if(${deaf}){window.heard.push(['microphone']);return}
        if(!track?.kind)throw new TypeError('not a track')
        window.heard.push(['start',this.local,this.lang,track?.kind])
        if(!this.local)throw Error('would leave the device')
        this.timer=setTimeout(()=>this.onresult?.({resultIndex:0,results:[Object.assign([{transcript:' Meet at the boathouse '}],{isFinal:true})]}),50)
      }
      stop(){this.onend?.()}
      abort(){clearTimeout(this.timer);window.heard.push(['abort']);this.onend?.()}
    }`
  const ready=async(name,status,options,deaf=false)=>{
    const p=await person(name,options)
    await p.addInitScript(setup(status,deaf))
    await p.reload()
    await p.waitForSelector('#app:not([hidden])')
    return p
  }
  const ann=await ready('Ann','available'),ben=await ready('Ben','downloadable')
  await pair(ann,ben)
  const send=p=>p.locator('#send'),panel=p=>p.locator('#voice'),live=p=>p.evaluate(()=>window.mics.some(s=>s.getTracks().some(t=>t.readyState==='live')))
  const label=p=>send(p).getAttribute('aria-label')

  // One button, for whichever makes sense.
  assert.equal(await label(ann),'Record voice message')
  await ann.focus('#message')
  await ann.keyboard.press('Enter')
  await delay(200)
  assert.equal(await panel(ann).isVisible(),false,'Enter in an empty message records nothing')
  await ann.fill('#message','Hi')
  assert.equal(await label(ann),'Send')
  await ann.fill('#message','')
  assert.equal(await label(ann),'Record voice message')
  // Hands-free. It goes on without holding anything, and ends for review.
  const before=sent.length
  await send(ann).click()
  await panel(ann).getByText('Recording',{exact:true}).waitFor()
  assert.equal(await ann.isVisible('#message'),false)
  await delay(1300)
  assert.ok(await panel(ann).locator('.bars.live i').evaluateAll(b=>b.some(i=>parseFloat(i.style.height)>12)),'the bars follow the voice')
  await shot(ann,'voice-recording')
  await click(ann,'Stop')
  const review=panel(ann).locator('.voice')
  await review.waitFor()
  assert.equal(await live(ann),false,'the microphone is off')
  assert.match(await review.locator('.time').innerText(),/^0:00 \/ 0:01$/)
  await shot(ann,'voice-review')
  await panel(ann).getByRole('button',{name:'Play voice message'}).click()
  await panel(ann).getByRole('button',{name:'Pause'}).waitFor()
  await panel(ann).getByRole('button',{name:'Speed 1×'}).click()
  await panel(ann).getByRole('button',{name:'Speed 1.5×'}).click()
  await panel(ann).getByRole('button',{name:'Speed 2×'}).click()
  await panel(ann).getByRole('button',{name:'Play voice message'}).waitFor()
  await panel(ann).getByRole('slider',{name:'Position in the voice message'}).focus()
  await ann.keyboard.press('End')
  await click(ann,'Discard')
  assert.equal(await ann.isVisible('#message'),true)
  assert.ok(!sent.slice(before).some(r=>r.includes('/v3/media/')),'nothing leaves before Send')
  console.log('PASS one button records or sends, and a recording ends in a review that can be discarded')

  // Leaving stops the microphone at once. The recording waits where it was made.
  const cy=await person('Cy')
  await pair(cy,ann)
  const chat=(p,name)=>p.locator('nav .contact').filter({hasText:name}).locator('.row').first().click()
  await chat(ann,'Ben')
  await send(ann).click()
  await panel(ann).getByText('Recording',{exact:true}).waitFor()
  await delay(900)
  await chat(ann,'Cy')
  assert.equal(await panel(ann).isVisible(),false)
  await ann.waitForFunction(()=>!window.mics.some(s=>s.getTracks().some(t=>t.readyState==='live')))
  assert.equal(await label(ann),'Record voice message')
  await chat(ann,'Ben')
  await review.waitFor()
  // Permission that comes after its question was left opens no microphone.
  await click(ann,'Discard')
  await ann.evaluate(()=>{window.slowMic=new Promise(r=>window.allowNow=r)})
  await send(ann).click()
  await panel(ann).getByText('Waiting for microphone…').waitFor()
  await chat(ann,'Cy')
  await ann.evaluate(()=>window.allowNow())
  await delay(500)
  assert.equal(await live(ann),false)
  assert.equal(await panel(ann).isVisible(),false)
  await chat(ann,'Ben')
  assert.equal(await panel(ann).isVisible(),false)
  // A recording that is still being read is replaced by nothing, and can be discarded.
  const take=async ms=>{
    await send(ann).click()
    await panel(ann).getByText('Recording',{exact:true}).waitFor()
    await delay(ms)
    await click(ann,'Stop')
  }
  await ann.evaluate(()=>window.stopAt('review'))
  await take(700)
  await panel(ann).getByText('Preparing the recording…').waitFor()
  assert.equal(await send(ann).isVisible(),false,'nothing else can be recorded here')
  await ann.evaluate(()=>window.go())
  await review.waitFor()
  await click(ann,'Discard')
  await ann.evaluate(()=>{window.stopAt('review');window.goFirst=window.go})
  await take(700)
  await click(ann,'Discard')
  await ann.evaluate(()=>{delete window.stops.review})
  await take(2100)
  await review.waitFor()
  assert.match(await review.locator('.time').innerText(),/0:02$/)
  await ann.evaluate(()=>window.goFirst())
  await delay(500)
  assert.match(await review.locator('.time').innerText(),/0:02$/,'the first one, read late, replaces nothing')
  await click(ann,'Discard')
  await ann.evaluate(()=>{window.stopAt('review');window.goFirst=window.go})
  await take(700)
  await click(ann,'Discard')
  await ann.evaluate(()=>window.goFirst())
  await delay(500)
  assert.equal(await panel(ann).isVisible(),false,'and comes back from nowhere')
  // A refusal says so and leaves the message field.
  await ann.evaluate(()=>{const r=navigator.mediaDevices.getUserMedia;navigator.mediaDevices.getUserMedia=async()=>{navigator.mediaDevices.getUserMedia=r;throw new DOMException('no','NotAllowedError')}})
  await send(ann).click()
  await ann.getByText('Recording unavailable. Check your microphone permission.').waitFor()
  assert.equal(await ann.isVisible('#message'),true)
  // Sending that fails keeps the recording for another try.
  await send(ann).click()
  await panel(ann).getByText('Recording',{exact:true}).waitFor()
  await delay(1200)
  await click(ann,'Stop')
  await review.waitFor()
  const deliver=()=>panel(ann).getByRole('button',{name:'Send',exact:true}).click()
  await ann.route('**/v3/media/*',route=>route.abort(),{times:1})
  await deliver()
  await ann.locator('#notice:not([hidden])').waitFor()
  await review.waitFor()
  await deliver()
  await panel(ann).waitFor({state:'hidden'})
  const mine=ann.locator('.line.spoken'),theirs=ben.locator('.line.spoken')
  await mine.waitFor()
  await theirs.waitFor()
  console.log('PASS leaving stops the microphone, late permission opens none, and a failed send keeps the recording')

  // Ben plays it. Nothing was fetched before, and the bars stay on his device.
  const fetched=()=>sent.filter(r=>r.includes('/v3/media/')).length,seen=fetched()
  await delay(500)
  assert.equal(fetched(),seen)
  const voice=async p=>(await stored(p)).peers.flatMap(x=>x.lines).find(l=>l.file)
  assert.equal((await voice(ben)).wave,undefined)
  await theirs.getByRole('button',{name:'Play voice message'}).click()
  await theirs.getByRole('button',{name:'Pause'}).waitFor()
  assert.equal(fetched(),seen+1)
  await ben.waitForFunction(async()=>{const v=await (await import('/ui/wire.js')).storage();v.close();return v.value.peers[0].lines.some(l=>/^[0-9a-f]{40}$/.test(l.wave))})
  // A new message draws everything again. The sound goes on.
  await say(ann,'While it plays')
  await line(ben,'While it plays').waitFor()
  await theirs.getByRole('button',{name:'Play voice message'}).waitFor()
  assert.equal((await voice(ben)).wave,(await voice(ann)).wave,'both draw the same bars')
  await shot(ben,'voice-line')
  // A language that would have to be downloaded first is not offered.
  assert.equal(await button(ben,'Write out on this device').count(),0)
  assert.ok(!(await ben.evaluate(()=>window.heard)).some(h=>h[0]==='install'||h[1]===false))
  console.log('PASS a voice message is fetched only when played, and its bars are drawn on this device')

  // Written out on the device, found by the search, and gone with a recall.
  await click(ann,'Write out on this device')
  await mine.getByText('Meet at the boathouse',{exact:true}).waitFor()
  const heard=await ann.evaluate(()=>window.heard)
  assert.ok(heard.every(h=>h[1]!==false)&&heard.some(h=>h[0]==='start'&&h[1]===true&&h[3]==='audio'))
  await chat(ann,'Cy')
  await ann.fill('#search','boathouse')
  await ann.locator('nav .contact').filter({hasText:'Meet at the boathouse'}).locator('.row').first().click()
  await ann.locator('.line.spoken.arrival').waitFor()
  await ann.fill('#search','')
  await shot(ann,'voice-words')
  assert.ok(!sent.some(r=>/boathouse/i.test(r)))
  await say(ann,'Not a word about it')
  await line(ben,'Not a word about it').waitFor()
  assert.ok(!JSON.stringify(await stored(ben)).includes('boathouse'))
  const more=p=>p.locator('.line.spoken').getByRole('button',{name:'More for this voice message'}).click()
  await more(ann)
  await click(ann,'Delete written text')
  await mine.getByText('Meet at the boathouse').waitFor({state:'detached'})
  // Cancelling works at every step, at once, and nothing starts or stays open after it.
  let letGo=()=>{}
  await ann.route('**/v3/media/*',async route=>{
    if(await ann.evaluate(()=>window.stops.download&&(window.reached='download')))await new Promise(r=>{letGo=r})
    return route.continue().catch(()=>{})
  })
  for(const at of ['download','available','decode','resume','listening']){
    await ann.evaluate(at=>{document.getElementById('notice').hidden=true;window.heard=[];window.contexts=[];window.reached='';if(at!=='listening')window.stopAt(at)},at)
    await click(ann,'Write out on this device')
    await ann.waitForFunction(at=>at==='listening'?window.heard.some(h=>h[0]==='start'):window.reached===at,at)
    await click(ann,'Cancel')
    await button(ann,'Write out on this device').waitFor({timeout:1000})
    await ann.evaluate(at=>{if(at!=='listening')window.go()},at)
    letGo()
    await delay(600)
    const after=await ann.evaluate(()=>({heard:window.heard.map(h=>h[0]),open:window.contexts.filter(c=>c.state!=='closed').length}))
    assert.equal(after.heard.filter(h=>h==='start').length,at==='listening'?1:0,at)
    assert.equal(after.heard.includes('abort'),at==='listening',at)
    assert.equal(after.open,0,at+': no audio stays open')
    assert.equal((await voice(ann)).words,undefined,at)
    assert.equal(await ann.locator('#notice').isVisible(),false,at)
  }
  await ann.unroute('**/v3/media/*')
  console.log('PASS words stay on the device, are found by the search and can be deleted')

  // Kept here, it outlives the service's copy.
  await more(ben)
  await click(ben,'Keep on this device')
  await theirs.getByText(/^Kept · /).waitFor()
  await ben.reload()
  await ben.waitForSelector('#app:not([hidden])')
  await ben.route('**/v3/media/*',route=>route.fulfill({status:404}))
  await chat(ben,'Ann')
  await theirs.getByRole('button',{name:'Play voice message'}).click()
  await theirs.getByRole('button',{name:'Pause'}).waitFor()
  const copies=p=>p.evaluate(async()=>{const v=await (await import('/ui/wire.js')).storage();const n=await v.media.size();v.close();return n})
  assert.ok(await copies(ben)>1000)
  await ben.unroute('**/v3/media/*')
  await more(ben)
  await click(ben,'Stop keeping it here')
  await theirs.getByText(/^Kept · /).waitFor({state:'detached'})
  // Wishes while its download is under way: the same one twice, and a change of mind.
  const slow=async()=>{let go;const gate=new Promise(r=>{go=r});await ben.route('**/v3/media/*',async route=>{await gate;return route.continue()});return go}
  let finish=await slow()
  await more(ben)
  await ben.evaluate(()=>{const b=[...document.querySelectorAll('#content button')].find(b=>b.textContent==='Keep on this device');b.click();b.click()})
  await more(ben)
  await button(ben,'Stop keeping it here').waitFor()
  await ben.click('#close')
  finish()
  await theirs.getByText(/^Kept · /).waitFor()
  await delay(500)
  assert.equal((await voice(ben)).keep,true,'twice is still yes')
  assert.ok(await copies(ben)>1000)
  await ben.unroute('**/v3/media/*')
  await more(ben)
  await click(ben,'Stop keeping it here')
  await theirs.getByText(/^Kept · /).waitFor({state:'detached'})
  finish=await slow()
  await more(ben)
  await click(ben,'Keep on this device')
  await more(ben)
  await click(ben,'Stop keeping it here')
  finish()
  await delay(1500)
  assert.equal((await voice(ben)).keep,undefined,'the last wish counts')
  assert.equal(await copies(ben),0)
  await ben.unroute('**/v3/media/*')
  // Another change sweeps unneeded copies just when this one has arrived.
  await say(ben,'Delete me')
  await ben.evaluate(()=>{const e=crypto.subtle.encrypt.bind(crypto.subtle);window.held=new Promise(r=>{window.release=()=>{window.held=null;r()}});crypto.subtle.encrypt=async(...a)=>{if(window.held)await window.held;return e(...a)}})
  await line(ben,'Delete me').click()
  await click(ben,'Delete for me')
  if(await ben.locator('#sheet').isVisible())await ben.click('#close')
  await more(ben)
  await click(ben,'Keep on this device')
  for(let i=0;i<60&&!await copies(ben);i++)await delay(50)
  assert.ok(await copies(ben)>1000)
  await ben.evaluate(()=>window.release())
  await theirs.getByText(/^Kept · /).waitFor()
  await delay(800)
  assert.equal((await voice(ben)).keep,true)
  assert.ok(await copies(ben)>1000,'a sweep spares what is being kept')
  // Cleanup is off. Turned on, it says what goes, and Keep wins.
  const privacy=async p=>{
    if(await p.locator('#sheet').isVisible())await p.click('#close')
    await p.click('#settings')
    await p.locator('#content button').filter({hasText:'Privacy and storage'}).click()
  }
  const month=async(p,agree)=>{
    // A month later, with or without the service saying so too.
    if(agree)await p.route(/\/v[13]\//,async route=>{
      if(route.request().url().includes('/v3/media/'))return route.fulfill({status:404})
      try{
        const reply=await route.fetch()
        await route.fulfill({response:reply,headers:{...reply.headers(),date:new Date(Date.now()+31*86400000).toUTCString()}})
      }catch{ /* The page closed meanwhile. */ }
    })
    await p.evaluate(()=>{if(!window.moved){window.moved=true;const now=Date.now;Date.now=()=>now()+31*86400000}})
  }
  await month(ben,false)
  await delay(2500)
  await privacy(ben)
  await ben.getByText(/^1 · [\d.]+ kB$/).waitFor()
  const pick=ben.getByLabel('Remove voice messages from this device')
  assert.equal(await pick.inputValue(),'0')
  await pick.selectOption('30')
  await ben.getByText('None is that old yet.').waitFor()
  await shot(ben,'voice-cleanup')
  await click(ben,'Turn on')
  await pick.waitFor()
  assert.equal((await voice(ben)).keep,true)
  await ben.click('#close')
  // Not kept any more. A clock the service doesn't confirm cleans nothing.
  await more(ben)
  await click(ben,'Stop keeping it here')
  await theirs.getByText(/^Kept · /).waitFor({state:'detached'})
  assert.equal(await copies(ben),0)
  await privacy(ben)
  await pick.selectOption('7')
  await ben.getByText('1 are that old now.').waitFor()
  await click(ben,'Remove 1 now and turn on')
  await delay(2500)
  assert.ok(await voice(ben),'a doubtful clock removes nothing')
  // Off again, so that only the next choice can remove it.
  await privacy(ben)
  await pick.selectOption('0')
  await delay(300)
  await month(ben,true)
  await delay(2500)
  assert.ok(await voice(ben))
  await privacy(ben)
  await pick.selectOption('30')
  await click(ben,'Remove 1 now and turn on')
  await line(ben,'Voice message · no longer on this device').waitFor()
  const left=(await stored(ben)).peers[0].lines.find(l=>l.cleaned)
  assert.deepEqual([left.file,left.words,left.wave],[undefined,undefined,undefined])
  assert.ok(await voice(ann),'Ann keeps hers')
  console.log('PASS a kept voice message outlives the service, and cleanup asks, confirms the clock and spares what is kept')

  // A recall takes the words and the copy too.
  await click(ann,'Write out on this device')
  await mine.getByText('Meet at the boathouse',{exact:true}).waitFor()
  await more(ann)
  await click(ann,'Keep on this device')
  await mine.getByText(/^Kept · /).waitFor()
  assert.ok(await copies(ann)>1000)
  await more(ann)
  await click(ann,'Recall for everyone')
  await line(ann,'Message recalled').waitFor()
  await delay(2500)
  assert.ok(!/boathouse/.test(JSON.stringify(await stored(ann))))
  assert.equal(await copies(ann),0)
  console.log('PASS a recall removes the words and the kept copy')

  // A browser that would ignore the recording and open the microphone is never asked to write.
  const deaf=await ready('Dora','available',{},true)
  await deaf.reload()
  await deaf.waitForSelector('#app:not([hidden])')
  await delay(500)
  assert.ok(await deaf.evaluate(async()=>{const {voice}=await import('/ui/voice.js');const v=voice({t:e=>e,el:t=>document.createElement(t),redraw(){}});await new Promise(r=>setTimeout(r,300));return v.canWrite===false}))
  assert.ok(!(await deaf.evaluate(()=>window.heard)).some(h=>h[0]==='start'))

  const small=await ready('Jürgen','available',{locale:'de-DE',viewport:{width:320,height:640},colorScheme:'dark'})

  await kit.request(cy,await (async()=>{
    if(await small.isVisible('#back'))await small.click('#back')
    await small.click('#connect')
    await small.locator('#content').getByRole('button',{name:'Jemanden einladen'}).click()
    await small.locator('#history .qr').waitFor()
    return (await small.locator('#history code').innerText()).replaceAll(' ','')
  })())
  await small.getByRole('button',{name:'Codes stimmen überein · Annehmen'}).click()
  await click(cy,'Codes match · Accept')
  await small.waitForSelector('#composer:not([hidden])')
  await small.getByRole('button',{name:'Sprachnachricht aufnehmen'}).click()
  await small.locator('#voice').getByText('Aufnahme läuft').waitFor()
  await delay(1100)
  assert.ok(await kit.fits(small))
  await shot(small,'voice-recording-de')
  await small.getByRole('button',{name:'Stopp'}).click()
  await small.locator('#voice .voice').waitFor()
  assert.ok(await kit.fits(small))
  await shot(small,'voice-review-de')
  await small.locator('#voice').getByRole('button',{name:'Senden',exact:true}).click()
  await small.locator('.line.spoken').waitFor()
  assert.ok(await kit.fits(small))
  await shot(small,'voice-line-de')
  console.log('PASS German recording, review and player at 320 pixels in the dark')
},{seconds:280})
