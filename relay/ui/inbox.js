import * as mls from './foundation.js'
import {initialized,receiveMail} from './mail.js'
import {webPush,temporary,useProfile,workerFor} from './notifications.js'
import * as profiles from './profiles.js'
import {drawCode,scanCode} from './qr.js'
import {parseInvitation,inviteLink,isReusable,validCode,grouped,activeInvites,quickLife,shareable,oneTime} from './invitations.js'
import {you as yours} from './you.js'
import {hush,quietUntil} from './quiet.js'
import {acceptCard,sameName,photoURL,nameFor,shownAs} from './card.js'
import {people,spoken,called,found,through,source} from './people.js'
import {initials,portrait,cleanLook,editLook,present,presenting,recheck,stopPresenting} from './identity.js'
import {attachmentMenu} from './capture.js'
import {voice} from './voice.js'
import {isVoice,clean,keptParts,partsOf,clock as length} from './voice-rules.js'
import {directory} from './names.js'
import * as net from './wire.js'
import * as chat from './conversations.js'

const $=id=>document.getElementById(id)
const product=document.title
const de=navigator.language.startsWith('de')
const t=(en,other)=>de?other:en
const timers=temporary(product,t)
const main=t('Main','Allgemein'),request=t('Request connection','Kontakt anfragen')
const invite=t('Invite someone','Jemanden einladen'),group=t('New group','Neue Gruppe')
const connect=t('Connect','Verbinden'),topic=t('New topic','Neues Thema')
const details=t('Details','Details'),draft=t('Draft','Entwurf')
const wait=t('Waiting for approval','Warte auf Bestätigung')
const storageError=t('Cannot open encrypted storage. Keep your browser data and try again.','Speicher nicht verfügbar. Behalte deine Browserdaten und versuche es erneut.')
const failed=t('Could not complete that. Check your connection and try again.','Vorgang fehlgeschlagen. Prüfe die Verbindung und versuche es erneut.')
const again=t('Delivery interrupted. Retrying…','Zustellung unterbrochen. Neuer Versuch …')
const welcome=t('Start a conversation','Gespräch beginnen')
let profile='',opened='',openedAlert='',shareWanted=''
let state,vault,current,branch='main',writing=Promise.resolve(),timer
function el(tag,text='',cls=''){
  const n=document.createElement(tag)
  n.textContent=text
  if(cls)n.className=cls
  return n
}
function notice(msg){
  // Someone else may be looking at the screen right now.
  if(presenting())msg=''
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
  // A late answer must not cover a code that someone else is scanning.
  if(presenting())return
  // Tell the previous sheet it is gone, even though the dialog stays open.
  $('sheet').dispatchEvent(new Event('replaced'))
  delete $('sheet').dataset.topics
  $('sheetTitle').textContent=title
  $('content').replaceChildren(...nodes)
  if(!$('sheet').open)$('sheet').showModal()
}
const close=()=>$('sheet').close()
// Every save writes the whole profile, so one that failed must not stop the next.
function save(){
  writing=writing.catch(()=>{}).then(()=>vault.save(state)).catch(e=>{throw Object.assign(e,{notStored:true})}).then(()=>{
    // It is stored by now, whatever the profile list says.
    try{summarize()}catch{summary=''}
  })
  return writing
}
// Stores all of a change or nothing. An earlier save that still waits would store half
// of this one, so it goes first. A later one writes what is left after taking it back.
async function commit(objects,change){
  await settled()
  const undo=chat.reversible(objects(),change)
  try{await save()}catch(e){undo();throw e}
}
async function settled(){
  for(let last;last!==writing;){
    last=writing
    await last.catch(()=>{})
  }
}
const notSent=t('Not sent. Your browser refused to store it. Try again.','Nicht gesendet. Dein Browser hat das Speichern abgelehnt. Versuche es erneut.')
const notSaved=t('Not saved. Your browser refused to store it. Try again.','Nicht gespeichert. Dein Browser hat das Speichern abgelehnt. Versuche es erneut.')
// A change that only this device sees. `apply` returns how to undo it, so nothing
// on screen claims to be kept when it wasn't.
// `apply` runs when its turn comes. What its reader saw may be gone by then, so
// it answers false instead of changing anything else.
const keep=apply=>act.quiet(async()=>{
  await settled()
  const undo=apply()
  if(undo===false)return false
  try{await save()}catch(e){undo();throw e}
})
// Draw again when a code ends or is used, also after the computer slept.
const endings=new Set
function whileValid(node,until,valid,redraw){
  const item={node,valid,redraw}
  endings.add(item)
  const wait=()=>setTimeout(()=>{checkEndings();if(endings.has(item))wait()},Math.min(Math.max(until-Date.now(),0)+50,60000))
  wait()
}
function checkEndings(){
  for(const item of [...endings]){
    if(!item.node.isConnected){endings.delete(item);continue}
    if(item.valid())continue
    endings.delete(item)
    item.redraw()
  }
}
// This profile's own device. Its place in the list may belong to another identity
// after an erasure, so changes there name both.
let device=''
// Keep the card that other profiles show of this one honest.
let summary=''
function summarize(){
  const next={alerts:!state.alerts?'off':state.webPush?'closed':'open',invites:activeInvites(state),quiet:state.quiet||null}
  if(!device||!state.registered||JSON.stringify(next)===summary)return
  summary=JSON.stringify(next)
  void profiles.summarize(profile,device,next).catch(()=>{summary=''})
}
// This profile's look, only for its owner. It is not part of the stored state.
let look=cleanLook()
async function loadLook(){
  const item=(await profiles.list().catch(()=>({profiles:[]}))).profiles.find(p=>p.id===profile&&p.device===device)
  const next=cleanLook(item?.look)
  if(JSON.stringify(next)===JSON.stringify(look))return false
  look=next
  return true
}
function showSelf(){
  const text=el('span','','summary')
  text.append(el('strong',look.label||state.name,'clip'))
  const hushed=own.quietText(state.quiet)
  if(look.label||hushed)text.append(el('small',[look.label&&state.name,hushed].filter(Boolean).join(' · '),'clip'))
  $('self').replaceChildren(portrait(state.name,look),text)
  $('self').setAttribute('aria-label',t('Profiles. Open now: ','Profile. Gerade offen: ')+state.name+(look.label?' · '+look.label:'')+(hushed?' · '+hushed:''))
}
// Who a message goes out as: the name this chat knows, which can be an earlier one.
// The label is this device's own reminder and is never sent.
function sender(c){
  const line=el('span','','sender'),name=shownAs(state,c)
  line.append(portrait(name,look,'tiny'),el('span',t('as ','als ')+name+(look.label?' · '+look.label:'')))
  return line
}
let filter='all',unreadStart=''
const expanded=new Set()
const filters={all:t('All','Alle'),unread:t('Unread','Ungelesen'),groups:t('Groups','Gruppen'),drafts:t('Drafts','Entwürfe')}
const latest=t('Jump to latest','Zum Ende'),replyLabel=t('Reply','Antworten')
const recalled=t('Message recalled','Nachricht zurückgerufen')
const invitation=t('Invitation','Einladung')
const you=t('You','Du')
const day=ms=>new Date(ms).toDateString()
const time=ms=>new Date(ms).toLocaleTimeString([],{hour:'2-digit',minute:'2-digit'})
function dateLabel(ms){
  const yesterday=new Date()
  yesterday.setDate(yesterday.getDate()-1)
  if(day(ms)===day(Date.now()))return t('Today','Heute')
  if(day(ms)===day(yesterday))return t('Yesterday','Gestern')
  return new Date(ms).toLocaleDateString([],{day:'numeric',month:'short',year:'numeric'})
}
const voiceName=t('Voice message','Sprachnachricht')
function snippet(l){
  if(l.recalled)return recalled
  if(l.body.startsWith('sprigs://relay/'))return t('Service invitation','Einladung zum Dienst')
  if(l.cleaned)return voiceName+' · '+t('no longer on this device','nicht mehr auf diesem Gerät')
  if(isVoice(l))return voiceName+(l.seconds?' · '+length(l.seconds):'')+(l.words?' · '+l.words:'')
  return (l.file?'↓ ':'')+l.body
}
const avatar=name=>el('span',initials(name)||'+','avatar')
// Someone's accepted photo, or their initials. Decorative beside their name.
function face(c,size=''){
  const node=avatar(called(c)||invitation)
  if(size)node.classList.add('portrait',size)
  if(c.photo){
    const img=el('img')
    img.src=photoURL(c.photo);img.alt=''
    const initials=[...node.childNodes]
    img.onerror=()=>{node.classList.remove('photo');node.replaceChildren(...initials)}
    node.classList.add('photo')
    node.replaceChildren(img)
  }
  return node
}
function glyph(id){
  const svg=document.createElementNS('http://www.w3.org/2000/svg','svg')
  const path=document.createElementNS(svg.namespaceURI,'path')
  svg.setAttribute('viewBox','0 0 24 24')
  svg.setAttribute('aria-hidden','true')
  path.setAttribute('d',{
    open:'M6 9l6 6 6-6',right:'M9 6l6 6-6 6',back:'M19 12H5m7-7-7 7 7 7',
    newTopic:'M4 13V5h13M8 3H4a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h2v4l5-4h2 M18 10v10m-5-5h10',
    play:'M8 5l11 7-11 7z',pause:'M9 5v14M15 5v14',mic:'M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3zM6 11a6 6 0 0 0 12 0M12 17v4',
    send:'M3 3l18 9-18 9 3-9-3-9zm3 9h15',info:'M5 12h.2M12 12h.2M19 12h.2',
    attach:'M12 4v16M4 12h16',close:'M5 5l14 14M19 5 5 19',
    search:'M18 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0zm-2 5 5 6',
  }[id])
  svg.append(path)
  return svg
}
// One button. It records while there is nothing to send.
const canRecord=()=>voices.supported&&!!current&&!current.linked&&!$('message').value.trim()
function sendOrRecord(){
  const b=$('send'),mic=canRecord()
  if(b.dataset.mode===String(mic))return
  b.dataset.mode=String(mic)
  b.classList.remove('send','mic')
  iconButton(b,mic?'mic':'send',mic?t('Record voice message','Sprachnachricht aufnehmen'):t('Send','Senden'))
}
function iconButton(b,name,label){
  b.replaceChildren(glyph(name))
  b.title=label;b.setAttribute('aria-label',label)
  b.classList.add('icon',name)
  return b
}
const atEnd=()=>{const h=$('history');return h.scrollHeight-h.scrollTop-h.clientHeight<24}
const viewing=()=>current&&chat.available(current)&&!document.hidden&&!$('sheet').open&&!presenting()&&$('history').clientHeight>0
function markVisible(){
  if(!viewing()||!atEnd())return
  const lines=current.lines.filter(l=>l.topic===branch&&l.unread)
  // An incoming event may have arrived while another peer is still syncing.
  // Wait for the history to include it before clearing the count.
  if(!lines.length||!document.getElementById('msg-'+lines.at(-1).id))return
  for(const l of lines)l.unread=false
  sidebar()
  save().catch(()=>notice(storageError))
}
function jumpState(){
  $('latest').hidden=!current||!chat.available(current)||atEnd()
  markVisible()
}
function select(c,k=chat.preferred(c),forceUnread=false,targetId){
  close()
  current=c;branch=k
  $('app').classList.add('chat')
  const pending=c.lines.filter(l=>l.topic===k&&l.unread)
  $('message').style.height='auto'
  $('message').value=chat.drafted(c,k)?.body||''
  unreadStart=pending[0]?.id||''
  const anchor=targetId||(forceUnread||!$('message').value.trim()?pending.at(-1)?.id:'')
  render(true,anchor)
  if(targetId){
    const target=document.getElementById('msg-'+targetId)
    target?.focus({preventScroll:true})
    target?.classList.add('arrival')
  }
}
function title(c,k){return c.linked?c.subtitle||main:k==='main'?main:chat.label(c,k)||main}
function showTopics(c){
  if(!chat.available(c)||c.linked)return
  const rows=[...chat.topics(c)].map(([k])=>{
    const row=button(title(c,k),()=>select(c,k),'choice')
    if(c.archived?.[k])row.append(el('small',t('Archived','Archiviert')))
    const n=c.lines.filter(l=>l.topic===k&&l.unread).length
    if(n)row.append(el('span',n,'count'))
    if(k===branch)row.setAttribute('aria-current','true')
    return row
  })
  sheet(t('Topics','Themen'),...rows,button('+ '+topic,newTopic,'primary'))
  $('sheet').dataset.topics=c.id
}
function rowPreview(c){
  if(c.ended)return t('Connection ended','Verbindung beendet')
  if(!chat.available(c))return c.group?t('Group invitation','Gruppeneinladung'):c.identity&&!c.approved?t('Review connection','Kontakt prüfen'):wait
  const d=chat.drafts(c).findLast(d=>d.body.trim())
  const l=c.lines.findLast(l=>l.unread)||c.lines.findLast(l=>!c.archived?.[l.topic])
  const k=d?.topic||l?.topic||'main'
  const prefix=k!=='main'||c.linked?title(c,k)+' · ':''
  if(d)return draft+' · '+prefix+d.body
  if(!l)return prefix+t('Start chatting','Nachricht schreiben')
  const author=l.mine?you+': ':c.group?l.writer+': ':''
  return prefix+author+snippet(l)
}
function appendContact(c,query){
  const name=called(c)||invitation
  const entries=[...chat.topics(c).keys()].filter(k=>query||!c.archived?.[k])
  // Say why someone was found if their name doesn't show it.
  const said=c.linked?undefined:spoken(c,query)
  const match=c.group||c.linked?name.toLocaleLowerCase().includes(query)&&'name':found(c,query)||(!c.name&&name.toLocaleLowerCase().includes(query)&&'name')
  const shown=entries.filter(k=>match||title(c,k).toLocaleLowerCase().includes(query)||said?.topic===k)
  if(!shown.length)return false
  const chosen=c===current
  const item=el('div','','contact'+(chosen?' active':''))
  const heard=said&&!match
  const row=button('',()=>heard?select(c,said.topic,false,said.id):select(c),'row')
  const middle=el('span','','summary')
  const heading=el('span','','rowHeading')
  heading.append(el('strong',name,'clip'))
  const stamp=chat.activity(c)
  if(stamp)heading.append(el('time',day(stamp)===day(Date.now())?time(stamp):dateLabel(stamp)))
  const preview=el('span',query&&match==='via'?t('Through your invitation · ','Über deine Einladung · ')+c.via:query&&match==='note'?t('In your private note','In deiner privaten Notiz'):heard?t('Voice message · ','Sprachnachricht · ')+said.words:rowPreview(c),'clip preview')
  if(chat.drafts(c).some(d=>d.body.trim()))preview.classList.add('editing')
  middle.append(heading,preview)
  row.append(face(c),middle)
  row.setAttribute('aria-label',name+', '+preview.textContent)
  item.append(row)
  const count=c.lines.filter(l=>l.unread).length
  if(count&&chat.available(c)){
    const badge=button('',()=>select(c,chat.preferred(c,true),true),'jumpUnread')
    badge.append(el('span',count,'count'))
    badge.setAttribute('aria-label',name+', '+count+', '+t('Newest unread message','Neueste ungelesene Nachricht'))
    item.append(badge)
  }
  const multiple=entries.length>1&&chat.available(c)&&!c.linked
  const open=expanded.has(c.id)||!!query
  if(multiple&&!query){
    const toggle=button('',()=>{if(open)expanded.delete(c.id);else expanded.add(c.id);sidebar()})
    const label=(open?t('Hide topics','Themen ausblenden'):t('Show topics','Themen anzeigen'))+' · '+name
    iconButton(toggle,open?'open':'right',label)
    toggle.setAttribute('aria-expanded',String(open))
    item.append(toggle)
  }
  $('list').append(item)
  if(multiple&&open)for(const k of shown){
    const sub=button('',()=>select(c,k),'row topic'+(chosen&&branch===k?' active':''))
    sub.append(el('span',title(c,k),'clip'))
    if(chat.drafted(c,k)?.body.trim())sub.append(el('small',draft))
    const n=c.lines.filter(l=>l.topic===k&&l.unread).length
    if(n)sub.append(el('span',n,'count'))
    $('list').append(sub)
  }
  return true
}
let lastCount,desktopAlert
function updateBadge(){
  const count=state.alerts?chat.deliveryAlerts(state).count:0
  if(presenting()){document.title=product;lastCount=undefined;return}
  if(count===lastCount)return
  document.title=count?'('+count+') '+product:product
  void profiles.badge(profile,count,device)
  if(!count)desktopAlert?.close()
  lastCount=count
}
function openAlert(token){
  const target=chat.alertDestination(state,token)
  if(!target)return
  delete state.inboxAlert
  stopPresenting()
  filter='all'
  $('search').value=''
  expanded.add(target.c.id)
  select(target.c,target.line.topic,true,target.line.id)
  save().catch(()=>notice(storageError))
}
async function notifyInbox(target){
  if(document.hidden&&window.Notification?.permission==='granted'){
    const token=chat.rememberAlert(state,target)
    const options={body:t('New message','Neue Nachricht'),tag:'inbox',data:token}
    try{
      const alert=new Notification(product,options)
      desktopAlert=alert
      alert.onclick=()=>{alert.close();openAlert(token);window.focus()}
    }catch{
      // Some mobile browsers only expose notifications through a worker.
      if(!state.webPush)return
      await save()
      const reg=await workerFor().catch(()=>null)
      if(reg&&document.hidden&&state.webPush&&chat.alertDestination(state,token))
        await reg.showNotification(product,{...options,icon:'mark.svg'}).catch(()=>{})
    }
  }
}
function sidebar(){
  updateBadge()
  const list=$('list'),query=$('search').value.toLocaleLowerCase().trim()
  const items=[...state.peers,...state.groups]
  const focus=list.contains(document.activeElement)?document.activeElement.getAttribute('aria-label'):null
  list.replaceChildren()
  for(const b of $('filters').children)b.setAttribute('aria-pressed',String(filter===b.dataset.filter))
  $('filters').hidden=$('searchBox').hidden=!items.length
  const accepts=c=>(!viaFilter||!c.group&&!c.linked&&through(c,viaFilter.id))&&(filter==='all'||(filter==='groups'&&c.group)||
    (filter==='unread'&&c.lines.some(l=>l.unread))||(filter==='drafts'&&chat.drafts(c).some(d=>d.body.trim())))
  const section=(name,rows)=>{
    const label=el('h3',name)
    if(name)list.append(label)
    let added=0
    for(const c of rows.filter(accepts).sort((a,b)=>Number(!!b.pinned)-Number(!!a.pinned)||chat.activity(b)-chat.activity(a)))
      if(appendContact(c,query))added++
    if(!added)label.remove()
  }
  if(viaFilter){
    const name=viaFilter.label||t('Reusable invitation','Mehrfach nutzbare Einladung')
    const clear=button(name+' ×',()=>{viaFilter=null;sidebar()},'directoryRow')
    clear.setAttribute('aria-label',t('Showing only: ','Nur gezeigt: ')+name+t('. Show all','. Alle zeigen'))
    list.append(clear)
  }
  // Pending lists them all, with what each one needs. Where it isn't shown, they stay here.
  const plain=!viaFilter&&!query&&filter==='all'
  if(plain)contacts.row(list)
  else section(t('Requests','Anfragen'),items.filter(c=>!c.ended&&!chat.available(c)))
  section('',items.filter(chat.available))
  section(t('Linked by phone','Über das Telefon verknüpft'),state.peers.map(p=>p.link).filter(Boolean))
  if(filter==='all')section(t('Ended','Beendet'),items.filter(c=>c.ended))
  if(!items.length){
    const empty=el('section','','firstChat')
    empty.append(el('h2',t('Who’s first?','Mit wem geht es los?')),el('p',t('Invite someone or enter their code. You both approve before chatting.','Lade jemanden ein oder nutze einen Code. Ihr bestätigt beide den Kontakt.')),
      button(invite,()=>createInvitation(),'primary'),button(t('Enter a code','Code eingeben'),openConnect))
    list.append(empty)
  }else if(!list.children.length)list.append(el('p',query?t('No matches','Keine Treffer'):filter==='unread'?t('You’re all caught up.','Alles gelesen.'):t('No chats in this filter.','Keine passenden Chats.'),'noMatch'))
  if(focus)[...list.querySelectorAll('button')].find(b=>b.getAttribute('aria-label')===focus)?.focus({preventScroll:true})
}
function showReply(){
  const block=$('reply')
  block.replaceChildren()
  const l=current&&chat.available(current)&&chat.replying(current,branch)
  block.hidden=!l
  if(!l)return
  const text=el('div','','clip')
  text.append(el('strong',l.mine?you:l.writer),el('span',snippet(l),'clip'))
  block.append(text,iconButton(button('',()=>{chat.reply(current,branch,null);showReply();save().catch(()=>notice(storageError))}),'close',t('Cancel reply','Antwort verwerfen')))
}
function render(scroll=false,anchor){
  sidebar()
  const h=$('history'),c=current
  const down=atEnd(),top=h.scrollTop
  const old=c&&c.lines.find(l=>l.topic===branch&&l.unread)
  showReply()
  $('newTopic').hidden=$('composer').hidden=!c||!chat.available(c)
  $('attach').hidden=!!c?.linked
  // What plays or is being written out belongs to this topic.
  voices.only(new Set(c?c.lines.filter(l=>l.topic===branch&&isVoice(l)).map(l=>voices.key(c,l)):[]))
  const recording=voices.panel(c&&!c.linked&&chat.available(c)?c:null,branch)
  $('voice').replaceChildren(...(recording?[recording]:[]))
  $('voice').hidden=!recording
  $('message').hidden=$('send').hidden=!!recording
  if(recording)$('attach').hidden=true
  sendOrRecord()
  if(c?.linked)$('newTopic').hidden=true
  $('info').hidden=!c||(c.linked&&c.ended)
  const name=called(c)||(c&&!c.ended?invitation:'')
  $('heading').replaceChildren()
  $('heading').disabled=!c||(c.linked&&c.ended)
  $('heading').onclick=()=>chat.available(c)&&!c.linked?showTopics(c):info()
  if(name){
    const text=el('span','','who')
    text.append(el('span',name,'clip'))
    $('heading').append(face(c),text)
  }
  // A linked copy sends through the phone, as the phone's profile.
  const from=c&&!c.linked&&!c.ended?sender(c):''
  h.replaceChildren()
  const box=el('section','','empty')
  h.append(box)
  if(!c){
    const icon=el('img')
    icon.src='mark.svg';icon.alt=''
    if(state.peers.length||state.groups.length){
      box.append(icon,el('h2',t('Choose a chat','Chat auswählen')),el('p',t('Select a name to continue or an unread count to catch up.','Wähle einen Namen oder die Zahl der ungelesenen Nachrichten.')))
    }else box.append(icon,el('h2',welcome),el('p',t('Invite someone or use a code they shared with you.','Lade jemanden ein oder nutze einen erhaltenen Code.')),button(connect,openConnect,'primary'))
  }else if(c.ended)box.append(el('h2',t('Connection ended','Verbindung beendet')))
  else if(chat.available(c)){
    const subtitle=el('small','','where'),topicName=el('span','','topicName')
    topicName.append(el('span',title(c,branch),'clip'))
    if(!c.linked)topicName.append(glyph('open'))
    subtitle.append(topicName,from)
    $('heading').lastChild.append(subtitle)
    const lines=c.lines.filter(l=>l.topic===branch)
    if(!lines.length)box.append(el('h2',title(c,branch)),el('p',t('Write the first message below.','Schreibe unten die erste Nachricht.')))
    else box.remove()
    let previousDay=''
    const byId=new Map(lines.map(l=>[l.id,l]))
    if(!down&&old&&!unreadStart)unreadStart=old.id
    for(const l of lines){
      if(day(l.time)!==previousDay){
        h.append(el('div',dateLabel(l.time),'date'))
        previousDay=day(l.time)
      }
      if(l.id===unreadStart)h.append(el('div',t('Unread messages','Ungelesene Nachrichten'),'unreadMark'))
      const line=el('div','','line'+(l.mine?' mine':''))
      line.id='msg-'+l.id
      // A voice message has controls of its own, so its menu gets a button.
      const spokenLine=isVoice(l)&&!l.recalled
      if(!spokenLine){
        line.tabIndex=0
        line.setAttribute('role','button')
        line.onclick=()=>messageMenu(c,l)
        line.onkeydown=e=>{if(e.key==='Enter')line.click()}
      }else line.classList.add('spoken')
      if(c.group&&!l.mine)line.append(el('strong',l.writer))
      const source=byId.get(l.replyTo)
      if(!l.recalled&&source&&!source.recalled){
        const quote=el('div','','quote')
        quote.append(el('strong',source.mine?you:source.writer),el('span',snippet(source),'clip'))
        line.append(quote)
      }
      if(l.unconfirmed)line.append(el('small',t('Delivery unconfirmed. Check members before resending.','Zustellung unklar. Prüfe vor dem erneuten Senden die Mitglieder.')))
      else if(c.mls?.pending.some(q=>q.localMessage===l.id))line.append(el('small',t('Sending…','Wird gesendet…')))
      const when=el('small',(l.waiting?t('Awaiting phone · ','Warte auf Telefon · '):'')+(l.keep?t('Kept · ','Behalten · '):'')+time(l.time))
      if(spokenLine){
        const more=button('',()=>messageMenu(c,l))
        iconButton(more,'info',t('More for this voice message','Mehr zu dieser Sprachnachricht'))
        const foot=el('div','','voiceFoot')
        foot.append(when,more)
        line.append(voices.block(c,l),foot)
      }else line.append(snippet(l),when)
      h.append(line)
    }
    // Position before jumpState marks anything read, even for a long backlog.
    const target=anchor&&document.getElementById('msg-'+anchor)
    if(target)target.scrollIntoView({block:target.offsetHeight>h.clientHeight?'start':'center'})
    else h.scrollTop=scroll||down?h.scrollHeight:top
  }else if(c.mls?.checkpoint){
    $('heading').lastChild?.append(from)
    box.append(el('h2',c.name),el('p',t('Waiting for the owner to finish setup','Warten auf Abschluss der Einrichtung')))
  }else if(c.group){
    $('heading').lastChild?.append(from)
    if(c.mls)box.append(el('p',t('You can chat while the owner is offline. Joining disables profile transfer, even if you leave.','Der Chat funktioniert auch ohne den Inhaber. Nach dem Beitritt bleibt die Profilübertragung auch bei Austritt gesperrt.')))
    box.append(el('h2',c.name),el('p',called(chat.contact(state,c.host))),button(t('Join group','Gruppe beitreten'),()=>act(()=>chat.join(state,c)),'primary'))
  }else if(c.identity){
    $('heading').lastChild?.append(from)
    box.append(el('h2',c.name),el('p',t('Compare all eight groups in person or on a trusted call. Stop if any differ.','Vergleicht alle acht Gruppen über einen vertrauten Kanal. Bei Abweichung abbrechen.')),
      el('code',c.fingerprint))
    if(c.via)box.append(el('small',t('Through your invitation · ','Über deine Einladung · ')+c.via))
    box.append(c.approved?el('p',wait):button(t('Codes match · Accept','Codes stimmen überein · Annehmen'),()=>act(()=>net.approve(c)),'primary'))
  }else if(oneTime(c)==='claimed'){
    $('heading').lastChild?.append(from)
    box.append(el('h2',t('Someone used your code','Jemand hat deinen Code genutzt')),el('p',t('Waiting for their name. Then you both compare the safety code.','Warten auf den Namen. Danach vergleicht ihr beide den Sicherheitscode.')))
  }else if(oneTime(c)==='reserved'){
    box.append(el('h2',t('Invitation sent','Einladung gesendet')),el('p',t('Waiting for the other person. The invitation expires in 15 minutes.','Warten auf die andere Person. Die Einladung gilt 15 Minuten.')))
  }else if(oneTime(c)==='expired'){
    box.append(el('h2',t('This code has expired','Dieser Code ist abgelaufen')),el('p',t('No request has arrived. Create a new code if you still want to connect.','Es kam keine Anfrage an. Erstelle bei Bedarf einen neuen Code.')),
      button(t('Remove from this list','Aus dieser Liste entfernen'),()=>void contacts.drop(c).then(()=>{if(current===c&&!state.peers.includes(c))back()}),'primary'))
  }else if(c.invitation){
    whileValid(box,c.created+quickLife,()=>oneTime(c)==='live',()=>{if(current===c)render()})
    box.append(el('h2',invite),el('p',t('Let the other person scan this, or share the link or code privately. It works once and expires in 15 minutes.','Lass die andere Person den Code scannen oder teile Link oder Code privat. Er gilt einmal und 15 Minuten.')),
      ...shareCode(c.invitation,()=>oneTime(c)==='live'),showCode({peer:c}))
  }else box.append(el('p',t('Waiting for the other device…','Warte auf das andere Gerät …')))
  jumpState()
  recheck()
}
async function refresh(){
  const before=state.alerts&&document.hidden?chat.messageIDs(state):null
  const {offline,changed}=await receiveMail(state,save)
  if(changed){
    checkEndings()
    if(state.peers.concat(state.groups).some(c=>c.lines.some(l=>l.recalled)))await sweep()
    if($('sheet').open&&current?.link&&!current.offer)close()
    if(current?.linked&&current.ended){
      close()
      $('content').replaceChildren()
      $('sheetTitle').textContent=''
      $('message').value=''
    }
    render()
    if(before&&state.alerts&&document.hidden){
      const alerts=hush(state,chat.deliveryAlerts(state,before,timers.until),target=>chat.stillWaiting(state,target))
      if(alerts.changed)await save()
      if(alerts.ordinary)await notifyInbox(alerts.ordinary)
      else if(alerts.temporary)timers.notify()
    }
    if(current&&$('sheet').open&&$('sheet').dataset.topics===current.id)showTopics(current)
  }
  await tidy()
  const hushed=own.quietText(state.quiet)
  if(hushed!==shownQuiet){shownQuiet=hushed;showSelf()}
  // Quiet time can end without a new message. One alert then, if still needed.
  if(state.missed&&state.alerts&&document.hidden&&!quietUntil(state.quiet)){
    const {ordinary}=hush(state,{},target=>chat.stillWaiting(state,target))
    await save()
    if(ordinary)await notifyInbox(ordinary)
  }
  if(offline)notice(again)
  if(!document.hidden)void handles.poll()
}
let actions=Promise.resolve(),shownQuiet=''
function act(fn){
  actions=actions.then(async()=>{
    try{
      await fn()
      close()
      await save()
      // Whatever this took away needs its kept copy no more.
      await sweep()
      render(true)
      await refresh()
    }catch(e){
      if(e?.message==='explained')return
      if($('sheet').open)$('content').append(el('p',failed));else notice(failed)
    }
  })
  return actions
}
// Share the writer queue without closing the open dialog.
act.quiet=fn=>{
  const task=actions.then(fn)
  actions=task.catch(()=>{})
  return task
}
const codeOver=t('This invitation can’t be used anymore.','Diese Einladung ist nicht mehr nutzbar.')
// `valid` is asked again at the tap. A drawing can be older than the code's end.
function shareCode(code,valid){
  const link=inviteLink(location.origin,code)
  return [drawCode(link,t('QR code for this invitation. The code is also shown as text below.','QR-Code dieser Einladung. Der Code steht auch als Text darunter.')),
    el('code',grouped(code)),
    el('p',t('They will see your name: ','Die Person sieht deinen Namen: ')+state.name,'sharedName'),button(t('Copy link','Link kopieren'),async()=>{
      if(!valid()){notice(codeOver);return checkEndings()}
      try{await navigator.clipboard.writeText(link);notice(t('Copied','Kopiert'))}catch{notice(failed)}
    },'primary')]
}
// Present one invitation, full screen, for someone else to scan. Ask the state
// again each time. It may have been used, revoked or replaced meanwhile.
function presentCode({peer,item},closed=()=>{}){
  const live=()=>peer?state.peers.includes(peer)&&oneTime(peer)==='live':state.invites?.includes(item)&&shareable(item)
  const end=peer?peer.created+quickLife:item.until
  if(!live()||end<=Date.now()){notice(codeOver);return checkEndings()}
  close()
  notice('')
  present({t,el,button,name:state.name,link:inviteLink(location.origin,peer?peer.invitation:item.code),until:end,valid:live,
    limits:(peer||item.uses===1?t('For one person','Für eine Person'):t('For up to ','Für bis zu ')+item.uses+t(' people',' Personen'))+' · '+t('until ','bis ')+until(end),
    closed:()=>{lastCount=undefined;updateBadge();closed();markVisible()}})
  updateBadge()
}
const showCode=(which,closed)=>button(t('Show QR code only','Nur QR-Code zeigen'),()=>presentCode(which,closed))
// The invitations of the open profile. Nothing is created before a tap here.
function shareProfile(){
  const live=state.peers.filter(p=>oneTime(p)==='live')
  const items=(state.invites||[]).filter(i=>i.state==='open'&&i.until>Date.now()).sort((a,b)=>b.created-a.created)
  const row=(name,detail,which)=>{
    const b=button('',()=>presentCode(which,shareProfile),'choice'),text=el('span','','summary')
    text.append(el('strong',name),el('small',detail))
    b.append(text)
    return b
  }
  const fresh=button(t('New one-time code','Neuer Einmalcode'),async()=>{
    fresh.disabled=true
    let peer
    try{
      peer=await act.quiet(async()=>{
        const made=await net.pair(state,net.code(),true)
        await save()
        return made
      })
    }catch{if(fresh.isConnected){hint.textContent=failed;fresh.disabled=false}return}
    sidebar()
    // Its reader may have closed this or opened something else.
    if(fresh.isConnected&&$('sheet').open)presentCode({peer},shareProfile)
  },'primary')
  const hint=el('p')
  hint.setAttribute('role','status')
  sheet(t('Invite as ','Einladen als ')+state.name,
    el('p',t('They will see your name: ','Die Person sieht deinen Namen: ')+state.name,'sharedName'),
    ...live.map(p=>row(t('One-time code','Einmalcode'),t('until ','bis ')+until(p.created+quickLife),{peer:p})),
    ...items.map(i=>row(i.label||t('No label','Ohne Bezeichnung'),usage(i)+' · '+t('until ','bis ')+until(i.until),{item:i})),
    fresh,button(t('New reusable invitation','Neue mehrfach nutzbare Einladung'),newInvitation),hint)
}
function createInvitation(){
  act(async()=>{await net.pair(state,net.code(),true);select(state.peers.at(-1))})
}
// Directory invitations queue a handshake just like a pasted code. Flush it now,
// even when no incoming envelope can wake the other side yet.
function startPeer(peer){
  select(peer)
  actions=actions.then(refresh).catch(()=>notice(storageError))
}
let viaFilter=null
const own=yours({media:()=>vault.media,sweep:()=>act.quiet(sweep),tidy:()=>{cleanedAt=0;actions=actions.then(tidy).catch(()=>notice(storageError));return actions},t,el,button,sheet,field,chat,net,get:()=>state,keep:fn=>keep(fn),notSaved,until:ms=>until(ms),face,notice,settings:()=>settings(),picture:()=>!!look.photo,
  render:()=>{render();showSelf()},sync:()=>{actions=actions.then(refresh).then(checkEndings).catch(()=>notice(storageError))},whileValid:(...a)=>whileValid(...a),
  renamed:()=>void profiles.remember(profile,state.name,device).catch(()=>{})})
