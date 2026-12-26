// What waits in this profile, and what it knows about each contact. Nicknames,
// notes, how someone was added and when a code was compared stay in this
// profile's encrypted store. No event, name card or request reads them.
import {quickLife,shareable,oneTime} from './invitations.js'

export const nickLimit=40
// Only for this reader's eyes. Groups and name cards use c.name.
export const called=c=>c?.nick||c?.name||''
export function setNick(c,raw){
  const value=raw.replace(/\p{Cc}/gu,'').trim()
  if(value.length>nickLimit)throw Error('Invalid data')
  if(value&&value!==c.name)c.nick=value
  else delete c.nick
}
// How this contact came here. Earlier releases kept only the label.
export function source(c){
  if(['code','joined','invite','handle'].includes(c.source))return c.source
  if(c.via!==undefined)return 'invite'
  if(c.reusable)return 'joined'
  return c.invitation?'code':'unknown'
}
// A label can be used twice or left blank, so only the invitation's own ID proves
// anything. Older contacts kept no ID. Searching finds them by its words.
export const through=(c,id)=>!!id&&c.inviteId===id
// Everything a search should find, best match first. Never the shared name only,
// or someone with a nickname would be impossible to find by the name others use.
export function found(c,query){
  for(const [kind,text] of [['name',c.nick],['name',c.name],['via',c.via],['note',c.note]])
    if(text&&text.toLocaleLowerCase().includes(query))return kind
  return ''
}
// The newest voice message whose words were written out here.
export const spoken=(c,query)=>query?c.lines.findLast(l=>l.words?.toLocaleLowerCase().includes(query)&&!c.archived?.[l.topic]):undefined
// One list for everything that isn't a chat yet. `ready` and `available` decide
// as they do elsewhere. Only the first group needs the reader.
export function pending(state,{ready,available},now=Date.now()){
  const todo=[],waiting=[],open=[],ended=[]
  for(const item of state.pendingInvites||[])todo.push({kind:'review',code:item.code})
  for(const c of state.peers){
    if(ready(c)&&!c.ended&&c.offered)todo.push({kind:'card',c})
    if(c.ended||ready(c))continue
    if(c.identity)(c.approved?waiting:todo).push({kind:c.approved?'approved':'check',c})
    else if(['live','expired'].includes(oneTime(c,now)))
      (oneTime(c,now)==='live'?open:ended).push({kind:'code',c,until:c.created+quickLife})
    else waiting.push({kind:'requested',c})
  }
  for(const c of state.groups){
    if(c.ended||available(c))continue
    if(c.mls?.checkpoint)waiting.push({kind:'group',c})
    else todo.push({kind:'join',c})
  }
  for(const item of [...(state.invites||[])].sort((a,b)=>b.created-a.created)){
    const live=['open','creating'].includes(item.state)&&(item.until||item.created+item.seconds*1000)>now
    ;(live?open:ended).push({kind:'invite',item})
  }
  return {todo,waiting,open,ended}
}

