// A message is stored for sending once, or nothing of it exists. Real browsers whose
// storage refuses, a service that never answers, impatient taps and restarts.
// Private, forwarded and MLS chats. See docs/TESTING.md.
require('./harness.cjs')(18883,async kit=>{
  const {assert,delay,click,person,pair,line}=kit
  // Read beside a page that is saving, an index can name a row that was just replaced.
  const stored=async(p,left=20)=>{try{return await kit.stored(p)}catch(e){if(!left)throw e;await delay(50);return stored(p,left-1)}}
  const control=()=>{
    // Refuses to store the index from the write that `refuse` counts to, after the rows went in. A full
    // disk ends the transaction later, and other faults throw at once.
    const put=IDBObjectStore.prototype.put
    let turn=0
    IDBObjectStore.prototype.put=function(value,key){
      if(!window.refuse||key!=='index'||++window.writes<window.refuse)return put.call(this,value,key)
      if(turn++%2)throw new DOMException('no','DataCloneError')
      const r=put.call(this,value,key)
      this.transaction.abort()
      return r
    }
    // Holds every save where it encrypts.
    const encrypt=crypto.subtle.encrypt.bind(crypto.subtle)
    crypto.subtle.encrypt=async(...a)=>{if(window.held)await window.held;return encrypt(...a)}
    window.hold=()=>{window.held=new Promise(r=>{window.release=()=>{window.held=null;r()}})}
  }
  const ready=async name=>{
    const p=await person(name)
    await p.addInitScript(control)
    await p.reload()
    await p.waitForSelector('#app:not([hidden])')
    return p
  }
  const ann=await ready('Ann'),ben=await ready('Ben')
  await pair(ann,ben)
  const chat=require('./open-chat.cjs')
  // An earlier notice must not pass for the next one.
  const refuse=(p,on)=>p.evaluate(on=>{window.refuse=Number(on);window.writes=0;if(on)document.getElementById('notice').textContent=''},on)
  const refusal=p=>p.getByText('Not sent. Your browser refused to store it. Try again.').waitFor()
  const panel=p=>p.locator('#voice'),send=p=>panel(p).getByRole('button',{name:'Send',exact:true}),review=p=>panel(p).locator('.voice')
  // Everything one message leaves behind in a profile: lines, queues and sealed packets.
  const count=(s,text)=>JSON.stringify([s.peers,s.groups]).split(JSON.stringify(text).slice(1,-1)).length-1
  const open=s=>[...s.peers,...s.groups]
  const spoken=s=>open(s).flatMap(c=>c.lines).filter(l=>l.file?.type.startsWith('audio/')).length
  const queued=s=>open(s).reduce((n,c)=>n+(c.out?.length||0)+(Array.isArray(c.pending)?c.pending.length:0)+(c.mls?.pending.length||0),0)
  const quiet=async p=>{for(let i=0;i<40;i++){if(!queued(await stored(p)))return;await delay(150)}throw Error('still queued')}
  const record=async p=>{
    // Not right after sending. That would be a double tap.
    await delay(800)
    await p.locator('#send').click()
    await panel(p).getByText('Recording',{exact:true}).waitFor()
    await delay(700)
    await click(p,'Stop')
    await review(p).waitFor()
  }
  // Any other change saves the whole profile, and must not carry what was refused.
  const nudge=async p=>{
    await p.evaluate(async()=>{
      const box=document.getElementById('message'),was=box.value
      for(const text of [was+' ',was]){box.value=text;box.dispatchEvent(new Event('input'));await new Promise(r=>setTimeout(r,150))}
    })
    await delay(300)
  }
  const restart=async p=>{await p.reload();await p.waitForSelector('#app:not([hidden])')}

  // Groups: one its owner forwards, and one with its own encryption.
  const group=async(name,secure)=>{
    await ann.click('#connect')
    await click(ann,'New group')
    await ann.getByLabel('Group name').fill(name)
    const mode=ann.locator('#content label').filter({hasText:'Chat while the owner is offline'}).locator('input')
    if(await mode.count())await mode.setChecked(secure)
    else assert.ok(!secure,'needs the MLS engine')
    await ann.locator('#content label').filter({hasText:'Ben'}).locator('input').check()
    await click(ann,'Invite')
    await chat(ben,name)
    await click(ben,'Join group')
    await ben.waitForSelector('#composer:not([hidden])')
    await chat(ann,name)
    await ann.fill('#message','Welcome to '+name)
    // The invitation has to come back first.
    for(let i=0;i<60;i++){const g=(await stored(ann)).groups.find(g=>g.name===name);if(g?.members.some(m=>m.active))break;await delay(250)}
    await ann.click('#send')
    await line(ben,'Welcome to '+name).waitFor()
  }
  await group('Forwarded',false)
  // The engine is only in a relay built for it.
  const sealed=process.argv.includes('--mls')
  if(sealed)await group('Sealed',true)
  for(const [name,theirs] of [['Ben','Ann'],['Forwarded','Forwarded'],...(sealed?[['Sealed','Sealed']]:[])]){
    await chat(ann,name)
    await chat(ben,theirs)
    await quiet(ann)
    const before=await stored(ann),had=spoken(await stored(ben)),mine=ann.locator('.line.spoken'),got=ben.locator('.line.spoken')
    // Storage refuses after the upload. Nothing stays, also not in memory, so the next save has nothing to add.
    await record(ann)
    // An MLS upload stores its progress twice before the message itself.
    for(const write of name==='Sealed'?[1,2,3]:[1]){
      await refuse(ann,write)
      await send(ann).click()
      await refusal(ann)
      await review(ann).waitFor()
      assert.equal(await mine.count(),0,name)
      await refuse(ann,false)
      await nudge(ann)
    }
    let now=await stored(ann)
    assert.deepEqual([spoken(now),queued(now)],[spoken(before),0],name)
    const packets=s=>s.groups.map(g=>[g.id,g.lines.length,g.mls?.checkpoint,g.mls?.pending])
    assert.deepEqual(packets(now),packets(before),name+': the group is where it was')
    await delay(2500)
    assert.equal(spoken(await stored(ben)),had,name+': nobody got it')
    // Trying again sends it once, however often someone taps and whatever is drawn anew meanwhile.
    let go
    const gate=new Promise(r=>{go=r})
    await ann.route('**/v3/media/*',async route=>{await gate;return route.continue()})
    await send(ann).click()
    for(let i=0;i<3;i++){
      await ann.evaluate(()=>{for(const b of document.querySelectorAll('#voice button'))b.click()})
      await ann.locator('#search').fill('')
      await delay(80)
    }
    await nudge(ann).catch(()=>{})
    assert.ok(await send(ann).isDisabled(),'an upload is under way')
    assert.ok(await panel(ann).getByRole('button',{name:'Discard'}).isDisabled(),'and can no longer be discarded')
    go()
    await panel(ann).waitFor({state:'hidden'})
    await ann.unroute('**/v3/media/*')
    await got.first().waitFor()
    await delay(2500)
    assert.equal(await mine.count(),1,name)
    assert.equal(await got.count(),1,name)
    now=await stored(ann)
    const last=open(now).find(c=>c.name===name).lines.at(-1)
    assert.ok(last.wave&&last.seconds>.5,'its bars and length are stored with it')
    // Refused, then discarded, then started again. It is gone everywhere.
    await record(ann)
    await refuse(ann,true)
    await send(ann).click()
    await refusal(ann)
    await refuse(ann,false)
    await click(ann,'Discard')
    await nudge(ann)
    await restart(ann)
    await chat(ann,name)
    await delay(2500)
    assert.equal(await mine.count(),1,name)
    assert.equal(await got.count(),1,name)
    // Text and files take the same way. Refused words come back to the field.
    await ann.fill('#message','Words for '+name)
    await delay(300)
    await refuse(ann,true)
    await ann.click('#send')
    await refusal(ann)
    await ann.waitForFunction(text=>document.getElementById('message').value===text,'Words for '+name)
    assert.equal(await line(ann,'Words for '+name).count(),0)
    await refuse(ann,false)
    await nudge(ann)
    await restart(ann)
    await chat(ann,name)
    assert.equal(await ann.inputValue('#message'),'Words for '+name,'the draft outlives it')
    assert.equal(count(await stored(ben),'Words for '+name),0)
    await ann.locator('#send').dblclick()
    await line(ben,'Words for '+name).waitFor()
    await delay(1500)
    assert.equal(await line(ann,'Words for '+name).count(),1)
    assert.equal(await line(ben,'Words for '+name).count(),1)
    assert.equal(await panel(ann).isVisible(),false,'the second tap opens no microphone')
    const file={name:'plan-'+name+'.txt',mimeType:'text/plain',buffer:Buffer.from('a plan')}
    await refuse(ann,true)
    await ann.locator('#file').setInputFiles(file)
    await refusal(ann)
    await refuse(ann,false)
    await nudge(ann)
    assert.equal(count(await stored(ann),file.name),0)
    await ann.locator('#file').setInputFiles(file)
    await line(ben,file.name).waitFor()
    assert.equal(await line(ben,file.name).count(),1)
    await quiet(ann)
    console.log('PASS '+({Ben:'private',Forwarded:'forwarded',Sealed:'MLS'})[name]+' chat: refused storage leaves nothing, another try sends once, and discarding is final')
  }

  // An older save that still waits must not store half of a newer, refused message.
  await chat(ann,'Ben')
  await chat(ben,'Ann')
  await ann.evaluate(()=>window.hold())
  await ann.fill('#message','Half a')
  await ann.fill('#message','Half a message')
  await ann.click('#send')
  await delay(300)
  await ann.evaluate(()=>{
    // The two drafts are stored. What comes after them is refused.
    const put=IDBObjectStore.prototype.put
    let n=0
    IDBObjectStore.prototype.put=function(value,key){
      if(key==='index'&&++n===2){IDBObjectStore.prototype.put=put;window.refuse=true}
      return put.call(this,value,key)
    }
    window.release()
  })
  await refusal(ann)
  const half=await stored(ann)
  assert.equal(half.peers[0].lines.some(l=>l.body==='Half a message'),false)
  assert.equal(queued(half),0)
  await refuse(ann,false)
  await ann.fill('#message','')
  console.log('PASS an older save stores nothing of a newer message that is refused')

  // Going to another chat and back while a send still waits for its turn. Its words are in no
  // field and no draft meanwhile, and what is written next is its own, whatever becomes of them.
  const cy=await ready('Cy')
  await pair(ann,cy)
  await chat(ann,'Ben')
  const field=()=>ann.inputValue('#message'),answer=async text=>{await line(ann,text).first().click();await click(ann,'Reply')}
  const quoted=()=>ann.locator('#reply').innerText()
  const wait=async()=>{await ann.evaluate(()=>window.hold());await ann.evaluate(()=>document.getElementById('message').dispatchEvent(new Event('input')))}
  const away=async()=>{await chat(ann,'Cy');assert.equal(await field(),'');await chat(ann,'Ben')}
  const drafted=async()=>(await stored(ann)).peers[0].drafts.map(d=>[d.body,!!d.sending])
  for(const refused of [false,true]){
    const words=refused?'Refused once':'Just once'
    await wait()
    await answer('Words for Ben')
    await ann.fill('#message',words)
    await ann.click('#send')
    assert.equal(await field(),'')
    await away()
    assert.equal(await field(),'','sent words are not loaded again')
    assert.equal(await ann.locator('#reply').isVisible(),false)
    // A second press finds nothing to send.
    await ann.evaluate(()=>document.getElementById('composer').requestSubmit())
    // The next message, left behind before the first one has its turn.
    await answer('plan-Ben.txt')
    await ann.fill('#message','Written since')
    await away()
    assert.equal(await field(),'Written since')
    if(refused){
      // All that was typed is stored. The message itself is not.
      await ann.evaluate(()=>{
        const put=IDBObjectStore.prototype.put
        IDBObjectStore.prototype.put=function(value,key){
          if(key==='index'&&!window.waiting)window.refuse=true
          return put.call(this,value,key)
        }
      })
      await ann.evaluate(()=>{document.getElementById('notice').textContent='';window.writes=0;window.release()})
      await refusal(ann)
      await ann.waitForFunction(()=>document.getElementById('message').value==='Refused once\nWritten since')
      await ann.evaluate(()=>{window.waiting=true;window.refuse=false})
      assert.equal(await line(ann,words).count(),0)
    }else{
      await ann.evaluate(()=>window.release())
      await line(ben,words).waitFor()
      assert.equal(await field(),'Written since')
      assert.equal(await line(ann,words).count(),1)
      assert.match(await line(ben,words).innerText(),/Words for Ben/,'it answers what its writer chose')
    }
    assert.match(await quoted(),/plan-Ben/,'the next answer is its own too')
    await ann.locator('#message').press('End')
    await ann.locator('#message').press('!')
    await quiet(ann)
    await delay(400)
    const text=refused?'Refused once\nWritten since!':'Written since!'
    assert.deepEqual(await drafted(),[[text,false]])
    await restart(ann)
    await chat(ann,'Ben')
    assert.equal(await field(),text)
    assert.match(await quoted(),/plan-Ben/)
    await delay(1500)
    assert.equal(await line(ben,words).count(),refused?0:1)
    await ann.fill('#message','')
    await ann.locator('#reply button').click()
  }
  // Refused while its writer is elsewhere, in a chat that has words of its own.
  await wait()
  await ann.fill('#message','From here')
  await ann.click('#send')
  await chat(ann,'Cy')
  await ann.fill('#message','For Cy')
  await ann.evaluate(()=>{window.waiting=false;const put=IDBObjectStore.prototype.put;IDBObjectStore.prototype.put=function(value,key){if(key==='index'&&!window.waiting)window.refuse=true;return put.call(this,value,key)};document.getElementById('notice').textContent='';window.writes=0;window.release()})
  await refusal(ann)
  await ann.evaluate(()=>{window.waiting=true;window.refuse=false})
  assert.equal(await field(),'For Cy')
  await chat(ann,'Ben')
  assert.equal(await field(),'From here')
  await ann.click('#send')
  await line(ben,'From here').waitFor()
  await chat(ann,'Cy')
  assert.equal(await field(),'For Cy')
  await ann.fill('#message','')
  await chat(ann,'Ben')
  console.log('PASS leaving and coming back while a message waits: it goes once, and newer words and answers stay, also after a refusal')

  // The service got it, but its answer never came. The page is closed, and the same packet goes again.
  let lost=0
  await ann.route('**/v1/envelopes/*',async route=>{
    if(route.request().method()!=='PUT')return route.continue()
    await route.fetch()
    lost++
    return route.abort()
  })
  await ann.fill('#message','Did you get it')
  await ann.click('#send')
  await line(ann,'Did you get it').waitFor()
  while(lost<2)await delay(100)
  await ann.unroute('**/v1/envelopes/*')
  await restart(ann)
  await chat(ann,'Ben')
  await line(ben,'Did you get it').waitFor()
  await quiet(ann)
  await delay(1500)
  assert.equal(await line(ann,'Did you get it').count(),1)
  assert.equal(await line(ben,'Did you get it').count(),1)
  assert.equal(await ann.inputValue('#message'),'')
  // Offline it is stored and waits. Nothing asks to send it again.
  await ann.route('**/v1/**',route=>route.abort())
  await record(ann)
  const heard=await ben.locator('.line.spoken').count()
  await send(ann).click()
  await panel(ann).waitFor({state:'hidden'})
  await restart(ann)
  await chat(ann,'Ben')
  assert.equal(await review(ann).count(),0)
  await ann.unroute('**/v1/**')
  await ben.waitForFunction(n=>document.querySelectorAll('.line.spoken').length>n,heard)
  await delay(2000)
  assert.equal(await ben.locator('.line.spoken').count(),heard+1)
  console.log('PASS a lost answer and a restart deliver one message, and an offline one waits without a second try')
  // No connection at all. Texts wait and go out once. What has to be uploaded first
  // fails in plain sight, stays for another try, and leaves nothing that waits.
  const spokenBefore=await ben.locator('.line.spoken').count()
  await ann.context().setOffline(true)
  for(const text of ['Offline one','Offline two']){await ann.fill('#message',text);await ann.click('#send');await line(ann,text).waitFor()}
  const kept=(await stored(ann)).peers.find(p=>p.name==='Ben').lines.length
  const said=async()=>{await ann.locator('#notice:not([hidden])').waitFor();await ann.evaluate(()=>{document.getElementById('notice').hidden=true})}
  await ann.evaluate(()=>{document.getElementById('notice').hidden=true})
  await ann.locator('#file').setInputFiles({name:'offline.txt',mimeType:'text/plain',buffer:Buffer.from('x')});await said()
  await record(ann);await send(ann).click();await said()
  await review(ann).waitFor()
  assert.equal((await stored(ann)).peers.find(p=>p.name==='Ben').lines.length,kept,'nothing uploaded, nothing stored')
  await ann.context().setOffline(false)
  await line(ben,'Offline two').waitFor()
  await delay(1500)
  for(const text of ['Offline one','Offline two'])assert.equal(await line(ben,text).count(),1)
  assert.equal(await line(ben,'offline.txt').count(),0)
  assert.equal(await ben.locator('.line.spoken').count(),spokenBefore)
  await send(ann).click();await panel(ann).waitFor({state:'hidden'})
  await ben.waitForFunction(n=>document.querySelectorAll('.line.spoken').length>n,spokenBefore);await delay(1000)
  assert.equal(await ben.locator('.line.spoken').count(),spokenBefore+1)
  console.log('PASS without a connection texts wait and arrive once, while a file and a recording say they were not sent')
},{seconds:290})