// The very card its reader looked at, from someone who is still a contact here.
const offers=(c,card)=>!!card&&!!state?.peers.includes(c)&&net.ready(c)&&c.offered===card
const contacts=people({t,el,button,sheet,field,avatar,face,notice,close,chat,net,save,get:()=>state,quiet:fn=>act.quiet(fn),keep:fn=>keep(fn),notSaved,until:ms=>until(ms),usage:i=>usage(i),
  accept:(c,card)=>keep(()=>{
    if(!offers(c,card))return false
    const old={name:c.name,photo:c.photo,offered:c.offered},history=state.history
    acceptCard(state,c)
    return ()=>{state.history=history;for(const [k,v] of Object.entries(old))if(v===undefined)delete c[k];else c[k]=v}
  }),
  decline:(c,card)=>keep(()=>{
    if(!offers(c,card))return false
    delete c.offered
    return ()=>{c.offered=card}
  }),offers:(c,card)=>offers(c,card),sameName:(c,name)=>sameName(state,c,name),
  select:c=>select(c),refresh:()=>render(),review:code=>reviewInvitation(code),showInvite:(item,back)=>showInvite(item,back),invitations:()=>invitations(),
  filter:next=>{viaFilter=next;filter='all';$('search').value='';sidebar()},
  requests:{count:()=>handles.count(),open:()=>handles.requests(),get label(){return handles.labels.requests}}})
