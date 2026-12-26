// Settings about the open profile itself: quiet time, what is stored and who sees
// what, and the name and photo it shares.
import {quietUntil,quietFor,endQuiet,validPlan,planLimit,mustShow} from './quiet.js'
import {validName,validPhoto,photoBytes,cardBody,log,keepNames,shownAs} from './card.js'
import {isVoice,cleaningDays,cleanable} from './voice-rules.js'
import {activeInvites} from './invitations.js'
import {called} from './people.js'
import {shrink} from './identity.js'

export function you(ui){
  const {t,el,button,sheet,field,chat,net,get,keep,notSaved,until,face,render,settings}=ui
  const open=()=>document.getElementById('sheet').open
  const status=()=>{const p=el('p');p.setAttribute('role','status');return p}
  // Run a change, then show the page again unless its reader left.
  // `stale` draws it from what is there now, if the change no longer fits.
  const change=(apply,again,hint,node,stale=again)=>{
    const s=get()
    return keep(()=>get()===s&&apply()).then(made=>{render();if(open()&&node.isConnected)(made===false?stale:again)()},()=>{hint.textContent=notSaved})
  }
  // `next` gets the value of the moment, not the one that was drawn.
  const swap=(key,next)=>()=>{
    const s=get(),old=s[key],value=next(old)
    if(value===undefined)return false
    s[key]=value
    return ()=>{if(old===undefined)delete s[key];else s[key]=old}
  }

  // Quiet time
  const clock=m=>String(Math.floor(m/60)).padStart(2,'0')+':'+String(m%60).padStart(2,'0')
  const minutes=v=>{const m=/^(\d\d):(\d\d)$/.exec(v);return m?m[1]*60+Number(m[2]):-1}
  // Monday first, in the reader's language.
  const dayNames=[0,1,2,3,4,5,6].map(d=>new Date(2024,0,1+d).toLocaleDateString(t('en-GB','de-DE'),{weekday:'short'}))
  const longDays=[0,1,2,3,4,5,6].map(d=>new Date(2024,0,1+d).toLocaleDateString(t('en-GB','de-DE'),{weekday:'long'}))
  // Always of the quiet time it is given. A default would lend one profile another's.
  function quietText(quiet){
    const end=quietUntil(quiet)
    return !end?'':end===Infinity?t('Quiet until you turn it off','Ruhe, bis du sie ausschaltest'):t('Quiet until ','Ruhe bis ')+
      (end-Date.now()<86400000?new Date(end).toLocaleTimeString([],{hour:'2-digit',minute:'2-digit'}):until(end))
  }
  const valid=q=>(q?.plans||[]).filter(validPlan),samePlan=(a,b)=>JSON.stringify(a)===JSON.stringify(b)
  const days=p=>p.days.length===7?t('Every day','Jeden Tag'):[...p.days].sort().map(d=>dayNames[d]).join(', ')
  function quiet(){
    const s=get(),now=quietText(s.quiet),hint=status(),plans=valid(s.quiet)
    const start=(name,hours)=>{const b=button(name,()=>change(swap('quiet',q=>quietFor({plans:valid(q)},hours)),quiet,hint,b));return b}
    const rows=plans.map((p,i)=>{
      const b=button('',()=>plan(p),'choice'),text=el('span','','summary')
      text.append(el('strong',clock(p.from)+'–'+clock(p.to)),el('small',days(p)+(p.on?'':t(' · off',' · aus'))))
      b.append(text)
      return b
    })
    const line=el('p',now||t('Not quiet now','Gerade keine Ruhe'),'sharedName')
    const off=button(t('End quiet time now','Ruhe jetzt beenden'),()=>change(swap('quiet',q=>endQuiet(q)),quiet,hint,off),'primary')
    sheet(t('Quiet time','Ruhezeit'),line,...(now?[off]:[]),
      el('p',t('Nothing in this profile alerts you while it is quiet. That includes chats and topics you haven’t muted, and temporary alerts. Messages still arrive and count as unread. If something is still unread afterwards, you get one alert.',
        'Während der Ruhe gibt dieses Profil keine Hinweise. Das gilt auch für nicht stummgeschaltete Chats und Themen und für temporäre Hinweise. Nachrichten kommen weiter an und zählen als ungelesen. Ist danach noch etwas ungelesen, bekommst du einen Hinweis.')),
      el('h3',t('Start now','Jetzt beginnen')),start(t('For 1 hour','Für 1 Stunde'),1),start(t('For 4 hours','Für 4 Stunden'),4),start(t('For 12 hours','Für 12 Stunden'),12),start(t('Until I turn it off','Bis ich sie ausschalte'),0),
      el('h3',t('Every week','Jede Woche')),...rows,
      ...(plans.length<planLimit?[button(t('Add a time','Zeit hinzufügen'),()=>plan())]:[]),
      ...(s.webPush?[el('h3',t('With this tab closed','Bei geschlossenem Tab')),el('p',mustShow()?
        t('Safari has to show something for each message. During quiet time you see one notification without sound, which is replaced each time. You get no second alert afterwards.','Safari muss zu jeder Nachricht etwas zeigen. Während der Ruhe siehst du einen Hinweis ohne Ton, der jedes Mal ersetzt wird. Danach kommt kein zweiter Hinweis.'):
        t('The alert after quiet time comes with the next message, or when you open this tab. Your browser may show a notice of its own that Sprigs was updated. Sprigs can’t prevent that.','Der Hinweis nach der Ruhe kommt mit der nächsten Nachricht oder wenn du diesen Tab öffnest. Dein Browser kann von sich aus melden, dass Sprigs aktualisiert wurde. Sprigs kann das nicht verhindern.'))]:[]),
      hint,button(t('Back','Zurück'),settings))
  }
  function plan(known){
    const draft=known?{...known,days:[...known.days]}:{days:[0,1,2,3,4,5,6],from:22*60,to:7*60,on:true}
    const time=(name,key)=>{
      const label=el('label',name),input=el('input')
      input.type='time';input.required=true;input.value=clock(draft[key])
      input.oninput=()=>{draft[key]=minutes(input.value);check()}
      label.append(input)
      return label
    }
    const set=el('fieldset','','days')
    set.append(el('legend',t('Days it starts on','Tage, an denen sie beginnt')))
    for(let d=0;d<7;d++){
      const label=el('label',dayNames[d]),input=el('input')
      input.type='checkbox';input.checked=draft.days.includes(d);input.setAttribute('aria-label',longDays[d])
      input.onchange=()=>{draft.days=draft.days.filter(x=>x!==d);if(input.checked)draft.days.push(d);check()}
      label.prepend(input)
      set.append(label)
    }
    const on=el('label',t('On','Ein'),'check'),toggle=el('input')
    toggle.type='checkbox';toggle.checked=draft.on;toggle.onchange=()=>{draft.on=toggle.checked}
    on.prepend(toggle)
    const about=el('p'),hint=status()
    // Null leaves the time out. One that was changed elsewhere meanwhile stays as it is.
    const store=item=>swap('quiet',q=>{
      const plans=valid(q),i=known?plans.findIndex(p=>samePlan(p,known)):plans.length
      if(i<0||i>=planLimit)return
      plans.splice(i,1,...(item?[item]:[]))
      return {plans,...(q?.timed?{timed:q.timed}:{})}
    })
    const save=button(t('Save','Speichern'),()=>change(store({...draft,days:[...draft.days]}),quiet,hint,save),'primary')
    const check=()=>{
      save.disabled=!validPlan(draft)
      about.textContent=save.disabled?'':draft.to===draft.from?t('Lasts a whole day.','Dauert einen ganzen Tag.'):draft.to<draft.from?t('Ends on the next day.','Endet am nächsten Tag.'):''
    }
    const remove=button(t('Delete this time','Diese Zeit löschen'),()=>change(store(null),quiet,hint,remove))
    sheet(known?t('Edit time','Zeit bearbeiten'):t('Add a time','Zeit hinzufügen'),time(t('From','Von'),'from'),time(t('To','Bis'),'to'),about,set,on,save,...(known?[remove]:[]),hint,button(t('Back','Zurück'),quiet))
    check()
  }

  // What is stored, and who sees what. Read from this profile. Nothing is asked elsewhere.
  const size=n=>n<1000?n+' B':n<1e6?(n/1000).toFixed(n<1e4?1:0)+' kB':(n/1e6).toFixed(1)+' MB'
  const weight=v=>new TextEncoder().encode(JSON.stringify(v??'')).length
  async function privacy(){
    const s=get(),chats=[...s.peers,...s.groups].filter(c=>!c.ended||c.lines.length)
    const facts=(...rows)=>{const n=el('dl');for(const [k,v] of rows)n.append(el('dt',k),el('dd',v));return n}
    const voices=chats.flatMap(c=>c.linked?[]:c.lines).filter(isVoice),keeping=voices.filter(l=>l.keep),written=voices.filter(l=>l.words)
    const [space,kept,copies]=await Promise.all([navigator.storage?.estimate?.().catch(()=>null),navigator.storage?.persisted?.().catch(()=>false),ui.media().size().catch(()=>0)])
    const people=s.peers.filter(net.ready),messages=chats.reduce((n,c)=>n+c.lines.length,0)
    const yes=t('Yes','Ja'),no=t('No','Nein'),known=people.filter(p=>p.told?.photo)
    const waits=known.filter(chat.cardWaits).length,handed=known.length-waits
    const heavy=chats.map(c=>({c,size:weight(c.lines)})).filter(x=>x.c.lines.length).sort((a,b)=>b.size-a.size).slice(0,8)
    sheet(t('Privacy and storage','Privatsphäre und Speicher'),el('p',t('Only for ','Nur für ')+s.name,'sharedName'),
      el('h3',t('What contacts can see','Was Kontakte sehen')),facts([t('Name','Name'),s.name],
        [t('Shared photo','Geteiltes Foto'),!s.photo?t('None. They see your initials.','Keins. Sie sehen deine Initialen.'):known.length?[handed&&t('Sent to ','Gesendet an ')+handed,waits&&t('Waiting to be sent to ','Wartet auf Versand an ')+waits].filter(Boolean).join(' · '):t('Chosen, not sent to anyone','Gewählt, an niemanden gesendet')],
        [t('Read receipts','Lesebestätigungen'),t('Never sent','Werden nie gesendet')]),
      button(t('Change name or photo','Name oder Foto ändern'),()=>identity()),
      el('h3',t('What the service can see','Was der Dienst sieht')),
      el('p',location.host+t(' sees this device’s key, your network address, which mailboxes it exchanges messages with, when, and how much. It can’t read messages, names, files or labels.',' sieht den Schlüssel dieses Geräts, deine Netzwerkadresse, mit welchen Postfächern es Nachrichten austauscht, wann und wie viel. Nachrichten, Namen, Dateien und Bezeichnungen kann er nicht lesen.')),
      facts([t('Alerts with this tab closed','Hinweise bei geschlossenem Tab'),s.webPush?t('On. Your browser’s push service is told when to wake.','An. Der Push-Dienst deines Browsers erfährt, wann er wecken soll.'):t('Off','Aus')],
        [t('Can be found by a handle','Über ein Handle auffindbar'),s.directory?yes:no],[t('Open invitations','Offene Einladungen'),activeInvites(s).length]),
      el('h3',t('Only on this device','Nur auf diesem Gerät')),
      el('p',t('Nicknames, notes, invitation labels, quiet time, your profile’s private look and the history of names.','Spitznamen, Notizen, Bezeichnungen von Einladungen, Ruhezeiten, das private Aussehen deines Profils und der Namensverlauf.')),
      facts([t('Picture on your profile card','Bild auf deiner Profilkarte'),ui.picture()?t('Private. Only you see it.','Privat. Nur du siehst es.'):t('None','Keins')]),
      button(t('History of names and photos','Verlauf von Namen und Fotos'),()=>history(privacy)),
      el('h3',t('Storage','Speicher')),facts([t('This profile','Dieses Profil'),size(weight(s))],[t('Contacts','Kontakte'),people.length],[t('Blocked people','Blockierte Personen'),s.blocked.length],[t('Messages','Nachrichten'),messages],
        ...(space?.usage?[[t('All profiles in this browser','Alle Profile in diesem Browser'),size(space.usage)]]:[]),
        [t('Protected against cleanup','Vor Aufräumen geschützt'),kept?yes:no]),
      el('h3',t('Voice messages','Sprachnachrichten')),facts([t('Kept on this device','Auf diesem Gerät behalten'),keeping.length+(copies?' · '+size(copies):'')],[t('Written out here','Hier verschriftlicht'),written.length]),
      cleaning(voices),...(written.length?[button(t('Delete all written texts','Alle Verschriftlichungen löschen'),()=>forgetWords(written))]:[]),
      el('p',t('Files stay with the service until they expire. This browser keeps only what is needed to open them.','Dateien liegen beim Dienst, bis sie ablaufen. Dieser Browser behält nur, was zum Öffnen nötig ist.')),
      ...heavy.map(({c,size:n})=>{
        const b=button('',()=>clear(c),'choice'),text=el('span','','summary')
        text.append(el('strong',called(c)),el('small',c.lines.length+t(' messages · ',' Nachrichten · ')+size(n)))
        b.append(text)
        return b
      }),button(t('Back','Zurück'),settings))
  }
  const span=days=>days?t('After ','Nach ')+days+t(' days',' Tagen'):t('Never','Nie')
  // Off until someone turns it on, and it says what goes at once.
  function cleaning(voices){
    const label=el('label',t('Remove voice messages from this device','Sprachnachrichten von diesem Gerät entfernen')),pick=el('select'),now=get().voiceDays||0
    for(const days of [0,...cleaningDays]){const o=el('option',span(days));o.value=days;pick.append(o)}
    pick.value=now
    label.append(pick)
    pick.onchange=()=>{
      const days=Number(pick.value),due=days?voices.filter(l=>cleanable(l,days)).length:0,hint=status()
      if(!days)return change(swap('voiceDays',()=>0),privacy,hint,label)
      const go=button(due?t('Remove ','')+due+t(' now and turn on',' jetzt entfernen und einschalten'):t('Turn on','Einschalten'),
        ()=>change(swap('voiceDays',()=>days),()=>void ui.tidy().then(()=>{if(open()&&go.isConnected)privacy()}),hint,go),'primary')
      sheet(t('Remove voice messages','Sprachnachrichten entfernen')+' · '+span(days),
        el('p',t('Then they can’t be played here again, and their written text goes too. Messages you keep stay, and so do unread ones. Other people keep theirs.','Danach sind sie hier nicht mehr abspielbar. Auch die Verschriftlichung verschwindet. Behaltene und ungelesene bleiben. Andere behalten ihre.')),
        el('p',due?due+t(' are that old now.',' sind jetzt so alt.'):t('None is that old yet.','Noch ist keine so alt.')),go,hint,button(t('Back','Zurück'),privacy))
    }
    return label
  }
  function forgetWords(written){
    const hint=status()
    const go=button(t('Delete all written texts','Alle Verschriftlichungen löschen'),()=>change(()=>{
      const old=written.map(l=>[l,l.words])
      for(const [l] of old)delete l.words
      return ()=>{for(const [l,w] of old)if(w!==undefined)l.words=w}
    },privacy,hint,go),'primary')
    sheet(t('Written texts','Verschriftlichungen'),el('p',t('The voice messages stay. You can write them out again.','Die Sprachnachrichten bleiben. Du kannst sie erneut verschriftlichen.')),go,hint,button(t('Back','Zurück'),privacy))
  }
  function clear(c,newer=false){
    const hint=status(),last=c.lines.at(-1)?.id,count=c.lines.length
    if(newer)hint.textContent=t('Something changed in this chat. Nothing was deleted.','In diesem Chat hat sich etwas geändert. Nichts wurde gelöscht.')
    const go=button(t('Delete these messages here','Diese Nachrichten hier löschen'),()=>change(()=>{
      const s=get()
      // A message that came since isn't one of these.
      if(!s.peers.includes(c)&&!s.groups.includes(c)||c.lines.at(-1)?.id!==last||c.lines.length!==count)return false
      const old=structuredClone({drafts:c.drafts,replying:c.replying,removedAuthors:c.removedAuthors}),lines=c.lines
      const undo=()=>{c.lines=lines;for(const [k,v] of Object.entries(old))if(v===undefined)delete c[k];else c[k]=v}
      try{for(const k of [...chat.topics(c).keys()])chat.clearTopic(s,c,k)}catch(e){undo();throw e}
      return undo
    },privacy,hint,go,()=>[...get().peers,...get().groups].includes(c)?clear(c,true):privacy()).then(ui.sweep),'primary')
    sheet(called(c),el('p',count+t(' messages',' Nachrichten')),el('p',t('This removes the messages and drafts of this chat from this browser. Other people keep theirs, and the chat stays connected. It can’t be undone.','Entfernt Nachrichten und Entwürfe dieses Chats aus diesem Browser. Andere behalten ihre. Der Chat bleibt verbunden. Das lässt sich nicht rückgängig machen.')),
      go,hint,button(t('Back','Zurück'),privacy))
  }

  // The name and photo this profile shares.
  function identity(changed=false){
    const s=get(),was={name:s.name,photo:s.photo||''},draft={...was},hint=status()
    if(changed===true)hint.textContent=t('Your name or photo was changed meanwhile. This is what is saved now.','Dein Name oder Foto wurde inzwischen geändert. Das hier ist jetzt gespeichert.')
    const name=field(t('Name','Name'),40)
    name.value=s.name
    const preview=el('div','','lookPreview')
    const show=()=>preview.replaceChildren(face({name:name.value||s.name,photo:draft.photo},'large'),el('strong',name.value.trim()||s.name))
    const pick=el('input')
    pick.type='file';pick.accept='image/*';pick.hidden=true
    let turn=0,reading=null
    const remove=button(t('Remove photo','Foto entfernen'),()=>{turn++;reading=null;draft.photo='';remove.hidden=true;show()})
    remove.hidden=!draft.photo
    pick.onchange=()=>{
      const file=pick.files[0],mine=++turn
      pick.value=''
      if(!file)return
      hint.textContent=''
      reading=shrink(file,{side:128,limit:Math.floor(photoBytes/3)*4,qualities:[.8,.6,.4,.25]}).then(url=>{
        if(mine===turn){draft.photo=url.slice(url.indexOf(',')+1);remove.hidden=false;show()}
      },()=>{
        if(mine!==turn)return
        reading=null
        hint.textContent=t('This picture can’t be used. Try another one.','Dieses Bild lässt sich nicht nutzen. Versuche ein anderes.')
        return 'bad'
      })
    }
    const save=button(t('Save','Speichern'),async()=>{
      save.disabled=true
      while(reading){
        const mine=turn,bad=await reading
        // Its reader left without waiting, so nothing was agreed.
        if(!open()||!save.isConnected)return
        if(mine!==turn)continue
        reading=null
        if(bad){save.disabled=false;return}
      }
      const next=name.value.trim(),photo=draft.photo
      if(!validName(next)){save.disabled=false;hint.textContent=t('Choose a name with up to 40 characters.','Wähle einen Namen mit bis zu 40 Zeichen.');return}
      if(photo&&!validPhoto(photo)){save.disabled=false;hint.textContent=t('This picture can’t be used. Try another one.','Dieses Bild lässt sich nicht nutzen. Versuche ein anderes.');return}
      await change(()=>{
        // Another choice was saved since this page was drawn. That one stands.
        if(s.name!==was.name||(s.photo||'')!==was.photo)return false
        const old={name:s.name,photo:s.photo,history:s.history},forget=next!==s.name?keepNames(s):()=>{}
        if(next!==s.name)log(s,{kind:'name',from:s.name,to:next})
        if(photo!==(s.photo||''))log(s,{kind:'photo',to:photo?s.photo?'changed':'set':'none'})
        s.name=next
        if(photo)s.photo=photo
        else delete s.photo
        return ()=>{forget();for(const [k,v] of Object.entries(old))if(v===undefined)delete s[k];else s[k]=v}
      },()=>{ui.renamed();people()},hint,save,()=>identity(true))
      save.disabled=false
    },'primary')
    name.oninput=show
    show()
    sheet(t('Your name and photo','Dein Name und Foto'),preview,name,
      el('p',t('New contacts see this name, and so does someone you renew a connection with. Your photo goes to nobody until you send it. It isn’t the private picture on your profile card.','Neue Kontakte sehen diesen Namen, ebenso jemand, mit dem du die Verbindung erneuerst. Dein Foto bekommt niemand, bis du es sendest. Es ist nicht das private Bild auf deiner Profilkarte.')),
      button(t('Choose a photo to share','Foto zum Teilen auswählen'),()=>pick.click()),remove,pick,save,hint,
      button(t('Send to contacts','An Kontakte senden'),()=>people()),button(t('History of names and photos','Verlauf von Namen und Fotos'),()=>history(()=>identity())),button(t('Back','Zurück'),settings))
  }
  // Everyone decides separately. Nobody is chosen beforehand.
  function people(changed=false){
    const s=get(),shown={name:s.name,photo:s.photo||''},list=s.peers.filter(net.ready),chosen=new Set,hint=status(),body=cardBody(s)
    if(changed===true)hint.textContent=t('Something changed meanwhile, so nothing was sent. Choose again.','Inzwischen hat sich etwas geändert. Nichts wurde gesendet. Bitte wähle neu.')
    // What was handed over. Whether someone uses it is never reported back.
    const knows=p=>!p.told?t('Knows you as ','Kennt dich als ')+shownAs(s,p):
      (chat.cardWaits(p)?t('Waiting to be sent: ','Wartet auf Versand: '):t('Sent on ','Gesendet am ')+until(p.told.at)+': ')+p.told.name+(p.told.photo?t(' with a photo',' mit Foto'):'')
    const rows=list.map(p=>{
      const label=el('label','','check'),input=el('input'),text=el('span','','summary')
      input.type='checkbox'
      input.onchange=()=>{if(input.checked)chosen.add(p);else chosen.delete(p);count()}
      const state=el('small',knows(p))
      if(chat.cardWaits(p))ui.whileValid(state,Infinity,()=>chat.cardWaits(p),()=>{state.textContent=knows(p)})
      text.append(el('strong',called(p)),state)
      label.append(input,text)
      return label
    })
    const send=button('',()=>{
      const to=[...chosen]
      return change(()=>{
        // Exactly these people get exactly what was shown, or nobody gets anything.
        if(s.name!==shown.name||(s.photo||'')!==shown.photo||!to.length||!to.every(p=>s.peers.includes(p)&&net.ready(p)))return false
        const old=s.history,before=to.map(p=>[p,p.out,p.told])
        const undo=()=>{
          s.history=old
          for(const [p,out,told] of before){p.out=out;if(told)p.told=told;else delete p.told}
        }
        try{for(const p of to)p.told={id:chat.sendCard(p,body),name:s.name,photo:!!s.photo,at:Date.now()}}catch(e){undo();throw e}
        log(s,{kind:'sent',to:s.name,photo:!!s.photo,count:to.length})
        return undo
      },()=>{people();ui.notice(t('On its way. Each person decides whether to use it.','Unterwegs. Jede Person entscheidet selbst.'))},hint,send,()=>people(true)).then(ui.sync)
    },'primary')
    const count=()=>{
      send.disabled=!chosen.size
      send.textContent=t('Send to ','Senden an ')+chosen.size
    }
    count()
    sheet(t('Send to contacts','An Kontakte senden'),el('p',t('They get the name “','Sie bekommen den Namen „')+s.name+t('”','“')+(s.photo?t(' and your photo',' und dein Foto'):t(' and no photo',' und kein Foto'))+t('. You can’t take it back. People with an older app keep seeing your earlier name.','. Du kannst das nicht zurückholen. Mit älteren Apps bleibt dein früherer Name sichtbar.')),
      ...(list.length?rows:[el('p',t('No contacts yet','Noch keine Kontakte'))]),...(list.length?[send]:[]),hint,button(t('Back','Zurück'),()=>identity()))
  }
  function history(back){
    const s=get(),hint=status(),who=id=>{const p=s.peers.find(p=>p.id===id);return p?called(p):t('Someone you removed','Eine entfernte Person')}
    const words=h=>{
      switch(h.kind){
        case 'name':return t('You changed your name from ','Du hast deinen Namen geändert von ')+h.from+t(' to ',' zu ')+h.to
        case 'photo':return {set:t('You chose a photo to share','Du hast ein Foto zum Teilen gewählt'),changed:t('You chose another photo','Du hast ein anderes Foto gewählt'),none:t('You removed your photo','Du hast dein Foto entfernt')}[h.to]
        case 'sent':return t('You sent the name ','Du hast den Namen ')+h.to+(h.photo?t(' and a photo to ',' und ein Foto gesendet an '):t(' to ',' gesendet an '))+h.count
        case 'contact':return who(h.who)+': '+h.from+' → '+h.to
        case 'contactPhoto':return who(h.who)+': '+(h.to==='set'?t('new photo','neues Foto'):t('photo removed','Foto entfernt'))
      }
      return ''
    }
    const list=(s.history||[]).map(h=>[h,words(h)]).filter(([,w])=>w)
    const wipe=button(t('Clear this history','Diesen Verlauf löschen'),()=>change(swap('history',()=>[]),()=>history(back),hint,wipe))
    sheet(t('History of names and photos','Verlauf von Namen und Fotos'),el('p',t('Only on this device. Names and photos prove nothing. A changed key needs a new connection and a new safety code.','Nur auf diesem Gerät. Namen und Fotos beweisen nichts. Ein neuer Schlüssel braucht eine neue Verbindung und einen neuen Sicherheitscode.')),
      ...(list.length?list.map(([h,w])=>{const p=el('p',w);p.append(el('small',until(h.at)));p.className='entry';return p}):[el('p',t('Nothing yet','Noch nichts'))]),...(list.length?[wipe]:[]),hint,button(t('Back','Zurück'),back))
  }
  return {quiet,quietText,privacy,identity}
}