export function people(ui){
  const {t,el,button,sheet,field,quiet,chat,net,get,avatar,face,until,usage,notice,close}=ui
  const views={ready:net.ready,available:chat.available}
  const state=()=>get()
  const label=c=>called(c)||t('One-time code','Einmalcode')
  const row=(who,name,detail,open)=>{
    const b=button('',open,'choice'),text=el('span','','summary')
    text.append(el('strong',name),el('small',detail))
    b.append(...(who?[typeof who==='string'?avatar(who):face(who)]:[]),text)
    return b
  }
  const entryName=x=>x.kind==='review'?t('Review an invitation','Einladung prüfen'):called(x.c)
  const entry=x=>{
    const c=x.c
    switch(x.kind){
      case 'review':return row('',entryName(x),t('Someone invited you. Nothing has been sent.','Jemand lädt dich ein. Es wurde nichts gesendet.'),()=>ui.review(x.code))
      case 'check':return row(called(c),called(c),t('Compare the code, then accept','Code vergleichen, dann annehmen')+(c.via?' · '+c.via:''),()=>ui.select(c))
      case 'card':return row(c,called(c),t('Wants to change their name or photo','Möchte Namen oder Foto ändern'),()=>review(c,open))
      case 'join':return row(c.name,c.name,t('Group invitation from ','Gruppeneinladung von ')+called(chat.contact(state(),c.host)),()=>ui.select(c))
      case 'approved':return row(called(c),called(c),t('You accepted. Waiting for them.','Du hast angenommen. Warten auf die andere Person.'),()=>ui.select(c))
      case 'requested':return row('',c.remote?t('Someone used your code','Jemand hat deinen Code genutzt'):c.invitation?t('Invitation sent','Einladung gesendet'):t('Request sent','Anfrage gesendet'),(c.remote?t('Waiting for their name · ','Warten auf den Namen · '):t('Waiting for an answer · ','Warten auf Antwort · '))+until(c.created),()=>ui.select(c))
      case 'group':return row(c.name,c.name,t('Waiting for the owner to finish setup','Warten auf Abschluss der Einrichtung'),()=>ui.select(c))
      case 'code':return row('',t('One-time code','Einmalcode'),(x.until>Date.now()?t('For one person · until ','Für eine Person · bis '):t('Expired ','Abgelaufen '))+until(x.until),()=>x.until>Date.now()?ui.select(c):expired(c))
      case 'invite':return row('',x.item.label||t('No label','Ohne Bezeichnung'),x.item.state==='creating'?t('Not confirmed yet','Noch nicht bestätigt'):
        shareable(x.item)?usage(x.item)+' · '+t('until ','bis ')+until(x.item.until):
        {used:t('All uses taken','Alle Nutzungen vergeben'),expired:t('Expired','Abgelaufen'),revoked:t('Revoked','Widerrufen')}[x.item.state==='open'?'expired':x.item.state],()=>ui.showInvite(x.item,open))
    }
  }
  // Not if its reader closed the list meanwhile.
  const again=()=>{if($open())open()}
  function expired(c){
    sheet(t('One-time code','Einmalcode'),el('p',t('This code has expired and no request has arrived. Before removing it, Sprigs asks the service whether someone used it in time.','Dieser Code ist abgelaufen und es kam keine Anfrage an. Vor dem Entfernen fragt Sprigs beim Dienst nach, ob ihn jemand rechtzeitig genutzt hat.')),
      button(t('Remove from this list','Aus dieser Liste entfernen'),()=>quiet(()=>drop([c])).then(again),'primary'),button(t('Back','Zurück'),open))
  }
  async function drop(list){
    const over=[]
    let known=true
    try{for(const c of list)if(await net.unused(state(),c))over.push(c)}
    catch{known=false;notice(t('Can’t reach the service. Codes it didn’t confirm stay here.','Dienst nicht erreichbar. Nicht bestätigte Codes bleiben hier.'))}
    if(known&&over.length<list.length)notice(t('Someone used this code, or the service still accepts it. It stays here.','Jemand hat den Code genutzt oder der Dienst nimmt ihn noch an. Er bleibt hier.'))
    // Its request may have arrived while the service was answering.
    const gone=p=>over.includes(p)&&!p.remote&&!p.identity
    const s=state(),before=s.peers
    if(!before.some(gone))return
    s.peers=before.filter(p=>!gone(p))
    try{await ui.save()}catch{
      s.peers=[...before,...s.peers.filter(p=>!before.includes(p))]
      notice(ui.notSaved)
    }
    ui.refresh()
  }
  const count=()=>pending(state(),views).todo.length+ui.requests.count()
  function open(){
    const {todo,waiting,open:live,ended}=pending(state(),views)
    const nodes=[],requests=ui.requests.count()
    const section=(name,items)=>{if(items.length)nodes.push(el('h3',name),...items.map(entry))}
    if(requests)nodes.push(el('h3',t('Needs you','Für dich')),row('',ui.requests.label+' · '+requests,t('From people who found your handle','Von Personen, die dein Handle gefunden haben'),ui.requests.open),...todo.map(entry))
    else section(t('Needs you','Für dich'),todo)
    if(!todo.length&&!requests)nodes.push(el('p',t('Nothing needs you right now.','Gerade ist nichts für dich zu tun.')))
    section(t('Waiting for others','Warten auf andere'),waiting)
    section(t('Active invitations','Aktive Einladungen'),live)
    section(t('Ended','Beendet'),ended)
    const codes=ended.filter(x=>x.kind==='code').map(x=>x.c)
    if(codes.length>1)nodes.push(button(t('Remove expired codes','Abgelaufene Codes entfernen'),()=>quiet(()=>drop(codes)).then(again)))
    sheet(t('Pending','Ausstehend'),el('p',t('Only for ','Nur für ')+state().name,'sharedName'),...nodes,
      button(t('Reusable invitations','Mehrfach nutzbare Einladungen'),ui.invitations))
  }
  function sourceText(c){
    const kind=source(c)
    if(kind==='invite')return c.via?t('Your invitation · ','Deine Einladung · ')+c.via:t('Your reusable invitation','Deine mehrfach nutzbare Einladung')
    return {code:t('Your one-time code','Dein Einmalcode'),joined:t('An invitation they gave you','Eine Einladung der Person'),
      handle:t('A message request','Eine Nachrichtenanfrage'),unknown:t('Not recorded','Nicht aufgezeichnet')}[kind]
  }
  function nickname(c,back){
    const input=field(t('Nickname','Spitzname'),nickLimit)
    input.value=c.nick||''
    const hint=el('p')
    hint.setAttribute('role','alert')
    sheet(t('Nickname','Spitzname')+' · '+c.name,input,hint,
      el('p',t('Only in this profile on this device. They keep seeing the name they chose, and so do groups. Leave blank to use their name.','Nur in diesem Profil auf diesem Gerät. Die Person und Gruppen sehen weiterhin ihren eigenen Namen. Leer lassen für den ursprünglichen Namen.')),
      button(t('Save','Speichern'),()=>ui.keep(()=>{
        const old=c.nick
        setNick(c,input.value)
        return ()=>{if(old)c.nick=old;else delete c.nick}
      }).then(()=>{ui.refresh();if($open()&&input.isConnected)back()},()=>{hint.textContent=ui.notSaved}),'primary'),
      button(t('Back','Zurück'),back))
  }
  // A new name or photo shows only after its reader agrees. Neither proves anything.
  function review(c,back,newer=false){
    const card=c.offered
    if(!ui.offers(c,card))return back()
    const top=el('div','','lookPreview'),names=el('div','','summary'),hint=el('p')
    hint.setAttribute('role','alert')
    names.append(el('strong',card.name),el('small',c.name===card.name?t('Same name as before','Name wie bisher'):t('Until now: ','Bisher: ')+c.name))
    top.append(face({name:card.name,photo:card.photo}),names)
    const same=ui.sameName(c,card.name),failed=()=>{hint.textContent=ui.notSaved}
    if(newer)hint.textContent=t('They sent something newer. Nothing was changed. Look at this one first.','Die Person hat etwas Neueres gesendet. Nichts wurde geändert. Sieh dir zuerst das hier an.')
    // A newer card may arrive before the choice takes its turn. It needs a new choice.
    const act=run=>()=>run(c,card).then(made=>{
      ui.refresh()
      if(!$open()||!hint.isConnected)return
      if(made===false)review(c,back,true)
      else back()
    },failed)
    sheet(t('New name or photo','Neuer Name oder neues Foto'),top,
      el('p',card.photo?c.photo?t('They also sent another photo.','Die Person hat auch ein anderes Foto gesendet.'):t('They also sent a photo.','Die Person hat auch ein Foto gesendet.'):c.photo?t('Their photo will be removed.','Ihr Foto wird entfernt.'):t('Without a photo.','Ohne Foto.')),
      ...(same?[el('p',t('Careful. Another contact already goes by this name: ','Vorsicht. Ein anderer Kontakt heißt schon so: ')+called(same),'opened')]:[]),
      el('p',t('Anyone can choose any name and photo. This is the same contact with the same safety code.','Namen und Fotos kann jede Person frei wählen. Es ist derselbe Kontakt mit demselben Sicherheitscode.')),
      button(t('Use it','Übernehmen'),act(ui.accept),'primary'),button(t('Keep the old one','Beim Alten bleiben'),act(ui.decline)),hint,button(t('Back','Zurück'),back))
  }
  const $open=()=>document.getElementById('sheet').open
  // The first part of a contact's details. The caller adds its own controls.
  function details(c,back){
    const top=el('div','','lookPreview'),names=el('div','','summary')
    names.append(el('strong',called(c)))
    if(c.nick)names.append(el('small',t('Calls themselves ','Nennt sich ')+c.name))
    top.append(face(c),names)
    const facts=el('dl')
    const fact=(k,v)=>facts.append(el('dt',k),el('dd',v))
    fact(t('Added','Hinzugefügt'),until(c.created))
    fact(t('Through','Über'),sourceText(c))
    fact(t('Safety code','Sicherheitscode'),!c.approved?t('Not accepted yet','Noch nicht angenommen'):
      c.approvedAt?t('You accepted it on ','Von dir angenommen am ')+until(c.approvedAt):t('You accepted it. The date wasn’t recorded.','Von dir angenommen. Das Datum wurde nicht aufgezeichnet.'))
    const nodes=[top,facts]
    if(c.offered)nodes.push(button(t('Review new name or photo','Neuen Namen oder Foto prüfen'),()=>review(c,back),'primary'))
    if(c.fingerprint){
      const code=el('details','','safety')
      code.append(el('summary',t('Show safety code','Sicherheitscode zeigen')),el('code',c.fingerprint),
        el('p',t('Compare all eight groups again whenever you doubt who you are talking to.','Vergleicht alle acht Gruppen erneut, wenn du zweifelst, mit wem du schreibst.')))
      nodes.push(code)
    }
    return nodes
  }
  // What only this reader decides about a contact.
  function own(c,back){
    const nodes=[button(c.nick?t('Edit nickname','Spitznamen bearbeiten'):t('Add nickname','Spitznamen hinzufügen'),()=>nickname(c,back))]
    if(c.inviteId){
      const same=state().peers.filter(p=>!p.ended&&through(p,c.inviteId)).length
      if(same>1)nodes.push(button(t('Show everyone from this invitation','Alle aus dieser Einladung zeigen')+' · '+same,()=>{ui.filter({id:c.inviteId,label:c.via||''});close()}))
    }
    return nodes
  }
  return {open,count,details,own,drop:c=>quiet(()=>drop([c])),
    row(list){
      const all=pending(state(),views),n=count()
      if(!n&&!all.waiting.length&&!all.open.length&&!all.ended.length)return
      // Who or what waits for the reader, as this row stands for all of it.
      const names=[...all.todo.map(x=>entryName(x)),...(ui.requests.count()?[ui.requests.label]:[])]
      const short=names.slice(0,2).join(', ')+(names.length>2?' +'+(names.length-2):'')
      const b=button('',open,'directoryRow'),text=el('span','','summary')
      text.append(el('strong',t('Pending','Ausstehend')))
      if(short)text.append(el('small',short,'clip'))
      b.append(text)
      if(n)b.append(el('span',n,'count'))
      b.setAttribute('aria-label',t('Pending','Ausstehend')+(n?', '+n+t(' need you',' für dich')+': '+short:''))
      list.append(b)
    }}
}