const handles=directory({get:()=>state,save,el,field,sheet,button,t,notice,close,select:startPeer,sidebar})
const serviceOnly=t('This code is for joining a delivery service. It can’t add a contact.','Dieser Code gilt für den Beitritt zu einem Dienst. Er fügt keinen Kontakt hinzu.')
const notInvitation=t('This isn’t a Sprigs invitation.','Das ist keine Sprigs-Einladung.')
function openConnect(){
  const input=field(t('Invitation code or link','Einladungscode oder Link'),400)
  const hint=el('p');hint.setAttribute('role','alert');hint.hidden=true
  const show=text=>{hint.textContent=text;hint.hidden=false;input.focus()}
  const join=button(request,()=>{
    if(input.value.trim().startsWith('@'))return handles.find(input.value.trim())
    const found=parseInvitation(input.value)
    if(!found)return show(notInvitation)
    if(found.service)return show(serviceOnly)
    // A typed code is already an explicit request. A link names a service.
    if(found.origin)return stageInvitation(found)
    act(()=>redeem(found.code))
  })
  input.oninput=()=>{hint.hidden=true}
  input.onkeydown=e=>{if(e.key==='Enter')join.click()}
  const reusable=button(t('Reusable invitations','Mehrfach nutzbare Einladungen'),invitations)
  sheet(connect,button(invite,createInvitation,'primary'),reusable,button(handles.labels.find,()=>handles.find()),input,join,hint,
    button(t('Scan QR code','QR-Code scannen'),scan))
  if(state.peers.some(net.ready))$('content').append(button(group,()=>makeGroup()))
}
function scan(){
  scanCode({t,el,sheet,button,dialog:$('sheet'),manual:openConnect,found:{
    check(text){
      const found=parseInvitation(text)
      return !found?notInvitation:found.service?serviceOnly:''
    },
    use:text=>stageInvitation(parseInvitation(text))
  }})
}
// Keep an opened or scanned invitation in this encrypted profile until the
// reader decides. Nothing reaches the relay before the button below.
async function stageInvitation({code,origin}){
  if(origin&&origin!==location.origin)return otherService(code,origin)
  try{
    if(!hold(code))return notice(t('You have 8 invitations to review. Discard one first.','Du hast 8 Einladungen zu prüfen. Verwirf zuerst eine.'))
    await save()
  }catch{notice(storageError);throw Error('unsaved')}
  sidebar()
  reviewInvitation()
}
// Newest first. Opening the same link twice keeps one entry.
function hold(code,received=Date.now()){
  const others=(state.pendingInvites||[]).filter(i=>i.code!==code&&i.received>Date.now()-2592000000)
  if(others.length>=8)return false
  state.pendingInvites=[{code,received},...others]
  return true
}
const release=code=>{
  state.pendingInvites=(state.pendingInvites||[]).filter(i=>i.code!==code)
  if(!state.pendingInvites.length)delete state.pendingInvites
}
// Empty this profile's tray. Settle it only after the encrypted store has the
// invitation, and leave anything that did not fit for the next time.
async function collectTray(){
  const {invites,alert}=await profiles.waiting(profile)
  const kept=invites.filter(i=>hold(i.code,i.received))
  if(kept.length)await save()
  if(kept.length||alert)await profiles.settle(profile,{invites:kept,alert})
  return {arrived:kept.length>0,alert}
}
function otherService(code,origin){
  const go=el('a',t('Open ','Öffnen: ')+new URL(origin).host)
  go.href=inviteLink(origin,code)
  go.target='_blank';go.rel='noopener noreferrer';go.className='primary linkButton'
  sheet(t('Invitation on another service','Einladung bei einem anderen Dienst'),el('strong',new URL(origin).host),
    el('p',t('Your profile here belongs to ','Dein Profil hier gehört zu ')+location.host+t('. To accept, you need a separate profile on the other service. Only continue if you know the person and the address.','. Zum Annehmen brauchst du ein eigenes Profil beim anderen Dienst. Fahre nur fort, wenn du die Person und die Adresse kennst.')),
    go,button(t('Not now','Nicht jetzt'),close))
}
const inviteErrors={
  '404':t('This invitation doesn’t work here. Check the code. You can’t use your own invitation.','Diese Einladung funktioniert hier nicht. Prüfe den Code. Eigene Einladungen gehen nicht.'),
  '410':t('This invitation has ended or you already used it. Ask for a new one.','Diese Einladung ist beendet oder schon genutzt. Bitte um eine neue.'),
  '429':t('Too many contacts or attempts. Wait a minute, then ask the person who invited you.','Zu viele Kontakte oder Versuche. Warte eine Minute und frage dann nach.')
}
async function redeem(code){
  try{
    const peer=isReusable(code)?await net.claimInvite(state,code):await net.pair(state,code,false)
    release(code)
    select(peer)
  }catch(e){
    const reason=inviteErrors[e.message]
    if(!reason)throw e
    if(e.message!=='429')release(code)
    sheet(connect,el('p',reason),button(t('Enter a code','Code eingeben'),openConnect))
    sidebar()
    await save()
    throw Error('explained')
  }
}
function reviewInvitation(code){
  if(!state.pendingInvites?.some(i=>i.code===code))code=state.pendingInvites?.[0]?.code
  if(!code)return close()
  const facts=el('dl')
  for(const [k,v] of [[t('Service','Dienst'),location.host],[t('Your profile','Dein Profil'),state.name+(look.label?' · '+look.label:'')]])facts.append(el('dt',k),el('dd',v))
  sheet(t('Review invitation','Einladung prüfen'),
    el('p',t('Someone invited you to a private chat. The link doesn’t prove who they are.','Jemand lädt dich zu einem privaten Chat ein. Der Link beweist nicht, wer das ist.')),facts,
    el('p',t('They will see your profile name. You both compare a safety code and accept before you can chat.','Die Person sieht deinen Profilnamen. Vor dem Chat vergleicht ihr beide einen Sicherheitscode und bestätigt.')),
    button(request,()=>act(()=>redeem(code)),'primary'),
    button(t('Use another profile','Anderes Profil nutzen'),()=>chooseProfile(code)),
    button(t('Discard invitation','Einladung verwerfen'),()=>act(()=>release(code))))
}
async function chooseProfile(code){
  const {profiles:known}=await profiles.list()
  const send=async(id,to)=>{
    // The other profile's tray holds it safely before this one lets go.
    try{await profiles.handOver(id,{invite:code},to)}
    catch(e){notice(e.message==='gone'?profileGone:t('That profile already has 8 invitations to review.','Dieses Profil hat schon 8 Einladungen zu prüfen.'));return}
    release(code)
    await save()
    profiles.switchTo(id)
  }
  sheet(t('Use another profile','Anderes Profil nutzen'),...known.filter(p=>p.id!==profile).map(p=>{
      const b=button('',()=>send(p.id,p.device),'choice')
      b.append(...cardFace(p))
      return b
    }),
    ...(known.length<profiles.limit?[button(t('Create a new profile','Neues Profil erstellen'),()=>send(profiles.newID()))]:[]),
    button(t('Back','Zurück'),()=>reviewInvitation(code)))
}
const spans=[[900,t('15 minutes','15 Minuten')],[3600,t('1 hour','1 Stunde')],[86400,t('1 day','1 Tag')],[604800,t('7 days','7 Tage')],[2592000,t('30 days','30 Tage')]]
const until=ms=>new Date(ms).toLocaleString([],{dateStyle:'medium',timeStyle:'short'})
const usage=i=>i.used+t(' of ',' von ')+i.uses+t(' used',' genutzt')
function choice(name,options,value){
  const label=el('label',name),n=el('select')
  for(const [v,text] of options)n.add(new Option(text,v))
  n.value=value
  label.append(n)
  return [label,n]
}
async function invitations(){
  sheet(t('Reusable invitations','Mehrfach nutzbare Einladungen'),el('p',t('Checking…','Wird geprüft …')))
  let supported=false,offline=false
  try{
    supported=(await net.capabilities()).contacts===true
    if(supported)await act.quiet(()=>net.syncInvites(state,save))
  }catch{offline=true}
  if(!$('sheet').open)return
  const items=[...(state.invites||[])].sort((a,b)=>b.created-a.created)
  const active=items.filter(i=>shareable(i)||i.state==='creating'),ended=items.filter(i=>!active.includes(i))
  const row=i=>{
    const b=button('',()=>showInvite(i),'choice'),text=el('span','','summary')
    text.append(el('strong',i.label||t('No label','Ohne Bezeichnung')),el('small',i.state==='creating'?t('Not confirmed yet','Noch nicht bestätigt'):
      shareable(i)?usage(i)+' · '+t('until ','bis ')+until(i.until):
      {used:t('All uses taken','Alle Nutzungen vergeben'),expired:t('Expired','Abgelaufen'),revoked:t('Revoked','Widerrufen')}[i.state==='open'?'expired':i.state]))
    b.append(text)
    return b
  }
  const nodes=[]
  if(offline)nodes.push(el('p',t('Can’t reach the service. This list may be out of date.','Dienst nicht erreichbar. Die Liste ist eventuell veraltet.')))
  else if(!supported)nodes.push(el('p',t('This service doesn’t support reusable invitations yet. Use a one-time invitation.','Dieser Dienst unterstützt noch keine mehrfach nutzbaren Einladungen. Nutze eine Einmaleinladung.')))
  else nodes.push(button(t('Create invitation','Einladung erstellen'),newInvitation,'primary'))
  nodes.push(el('h3',t('Active','Aktiv')),...(active.length?active.map(row):[el('p',t('No active invitations','Keine aktiven Einladungen'))]))
  if(ended.length)nodes.push(el('h3',t('Ended recently','Kürzlich beendet')),...ended.map(row))
  sheet(t('Reusable invitations','Mehrfach nutzbare Einladungen'),...nodes)
}
function newInvitation(){
  const label=field(t('Label, only for you','Bezeichnung, nur für dich'),40)
  const [usesRow,uses]=choice(t('How many people can use it','Wie viele Personen sie nutzen können'),[1,2,3,5,10,20].map(n=>[n,String(n)]),5)
  const [timeRow,seconds]=choice(t('Expires after','Läuft ab nach'),spans,86400)
  sheet(t('Create invitation','Einladung erstellen'),label,usesRow,timeRow,
    el('p',t('Anyone with the code can ask to connect until it ends. You approve each person separately. The label stays on this device.','Wer den Code hat, kann bis zum Ende einen Kontakt anfragen. Du bestätigst jede Person einzeln. Die Bezeichnung bleibt auf diesem Gerät.')),
    button(t('Create','Erstellen'),async e=>{
      const b=e.currentTarget
      b.disabled=true
      let item
      await act.quiet(async()=>{
        try{item=await net.createInvite(state,{label:label.value.trim(),uses:Number(uses.value),seconds:Number(seconds.value)},save)}
        catch(err){
          await save()
          if(err.message==='429')sheet(t('Create invitation','Einladung erstellen'),el('p',t('You have too many open invitations. Revoke one or wait a minute.','Du hast zu viele offene Einladungen. Widerrufe eine oder warte eine Minute.')),button(t('Back','Zurück'),invitations))
          else invitations()
        }
      })
      if(item)showInvite(item)
    },'primary'))
}
function showInvite(item,back=invitations){
  const name=item.label||t('Invitation','Einladung')
  // Its guests stay easy to find after it has ended. Sharing it does not.
  const guests=state.peers.filter(p=>!p.ended&&through(p,item.id)).length
  const used=guests?[button(t('Show who used it','Zeigen, wer sie genutzt hat')+' · '+guests,()=>{viaFilter={id:item.id,label:item.label};filter='all';$('search').value='';close();if(current)current=null;$('app').classList.remove('chat');render()})]:[]
  if(!shareable(item))return sheet(name,el('p',item.state==='creating'?t('The service hasn’t confirmed this invitation yet. It will retry.','Der Dienst hat diese Einladung noch nicht bestätigt. Es wird erneut versucht.'):({used:t('All uses taken','Alle Nutzungen vergeben'),revoked:t('Revoked','Widerrufen')}[item.state]||t('Expired','Abgelaufen'))+' · '+usage(item)),...used,button(t('Back','Zurück'),back))
  const head=el('p',usage(item)+' · '+t('until ','bis ')+until(item.until))
  whileValid(head,item.until,()=>shareable(item),()=>showInvite(item,back))
  sheet(name,head,...shareCode(item.code,()=>shareable(item)),
    showCode({item},()=>showInvite(item,back)),...used,
    button(t('Revoke invitation','Einladung widerrufen'),()=>{
      if(!confirm(t('Stop new requests with this code? People who already used it stay in your requests and chats.','Neue Anfragen mit diesem Code stoppen? Bisherige Anfragen und Chats bleiben.')))return
      act.quiet(async()=>{
        try{await net.revokeInvite(state,item);await save()}catch{notice(failed);return}
        if($('sheet').open)back()
      })
    }),button(t('Back','Zurück'),back))
}

