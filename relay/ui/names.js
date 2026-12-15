import * as net from './wire.js'

// Handle discovery and the first-message inbox stay outside ordinary chats.
export function directory({get,save,el,field,sheet,button,t,notice,close,select,sidebar}){
  const area=document.getElementById('content'),modal=document.getElementById('sheet')
  const labels={
    manage:t('My handle','Mein Nutzername'), requests:t('Message requests','Nachrichtenanfragen'),
    find:t('Find by handle','Nach Nutzernamen suchen'), reply:t('Reply once','Einmal antworten'),
    request:t('Ask to connect','Kontakt anfragen'), send:t('Send message','Nachricht senden'),
    offline:t('Directory unavailable. Your chats still work.','Verzeichnis nicht verfügbar. Deine Chats funktionieren weiter.'),
    invalid:t('Use 3–24 letters, numbers or underscores. Start with a letter.','3–24 Buchstaben, Ziffern oder Unterstriche. Beginne mit einem Buchstaben.'),
    failed:t('Could not complete this. Try again.','Aktion fehlgeschlagen. Bitte erneut versuchen.')
  }
  let info,last=0,working=false
  const txt=s=>el('p',s)
  function showError(text){
    if(!modal.open)return notice(text)
    area.querySelector('.directoryError')?.remove()
    const n=txt(text);n.className='directoryError';n.setAttribute('role','alert');area.append(n)
  }
  async function run(fn){
    if(working)return
    working=true
    try{await fn()}
    catch(e){
      const errors={'400':labels.invalid,
        '403':t('Action refused. Look up the handle again and review its settings.','Aktion abgelehnt. Suche erneut und prüfe die Einstellungen.'),
        expired:t('The request or invitation expired.','Anfrage oder Einladung abgelaufen.'),
        pending:t('Delivery unconfirmed. Reopen requests to retry your saved reply.','Zustellung unklar. Öffne die Anfragen erneut und sende die gespeicherte Antwort.'),
        cleanup:t('Reply sent. Reopen requests to finish removing the request.','Antwort gesendet. Öffne die Anfragen erneut, um die Anfrage zu entfernen.'),'404':t('No available handle here. Check the spelling or ask for an invitation.','Hier nicht verfügbar. Prüfe den Namen oder bitte um eine Einladung.'),
        '409':t('Already claimed or a request is waiting. Refresh before trying again.','Schon vergeben oder eine Anfrage wartet. Aktualisiere die Ansicht.'),
        '429':t('Too many requests. Please try later.','Zu viele Anfragen. Bitte später versuchen.'),
        '503':labels.offline,changed:t('This identity has changed. Verify it independently.','Diese Identität hat sich geändert. Prüfe sie unabhängig.')}
      showError(errors[e.message]||labels.failed)
    }finally{working=false}
  }
  async function status(){
    const state=get()
    const result=await net.names(state,{action:'status'})
    if(await net.verifyDirectory(state.directory,result))await save()
    info=result
    last=Date.now()
    return info
  }
  async function prepare(){
    const state=get(),data=await status()
    if(!data.live)throw Error('503')
    if(!state.directory){
      state.directory={...await net.directoryKeys(),network:data.network,home:data.home,account:data.account}
      await save()
    }
    return data
  }
  const normalized=input=>{
    const value=input.value.trim().replace(/^@/,'')
    if(!/^[A-Za-z][A-Za-z0-9_]{2,23}$/.test(value))throw Error('400')
    return value.toLowerCase()
  }
  function scope(data){
    return txt(data.shared?t('Shared directory. Registered names and public keys are copied to public mirrors.','Gemeinsames Verzeichnis. Namen und öffentliche Schlüssel werden öffentlich gespiegelt.'):
      t('Only people on this service can find you.','Nur Personen bei diesem Dienst können dich finden.'))
  }
  function manage(){
    sheet(labels.manage)
    run(async()=>{
      const data=await prepare(),name=field(t('@handle','@nutzername'),25)
      if(!modal.open)return
      name.autocapitalize='none';name.spellcheck=false
      if(data.mine){name.value='@'+data.mine.name;name.readOnly=true}
      const choose=el('select')
      choose.setAttribute('aria-label',t('Who can write','Wer darf schreiben'))
      for(const [mode,label] of [['closed',t('Closed · reserve only','Geschlossen · nur reservieren')],
        ['requests',t('Connection requests only','Nur Kontaktanfragen')],
        ['public',t('Public inbox · allow a first message','Öffentlich · erste Nachricht erlauben')]]){
        const option=el('option',label);option.value=mode;choose.append(option)
      }
      choose.value=data.mine?.mode||'closed'
      const submit=button(data.mine?t('Save','Speichern'):t('Claim handle','Namen reservieren'),()=>run(async()=>{
        const handle=normalized(name)
        const current=await status()
        if(current.shared!==data.shared||current.mine?.revision!==data.mine?.revision)throw Error('changed')
        await net.claimName(get(),current,handle,choose.value)
        await status()
        close();sidebar();notice(t('Handle saved','Name gespeichert'))
      }),'primary')
      sheet(labels.manage,scope(data),name,choose,txt(t('Your handle stays reserved when closed. Requests never open a private chat automatically.','Bei Schließung bleibt dein Name reserviert. Anfragen öffnen keinen privaten Chat.')),submit)
      if(data.mine&&data.mine.mode!=='closed')area.append(button(t('Copy handle','Namen kopieren'),()=>run(async()=>{
        await navigator.clipboard.writeText('@'+data.mine.name);close();notice(t('Copied','Kopiert'))
      })))
    })
  }
  function compose(title,send,callback,draft=''){
    const text=el('textarea')
    text.value=draft
    text.maxLength=360;text.rows=3;text.placeholder=t('Short message','Kurze Nachricht');text.setAttribute('aria-label',text.placeholder)
    const submit=button(send,()=>run(async()=>{
      const value=text.value.trim()
      if(!value)return text.focus()
      await callback(value)
    }),'primary')
    sheet(title,txt(t('This stays in Requests. It expires in 24 hours.','Bleibt in den Anfragen und läuft nach 24 Stunden ab.')),text,submit)
    text.focus()
  }
  function find(value='',auto=true,draft=''){
    const input=field(t('@handle','@nutzername'),25)
    input.autocapitalize='none';input.spellcheck=false;input.value=value
    const search=button(t('Find','Suchen'),()=>run(async()=>{
      const name=normalized(input),data=await prepare(),card=await net.lookupName(get(),data,name)
      await save()
      if(!modal.open)return
      const submit=async(kind,text)=>{
        try{await net.sendIntro(get(),data,card,kind,text,save)}
        catch(e){
          if(e.message==='403'||e.message==='changed')find('@'+name,false,e.message==='403'?text:'')
          throw e
        }
        close();notice(t('Request sent','Anfrage gesendet'))
      }
      const action=card.mode==='public'?button(labels.send,()=>compose('@'+name,labels.send,v=>submit('message',v),value==='@'+name?draft:''),'primary'):
        button(labels.request,()=>run(()=>submit('request','')),'primary')
      const reach=card.home===data.home?
        t('Same relay. You can start a private chat after both approve.','Gleiches Relay. Nach beiderseitiger Zustimmung könnt ihr privat chatten.'):
        data.federation===true?t('Another relay. You can chat after both approve and keep your own relays.','Anderes Relay. Nach beiderseitiger Zustimmung könnt ihr eure eigenen Relays behalten.'):
        t('Another relay. You can exchange a request and one reply. For a private chat, choose a relay you both use.','Anderes Relay. Eine Anfrage und eine Antwort sind möglich. Für private Chats wählt ein gemeinsames Relay.')
      sheet('@'+name,...(card.homeOrigin?[el('small',card.homeOrigin)]:[]),txt(reach),txt(t('A name alone does not verify a person. Your display name accompanies this request.','Ein Name allein bestätigt keine Identität. Dein Anzeigename wird mitgesendet.')),action)
    }),'primary')
    input.onkeydown=e=>{if(e.key==='Enter')search.click()}
    const reach=txt(location.host)
    sheet(labels.find,input,reach,search)
    net.capabilities().then(data=>{
      if(data.directory==='local'||data.directory==='shared'){
        reach.textContent+=data.peers.length?t(' · Shared directory',' · Gemeinsames Verzeichnis'):t(' · Only this relay',' · Nur dieses Relay')
      }
    }).catch(()=>{})
    input.focus()
    if(value&&auto)search.click()
  }
  async function dismiss(n,block=false){
    await net.names(get(),{action:block?'block':'dismiss',id:n.id})
    await status()
    close();sidebar()
  }
  async function view(data,n){
    const state=get()
    const discard=button(t('Dismiss','Verwerfen'),()=>run(()=>dismiss(n)))
    const block=button(t('Block sender','Absender sperren'),()=>run(()=>dismiss(n,true)))
    let body
    try{body=await net.readIntro(state,data,n)}
    catch{return sheet(labels.requests,txt(t('Cannot verify this request.','Anfrage nicht überprüfbar.')),discard,block)}
    if(!modal.open)return
    const intro=txt(body.text||t('Wants to connect','Möchte Kontakt aufnehmen'))
    intro.dir='auto'
    if(n.kind!=='reply'&&n.from!==data.home&&data.federation!==true)
      intro.append(el('small',t(' Another relay · one reply. For private chats, choose a relay you both use.',' Anderes Relay · eine Antwort. Für private Chats wählt ein gemeinsames Relay.')))
    const choices=[]
    const reply=async options=>{
      const peer=await net.answerIntro(state,await prepare(),n,save,options)
      close()
      info.notes=info.notes.filter(note=>note.id!==n.id)
      sidebar()
      if(peer)select(peer)
    }
    const saved=state.directory.replies?.[n.id]
    if(saved){
      const label=saved.sent?t('Finish removing request','Anfrage fertig entfernen'):t('Retry saved reply','Gespeicherte Antwort erneut senden')
      choices.push(button(label,()=>run(()=>reply({retry:true})),'primary'))
    }else if(n.kind!=='reply'){
      choices.push(button(labels.reply,()=>compose(body.name,labels.reply,text=>reply({text})),'primary'))
      if(n.from===data.home||data.federation===true)choices.push(button(t('Invite to private chat','Zum privaten Chat einladen'),()=>run(()=>reply({
        invite:true,text:t('Private invitation · valid for 15 minutes','Private Einladung · 15 Minuten gültig')
      }))))
    }else if(body.invitation)choices.push(button(t('Use invitation','Einladung verwenden'),()=>run(async()=>{
      const peer=await net.pair(state,body.invitation,false,n.from===data.home?undefined:n.id)
      await save()
      await dismiss(n)
      select(peer)
    }),'primary'))
    sheet(body.name,...(n.kind==='reply'?[]:[txt(t('Unverified display name','Ungeprüfter Anzeigename'))]),intro,txt(t('Verify identity before sharing personal details.','Prüfe die Identität vor dem Austausch persönlicher Daten.')),...choices,discard,block)
  }
  function requests(){
    sheet(labels.requests)
    run(async()=>{
      const data=await status()
      if(!modal.open)return
      if(!data.notes.length)return sheet(labels.requests,txt(t('No requests','Keine Anfragen')))
      if(data.notes.length===1)return view(data,data.notes[0])
      for(const n of data.notes){
        let label
        try{label=(await net.readIntro(get(),data,n)).name}catch{label=t('Unverified','Ungeprüft')}
        area.append(button(label,()=>run(()=>view(data,n))))
      }
    })
  }
  return {
    manage,find,requests,labels,
    row(list){
      if(info?.notes.length)list.append(button(labels.requests+' · '+info.notes.length,requests,'directoryRow'))
    },
    async poll(){
      if(working||!get().directory||Date.now()-last<12000)return
      last=Date.now()
      const before=info?.notes.length
      try{await status();if(info.notes.length!==before)sidebar()}catch{/* independent of private chat sync */}
    }
  }
}
