import * as net from './wire.js'
import * as chat from './conversations.js'

const $=id=>document.getElementById(id)
const de=navigator.language.startsWith('de')
const t=(en,other)=>de?other:en
const main=t('Main','Allgemein'),request=t('Request connection','Kontakt anfragen')
const invite=t('Invite someone','Jemanden einladen'),group=t('New group','Neue Gruppe')
const connect=t('Connect','Verbinden'),topic=t('New topic','Neues Thema')
const details=t('Details','Details'),draft=t('Draft','Entwurf')
const wait=t('Waiting for approval','Warte auf Bestätigung')
const storageError=t('Cannot open encrypted storage. Keep your browser data and try again.','Speicher nicht verfügbar. Behalte deine Browserdaten und versuche es erneut.')
const failed=t('Could not complete that. Check your connection and try again.','Vorgang fehlgeschlagen. Prüfe die Verbindung und versuche es erneut.')
const again=t('Delivery interrupted. Retrying…','Zustellung unterbrochen. Neuer Versuch …')
const welcome=t('Start a conversation','Gespräch beginnen')
let state,vault,current,branch='main',busy=false,writing=Promise.resolve(),timer
function el(tag,text='',cls=''){
  const n=document.createElement(tag)
  n.textContent=text
  if(cls)n.className=cls
  return n
}
function notice(msg){
  $('notice').textContent=msg
  $('notice').hidden=!msg
  clearTimeout(timer)
  if(msg)timer=setTimeout(()=>notice(''),6000)
}
function button(label,fn,cls=''){
  const b=el('button',label,cls)
  b.type='button'
  b.onclick=fn
  return b
}
function field(name,max=64){
  const n=el('input')
  n.placeholder=name
  n.setAttribute('aria-label',name)
  n.maxLength=max
  return n
}
function sheet(title,...nodes){
  $('sheetTitle').textContent=title
  $('content').replaceChildren(...nodes)
  if(!$('sheet').open)$('sheet').showModal()
}
const close=()=>$('sheet').close()
function save(){
  writing=writing.then(()=>vault.save(state))
  return writing
}
function select(c,k=chat.preferred(c)){
  close()
  current=c;branch=k
  $('app').classList.add('chat')
  const last=c.lines.findLast(l=>l.topic===k&&l.unread)
  for(const l of c.lines)if(l.topic===k)l.unread=false
  $('message').value=c.drafts.find(d=>d.topic===k)?.body||''
  save().catch(()=>notice(storageError))
  render(true)
  if(last)document.getElementById('msg-'+last.id)?.scrollIntoView({block:'center'})
}
function title(c,k){return c.linked?c.subtitle||main:k==='main'?main:chat.topics(c).get(k)}
function appendContact(c){
  const name=c.name||t('Invitation','Einladung')
  const entries=[...chat.topics(c)]
  const query=$('search').value.toLowerCase().trim()
  if(![name,...entries.map(([k])=>title(c,k))].join(' ').toLowerCase().includes(query))return
  const badge=items=>items.length?el('span',items.length,'count'):''
  const b=button('',()=>select(c),'row'+(c===current?' active':''))
  const initials=name.split(/\s+/).slice(0,2).map(s=>Array.from(s)[0]).join('').toUpperCase()
  b.append(el('span',initials,'avatar'),el('span',name),badge(c.lines.filter(l=>l.unread)))
  $('list').append(b)
  if(!chat.available(c))return
  for(const [k] of entries){
    const row=button('',()=>select(c,k),'row topic'+(current===c&&branch===k?' active':''))
    const edited=c.drafts.some(d=>d.topic===k&&d.body.trim())
    row.append(el('span',''),el('span',title(c,k)+(edited?' · '+draft:'')),badge(c.lines.filter(l=>l.topic===k&&l.unread)))
    $('list').append(row)
  }
}
function sidebar(){
  $('list').replaceChildren()
  const items=[...state.peers,...state.groups]
  const section=(name,list)=>{
    if(!list.length)return
    $('list').append(el('h3',name))
    list.forEach(appendContact)
  }
  section(t('Requests','Anfragen'),items.filter(c=>!c.ended&&!chat.available(c)))
  section(t('People','Personen'),state.peers.filter(net.ready))
  section(t('Groups','Gruppen'),state.groups.filter(chat.available))
  section(t('Linked by phone','Über das Telefon verknüpft'),state.peers.map(p=>p.link).filter(Boolean))
  section(t('Ended','Beendet'),items.filter(c=>c.ended))
  if(!items.length)$('list').append(el('p',t('Your contacts and topics will appear here.','Hier erscheinen deine Kontakte und Themen.')))
}
function render(scroll=false){
  sidebar()
  const h=$('history'),c=current
  const down=h.scrollHeight-h.scrollTop-h.clientHeight<80
  $('newTopic').hidden=$('composer').hidden=!c||!chat.available(c)
  $('attach').hidden=!!c?.linked
  if(c?.linked)$('newTopic').hidden=true
  $('info').hidden=!c
  $('heading').textContent=c?.name||(c?t('Invitation','Einladung'):'')
  h.replaceChildren()
  const box=el('section','','empty')
  h.append(box)
  if(!c){
    const icon=el('img')
    icon.src='mark.svg';icon.alt=''
    box.append(icon,el('h2',welcome),el('p',t('Invite someone or use a code they shared with you.','Lade jemanden ein oder nutze einen erhaltenen Code.')),button(connect,openConnect,'primary'))
  }else if(c.ended)box.append(el('h2',t('Connection ended','Verbindung beendet')))
  else if(chat.available(c)){
    $('heading').append(el('small',title(c,branch)))
    const lines=c.lines.filter(l=>l.topic===branch)
    if(!lines.length)box.append(el('h2',title(c,branch)),el('p',t('Write the first message below.','Schreibe unten die erste Nachricht.')))
    else box.remove()
    for(const l of lines){
      const line=el('div','','line'+(l.mine?' mine':''))
      line.id='msg-'+l.id
      line.tabIndex=0
      line.setAttribute('role','button')
      line.onclick=()=>messageMenu(c,l)
      line.onkeydown=e=>{if(e.key==='Enter')line.click()}
      if(c.group&&!l.mine)line.append(el('strong',l.writer))
      line.append(l.recalled?t('Message recalled','Nachricht zurückgerufen'):(l.file?'↓ ':'')+l.body,
        el('small',(l.waiting?t('Awaiting phone · ','Warte auf Telefon · '):'')+new Date(l.time).toLocaleTimeString([],{hour:'2-digit',minute:'2-digit'})))
      h.append(line)
    }
    if(scroll||down)h.scrollTop=h.scrollHeight
  }else if(c.group){
    box.append(el('h2',c.name),el('p',chat.contact(state,c.host).name),button(t('Join group','Gruppe beitreten'),()=>act(()=>chat.join(state,c)),'primary'))
  }else if(c.identity){
    box.append(el('h2',c.name),el('p',t('Compare all eight groups in person or on a trusted call. Stop if any differ.','Vergleicht alle acht Gruppen über einen vertrauten Kanal. Bei Abweichung abbrechen.')),
      el('code',c.fingerprint))
    box.append(c.approved?el('p',wait):button(t('Codes match · Accept','Codes stimmen überein · Annehmen'),()=>act(()=>net.approve(c)),'primary'))
  }else if(c.invitation){
    box.append(el('h2',invite),el('p',t('Share this one-use code privately. It expires in 15 minutes.','Teile diesen Einmalcode privat. Er gilt 15 Minuten.')),
      el('code',c.invitation.match(/.{4}/g).join(' ')),button(t('Copy link','Link kopieren'),async()=>{
        try{await navigator.clipboard.writeText('sprigs://connect/'+c.invitation);notice(t('Copied','Kopiert'))}catch{notice(failed)}
      },'primary'))
  }else box.append(el('p',t('Waiting for the other device…','Warte auf das andere Gerät …')))
}
async function refresh(){
  let offline=false,changed=false
  for(const p of state.peers){
    const previous=Object.keys(p.accepted).length
    try{
      await net.sync(state,p,save,(src,e)=>chat.receive(state,src,e))
      if(previous!==Object.keys(p.accepted).length){
        if(p.ended)chat.detach(state,p)
        changed=true
      }
    }catch{offline=true}
  }
  if(changed){
    if($('sheet').open&&current?.link&&!current.offer)close()
    if(current&&!document.hidden)for(const l of current.lines)if(l.topic===branch)l.unread=false
    await save()
    render()
  }
  if(offline)notice(again)
}
let actions=Promise.resolve()
function act(fn){
  actions=actions.then(async()=>{
    busy=true
    try{
      await fn()
      close()
      await save()
      render(true)
      await refresh()
    }catch{if($('sheet').open)$('content').append(el('p',failed));else notice(failed)}
    finally{busy=false}
  })
  return actions
}
function openConnect(){
  const input=field(t('Invitation code or link','Einladungscode oder Link'),160)
  const add=async code=>{
    await net.pair(state,code||net.code(),!code)
    select(state.peers.at(-1))
  }
  const join=button(request,()=>{
    const code=input.value.trim().split('/').at(-1).toUpperCase().replace(/[\s-]/g,'')
    if(/^[A-HJ-NP-Z2-9]{12}$/.test(code))act(()=>add(code))
    else input.focus()
  })
  input.onkeydown=e=>{if(e.key==='Enter')join.click()}
  sheet(connect,button(invite,()=>act(()=>add()),'primary'),input,join)
  if(state.peers.some(net.ready))$('content').append(button(group,makeGroup))
}
function makeGroup(){
  const input=field(t('Group name','Gruppenname'))
  const chosen=new Set()
  sheet(group,input)
  for(const p of state.peers.filter(net.ready)){
    const label=el('label'),check=el('input')
    check.type='checkbox'
    check.onchange=()=>check.checked?chosen.add(p):chosen.delete(p)
    label.append(check,p.name)
    $('content').append(label)
  }
  $('content').append(button(t('Invite','Einladen'),()=>act(()=>select(chat.group(state,input.value.trim(),[...chosen]))),'primary'))
}
function newTopic(){
  const c=current,input=field(t('Topic name','Themenname'))
  const create=button(t('Create topic','Thema erstellen'),()=>{
    const name=input.value.trim()
    if(!name||[...chat.topics(c).values(),'Allgemein'].some(v=>v.toLowerCase()===name.toLowerCase()))return input.focus()
    const k=crypto.randomUUID()
    chat.draft(c,k,name,'')
    select(c,k)
    $('message').focus()
  },'primary')
  sheet(topic,input,create)
  input.onkeydown=e=>{if(e.key==='Enter')create.click()}
  input.focus()
}
function messageMenu(c,l){
  sheet(t('Message','Nachricht'),el('p',l.body.slice(0,150)))
  if(l.file)$('content').append(button(t('Download','Herunterladen'),()=>act(async()=>{
    const url=URL.createObjectURL(await net.download(state,l.file))
    const a=el('a')
    a.href=url
    a.download=l.body.replace(/[/\\\p{Cc}]/gu,'_').slice(0,180)
    a.click()
    setTimeout(()=>URL.revokeObjectURL(url),20000)
  })))
  if(!c.linked&&!l.recalled&&l.mine&&chat.available(c)){
    for(const [k] of chat.topics(c))if(k!==l.topic)$('content').append(button(t('Move to ','Verschieben nach ')+title(c,k),()=>act(()=>chat.send(state,c,k,'',null,'move',l.id))))
    $('content').append(button(t('Recall for everyone','Für alle zurückrufen'),()=>act(()=>chat.send(state,c,l.topic,'',null,'recall',l.id))))
  }
  $('content').append(button(t('Delete for me','Für mich löschen'),()=>act(()=>{c.lines=c.lines.filter(x=>x!==l);if(!chat.topics(c).has(branch))select(c)})))
}
function info(){
  const c=current
  sheet(c.name||details)
  if(c.linked){
    const parent=chat.contact(state,c.host)
    $('content').append(el('p',t('Text only. Replies go through ','Nur Text. Antworten über ')+parent.name),
      button(t('Disconnect and erase this copy','Trennen und Kopie löschen'),()=>act(()=>{chat.unlink(state,c);back()})))
    return
  }
  function remove(block){
    if(!confirm(t('Remove this chat and its local history?','Chat und lokalen Verlauf löschen?')))return
    act(async()=>{
      if(c.group)chat.leave(state,c)
      else{
        if(block)state.blocked.push(c.identity)
        chat.detach(state,c)
        try{
          await net.disconnect(state,c)
          await net.sync(state,c,save,()=>{})
        }catch{notice(t('Removed locally only.','Nur lokal entfernt.'))}
        state.peers=state.peers.filter(p=>p!==c)
      }
      back()
    })
  }
  if(!c.group){
    if(c.fingerprint)$('content').append(el('code',c.fingerprint))
    if(net.ready(c)&&(!c.link||c.link.ended)){
      if(c.offer&&c.offer.expires>Date.now()){
        $('content').append(el('p',t('On your own Android phone, open this contact’s details and choose Link a browser topic. Enter this code within five minutes.','Öffne auf deinem Android-Telefon die Kontaktdetails, wähle Browser mit Thema verknüpfen und gib diesen Code innerhalb von fünf Minuten ein.')),el('code',c.offer.code.match(/.{4}/g).join(' ')))
      }else{
        $('content').append(button(t('Link to my Android phone','Mit meinem Android-Telefon verknüpfen'),async()=>{
          await act(()=>chat.offer(c,net.code()))
          if(current===c&&c.offer)info()
        }))
      }
    }
    if(c.identity)$('content').append(button(t('Block','Blockieren'),()=>remove(true)))
  }else{
    for(const m of c.members){
      const row=el('div','','bar')
      row.append(el('span',m.name))
      if(!c.host)row.append(button(t('Remove','Entfernen'),()=>act(()=>chat.expel(state,c,m))))
      $('content').append(row)
    }
    if(!c.host)for(const p of state.peers.filter(p=>net.ready(p)&&!c.members.some(m=>m.id===p.id))){
      $('content').append(button(t('Invite ','Einladen ')+p.name,()=>act(()=>chat.invite(state,c,p))))
    }
  }
  $('content').append(button(c.group?(c.host?t('Leave group','Gruppe verlassen'):t('Close group','Gruppe schließen')):t('Remove','Entfernen'),()=>remove(false)))
}
function back(){current=null;$('app').classList.remove('chat');render()}
function settings(){
  sheet(state.name,el('p',location.host),el('p',t('This browser has its own identity. Clearing site data removes its keys and conversation history. Use test data only.','Dieser Browser hat eine eigene Identität. Das Löschen der Websitedaten entfernt Schlüssel und Verlauf. Nur Testdaten verwenden.')))
  for(const key of state.blocked)$('content').append(button(t('Unblock ','Freigeben ')+key.slice(-12),()=>act(()=>{state.blocked=state.blocked.filter(k=>k!==key)})))
}
function inbox(){
  $('first').hidden=true
  $('app').hidden=false
  $('self').textContent=state.name
  $('settings').onclick=settings
  $('search').oninput=sidebar
  $('connect').onclick=openConnect
  $('newTopic').onclick=newTopic
  $('info').onclick=info
  $('back').onclick=back
  $('close').onclick=close
  const msg=$('message')
  msg.oninput=()=>{
    chat.draft(current,branch,title(current,branch),msg.value)
    sidebar()
    save().catch(()=>notice(storageError))
  }
  msg.onkeydown=e=>{if(e.key==='Enter'&&!e.shiftKey&&!e.isComposing){e.preventDefault();$('composer').requestSubmit()}}
  $('composer').onsubmit=e=>{
    e.preventDefault()
    if(!msg.value.trim())return
    const c=current,k=branch,body=msg.value.trim()
    msg.value=''
    act(()=>{
      try{chat.send(state,c,k,body)}
      catch(err){if(!msg.value&&current===c&&k===branch)msg.value=body;throw err}
      if(current===c&&k===branch&&msg.value)chat.draft(c,k,title(c,k),msg.value)
    })
    msg.focus()
  }
  $('attach').onclick=()=>$('file').click()
  $('file').onchange=()=>{
    const f=$('file').files[0],c=current,k=branch
    $('file').value=''
    if(!f)return
    if(!f.size||f.size>8388608)return notice(t('Choose a file up to 8 MiB.','Wähle eine Datei bis 8 MiB.'))
    act(async()=>chat.send(state,c,k,f.name,await net.upload(state,f)))
  }
  render()
  const tick=()=>{if(!busy&&!document.hidden)actPoll()}
  function actPoll(){
    busy=true
    actions=actions.then(refresh).catch(()=>notice(storageError)).finally(()=>busy=false)
  }
  document.addEventListener('visibilitychange',tick)
  setInterval(tick,2200)
  tick()
}
async function start(){
  vault=await net.storage()
  state=vault.value
  if(state?.registered)return inbox()
  const service=await net.discover()
  $('device').textContent=t('Your keys and history stay in this browser. Use sample data only.','Schlüssel und Verlauf bleiben in diesem Browser. Nur Testdaten verwenden.')
  const select=$('method')
  const methods=(service.methods||[]).filter(m=>m!=='trusted')
  if(state)methods.unshift('resume')
  const names={open:t('Continue','Weiter'),resume:t('Check approval','Freigabe prüfen'),manual:t('Request approval','Freigabe anfragen'),invite:t('Invitation','Einladung'),email:'Email'}
  for(const m of methods)select.add(new Option(names[m]||m.replace(/^oidc-/,''),m))
  $('methodLabel').hidden=methods.length===1&&methods[0]==='open'
  if(!methods.length){$('status').textContent=t('Registration is closed.','Registrierung geschlossen.');return}
  select.onchange=()=>{
    const mode=select.value
    $('proof').value=''
    $('ticketLabel').hidden=['resume','manual','open'].includes(mode)
    const required=(service.ticketMethods||['invite']).includes(mode)
    $('ticket').required=required
    $('ticketText').textContent=required?t('Invitation ticket','Zugangscode'):t('Invitation ticket (optional)','Zugangscode (optional)')
    $('emailLabel').hidden=mode!=='email'
    $('proofLabel').hidden=mode!=='email'&&!mode.startsWith('oidc-')
  }
  select.onchange()
  if(state){$('name').value=state.name;$('name').readOnly=true}
  $('setup').hidden=false
  $('setup').onsubmit=async e=>{
    e.preventDefault()
    $('create').disabled=true
    try{
      if(!state)state=await net.profile($('name').value.trim())
      $('name').readOnly=true
      await save()
      const mode=select.value
      const result=await net.enroll(state,{mode,ticket:$('ticketLabel').hidden?'':$('ticket').value.trim(),
        email:mode==='email'?$('email').value.trim():'',code:$('proof').value.trim()})
      const status=$('status')
      if(result.status==='active'){
        state.registered=true
        await save()
        inbox()
      }else if(result.status==='pending')status.replaceChildren(wait,el('code',result.id))
      else if(result.status==='email')status.textContent=t('Check your email for a code.','Prüfe deine E-Mails.')
      else if(result.status==='signin'){
        const url=new URL(result.url)
        net.check(url.origin===location.origin&&url.pathname==='/v3/signin')
        const a=el('a',t('Sign in, then enter your code here.','Anmelden und hier den Code eingeben.'))
        a.href=url;a.target='_blank';a.rel='noopener noreferrer'
        status.replaceChildren(a)
      }
    }catch{$('status').textContent=failed}
    finally{$('create').disabled=false}
  }
}
document.documentElement.lang=de?'de':'en'
for(const [id,s] of Object.entries({welcome,yourName:t('Your name','Dein Name'),how:t('Registration','Registrierung'),
  ticketText:t('Invitation ticket','Zugangscode'),proofText:t('Verification code','Bestätigungscode'),create:t('Continue','Weiter'),
  connect,newTopic:topic,send:t('Send','Senden'),settings:t('Settings','Einstellungen'),info:details}))$(id).textContent=s
$('search').placeholder=t('Search people and topics','Personen und Themen suchen')
$('message').placeholder=t('Message','Nachricht')
for(const [id,s] of Object.entries({back:t('Back','Zurück'),attach:t('Attach file','Datei anhängen'),close:t('Close','Schließen')}))$(id).setAttribute('aria-label',s)
if(!navigator.locks||!crypto.subtle)$('status').textContent=t('Use a modern browser over HTTPS.','Öffne diese Seite über HTTPS in einem aktuellen Browser.')
else navigator.locks.request('messenger-store',{ifAvailable:true},async lock=>{
  if(!lock){$('status').textContent=t('This inbox is open in another tab.','Dieses Postfach ist in einem anderen Tab geöffnet.');return}
  try{await start()}catch{$('status').textContent=storageError}
  await new Promise(resolve=>window.addEventListener('pagehide',resolve,{once:true}))
})
window.addEventListener('pageshow',e=>{if(e.persisted)location.reload()})