// Keep the mode explicit. A rejected MLS invite must never retry as a forwarded group.
function makeGroup(){
  const input=field(t('Group name','Gruppenname'))
  input.maxLength=48
  const chosen=new Set(),people=state.peers.filter(net.ready)
  const secure=el('input')
  secure.type='checkbox'
  secure.checked=mls.available()&&people.some(p=>!p.federated)
  sheet(group,input)
  if(mls.available()){
    const mode=el('label')
    mode.append(secure,t('Chat while the owner is offline','Chatten, wenn der Inhaber offline ist'))
    $('content').append(mode)
  }
  const hint=el('p'),members=el('div'),seen=el('p','','sharedName')
  const submit=button(t('Invite','Einladen'),()=>act(()=>{
    const create=secure.checked?mls.create:chat.group
    select(create(state,input.value.trim(),[...chosen]))
  }),'primary')
  const validate=()=>{
    submit.disabled=!input.value.trim()||!chosen.size||chosen.size>20
    // Contacts can know different names of this profile. A group has one.
    seen.textContent=t('Members see your name: ','Mitglieder sehen deinen Namen: ')+nameFor(state,[...chosen])
  }
  input.oninput=validate
  function renderMembers(){
    hint.textContent=secure.checked
      ?t('Everyone needs an up-to-date app on this service. This uses MLS encryption and disables profile transfer, even if you leave. Turn it off for other services.',
         'Alle brauchen eine aktuelle App beim selben Dienst. Mit MLS bleibt die Profilübertragung auch nach dem Austritt gesperrt. Für andere Dienste ausschalten.')
      :t('The owner must come online to forward messages. Members still need permission to chat privately.',
         'Der Inhaber muss Nachrichten weiterleiten. Die Mitgliedschaft erlaubt keine privaten Nachrichten.')
    members.replaceChildren()
    for(const p of people){
      if(secure.checked&&p.federated){chosen.delete(p);continue}
      const label=el('label'),check=el('input')
      check.type='checkbox'
      check.checked=chosen.has(p)
      check.onchange=()=>{if(check.checked)chosen.add(p);else chosen.delete(p);validate()}
      label.append(check,called(p))
      members.append(label)
    }
    validate()
  }
  secure.onchange=renderMembers
  $('content').append(hint,members,seen,submit)
  renderMembers()
}
function newTopic(){
  const c=current,input=field(t('Topic name','Themenname'),256)
  const create=button(t('Create topic','Thema erstellen'),()=>{
    const name=chat.topicTitle(input.value)
    if(!name||[...chat.topics(c).keys()].some(k=>title(c,k).toLowerCase()===name.toLowerCase())||[...chat.topics(c).values()].some(v=>v.toLowerCase()===name.toLowerCase())){
      input.setCustomValidity(t('Choose an unused topic name of up to 64 characters.','Wähle einen freien Themennamen mit bis zu 64 Zeichen.'))
      input.reportValidity()
      return input.focus()
    }
    const k=crypto.randomUUID()
    chat.draft(c,k,name,'')
    select(c,k)
    save().catch(()=>notice(storageError))
    $('message').focus()
  },'primary')
  input.oninput=()=>input.setCustomValidity('')
  sheet(topic,input,create)
  input.onkeydown=e=>{if(e.key==='Enter')create.click()}
  input.focus()
}
const limited=t('Download limit reached for this file. Text messages still work.','Downloadlimit für diese Datei erreicht. Textnachrichten sind weiter möglich.')
const has=l=>[...state.peers,...state.groups].some(c=>c.lines.includes(l))
const voices=voice({t,el,button,glyph,notice,limited,keep:fn=>keep(fn),has,redraw:()=>{if(state?.registered)render()},
  focus:()=>{if(!$('sheet').open)($('voice').querySelector('.primary')||$('send')).focus({preventScroll:true})},
  load:l=>net.download(state,l.file,vault.media),
  send:(c,k,draft)=>deliver(c,k,{id:draft.id,file:draft.file,name:draft.file.name,about:{wave:draft.wave,seconds:draft.seconds}})})
