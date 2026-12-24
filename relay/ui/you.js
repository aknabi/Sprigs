// Settings about the open profile itself: quiet time, what is stored and who sees
// what, and the name and photo it shares.
import {quietUntil,quietFor,endQuiet,validPlan,planLimit} from './quiet.js'
import {validName,photoBytes,photoURL,cardBody,log} from './card.js'
import {activeInvites} from './invitations.js'
import {called} from './people.js'
import {shrink} from './identity.js'

export function you(ui){
  const {t,el,button,sheet,field,chat,net,get,keep,notSaved,until,face,render,settings}=ui
  const open=()=>document.getElementById('sheet').open
  const status=()=>{const p=el('p');p.setAttribute('role','status');return p}
  // Run a change, then show the page again unless its reader left.
  const change=(apply,again,hint,node)=>keep(apply).then(()=>{render();if(open()&&node.isConnected)again()},()=>{hint.textContent=notSaved})
  const swap=(key,value)=>()=>{
    const s=get(),old=s[key]
    s[key]=value
    return ()=>{if(old===undefined)delete s[key];else s[key]=old}
  }

  // Quiet time
  const clock=m=>String(Math.floor(m/60)).padStart(2,'0')+':'+String(m%60).padStart(2,'0')
  const minutes=v=>{const m=/^(\d\d):(\d\d)$/.exec(v);return m?m[1]*60+Number(m[2]):-1}
  // Monday first, in the reader's language.
  const dayNames=[0,1,2,3,4,5,6].map(d=>new Date(2024,0,1+d).toLocaleDateString(t('en-GB','de-DE'),{weekday:'short'}))
  const longDays=[0,1,2,3,4,5,6].map(d=>new Date(2024,0,1+d).toLocaleDateString(t('en-GB','de-DE'),{weekday:'long'}))
  function quietText(quiet=get().quiet){
    const end=quietUntil(quiet)
    return !end?'':end===Infinity?t('Quiet until you turn it off','Ruhe, bis du sie ausschaltest'):t('Quiet until ','Ruhe bis ')+
      (end-Date.now()<86400000?new Date(end).toLocaleTimeString([],{hour:'2-digit',minute:'2-digit'}):until(end))
  }
  const days=p=>p.days.length===7?t('Every day','Jeden Tag'):[...p.days].sort().map(d=>dayNames[d]).join(', ')
  function quiet(){
    const s=get(),now=quietText(),hint=status(),plans=(s.quiet?.plans||[]).filter(validPlan)
    const start=(name,hours)=>{const b=button(name,()=>change(swap('quiet',quietFor({plans},hours)),quiet,hint,b));return b}
    const rows=plans.map((p,i)=>{
      const b=button('',()=>plan(i),'choice'),text=el('span','','summary')
      text.append(el('strong',clock(p.from)+'–'+clock(p.to)),el('small',days(p)+(p.on?'':t(' · off',' · aus'))))
      b.append(text)
      return b
    })
    const line=el('p',now||t('Not quiet now','Gerade keine Ruhe'),'sharedName')
    const off=button(t('End quiet time now','Ruhe jetzt beenden'),()=>change(swap('quiet',endQuiet(s.quiet)),quiet,hint,off),'primary')
    sheet(t('Quiet time','Ruhezeit'),line,...(now?[off]:[]),
      el('p',t('Nothing in this profile alerts you while it is quiet. That includes chats and topics you haven’t muted, and temporary alerts. Messages still arrive and count as unread. If something is still unread afterwards, you get one alert.',
        'Während der Ruhe gibt dieses Profil keine Hinweise. Das gilt auch für nicht stummgeschaltete Chats und Themen und für temporäre Hinweise. Nachrichten kommen weiter an und zählen als ungelesen. Ist danach noch etwas ungelesen, bekommst du einen Hinweis.')),
      el('h3',t('Start now','Jetzt beginnen')),start(t('For 1 hour','Für 1 Stunde'),1),start(t('For 4 hours','Für 4 Stunden'),4),start(t('For 12 hours','Für 12 Stunden'),12),start(t('Until I turn it off','Bis ich sie ausschalte'),0),
      el('h3',t('Every week','Jede Woche')),...rows,
      ...(plans.length<planLimit?[button(t('Add a time','Zeit hinzufügen'),()=>plan(plans.length))]:[]),
      ...(s.webPush?[el('p',t('With this tab closed, some browsers require a visible notification for each message. They then get one without sound.','Bei geschlossenem Tab verlangen manche Browser für jede Nachricht einen sichtbaren Hinweis. Er kommt dann ohne Ton.'))]:[]),
      hint,button(t('Back','Zurück'),settings))
  }
  function plan(index){
    const s=get(),plans=(s.quiet?.plans||[]).filter(validPlan),known=plans[index]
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
    const on=el('label',t('On','Ein')),toggle=el('input')
    toggle.type='checkbox';toggle.checked=draft.on;toggle.onchange=()=>{draft.on=toggle.checked}
    on.prepend(toggle)
    const about=el('p'),hint=status()
    const store=list=>swap('quiet',{plans:list,...(s.quiet?.timed?{timed:s.quiet.timed}:{})})
    const save=button(t('Save','Speichern'),()=>change(store(known?plans.map((p,i)=>i===index?draft:p):[...plans,draft]),quiet,hint,save),'primary')
    const check=()=>{
      save.disabled=!validPlan(draft)
      about.textContent=save.disabled?'':draft.to===draft.from?t('Lasts a whole day.','Dauert einen ganzen Tag.'):draft.to<draft.from?t('Ends on the next day.','Endet am nächsten Tag.'):''
    }
    const remove=button(t('Delete this time','Diese Zeit löschen'),()=>change(store(plans.filter((p,i)=>i!==index)),quiet,hint,remove))
    sheet(known?t('Edit time','Zeit bearbeiten'):t('Add a time','Zeit hinzufügen'),time(t('From','Von'),'from'),time(t('To','Bis'),'to'),about,set,on,save,...(known?[remove]:[]),hint,button(t('Back','Zurück'),quiet))
    check()
  }

  // What is stored, and who sees what. Read from this profile. Nothing is asked elsewhere.
  const size=n=>n<1000?n+' B':n<1e6?(n/1000).toFixed(n<1e4?1:0)+' kB':(n/1e6).toFixed(1)+' MB'
  const weight=v=>new TextEncoder().encode(JSON.stringify(v??'')).length
  async function privacy(){
    const s=get(),chats=[...s.peers,...s.groups].filter(c=>!c.ended||c.lines.length)
    const facts=(...rows)=>{const n=el('dl');for(const [k,v] of rows)n.append(el('dt',k),el('dd',v));return n}
    const [space,kept]=await Promise.all([navigator.storage?.estimate?.().catch(()=>null),navigator.storage?.persisted?.().catch(()=>false)])
    const people=s.peers.filter(net.ready),messages=chats.reduce((n,c)=>n+c.lines.length,0)
    const yes=t('Yes','Ja'),no=t('No','Nein'),known=people.filter(p=>p.told?.photo).length
    const heavy=chats.map(c=>({c,size:weight(c.lines)})).filter(x=>x.c.lines.length).sort((a,b)=>b.size-a.size).slice(0,8)
    sheet(t('Privacy and storage','Privatsphäre und Speicher'),el('p',t('Only for ','Nur für ')+s.name,'sharedName'),
      el('h3',t('What contacts can see','Was Kontakte sehen')),facts([t('Name','Name'),s.name],
        [t('Photo','Foto'),!s.photo?t('None chosen','Keins gewählt'):known?t('Sent to ','Gesendet an ')+known:t('Chosen, not sent to anyone','Gewählt, an niemanden gesendet')],
        [t('Read receipts','Lesebestätigungen'),t('Never sent','Werden nie gesendet')]),
      button(t('Change name or photo','Name oder Foto ändern'),identity),
      el('h3',t('What the service can see','Was der Dienst sieht')),
      el('p',location.host+t(' sees this device’s key, your network address, which mailboxes it exchanges messages with, when, and how much. It can’t read messages, names, files or labels.',' sieht den Schlüssel dieses Geräts, deine Netzwerkadresse, mit welchen Postfächern es Nachrichten austauscht, wann und wie viel. Nachrichten, Namen, Dateien und Bezeichnungen kann er nicht lesen.')),
      facts([t('Alerts with this tab closed','Hinweise bei geschlossenem Tab'),s.webPush?t('On. Your browser’s push service is told when to wake.','An. Der Push-Dienst deines Browsers erfährt, wann er wecken soll.'):t('Off','Aus')],
        [t('Can be found by a handle','Über ein Handle auffindbar'),s.directory?yes:no],[t('Open invitations','Offene Einladungen'),activeInvites(s).length]),
      el('h3',t('Only on this device','Nur auf diesem Gerät')),
      el('p',t('Nicknames, notes, invitation labels, quiet time, your profile’s private look and the history of names.','Spitznamen, Notizen, Bezeichnungen von Einladungen, Ruhezeiten, das private Aussehen deines Profils und der Namensverlauf.')),
      button(t('History of names and photos','Verlauf von Namen und Fotos'),()=>history(privacy)),
      el('h3',t('Storage','Speicher')),facts([t('This profile','Dieses Profil'),size(weight(s))],[t('Contacts','Kontakte'),people.length],[t('Blocked people','Blockierte Personen'),s.blocked.length],[t('Messages','Nachrichten'),messages],
        ...(space?.usage?[[t('All profiles in this browser','Alle Profile in diesem Browser'),size(space.usage)]]:[]),
        [t('Protected against cleanup','Vor Aufräumen geschützt'),kept?yes:no]),
      el('p',t('Files stay with the service until they expire. This browser keeps only what is needed to open them.','Dateien liegen beim Dienst, bis sie ablaufen. Dieser Browser behält nur, was zum Öffnen nötig ist.')),
      ...heavy.map(({c,size:n})=>{
        const b=button('',()=>clear(c),'choice'),text=el('span','','summary')
        text.append(el('strong',called(c)),el('small',c.lines.length+t(' messages · ',' Nachrichten · ')+size(n)))
        b.append(text)
        return b
      }),button(t('Back','Zurück'),settings))
  }
  function clear(c){
    const hint=status()
    const go=button(t('Delete these messages here','Diese Nachrichten hier löschen'),()=>{
      const old={lines:c.lines,drafts:c.drafts,replying:c.replying,removedAuthors:{...c.removedAuthors}}
      return change(()=>{
        for(const k of [...chat.topics(c).keys()])chat.clearTopic(get(),c,k)
        return ()=>Object.assign(c,old)
      },privacy,hint,go)
    },'primary')
    sheet(called(c),el('p',t('This removes the messages and drafts of this chat from this browser. Other people keep theirs, and the chat stays connected. It can’t be undone.','Entfernt Nachrichten und Entwürfe dieses Chats aus diesem Browser. Andere behalten ihre. Der Chat bleibt verbunden. Das lässt sich nicht rückgängig machen.')),
      go,hint,button(t('Back','Zurück'),privacy))
  }

  // The name and photo this profile shares.
  function identity(){
    const s=get(),draft={name:s.name,photo:s.photo||''},hint=status()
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
        if(mine!==turn)continue
        reading=null
        if(bad){save.disabled=false;return}
      }
      const next=name.value.trim(),photo=draft.photo
      if(!validName(next)){save.disabled=false;hint.textContent=t('Choose a name with up to 40 characters.','Wähle einen Namen mit bis zu 40 Zeichen.');return}
      const old={name:s.name,photo:s.photo,history:s.history}
      await change(()=>{
        if(next!==s.name)log(s,{kind:'name',from:s.name,to:next})
        if(photo!==(s.photo||''))log(s,{kind:'photo',to:photo?s.photo?'changed':'set':'none'})
        s.name=next
        if(photo)s.photo=photo
        else delete s.photo
        return ()=>{for(const [k,v] of Object.entries(old))if(v===undefined)delete s[k];else s[k]=v}
      },()=>{ui.renamed();people()},hint,save)
      save.disabled=false
    },'primary')
    name.oninput=show
    show()
    sheet(t('Your name and photo','Dein Name und Foto'),preview,name,
      el('p',t('New contacts see this name. Your photo goes to nobody until you send it. It isn’t the private picture on your profile card.','Neue Kontakte sehen diesen Namen. Dein Foto bekommt niemand, bis du es sendest. Es ist nicht das private Bild auf deiner Profilkarte.')),
      button(t('Choose a photo to share','Foto zum Teilen auswählen'),()=>pick.click()),remove,pick,save,hint,
      button(t('Send to contacts','An Kontakte senden'),people),button(t('History of names and photos','Verlauf von Namen und Fotos'),()=>history(identity)),button(t('Back','Zurück'),settings))
  }
  // Everyone decides separately. Nobody is chosen beforehand.
  function people(){
    const s=get(),list=s.peers.filter(net.ready),chosen=new Set,hint=status(),body=cardBody(s)
    const knows=p=>p.told?p.told.body===body?t('Has this name and photo','Hat diesen Namen und dieses Foto'):t('Was sent: ','Gesendet: ')+p.told.name+(p.told.photo?t(' with a photo',' mit Foto'):''):t('Knows your name from when you connected','Kennt deinen Namen seit der Verbindung')
    const rows=list.map(p=>{
      const label=el('label','','check'),input=el('input'),text=el('span','','summary')
      input.type='checkbox'
      input.onchange=()=>{if(input.checked)chosen.add(p);else chosen.delete(p);count()}
      text.append(el('strong',called(p)),el('small',knows(p)))
      label.append(input,text)
      return label
    })
    const send=button('',()=>{
      const to=[...chosen].filter(p=>s.peers.includes(p)&&net.ready(p)),old=s.history,before=to.map(p=>[p,p.out.length,p.told])
      return change(()=>{
        for(const p of to){chat.sendCard(p,body);p.told={name:s.name,photo:!!s.photo,body,at:Date.now()}}
        log(s,{kind:'sent',to:s.name,photo:!!s.photo,count:to.length})
        return ()=>{
          s.history=old
          for(const [p,n,told] of before){p.out.length=n;if(told)p.told=told;else delete p.told}
        }
      },()=>{people();ui.notice(t('Sent. Each person decides whether to use it.','Gesendet. Jede Person entscheidet selbst.'))},hint,send).then(ui.sync)
    },'primary')
    const count=()=>{
      send.disabled=!chosen.size
      send.textContent=t('Send to ','Senden an ')+chosen.size
    }
    count()
    sheet(t('Send to contacts','An Kontakte senden'),el('p',t('They get the name “','Sie bekommen den Namen „')+s.name+t('”','“')+(s.photo?t(' and your photo',' und dein Foto'):t(' and no photo',' und kein Foto'))+t('. You can’t take it back. People with an older app keep seeing your earlier name.','. Du kannst das nicht zurückholen. Mit älteren Apps bleibt dein früherer Name sichtbar.')),
      ...(list.length?rows:[el('p',t('No contacts yet','Noch keine Kontakte'))]),...(list.length?[send]:[]),hint,button(t('Back','Zurück'),identity))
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
    const wipe=button(t('Clear this history','Diesen Verlauf löschen'),()=>change(swap('history',[]),()=>history(back),hint,wipe))
    sheet(t('History of names and photos','Verlauf von Namen und Fotos'),el('p',t('Only on this device. Names and photos prove nothing. A changed key needs a new connection and a new safety code.','Nur auf diesem Gerät. Namen und Fotos beweisen nichts. Ein neuer Schlüssel braucht eine neue Verbindung und einen neuen Sicherheitscode.')),
      ...(list.length?list.map(([h,w])=>{const p=el('p',w);p.append(el('small',until(h.at)));p.className='entry';return p}):[el('p',t('Nothing yet','Noch nichts'))]),...(list.length?[wipe]:[]),hint,button(t('Back','Zurück'),back))
  }
  return {quiet,quietText,privacy,identity}
}