// Sends one message, or changes nothing. True means it is stored for sending, once,
// even if it was asked for again. The ID belongs to what its writer sees, so another
// try is the same message.
function deliver(c,k,{id,body='',file=null,name='',about,quote=chat.replying(c,k)?.id||''}){
  return act.quiet(async()=>{
    // A linked copy of a topic belongs to the contact it came through.
    net.check([...state.peers,...state.groups,...state.peers.map(p=>p.link)].includes(c)&&chat.available(c))
    if(c.lines.some(l=>l.id===id))return
    if(file)net.check(!c.linked&&chat.topics(c).has(k))
    const media=file?await net.upload(state,file,c.mls,save):null
    await commit(()=>chat.touches(state,c),()=>{
      chat.send(state,c,k,file?name:body,media,'text',id,quote)
      if(about)Object.assign(c.lines.find(l=>l.id===id),about)
    })
  }).then(()=>{
    // Nothing after this line may say that it wasn't sent.
    actions=actions.then(()=>{if(current===c&&k===branch)render(true)}).then(refresh).catch(()=>notice(storageError))
    return true
  },e=>{notice(e?.notStored?notSent:failed);return false})
}
// Keeping takes a download. What its reader wants meanwhile, the newest wish of each.
const wishes=new Map
const keeps=l=>wishes.has(l)?wishes.get(l).on:!!l.keep
// Only what a message still needs stays. Queued like every other change.
const sweep=()=>{
  const needed=keptParts(state)
  for(const wish of wishes.values())for(const part of wish.parts)needed.add(part)
  return vault.media.sweep(needed).catch(()=>{})
}
async function keepVoice(l,on){
  close()
  if(!isVoice(l)||keeps(l)===on)return
  const file=l.file,wish={on,parts:on?partsOf(file):[]}
  wishes.set(l,wish)
  try{
    if(on)await net.download(state,file,vault.media,true)
    await keep(()=>{
      if(wishes.get(l)!==wish||!has(l)||l.file!==file||!!l.keep===on)return false
      if(on)l.keep=true;else delete l.keep
      return ()=>{if(on)delete l.keep;else l.keep=true}
    })
  }catch(e){
    if(wishes.get(l)===wish)notice(e?.message==='404'||e?.message==='410'?t('The service no longer has this voice message.','Der Dienst hat diese Sprachnachricht nicht mehr.'):e?.message==='429'?limited:notSaved)
  }
  finally{if(wishes.get(l)===wish)wishes.delete(l)}
  await act.quiet(sweep)
  render()
}
let cleanedAt=0
// Part of a refresh, so nothing else changes meanwhile.
async function tidy(){
  if(!state.voiceDays||!net.clockAgrees()||Date.now()-cleanedAt<3600000)return
  cleanedAt=Date.now()
  await settled()
  const {count,undo}=clean(state,state.voiceDays,Date.now(),l=>wishes.get(l)?.on)
  if(!count)return
  try{await save()}catch(e){undo();throw e}
  await sweep()
  render()
}
function messageMenu(c,l){
  sheet(t('Message','Nachricht'),el('p',snippet(l).slice(0,150)))
  if(!c.linked&&!l.recalled&&chat.available(c)){
    $('content').append(button(replyLabel,()=>{
      chat.reply(c,l.topic,l.id)
      close();showReply()
      save().catch(()=>notice(storageError))
      $('message').focus()
    }))
  }
  if(l.file)$('content').append(button(t('Download','Herunterladen'),()=>act(async()=>{
    let blob
    try{blob=await net.download(state,l.file,vault.media)}catch(e){
      if(e.message!=='429')throw e
      notice(limited)
      return
    }
    const url=URL.createObjectURL(blob)
    const a=el('a')
    a.href=url
    a.download=l.body.replace(/[/\\\p{Cc}]/gu,'_').slice(0,180)
    a.click()
    setTimeout(()=>URL.revokeObjectURL(url),20000)
  })))
  if(isVoice(l)&&!c.linked){
    $('content').append(button(keeps(l)?t('Stop keeping it here','Hier nicht mehr behalten'):t('Keep on this device','Auf diesem Gerät behalten'),(on=>()=>void keepVoice(l,on))(!keeps(l))),
      el('small',keeps(l)?t('Then it plays only while the service still has it, and cleanup can remove it.','Danach nur abspielbar, solange der Dienst sie noch hat. Das Aufräumen kann sie entfernen.'):t('Plays here even when the service has deleted it. Cleanup leaves it alone.','Hier auch abspielbar, wenn der Dienst sie gelöscht hat. Das Aufräumen lässt sie stehen.')))
    if(l.words)$('content').append(button(t('Delete written text','Verschriftlichung löschen'),()=>{
      close()
      const words=l.words
      keep(()=>{delete l.words;return ()=>{l.words=words}}).then(()=>render(),()=>notice(notSaved))
    }))
  }
  if(!c.linked&&!l.recalled&&l.mine&&chat.available(c)){
    for(const [k] of chat.topics(c))if(k!==l.topic)$('content').append(button(t('Move to ','Verschieben nach ')+title(c,k),()=>act(()=>commit(()=>chat.touches(state,c,l.id),()=>chat.send(state,c,k,'',null,'move',l.id)))))
    $('content').append(button(t('Recall for everyone','Für alle zurückrufen'),()=>act(()=>commit(()=>chat.touches(state,c,l.id),()=>chat.send(state,c,l.topic,'',null,'recall',l.id)))))
  }
  $('content').append(button(t('Delete for me','Für mich löschen'),()=>act(()=>chat.removeLine(c,l))))
}
// What one can do with the open topic and its chat. Clearing it is returned apart,
// because it can't be undone.
function topicOptions(c,k){
  const options=[]
  let clear=null
  options.push(button(c.muted?.[k]?t('Unmute topic','Thema aktivieren'):t('Mute topic','Thema stummschalten'),()=>act(()=>{
    c.muted??={}
    c.muted[k]=!c.muted[k]
    timers.stop(c,k)
  })))
  if(c.muted?.[k]&&!c.linked&&state.alerts){
    const until=timers.until(c,k)
    if(until){
      options.push(el('small',t('Temporary alerts until ','Temporäre Hinweise bis ')+new Date(until).toLocaleTimeString([], {hour:'2-digit',minute:'2-digit'})),
        button(t('Turn off temporary alerts','Temporäre Hinweise ausschalten'),()=>{timers.stop(c,k);close()}))
    }else{
      const label=t('Temporary alerts','Temporäre Hinweise')
      options.push(button(label,()=>sheet(label,el('p',t('Keep this tab open. No badge or message preview.','Tab geöffnet lassen. Kein Zähler und keine Vorschau.')),
        ...[1,4,12,24].map(h=>button(t('For '+h+(h===1?' hour':' hours'),'Für '+h+(h===1?' Stunde':' Stunden')),()=>{timers.start(c,k,h);close()})))))
    }
  }
  options.push(button(c.pinned?t('Unpin chat','Chat lösen'):t('Pin chat','Chat anheften'),()=>act(()=>{c.pinned=!c.pinned})))
  const rename=t('Rename for me','Für mich umbenennen')
  if(k!=='main'){
    options.push(button(rename,()=>{
      const input=field(t('Topic name','Themenname'))
      input.value=title(c,k)
      sheet(rename,input,el('p',t('Leave blank to restore the original name.','Leer lassen für den ursprünglichen Namen.')),
        button(t('Save','Speichern'),()=>{
          try{chat.renameTopic(c,k,input.value)}
          catch{input.setCustomValidity(t('Choose a different name.','Wähle einen anderen Namen.'));input.reportValidity();return}
          act(()=>{})
        },'primary'))
      input.oninput=()=>input.setCustomValidity('')
      input.select()
    }))
    if(chat.mayArchive(c,k)){
      const value=!c.archived?.[k]
      options.push(button(value?t('Archive topic','Thema archivieren'):t('Restore topic','Thema wiederherstellen'),()=>act(()=>{
        chat.archiveTopic(c,k,value)
        if(value)select(c,'main')
      })))
    }
  }
  if(c.lines.some(l=>l.topic===k)||c.drafts.some(d=>d.topic===k&&d.body)){
    clear=button(t('Clear this topic for me','Verlauf für mich löschen'),()=>{
      if(confirm(t('Delete all local messages and the draft in this topic? Others keep their copies.','Alle lokalen Nachrichten und den Entwurf in diesem Thema löschen? Andere behalten ihre Kopien.')))
        act(()=>{chat.clearTopic(state,c,k);select(c,k)})
    })
  }
  return {options,clear}
}
// Actions that belong together, under a heading. Nothing at all without any.
function actionGroup(name,nodes,cls=''){
  const list=nodes.filter(Boolean)
  if(!list.length)return []
  const box=el('div','','actions'+(cls?' '+cls:''))
  box.append(...list)
  return [el('h3',name),box]
}
function info(){
  const c=current
  sheet(called(c)||details)
  if(c.linked){
    const parent=chat.contact(state,c.host)
    $('content').append(el('p',t('Text only. Replies go through ','Nur Text. Antworten über ')+called(parent)),
      button(t('Disconnect and erase this copy','Trennen und Kopie löschen'),()=>act(()=>{chat.unlink(state,c);back()})))
    return
  }
  function remove(block){
    if(!confirm(t('Remove this chat and its local history?','Chat und lokalen Verlauf löschen?')))return
    act(async()=>{
      if(c.group)await chat.leave(state,c)
      else{
        if(block)state.blocked.push(c.identity)
        chat.detach(state,c)
        net.closeRoute(state,c)
        try{
          await net.disconnect(state,c)
          await net.sync(state,c,save,()=>{})
        }catch{notice(t('Removed locally only.','Nur lokal entfernt.'))}
        state.peers=state.peers.filter(p=>p!==c)
      }
      back()
    })
  }
  const known=!c.group&&(net.ready(c)||!!c.identity),again=()=>{if(current===c)info()}
  const {options,clear}=chat.available(c)?topicOptions(c,branch):{options:[],clear:null}
  const nodes=[],more=[],away=[clear]
  if(known)nodes.push(...contacts.details(c,again),...actionGroup(t('Only you see this','Siehst nur du'),[...contactNote(c),...contacts.own(c,again)]))
  if(c.group){
    nodes.push(...actionGroup(t('Members','Mitglieder'),c.members.map(m=>{
      const row=el('div','','bar'),friend=!c.host&&chat.contact(state,m.id),name=friend?.nick?friend.nick+' · '+m.name:m.name
      row.append(el('span',name))
      if(!c.host){
        const drop=button(t('Remove','Entfernen'),()=>act(()=>chat.expel(state,c,m)))
        drop.setAttribute('aria-label',t('Remove','Entfernen')+' · '+name)
        row.append(drop)
      }
      return row
    })))
    if(!c.host&&!c.mls?.direct)more.push(...state.peers.filter(p=>net.ready(p)&&(!c.mls||!p.federated)&&!c.members.some(m=>m.id===p.id))
      .map(p=>button(t('Invite ','Einladen ')+called(p),()=>act(()=>chat.invite(state,c,p)))))
  }else{
    if(mls.available()&&net.ready(c)&&!c.federated)more.push(
      button(t('Start MLS chat','MLS-Chat starten'),()=>{
        if(confirm(t('Start a separate encrypted chat? Both people need an up-to-date app on this service. You won’t be able to transfer your profile after this.','Beide benötigen diese Testversion. Der Profilexport wird deaktiviert.')))
          act(()=>select(mls.create(state,c.name+' · MLS',[c],true)))
      }))
    if(net.ready(c)&&(!c.link||c.link.ended)){
      if(c.offer&&c.offer.expires>Date.now()){
        more.push(el('p',t('On your own Android phone, open this contact’s details and choose Link a browser topic. Enter this code within five minutes.','Öffne auf deinem Android-Telefon die Kontaktdetails, wähle Browser mit Thema verknüpfen und gib diesen Code innerhalb von fünf Minuten ein.')),el('code',c.offer.code.match(/.{4}/g).join(' ')))
      }else{
        more.push(button(t('Link to my Android phone','Mit meinem Android-Telefon verknüpfen'),async()=>{
          await act(()=>chat.offer(c,net.code()))
          if(current===c&&c.offer)info()
        }))
      }
    }
    if(c.identity)away.push(button(t('Block','Blockieren'),()=>remove(true)))
  }
  away.push(button(c.group?(c.host?t('Leave group','Gruppe verlassen'):t('Close group','Gruppe schließen')):t('Remove','Entfernen'),()=>remove(false)))
  $('content').append(...nodes,...actionGroup(t('This chat','Dieser Chat')+(branch==='main'||!options.length?'':' · '+title(c,branch)),options),
    ...actionGroup(c.group?t('Invite','Einladen'):t('Connect another way','Anders verbinden'),more),
    ...actionGroup(c.group?t('Clear or leave','Löschen oder verlassen'):t('Remove or block','Entfernen oder blockieren'),away,'danger'))
}
// Notes live only in this profile's encrypted contact record. No event, name
// card, linked browser copy or relay request reads this field.
function contactNote(c){
  return [c.note?el('p',c.note,'note'):null,button(c.note?t('Edit private note','Private Notiz bearbeiten'):t('Add private note','Private Notiz hinzufügen'),()=>{
    const text=el('textarea')
    text.maxLength=2000;text.rows=5;text.value=c.note||''
    text.setAttribute('aria-label',t('Private note','Private Notiz'))
    const hint=el('p')
    hint.setAttribute('role','alert')
    sheet(t('Private note','Private Notiz')+' · '+called(c),text,hint,
      el('p',t('Only in this profile on this device. Never sent to your contact or the service. It’s part of a profile export.','Nur in diesem Profil auf diesem Gerät. Wird weder an den Kontakt noch an den Dienst gesendet. Teil eines Profilexports.')),
      button(t('Save','Speichern'),()=>keep(()=>{
        const old=c.note,value=text.value.trim()
        if(value)c.note=value
        else delete c.note
        return ()=>{if(old)c.note=old;else delete c.note}
      }).then(()=>{if(text.isConnected&&$('sheet').open)close();sidebar()},()=>{hint.textContent=notSaved}),'primary'))
    text.focus()
  })]
}
function back(){current=null;$('app').classList.remove('chat');render()}
const restoreLabel=t('Restore browser profile','Browserprofil wiederherstellen')
function restoreProfile(){
  const file=el('input')
  file.type='file'
  file.accept='.sprigs'
  const code=field(t('Recovery code','Wiederherstellungscode'))
  code.type='password'
  code.autocomplete='off'
  const warning=el('p',t('Only use your own latest export from this site. Stop using the old browser first.','Verwende nur deinen letzten eigenen Export dieser Website. Schließe zuerst den alten Browser.'))
  const restore=button(restoreLabel,async()=>{
    restore.disabled=true
    try{
      net.check(!state&&file.files[0])
      const recovered=await net.importProfile(file.files[0],code.value.trim())
      net.check(!state)
      const device=await net.deviceID(recovered)
      net.check(!(await profiles.list()).profiles.some(p=>p.device===device))
      state=recovered
      await save()
      location.reload()
    }catch{
      warning.textContent=t('Restore failed. Check this site, file, code and device approval.','Wiederherstellung fehlgeschlagen. Prüfe Website, Datei, Code und Gerätefreigabe.')
      restore.disabled=false
    }
  },'primary')
  sheet(restoreLabel,warning,file,code,restore)
}
async function exportProfile(){
  const label=t('Export browser profile','Browserprofil exportieren')
  try{
    await actions
    await writing
    const {file,code}=await net.exportProfile(state)
    const download=el('a',t('Download encrypted file','Verschlüsselte Datei herunterladen'))
    download.href=URL.createObjectURL(file)
    download.download='browser.sprigs'
    $('sheet').addEventListener('close',()=>URL.revokeObjectURL(download.href),{once:true})
    sheet(label,el('p',t('Save the code separately. Anyone with both can act as you. Close this browser before restoring on this same site. Never run two copies.','Code getrennt aufbewahren. Wer beides hat, kann als du handeln. Browser vor der Wiederherstellung auf derselben Website schließen. Nie zwei Kopien verwenden.')),el('code',code),download)
  }catch{sheet(label,el('p',t('Finish sending and disconnect phone links before exporting.','Beende das Senden und trenne Telefonverknüpfungen vor dem Export.')))}
}
// Display only the relay's own report. Never follow a peer URL or send it a handle.
function installHelp(){
  const help=el('details','','installHelp')
  help.append(el('summary',t('Use on your Home Screen','Zum Home-Bildschirm hinzufügen')),
    el('p',t('Install before joining if you can. A Home Screen app may start with a separate inbox. Keep your original browser data and chats.',
      'Installiere möglichst vor der Anmeldung. Die App kann einen eigenen Posteingang haben. Behalte deine bisherigen Browserdaten und Chats.')),
    el('p',t('iPhone or iPad · In Safari, tap Share → Add to Home Screen. Choose Open as Web App if offered. Open the new icon. Notifications require iOS or iPadOS 16.4 or later.',
      'iPhone oder iPad · In Safari auf Teilen → Zum Home-Bildschirm tippen. Falls angeboten, als Web-App öffnen. Starte über das neue Symbol. Hinweise ab iOS oder iPadOS 16.4.')),
    el('p',t('Android · Open the browser menu, choose Install app or Add to Home screen, then open the new icon.',
      'Android · Im Browsermenü App installieren oder Zum Startbildschirm hinzufügen wählen und über das Symbol starten.')))
  return help
}
function installed(){return navigator.standalone===true||matchMedia('(display-mode: standalone)').matches}
function serviceSummary(profile,enable){
  const panel=el('div','','service')
  panel.setAttribute('role','status')
  const delivery=el('div',t('Checking relay…','Relay wird geprüft …'))
  panel.append(delivery)
  net.capabilities().then(async data=>{
    const possible=data.push.includes('web')
    if(enable&&!profile.webPush)enable.hidden=!possible||Notification.permission==='denied'
    const scope={
      off:t('Handle search is off.','Namenssuche ist aus.'),
      stale:t('Handle search is temporarily unavailable.','Namenssuche ist vorübergehend nicht verfügbar.'),
      local:t('Requests stay on this relay.','Anfragen bleiben auf diesem Relay.'),
      shared:t('Requests can reach listed relays.','Anfragen erreichen auch aufgeführte Relays.')
    }
    const shared=data.directory==='shared'&&data.peers.length>0
    panel.append(el('div',scope[data.directory==='shared'&&!shared?'local':data.directory]))
    if(shared){
      const list=el('details')
      list.append(el('summary',t('See other relays','Andere Relays anzeigen')))
      for(const peer of data.peers)list.append(el('div',peer))
      panel.append(list)
    }
    panel.append(el('div',shared&&data.chat==='federated'?
      t('Private chats work across these relays.','Private Chats sind zwischen diesen Relays möglich.'):
      t('Private chats require the same relay.','Private Chats brauchen dasselbe Relay.')))
    if(!possible||!webPush.supported()||Notification.permission==='denied'){
      delivery.textContent=!possible?t('Keep this tab open for alerts. This service can’t send them when it’s closed.','Lass den Tab für Hinweise offen. Dieser Dienst kann sie sonst nicht zustellen.'):
        window.Notification?.permission==='denied'?t('Notifications are blocked. Allow them in your browser or phone settings, then reopen this page.','Mitteilungen sind blockiert. Erlaube sie in den Browser- oder Geräteeinstellungen und öffne die Seite erneut.'):
        t('Keep this tab open for alerts. On iPhone, open the app from the Home Screen.','Lass den Tab für Hinweise geöffnet. Auf dem iPhone über den Home-Bildschirm öffnen.')
    }else if(!profile?.webPush){
      delivery.textContent=t('Alerts when this tab closes · Off','Web Push verfügbar · aus')
    }else{
      const current=await net.pushStatus(profile).catch(()=>null)
      delivery.textContent=current?.registered==='web'?t('Alerts work with this tab closed','Web Push registriert'):
        t('Keep this tab open until alert setup is confirmed.','Web Push unbestätigt. Lass den Tab offen.')
    }
  }).catch(()=>{
    delivery.textContent=t('Could not check relay features.','Relay-Funktionen konnten nicht geprüft werden.')
    if(enable)enable.hidden=false
  })
  return panel
}
function settings(){
  const address=el('p',location.host)
  sheet(state.name,address,el('p',t('This browser has its own identity. Clearing site data removes its keys and conversation history. Use test data only.','Dieser Browser hat eine eigene Identität. Das Löschen der Websitedaten entfernt Schlüssel und Verlauf. Nur Testdaten verwenden.')))
  $('content').append(button(t('Profiles','Profile'),showProfiles),button(t('Your name and photo','Dein Name und Foto'),own.identity),
    button(t('Quiet time','Ruhezeit')+(own.quietText(state.quiet)?' · '+own.quietText(state.quiet):''),own.quiet),button(t('Privacy and storage','Privatsphäre und Speicher'),()=>void own.privacy()))
  $('content').append(button(t('End temporary alerts','Temporäre Hinweise beenden'),()=>{timers.stop();close()}))
  $('content').append(button(handles.labels.manage,handles.manage),button(handles.labels.requests,handles.requests))
  const notifications=state.alerts?t('Turn off alerts and badges','Hinweise und Zähler ausschalten'):t('Turn on alerts and badges','Hinweise und Zähler einschalten')
  $('content').append(button(notifications,async()=>{
    const enabled=!state.alerts
    if(enabled&&window.Notification?.permission==='default'){
      await Notification.requestPermission().catch(()=>{})
    }
    if(!enabled){
      timers.stop()
      delete state.inboxAlert
      if(state.webPush)await webPush.disable(state)
    }
    await act(()=>{state.alerts=enabled})
    if(enabled)notice(t('Alerts are on for this tab. See Settings for background options.','Hinweise für diesen Tab sind an. Weitere Optionen in den Einstellungen.'))
  }))
  let enable
  if(webPush.supported()||state.webPush){
    const label=state.webPush?t('Only alert me with this tab open','Nur bei offenem Tab benachrichtigen'):t('Get alerts with this tab closed','Hinweise bei geschlossenem Tab erlauben')
    enable=el('div','','webOption')
    enable.hidden=!state.webPush
    $('content').append(enable)
    const feedback=el('p')
    feedback.setAttribute('role','status')
    const toggle=button(label,async()=>{
      toggle.disabled=true
      try{
        if(state.webPush)await webPush.disable(state)
        else{
          await webPush.enable(state)
          state.alerts=true
        }
        await save()
        close()
        notice(state.webPush?t('Alerts are on. Reopen this inbox at least weekly.','Hinweise sind an. Öffne diesen Posteingang mindestens wöchentlich.'):
          t('Alerts now need an open tab.','Für Hinweise ist jetzt ein offener Tab nötig.'))
      }catch{
        feedback.textContent=t('Couldn’t change alerts. Check browser permissions and your connection, then try again.','Änderung fehlgeschlagen. Prüfe Berechtigungen und Internetverbindung und versuche es erneut.')
      }finally{toggle.disabled=false}
    })
    enable.append(toggle,el('small',state.webPush?
      t('Open this inbox at least weekly to keep alerts working. A fully quit browser may stop delivery.','Öffne den Posteingang mindestens wöchentlich. Vollständiges Beenden kann die Zustellung stoppen.'):
      t('Turns on alerts and badges. This service gets a delivery address for this browser. Your browser may also show a background activity notice.','Aktiviert Hinweise und Zähler. Der Dienst erhält eine Zustelladresse für diesen Browser. Der Browser kann eigene Hinweise anzeigen.')),feedback)
  }
  const summary=serviceSummary(state,enable)
  address.after(summary)
  if(enable)summary.after(enable)
  if(!installed())(enable||summary).after(installHelp())
  if(state.foundation)$('content').append(el('p',t('You can’t transfer this profile after setting up an MLS chat. Keep your browser data to retain access.','Nach der MLS-Einrichtung ist der Profilexport deaktiviert.')))
  else $('content').append(button(t('Export browser profile','Browserprofil exportieren'),exportProfile))
  if(navigator.storage?.persist)$('content').append(button(t('Protect against automatic cleanup','Vor automatischem Löschen schützen'),async e=>{
    e.currentTarget.disabled=true
    const kept=await navigator.storage.persist().catch(()=>false)
    $('content').append(el('p',kept?t('Persistent storage granted. Clearing site data still deletes this profile.','Dauerhafte Speicherung erlaubt. Löschen der Websitedaten entfernt weiterhin dieses Profil.'):t('Storage is temporary. Clearing site data deletes this profile.','Speicher ist vorübergehend. Das Löschen der Websitedaten entfernt das Profil.')))
  }))
  const credits=el('a',t('Licenses and credits','Lizenzen und Mitwirkende'))
  credits.href='legal/credits.txt'
  credits.target='_blank'
  credits.rel='noopener noreferrer'
  $('content').append(credits)
  for(const key of state.blocked)$('content').append(button(t('Unblock ','Freigeben ')+key.slice(-12),()=>act(()=>{state.blocked=state.blocked.filter(k=>k!==key)})))
}
// The owner's label first, then the name contacts see.
function cardFace(p){
  const mine=cleanLook(p.look),name=p.name||t('Unnamed profile','Profil ohne Namen'),text=el('span','','summary')
  text.append(el('strong',mine.label||name))
  if(mine.label)text.append(el('small',t('Contacts see ','Kontakte sehen ')+name))
  return [portrait(p.name||'',mine),text]
}
// Another profile's codes may have been used since it was open, but none can
// have been added. So its number is a limit, and only the open one is exact.
function facts(p){
  const mine=p.id===profile
  // It has not been open since this list keeps facts. Don't guess.
  if(!mine&&!p.invites)return [t('Alerts and invitations unknown until you open it','Hinweise und Einladungen unbekannt, bis du es öffnest'),
    ...(p.unread?[p.unread+t(' unread',' ungelesen')]:[])].join(' · ')
  const count=(mine?activeInvites(state):p.invites.filter(end=>end>Date.now())).length
  const hushed=mine?own.quietText(state.quiet):p.quiet===undefined?t('Quiet time unknown until you open it','Ruhezeit unbekannt, bis du es öffnest'):own.quietText(p.quiet)
  const alerts=mine?!state.alerts?'off':state.webPush?'closed':'open':p.alerts
  return [{off:t('Alerts off','Hinweise aus'),open:t('Alerts while its tab is open','Hinweise bei offenem Tab'),closed:t('Alerts on','Hinweise an')}[alerts],hushed,
    count?(mine?'':t('up to ','bis zu '))+count+(count===1?t(' active invitation',' aktive Einladung'):t(' active invitations',' aktive Einladungen')):t('no active invitations','keine aktiven Einladungen'),
    ...(p.unread&&!mine?[p.unread+t(' unread',' ungelesen')]:[])].filter(Boolean).join(' · ')
}
const profileGone=t('This profile has changed or was removed. Nothing was done.','Dieses Profil hat sich geändert oder wurde entfernt. Es ist nichts passiert.')
const openProfile=(p,share)=>profiles.choose(p,share).catch(()=>{
  notice(profileGone)
  if($('sheet').open)void showProfiles()
})
async function showProfiles(){
  const label=t('Profiles','Profile'),{profiles:known}=await profiles.list()
  const rows=known.map(p=>{
    const mine=p.id===profile,name=cleanLook(p.look).label||p.name||t('Unnamed profile','Profil ohne Namen')
    const card=el('section','','profileCard'),tools=el('div','','tools')
    card.setAttribute('aria-label',name)
    const b=button('',()=>{if(mine)close();else void openProfile(p)},'choice')
    b.append(...cardFace(p))
    b.lastChild.append(el('small',facts(p),'facts'))
    if(mine){
      b.setAttribute('aria-current','true')
      b.lastChild.append(el('small',t('✓ Open now','✓ Gerade offen'),'openNow'))
    }
    const tool=(text,fn)=>{const n=button(text,fn);n.setAttribute('aria-label',text+' · '+name);return n}
    if(p.name)tools.append(tool(t('Show QR','QR zeigen'),()=>mine?shareProfile():void openProfile(p,true)))
    tools.append(tool(t('Edit look','Aussehen'),()=>editLook({t,el,button,sheet,name:p.name||'',look:cleanLook(p.look),back:showProfiles,styled:p.styled,save:async(next,at)=>{
      try{if(!await profiles.decorate(p.id,p.device,next,at))return}
      catch{return notice(profileGone)}
      if(mine&&p.device===device){look=next;showSelf();render()}
    }})))
    card.append(b,tools)
    return card
  })
  sheet(label,...rows,
    el('p',t('Each profile has its own identity, contacts, notes and alerts. Contacts can’t see that they belong together. The service may notice that they connect from the same device or network.','Jedes Profil hat eigene Identität, Kontakte, Notizen und Hinweise. Kontakte sehen keinen Zusammenhang. Der Dienst kann bemerken, dass sie dasselbe Gerät oder Netz nutzen.')),
    ...(known.length<profiles.limit?[button(t('Add profile','Profil hinzufügen'),()=>profiles.switchTo(profiles.newID()),'primary')]:[]),
    button(t('Remove this profile from this browser','Dieses Profil aus diesem Browser entfernen'),removeProfile))
}
function removeProfile(){
  const typed=field(state.name,40)
  const label=t('Remove this profile','Profil entfernen')
  const wipe=async anyway=>{
    await act.quiet(async()=>{
      if(!anyway){
        const left=await net.withdrawInvites(state,save).catch(()=>[Date.now()+2592000000])
        if(left.length){
          sheet(label,el('p',t('Couldn’t revoke every invitation. Nothing has been erased.','Nicht alle Einladungen konnten widerrufen werden. Es wurde nichts gelöscht.')),
            el('p',t('Not revoked: ','Nicht widerrufen: ')+left.length+t('. If you erase now, those codes keep working until ','. Wenn du jetzt löschst, funktionieren diese Codes weiter bis ')+until(Math.max(...left))+t('. Nobody will answer the requests, and you can’t revoke them later.','. Anfragen bleiben dann unbeantwortet, und du kannst sie später nicht mehr widerrufen.')),
            button(t('Try again','Erneut versuchen'),()=>wipe(false),'primary'),
            button(t('Erase without revoking','Ohne Widerruf löschen'),()=>wipe(true)),
            button(t('Keep profile','Profil behalten'),close))
          return
        }
      }
      stopPresenting()
      timers.stop()
      await webPush.disable(state).catch(()=>{})
      if(profile)await workerFor()?.then(reg=>reg?.unregister()).catch(()=>{})
      vault.close()
      await new Promise((resolve,reject)=>{
        const task=indexedDB.deleteDatabase(profiles.databaseName(profile))
        task.onsuccess=resolve;task.onerror=()=>reject(task.error);task.onblocked=()=>reject(Error('open'))
      })
      await profiles.badge(profile,0)
      await profiles.remove(profile)
      profiles.forget()
      location.replace('./')
    }).catch(()=>{sheet(t('Profiles','Profile'),el('p',storageError))})
  }
  const erase=button(t('Erase profile','Profil löschen'),()=>{erase.disabled=true;void wipe(false)})
  erase.disabled=true
  typed.oninput=()=>{erase.disabled=typed.value.trim()!==state.name}
  sheet(label,
    el('p',t('This first revokes its open invitations, then erases its keys, chats and notes here. It can’t be undone. Contacts are not told, and other profiles stay. Type the profile name to continue.','Widerruft zuerst offene Einladungen und löscht dann hier Schlüssel, Chats und Notizen. Das ist endgültig. Kontakte erfahren nichts davon, andere Profile bleiben. Gib zum Fortfahren den Profilnamen ein.')),typed,erase)
}
function inbox(){
  document.querySelectorAll('.profileChoice').forEach(n=>n.remove())
  const wish=shareWanted
  shareWanted=''
  void net.deviceID(state).then(async id=>{
    device=id
    if(wish&&wish===id&&!$('sheet').open&&!presenting())shareProfile()
    await profiles.remember(profile,state.name,id)
    summary=''
    summarize()
    // The first count was refused, because it could not name its device yet.
    lastCount=undefined
    updateBadge()
    if(await loadLook()){showSelf();render()}
  }).catch(()=>{})
  $('first').hidden=true
  $('app').hidden=false
  showSelf()
  $('self').onclick=showProfiles
  $('settings').onclick=settings
  $('searchBox').prepend(glyph('search'))
  $('filters').setAttribute('aria-label',t('Chat filters','Chatfilter'))
  for(const [key,name] of Object.entries(filters)){
    const b=button(name,()=>{filter=key;sidebar();$('list').scrollTop=0})
    b.dataset.filter=key
    $('filters').append(b)
  }
  $('search').oninput=()=>{sidebar();$('list').scrollTop=0}
  $('history').onscroll=jumpState
  $('sheet').onclose=()=>{if(!$('sheet').open){$('content').replaceChildren();markVisible()}}
  $('latest').onclick=()=>{$('history').scrollTop=$('history').scrollHeight;jumpState()}
  for(const [id,label,icon] of [['newTopic',topic,'newTopic'],['back',t('Back','Zurück'),'back'],
    ['info',details,'info'],['attach',t('Attach file','Datei anhängen'),'attach'],
    ['close',t('Close','Schließen'),'close'],['latest',latest,'open']])iconButton($(id),icon,label)
  $('connect').onclick=openConnect
  $('newTopic').onclick=newTopic
  $('info').onclick=info
  $('back').onclick=back
  $('close').onclick=close
  const msg=$('message')
  msg.oninput=()=>{
    msg.style.height='auto'
    msg.style.height=msg.scrollHeight+'px'
    sendOrRecord()
    chat.draft(current,branch,chat.topics(current).get(branch),msg.value)
    sidebar()
    save().catch(()=>notice(storageError))
  }
  msg.onkeydown=e=>{if(e.key==='Enter'&&!e.shiftKey&&!e.isComposing){e.preventDefault();if(msg.value.trim())$('composer').requestSubmit()}}
  // Only a press records. Enter in an empty message does nothing.
  $('send').onclick=e=>{
    if(!canRecord())return
    e.preventDefault()
    // The second half of a double tap on Send must not open the microphone.
    if(performance.now()-sentAt<400)return
    void voices.record(current,branch)
  }
  let sentAt=-Infinity
  $('composer').onsubmit=e=>{
    e.preventDefault()
    if(!msg.value.trim())return
    const c=current,k=branch,body=msg.value.trim(),id=crypto.randomUUID()
    sentAt=performance.now()
    // Out of the field and out of the drafts now, not when its turn comes. Whoever comes
    // back meanwhile finds an empty field, or what was written there since.
    const words=chat.hold(c,k,id,body)
    msg.value=''
    msg.style.height='auto'
    unreadStart=''
    showReply()
    sendOrRecord()
    sidebar()
    void deliver(c,k,{id,body,quote:words.replyTo}).then(sent=>{
      chat.settle(c,words)
      // If this isn't stored now, the next save or start does it.
      save().catch(()=>{})
      if(!sent&&current===c&&k===branch){
        msg.value=chat.drafted(c,k)?.body||''
        showReply()
        sendOrRecord()
      }
      sidebar()
    })
    msg.focus()
  }
  function sendFile(c,k,file){
    if(!file||!chat.available(c)||c.linked)return
    if(!file.size||file.size>8388608)return notice(t('Choose a file up to 8 MiB.','Wähle eine Datei bis 8 MiB.'))
    void deliver(c,k,{id:crypto.randomUUID(),file,name:file.name.replace(/[/\\\p{Cc}]/gu,'_').slice(0,96).trim()||'File'})
  }
  let target
  $('attach').onclick=()=>{
    const c=current,k=branch
    attachmentMenu({t,el,sheet,button,choose:camera=>{
      close()
      target={c,k}
      $(camera?'camera':'file').click()
    }})
  }
  for(const input of [$('file'),$('camera')]){
    input.oncancel=()=>{target=null}
    input.onchange=()=>{
      const f=input.files[0],{c,k}=target||{c:current,k:branch}
      target=null
      input.value=''
      if(c===current&&k===branch)sendFile(c,k,f)
    }
  }
  void act.quiet(sweep)
  if([chat.expireLinks(state),chat.settleAll(state)].some(Boolean))save().catch(()=>notice(storageError))
  render()
  let polling=false
  async function checkMail(){
    if(polling)return
    polling=true
    try{
      actions=actions.then(refresh).catch(()=>notice(storageError))
      await actions
    }finally{polling=false}
  }
  document.addEventListener('visibilitychange',()=>{
    if(!document.hidden){
      desktopAlert?.close()
      checkEndings()
      if(state.missed){delete state.missed;save().catch(()=>{})}
      // Another tab may have changed how this profile looks.
      void loadLook().then(changed=>{if(changed){showSelf();render()}})
      if(state.webPush)workerFor()?.then(async reg=>{
        if(reg)for(const item of await reg.getNotifications({tag:'inbox'}))item.close()
      }).catch(()=>{})
      markVisible()
      void checkMail()
      void collectTray().then(({arrived})=>{if(arrived){sidebar();reviewInvitation()}}).catch(()=>{})
    }
  })
  // Wait off the writer queue so sending and reading remain responsive.
  async function listen(){
    let revision=''
    for(;;){
      const background=document.hidden
      if(background&&!state.alerts){
        await new Promise(resolve=>document.addEventListener('visibilitychange',resolve,{once:true}))
        continue
      }
      try{
        const next=await net.waitForChange(state,revision)
        if(!document.hidden||state.alerts)await checkMail()
        revision=next
      }catch{
        await new Promise(resolve=>setTimeout(resolve,3000))
        if(!document.hidden||state.alerts)await checkMail()
      }
    }
  }
  navigator.serviceWorker?.addEventListener('message',e=>{
    if(e.data?.type==='wake'&&e.data.profile===profile)void checkMail()
    if(e.data?.type!=='open-inbox-alert'||(e.data.profile||'')!==profile||!state.webPush)return
    if(e.source?.scriptURL!==new URL('./wake-worker.js',location.href).href)return
    e.ports[0]?.postMessage('received')
    openAlert(e.data.token)
  })
  const renew=()=>{if(state.alerts&&state.webPush)webPush.renew(state).catch(()=>{})}
  renew()
  const refreshTimer=setInterval(renew,12*3600000)
  window.addEventListener('pagehide',()=>{timers.stop();clearInterval(refreshTimer)},{once:true})
  void listen()
  // Another tab opened an invitation while this one holds the profile.
  // Answer only once the invitation is in this profile's own store.
  linkChannel.onmessage=async e=>{
    if(e.data?.type!=='tray'||e.data.profile!==profile)return
    try{
      const {arrived}=await collectTray()
      linkChannel.postMessage({type:'received',nonce:e.data.nonce})
      sidebar()
      if(arrived)reviewInvitation()
    }catch{notice(storageError)}
  }
  if(openedAlert)openAlert(openedAlert)
  openedAlert=''
  if(opened){
    const code=opened
    opened=''
    void stageInvitation({code,origin:''}).catch(()=>{})
  }else if(state.pendingInvites?.length)reviewInvitation()
}
function waitingForAccess(){
  const id=state.pendingRequest
  $('setup').hidden=true
  $('device').hidden=true
  $('first').querySelectorAll('.joinHelp').forEach(item=>item.remove())
  $('welcome').textContent=wait
  const heading=el('strong',t('Request ','Anfrage ')+id.slice(0,8).toUpperCase().match(/.{4}/g).join(' '))
  const help=el('p',t('Send your request code to the person who manages this service. Use a private chat you already share with them.',
    'Schicke den Anfragecode an die Person, die diesen Dienst verwaltet. Nutze dafür euren bisherigen privaten Chat.'))
  const details=el('details')
  const code=el('code',id.toUpperCase().match(/.{4}/g).join(' '))
  details.append(el('summary',t('Show full code to compare in person','Ganzen Code zum Vergleichen anzeigen')),code)
  const note=el('p')
  note.setAttribute('role','status')
  const copy=button(t('Copy request code','Anfragecode kopieren'),async()=>{
    try{
      await navigator.clipboard.writeText(id)
      note.textContent=t('Copied. Send it privately, then come back here.','Kopiert. Privat senden und dann hierher zurückkehren.')
    }catch{
      details.open=true
      note.textContent=t('Select and copy the full code below.','Den ganzen Code unten markieren und kopieren.')
    }
  },'primary')
  const check=button(t('Check approval','Freigabe prüfen'),async()=>{
    check.disabled=true
    try{
      const answer=await net.enroll(state,{mode:'resume'})
      if(answer.status==='active'){
        delete state.pendingRequest
        state.registered=true
        await save()
        inbox()
        return
      }
      net.check(answer.status==='pending'&&answer.id===id)
      note.textContent=t('Still waiting. You can close this tab and return in the same browser.','Noch keine Freigabe. Du kannst später im selben Browser zurückkommen.')
    }catch{
      note.textContent=t('Couldn’t check access. Check your connection or ask the administrator about your request.',
        'Zugang konnte nicht geprüft werden. Prüfe deine Verbindung oder frage bei der Verwaltung nach.')
    }finally{check.disabled=false}
  })
  $('status').className='waiting'
  $('status').replaceChildren(heading,help,copy,note,details,
    el('p',t('After they approve, check here to start chatting.','Nach der Freigabe kannst du hier den Chat starten.')),check)
}
// A contact invitation waits in the encrypted profile through registration.
// It never fills in or replaces the service's own registration code.
async function keepInvitation(){
  hold(opened)
  opened=''
  await save()
}
async function otherProfiles(){
  const {profiles:known}=await profiles.list().catch(()=>({profiles:[]}))
  const box=el('div','','profileChoice')
  if(opened||state?.pendingInvites)box.append(el('p',t('You opened a contact invitation. Set up this profile first. You’ll review the invitation afterwards. It isn’t a registration code for this service.','Du hast eine Kontakteinladung geöffnet. Richte zuerst dieses Profil ein. Danach prüfst du die Einladung. Sie ist kein Zugangscode für diesen Dienst.'),'opened'))
  for(const p of known)if(p.id!==profile)box.append(button(t('Back to ','Zurück zu ')+(cleanLook(p.look).label||p.name||t('Unnamed profile','Profil ohne Namen')),async()=>{
    for(const code of new Set([opened,...(state?.pendingInvites||[]).map(i=>i.code)]))if(code)await profiles.handOver(p.id,{invite:code},p.device)
    if(state?.pendingInvites){delete state.pendingInvites;await save()}
    if(!state&&profile){
      // Nothing was created yet. Leave no empty profile behind.
      vault.close()
      indexedDB.deleteDatabase(profiles.databaseName(profile))
    }
    profiles.switchTo(p.id)
  }))
  if(box.children.length)$('welcome').after(box)
}
async function start(){
  await initialized
  vault=await net.storage(profile)
  state=vault.value
  if(state){
    const {alert}=await collectTray().catch(()=>({alert:''}))
    openedAlert=alert
  }else if(!opened)opened=(await profiles.waiting(profile).catch(()=>({invites:[]}))).invites.at(-1)?.code||''
  if(state?.registered)return inbox()
  if(state&&opened)await keepInvitation()
  await otherProfiles()
  if(state?.pendingRequest)return waitingForAccess()
  if(!state)$('first').append(button(restoreLabel,restoreProfile))
  let service
  try{service=await net.discover()}catch{
    $('status').replaceChildren(el('span',t('Can’t reach the delivery service.','Dienst nicht erreichbar.')),
      button(t('Try again','Erneut versuchen'),()=>location.reload()))
    return
  }
  $('device').textContent=t('Your keys and history stay in this browser. Use sample data only.','Schlüssel und Verlauf bleiben in diesem Browser. Nur Testdaten verwenden.')
  const more=el('details','','joinHelp')
  more.append(el('summary',t('How does this service work?','Wie funktioniert dieser Dienst?')),
    el('p',t('A relay is a service that delivers encrypted messages. Joining lets this device use it. You still choose who can contact you.',
      'Ein Relay stellt verschlüsselte Nachrichten zu. Mit der Freigabe kann dieses Gerät den Dienst nutzen. Du bestimmst weiterhin, wer dich kontaktieren darf.')),serviceSummary())
  $('device').after(more)
  if(!installed())more.after(installHelp())
  const select=$('method')
  const methods=(service.methods||[]).filter(m=>m!=='trusted')
  if(state)methods.unshift('resume')
  const names={open:t('Continue','Weiter'),resume:t('Check approval','Freigabe prüfen'),manual:t('Request approval','Freigabe anfragen'),invite:t('Invitation','Einladung'),email:'Email'}
  for(const m of methods)select.add(new Option(names[m]||m.replace(/^oidc-/,''),m))
  $('methodLabel').hidden=methods.length===1&&methods[0]==='open'
  if(!methods.length){$('status').textContent=t('Registration is closed.','Registrierung geschlossen.');return}
  select.onchange=()=>{
    const mode=select.value
    $('create').textContent=mode==='resume'?names.resume:t('Continue','Weiter')
    $('proof').value=''
    $('ticketLabel').hidden=['resume','manual','open'].includes(mode)
    const required=(service.ticketMethods||['invite']).includes(mode)
    $('ticket').required=required
    $('ticketText').textContent=required?t('Invitation code','Zugangscode'):t('Invitation code (optional)','Zugangscode (optional)')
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
      if(opened)await keepInvitation()
      await collectTray().catch(()=>{})
      const mode=select.value
      const result=await net.enroll(state,{mode,ticket:$('ticketLabel').hidden?'':$('ticket').value.trim(),
        email:mode==='email'?$('email').value.trim():'',code:$('proof').value.trim()})
      const status=$('status')
      if(result.status==='active'){
        state.registered=true
        await save()
        inbox()
      }else if(result.status==='pending'){
        state.pendingRequest=result.id
        await save()
        waitingForAccess()
      }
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
for(const [id,s] of Object.entries({welcome,yourName:t('Your name','Dein Name'),how:t('How would you like to join?','Wie möchtest du beitreten?'),
  ticketText:t('Invitation code','Zugangscode'),proofText:t('Verification code','Bestätigungscode'),create:t('Continue','Weiter'),
  connect,newTopic:topic,send:t('Send','Senden'),settings:t('Settings','Einstellungen'),info:details}))$(id).textContent=s
$('search').placeholder=t('Search people and topics','Personen und Themen suchen')
$('message').placeholder=t('Message','Nachricht')
for(const [id,s] of Object.entries({back:t('Back','Zurück'),attach:t('Attach file','Datei anhängen'),close:t('Close','Schließen')}))$(id).setAttribute('aria-label',s)
const linkChannel=new BroadcastChannel('sprigs-invitations')
// The tab with the inbox owns its store. Put the invitation in that profile's
// tray first, then ask the tab to save it and wait for a receipt. Without one
// the tray still holds it for the next time that inbox opens or gains focus.
function ringInbox(){
  const nonce=crypto.randomUUID()
  return new Promise(resolve=>{
    linkChannel.onmessage=e=>{if(e.data?.type==='received'&&e.data.nonce===nonce)resolve(true)}
    linkChannel.postMessage({type:'tray',profile,nonce})
    setTimeout(()=>resolve(false),2000)
  })
}
async function alreadyOpen(){
  const status=$('status'),busy=el('p',t('This inbox is open in another tab.','Dieses Postfach ist in einem anderen Tab geöffnet.'))
  status.replaceChildren(busy)
  let stored=false
  try{
    if(opened)await profiles.handOver(profile,{invite:opened})
    stored=(await profiles.waiting(profile)).invites.length>0
  }catch{/* Show the code below. */}
  if(opened||stored){
    if(stored&&await ringInbox()){
      opened=''
      busy.textContent=t('Your invitation is ready to review in the tab where this inbox is open. You can close this one.','Die Einladung wartet im Tab mit deinem Postfach auf deine Prüfung. Diesen Tab kannst du schließen.')
    }else{
      if(stored)status.append(el('p',t('Your invitation is saved. It will be ready to review when you go back to that inbox.','Die Einladung ist gespeichert und wartet beim nächsten Öffnen dieses Postfachs.')))
      if(opened)status.append(el('p',t('You can also open that tab, choose Connect and enter this invitation code.','Du kannst auch den Tab öffnen, Verbinden wählen und diesen Einladungscode eingeben.')),el('code',grouped(opened)))
    }
  }
  const {profiles:known}=await profiles.list().catch(()=>({profiles:[]}))
  for(const p of known)if(p.id!==profile)status.append(button(t('Open ','Öffnen: ')+(p.name||t('Unnamed profile','Profil ohne Namen')),async()=>{
    // An undelivered invitation follows the reader. Otherwise it stays put.
    if(opened){
      await profiles.handOver(p.id,{invite:opened},p.device)
      await profiles.settle(profile,{invites:[{code:opened}]})
    }
    profiles.switchTo(p.id)
  }))
}
async function boot(){
  const raw=window.takeInvitation?.()||'',found=raw&&parseInvitation(raw)
  profile=await profiles.selected()
  useProfile(profile)
  shareWanted=profiles.wantsToShare(profile)
  if(found?.code)opened=found.code
  else if(raw)notice(notInvitation)
  // A clicked alert names its profile. Leave an inbox that belongs to another
  // profile and reopen there. Its token travels in the encrypted list.
  navigator.serviceWorker?.addEventListener('message',async e=>{
    if(e.data?.type!=='open-inbox-alert'||(e.data.profile||'')===profile)return
    if(e.source?.scriptURL!==new URL('./wake-worker.js',location.href).href)return
    if(!(await profiles.list()).profiles.some(p=>p.id===(e.data.profile||'')))return
    e.ports[0]?.postMessage('received')
    await profiles.handOver(e.data.profile||'',{alert:e.data.token})
    profiles.switchTo(e.data.profile||'')
  })
  navigator.serviceWorker?.startMessages?.()
  return navigator.locks.request(profiles.lockName(profile),{ifAvailable:true},async lock=>{
    if(!lock)return alreadyOpen()
    try{await start()}catch{$('status').textContent=storageError}
    await new Promise(resolve=>window.addEventListener('pagehide',resolve,{once:true}))
  })
}
if(!navigator.locks||!crypto.subtle)$('status').textContent=t('Use a modern browser over HTTPS.','Öffne diese Seite über HTTPS in einem aktuellen Browser.')
else void boot()
window.addEventListener('pageshow',e=>{if(e.persisted)location.reload()})
