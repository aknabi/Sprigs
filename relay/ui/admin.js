'use strict'
const $ = id => document.getElementById(id)
const german = navigator.language.startsWith('de')
const t = (en,de) => german ? de : en
document.documentElement.lang = german ? 'de' : 'en'

const pages = {
  overview:t('Overview','Übersicht'), devices:t('Devices','Geräte'), invitations:t('Invitations','Einladungen'),
  access:t('Access & limits','Zugang & Limits'), activity:t('Activity','Aktivität'), service:t('System','System'),security:t('Administrators','Verwaltungsteam')
}
const labels = {
  active:t('Active','Aktiv'), pending:t('Pending','Ausstehend'), suspended:t('Suspended','Pausiert'),
  revoked:t('Revoked','Gesperrt'), all:t('All devices','Alle Geräte')
}
const methods = {
  open:[t('Open access','Offener Zugang'),t('Anyone with the relay address can register.','Alle mit der Adresse können sich registrieren.')],
  invite:[t('Invitation code','Einladungscode'),t('Send a code privately. The first device to use it can join.','Ein Einmalcode der Verwaltung. Jeder mit dem Code kann ihn nutzen.')],
  manual:[t('Request approval','Freigabe anfragen'),t('Anyone can ask. You check the request code and decide who gets in.','Jeder kann anfragen. Du prüfst den Anfragecode und entscheidest.')],
  trusted:[t('Invitations from members','Einladung durch Kontakte'),t('Members can invite a contact they’ve already verified in Sprigs. Only that contact can use the invitation.','Mitglieder können bestätigte Kontakte einladen. Nur der betreffende Kontakt kann die Einladung nutzen.')],
  email:[t('Email verification','E-Mail-Bestätigung'),t('A code verifies access to an email address. Any email address works unless you also require an invitation.','Ein Code bestätigt den Zugriff auf eine beliebige Mailbox, sofern keine Einladung verlangt wird.')]
}
const method = k => methods[k]?.[0] || t('Sign in with ','Anmelden mit ')+k.replace(/^oidc-/,'')
const verbs = {
  approve:t('Approve','Freigeben'),deny:t('Decline','Ablehnen'),suspend:t('Suspend','Pausieren'),
  revoke:t('Revoke','Sperren'),resume:t('Restore access','Zugang wiederherstellen'),
  cancel:t('Cancel invitation','Einladung zurückziehen'),cleanup:t('Clean up now','Jetzt bereinigen')
}
const words = {
  invite:t('Create invitation','Einladung erstellen'),lock:t('Lock','Sperren'),refresh:t('Refresh','Aktualisieren'),
  cancel:t('Cancel','Abbrechen'),close:t('Close','Schließen'),save:t('Save changes','Änderungen speichern'),
  review:t('Review','Prüfen'),details:t('Details','Details'),view:t('View all','Alle ansehen'),
  label:t('Device nickname','Spitzname für das Gerät'),hour:t('hours','Stunden'),time:t('Expires','Läuft ab'),
  inviteTicket:t('Invitation code','Einladungscode'),copy:t('Copy code','Code kopieren'),id:t('Device ID','Geräte-ID'),device:t('Device','Gerät'),
  enrollment:t('Access method','Zugangsweg'),none:t('None','Keine'),pending:t('Awaiting approval','Freigabe ausstehend')
}
const issues = {
  noTickets:t('Under Access & limits, turn on Invitation code, email or a sign-in service first.','Aktiviere zuerst Einladungen oder eine Verifizierung unter Zugang & Limits.'),
  noVerification:t('Turn on email or a sign-in service before limiting invitations to an email address.','Aktiviere zuerst E-Mail oder einen Identitätsanbieter.'),
  invalidEmail:t('Check the email address.','Prüfe die E-Mail-Adresse.'),
  invalidLabel:t('Choose a shorter nickname without special formatting.','Wähle einen kürzeren Namen.'),
  networkConfig:t('Check the signed network, expiry, node key and domain.','Prüfe das signierte Netzwerk, Ablaufdatum, den Knotenschlüssel und die Domain.'),
  pushConfig:t('Check push.json and its credential files on the server.','Prüfe push.json und die Zugangsdaten auf dem Server.'),
  invalidPolicy:t('Check the relay name, limits and selected methods.','Prüfe den Namen, die Limits und die Zugangswege.'),
  invalidInvite:t('Check the invitation label and lifetime.','Prüfe den Namen und die Gültigkeitsdauer.'),
  deviceLimit:t('The device limit is full. Review pending devices or increase the limit before inviting anyone.','Gerätelimit erreicht. Prüfe offene Anfragen oder erhöhe das Limit vor der nächsten Einladung.'),
  inviteLimit:t('The invitation limit was reached. Cancel an unused invitation.','Einladungslimit erreicht. Ziehe einen ungenutzten Code zurück.'),
  inactiveSponsor:t('The sponsor is no longer active. Verify the request separately.','Der einladende Kontakt ist nicht mehr aktiv. Prüfe die Anfrage separat.'),
  changed:t('This entry changed or expired. Close this window and refresh.','Der Eintrag hat sich geändert oder ist abgelaufen. Schließe das Fenster und aktualisiere.'),
  policyChanged:t('Another operator changed the policy. Review the latest settings before saving.','Die Einstellungen wurden geändert. Prüfe den aktuellen Stand vor dem Speichern.'),
  storage:t('Could not write relay data. Check free space and directory permissions.','Schreibfehler. Prüfe Speicherplatz und Zugriffsrechte.'),
  offline:t('Cannot reach the relay. Check the service and refresh.','Relay nicht erreichbar. Prüfe den Dienst und aktualisiere.')
}
const paths = {
  security:'M12 3 3 7v5c0 5 5 8 9 10 4-2 9-5 9-10V7L12 3Zm-4 9 3 3 5-6',
  overview:'M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z',
  devices:'M14 4H4a2 2 0 0 0-2 2v10h10 M1 19h11 M15 7h7v14h-7z M18 18h1',
  invitations:'M3 5h18v14H3z M3 6l9 7 9-7',
  access:'M3 7h4m4 0h10M3 17h10m4 0h4M7 5h4v4H7zM13 15h4v4h-4z',
  activity:'M2 12h5l3-9 4 18 3-9h5',
  service:'M3 4h18v6H3z M3 14h18v6H3z M6 7h1 M6 17h1',
  lock:'M5 10h14v11H5z M8 10V7a4 4 0 0 1 8 0v3 M12 14v3',
  refresh:'M20 9a8.5 8.5 0 1 0 0 6M20 4v5h-5',
  close:'M6 6l12 12M18 6L6 18',menu:'M3 6h18M3 12h18M3 18h18',
  plus:'M12 5v14M5 12h14',pending:'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0 M12 7v5l3 2',
  queue:'M3 5h18v13H8l-5 3z M7 10h10M7 14h6',copy:'M8 8h12v13H8z M5 16H3V3h12v2',
  export:'M12 3v12m-5-5 5 5 5-5M4 16v5h16v-5',check:'M4 12l5 5L20 6'
}
function icon(name){
  const ns='http://www.w3.org/2000/svg',svg=document.createElementNS(ns,'svg'),path=document.createElementNS(ns,'path')
  svg.setAttribute('viewBox','0 0 24 24')
  svg.setAttribute('aria-hidden','true')
  path.setAttribute('d',paths[name])
  svg.append(path)
  return svg
}
function el(tag,cls='',...items){
  const n=document.createElement(tag)
  n.className=cls
  n.append(...items.filter(x=>x!=null))
  return n
}
const div=(cls,...items)=>el('div',cls,...items)
const text=(s,cls='')=>el('span',cls,s)
const para=s=>el('p','',s)
const small=s=>el('small','',s)
const bold=s=>el('strong','',s)
const sub=s=>text(s,'sub')
const code=s=>el('code','',s)
const box=(...items)=>div('box pad stack',...items)
const stack=(...items)=>div('stack',...items)
const warning=s=>div('warning',s)
const hint=s=>div('hint',s)
const buttons=(...items)=>div('buttons',...items)
const heading=(label,action)=>div('sectionHead',el('h2','',label),action)
const date=ts=>new Date(ts*1000).toLocaleString(document.documentElement.lang,{dateStyle:'medium',timeStyle:'short'})
const short=id=>id.slice(0,8)+'…'+id.slice(-6)
const badge=state=>text(labels[state],'tag dot '+state)
const number=n=>n.toLocaleString(document.documentElement.lang,{maximumFractionDigits:1})
const bytes=n=>n>=2**40?number(n/2**40)+' TiB':n>=1073741824?number(n/1073741824)+' GiB':n<1024?n+' B':n<1048576?number(n/1024)+' KiB':number(n/1048576)+' MiB'
const initials=name=>name.trim().split(/\s+/).slice(0,2).map(p=>Array.from(p)[0]).join('').toUpperCase()
function control(n,label,glyph,hide=false){
  n.replaceChildren(...(glyph?[icon(glyph)]:[]),...(hide?[]:[text(label)]))
  n.setAttribute('aria-label',label)
  if(hide)n.title=label
}
function btn(label,action,cls='',glyph){
  const b=el('button',cls)
  b.type='button'
  control(b,label,glyph)
  b.onclick=action
  return b
}
function input(id,label,type='text',value=''){
  const n=el('input')
  n.id=id;n.type=type;n.value=value;n.autocomplete='off'
  n.setAttribute('aria-label',label)
  if(type==='text')n.maxLength=80
  return n
}
function select(id,label,entries){
  const node=el('select')
  node.id=id;node.setAttribute('aria-label',label)
  for(const [key,value] of entries)node.add(new Option(value,key))
  return node
}
const field=(label,control,help)=>el('label','',text(label),control,help?small(help):null)
const info=rows=>el('dl','',...rows.filter(Boolean).flatMap(([a,b])=>[el('dt','',a),el('dd','',b)]))
function copyButton(value,label){
  return btn(label,async ev=>{
    const button=ev.currentTarget
    try{
      await navigator.clipboard.writeText(value)
      control(button,t('Copied','Kopiert'),'check')
    }catch{message(t('Select and copy the code manually.','Markiere und kopiere den Code manuell.'),true)}
  },'outline','copy')
}

let token='',snapshot,section='overview',filter='all',query='',page=0,dirty=false,editingVersion=''
let epoch=0,flight=null,idleTimer,lastActive=0,updated=0,online=false
const gate=$('gate'),panel=$('panel'),dialog=$('dialog')
const idleMs=10*60*1000
function message(s,bad=false){
  const n=dialog.open?$('modalError'):$('notice')
  n.hidden=!s
  n.textContent=s
  n.classList.toggle('error',bad)
}
function close(){
  dialog.close()
  $('modalBody').replaceChildren()
  $('modalError').hidden=true
  $('modalError').textContent=''
}
function modal(title,...parts){
  $('modalHeading').textContent=title
  $('modalBody').replaceChildren(stack(...parts))
  $('modalError').hidden=true
  const saved=$('savedCode')
  $('close').hidden=!!saved
  if(!dialog.open)dialog.showModal()
  dialog.scrollTop=0
  if(!saved)$('close').focus()
}
function ask(title,body,ok,action,danger=false){
  modal(title,body,buttons(btn(words.cancel,close,'outline'),btn(ok,action,danger?'danger':'primary')))
}
function lock(reason=''){
  if(typeof clearAlertTest==='function')clearAlertTest()
  if(typeof leaveConsole==='function')leaveConsole()
  $('context').textContent=t('Relay administration','Relay-Verwaltung')
  epoch++
  flight?.abort()
  flight=null
  token='';snapshot=null;dirty=false;editingVersion='';updated=0;online=false
  filter='all';query='';page=0;section='overview'
  clearTimeout(idleTimer)
  close()
  menu(false)
  for(const id of ['body','actions','nav','notice','title','modalHeading','health'])$(id).replaceChildren()
  $('setup').replaceChildren()
  $('setup').hidden=true
  panel.hidden=true;gate.hidden=false
  $('secret').value=''
  $('health').title=''
  $('signinError').textContent=reason
  if(typeof loginOptions==='function')loginOptions()
  $('unlock').disabled=false
}
function active(){
  if(!token)return
  if(lastActive&&Date.now()-lastActive>=idleMs){lock(t('Locked after inactivity.','Nach Inaktivität gesperrt.'));return}
  lastActive=Date.now()
  clearTimeout(idleTimer)
  idleTimer=setTimeout(()=>lock(t('Locked after inactivity.','Nach Inaktivität gesperrt.')),idleMs)
}
function status(ok){
  online=ok
  $('health').className=ok?'':'offline'
  $('health').textContent=ok?t('Connected','Verbunden'):t('Offline','Offline')
  $('health').title=updated?t('Last update ','Letztes Update ')+date(updated):''
}
async function request(action,data,signal,auto=false,onVerification){
  const body=JSON.stringify({action,...data})
  const send=()=>fetch('/v3/admin',{
    method:'POST',headers:{Authorization:'Bearer '+token,'Content-Type':'application/json',...(auto?{'X-Sprigs-Poll':'1'}:{})},
    body,signal,redirect:'error',cache:'no-store',credentials:'omit'
  })
  let response=await send()
  if(response.status===428){
    onVerification?.(true)
    await verifyChange(body)
    signal?.throwIfAborted()
    onVerification?.(false)
    response=await send()
  }
  if(response.status===403)throw Error('unauthorized')
  const result=await response.json().catch(()=>({}))
  if(!response.ok){
    const err=Error(result.error||(response.status===503?'storage':'changed'))
    if(action==='testWebPush')err.diagnostic=result.diagnostic
    throw err
  }
  return result
}
async function run(action='status',data={},success,auto=false){
  if(flight||!token)return
  const serial=epoch,controller=new AbortController()
  flight=controller
  const timeout=setTimeout(()=>controller.abort(),action==='status'?15000:150000)
  $('refresh').disabled=true
  if(action==='policy')$('settings').inert=true
  $('unlock').disabled=true
  let saved=false
  try{
    if(action!=='status'){
      const res=await request(action,data,controller.signal)
      if(serial!==epoch)return
      saved=true
      if(action==='policy'){dirty=false;editingVersion=''}
      close()
      if(action==='invite')ticket(res)
    }
    const result=await request('status',{},controller.signal,auto)
    if(serial!==epoch)return
    if(result.setup){
      gate.hidden=true
      startSetup(result.setup)
      return
    }
    if(!result.registry)throw Error('offline')
    $('setup').hidden=true
    $('setup').replaceChildren()
    if(location.search==='?setup')history.replaceState(null,'',location.pathname)
    const warmingUp=!snapshot&&result.resources?.cpuScope&&result.resources.cpuPercent==null
    snapshot=result
    if(warmingUp)setTimeout(()=>{if(serial===epoch)refreshUsage()},5200)
    updated=result.now
    status(true)
    panel.hidden=false;gate.hidden=true
    if(!auto)message('')
    if(!dirty&&!dialog.open)render()
    else if(action==='invite')render()
    if(success&&action!=='invite')message(success)
    showTestClick()
  }catch(err){
    if(serial!==epoch)return
    if(err.message==='unauthorized'){
      lock(snapshot?.security?.user||$('tokenForm').hidden
        ?t('Your session has ended. Sign in again.','Deine Sitzung wurde beendet. Melde dich erneut an.')
        :t('Check the admin access key. An invitation code won’t work here.','Prüfe deinen Verwaltungsschlüssel.'))
      return
    }
    const msg=err.name==='NotAllowedError'||err.message==='invalidPasskey'?t('Passkey verification was cancelled or failed.','Bestätigung abgebrochen oder fehlgeschlagen.'):issues[err.message]||issues.offline
    if(!snapshot){lock(msg);return}
    if(msg===issues.offline)status(false)
    if(saved)message(t('Change saved. Refresh to see the latest state.','Gespeichert. Aktualisiere die Ansicht.'),true)
    else if(err.message==='policyChanged'){
      if(dialog.open)close()
      message(msg,true)
    }else if(!auto)message(msg,true)
  }finally{
    clearTimeout(timeout)
    if(serial===epoch){
      flight=null
      if($('settings'))$('settings').inert=false
      $('refresh').disabled=false
      $('unlock').disabled=false
    }
  }
}
function menu(show){
  $('rail').classList.toggle('expanded',show)
  $('menu').setAttribute('aria-expanded',String(show))
}
function withoutEdits(fn){
  if(!dirty){fn();return}
  ask(t('Discard changes?','Änderungen verwerfen?'),para(t('Your edits have not been saved.','Deine Bearbeitung ist nicht gespeichert.')),t('Discard','Verwerfen'),()=>{dirty=false;close();fn()},true)
}
function go(next,which='all'){
  withoutEdits(()=>{
    section=next;filter=which;query='';page=0
    close();menu(false);message('')
    render()
    window.scrollTo(0,0)
    $('title').focus({preventScroll:true})
  })
}
const devices=()=>Object.entries(snapshot.registry.devices).map(([id,m])=>({...m,id}))
const invites=()=>Object.entries(snapshot.registry.invitations).map(([id,i])=>({...i,id})).sort((a,b)=>a.until-b.until)
const policy=()=>snapshot.registry.policy
const methodsOn=()=>policy().methods||[]
const verification=k=>k==='email'||k.startsWith('oidc-')
const canInvite=()=>methodsOn().some(k=>k==='invite'||verification(k))
const owner=()=>snapshot.operator?.role==='owner'
const registrar=()=>owner()||snapshot.operator?.role==='registrar'
function render(){
  const role={owner:t('Owner','Inhaber'),registrar:t('Registration','Zulassung'),viewer:t('Read only','Nur Lesen')}
  $('context').textContent=snapshot.operator.name+' · '+role[snapshot.operator.role]
  const pending=devices().filter(m=>m.state==='pending').length
  $('nav').replaceChildren()
  for(const [key,label] of Object.entries(pages)){
    if(key==='security'&&!snapshot.security)continue
    const b=btn(label,()=>go(key),'',key)
    if(section===key)b.setAttribute('aria-current','page')
    if(key==='devices'&&pending)b.append(text(pending,'count'))
    $('nav').append(b)
  }
  $('title').textContent=section==='overview'?policy().name:pages[section]
  $('actions').replaceChildren()
  if(registrar()&&['overview','devices','invitations'].includes(section)){
    $('actions').append(btn(words.invite,inviteForm,'primary','plus'))
  }
  if(section==='activity')$('actions').append(btn(t('Export log','Protokoll exportieren'),exportLog,'outline','export'))
  $('body').replaceChildren()
  ;({overview,devices:devicePage,invitations:invitePage,access:accessPage,activity:activityPage,service:servicePage,security:securityPage})[section]()
}

function metric(symbol,label,value,caption){
  return div('metric',div('line',icon(symbol),label),div('number',number(value)),small(caption))
}
function meter(label,value,max,units=number){
  const bar=el('progress')
  bar.max=max;bar.value=Math.min(value,max);bar.setAttribute('aria-label',label)
  return div('meter',div('line',text(label),bold(units(value)+' / '+units(max))),bar)
}
function capacity(){
  const s=snapshot,p=policy()
  return box(heading(t('Capacity','Auslastung'),btn(t('Edit limits','Limits ändern'),()=>go('access'),'text')),
    meter(pages.devices,devices().filter(m=>m.state!=='revoked').length,p.members),
    meter(t('Mailboxes','Postfächer'),s.slots,s.capacity),
    meter(t('Attachments','Anhänge'),s.media.bytes,s.mediaLimit,bytes),
    s.mediaTransferLimit?meter(t('Media downloads · UTC month','Downloads · UTC-Monat'),s.mediaTransferred,s.mediaTransferLimit,bytes):null,
    small(t('Waiting and paused devices count toward the limit. Each private chat uses two mailboxes, one for each person.','Ausstehende und pausierte Geräte zählen mit. Jede Verbindung nutzt zwei Postfächer.')))
}
const usageTitle=t('Server usage','Serverauslastung')
const usageDetails=t('Usage details','Nutzungsdetails')
const scopeName={
  host:t('Host','Host'),cgroup:t('Group limit','Gruppenlimit'),
  process:t('Relay process','Relay-Prozess'),runtime:t('Go runtime','Go-Laufzeit')
}
const pct=n=>n>0&&n<.1?'<'+number(.1)+'%':number(n)+'%'
const unavailable=t('Unavailable','Nicht verfügbar')
const fraction=item=>item?.total?100*item.used/item.total:null
const spaceText=item=>item?bytes(item.used)+(item.total?' / '+bytes(item.total):''):unavailable

function usageNotes(r,m){
  const notes=[]
  if(r.sustainedCPU)notes.push(t('CPU has stayed at or above 85% for a minute. Check the workload before adding cores.',
    'Die CPU ist seit einer Minute zu mindestens 85 % ausgelastet. Prüfe die Last, bevor du weitere Kerne hinzufügst.'))
  if(fraction(r.memory)>=90)notes.push(t('Memory is at least 90% in use. Check other processes and the container limit.',
    'Mindestens 90 % des Arbeitsspeichers sind belegt. Prüfe andere Prozesse und das Containerlimit.'))
  if(fraction(r.disk)>=90)notes.push(t('The data volume is at least 90% full. Check free space and backups before accepting more files.',
    'Das Datenvolume ist zu mindestens 90 % voll. Prüfe freien Speicher und Sicherungen vor weiteren Uploads.'))
  if(m.goal&&m.responses+m.forwarded>=.9*m.goal)notes.push(t('Outbound data has reached 90% of the monthly target or more. Check your provider’s usage report. Delivery continues.',
    'Mindestens 90 % des monatlichen Zielwerts sind erreicht. Prüfe den Bericht deines Anbieters. Die Zustellung läuft weiter.'))
  if(m.saveFailed)notes.push(t('The transfer estimate may be incomplete. Check traffic.json and write access on the server.',
    'Die Transferschätzung ist eventuell unvollständig. Prüfe traffic.json und die Schreibrechte auf dem Server.'))
  return notes
}

function showUsage(r,m){
  const scope=k=>scopeName[k]||unavailable
  const outbound=m.responses+m.forwarded
  const cpus=r.cores?number(r.cores)+(r.cores===1?' CPU':' CPUs')+' · ':''
  const parts=[
    info([[t('Measured','Messung'),date(r.at)],
      ['CPU · '+scope(r.cpuScope),r.cpuPercent==null?unavailable:cpus+pct(r.cpuPercent)],
      [t('Memory','Arbeitsspeicher')+' · '+scope(r.memory?.scope),spaceText(r.memory)],
      [t('Free on data volume','Frei auf dem Datenvolume'),r.disk?bytes(r.disk.total-r.disk.used):unavailable]]),
    small(t('CPU is averaged over five seconds. Linux shows host or group usage. Processes can share a group limit. Disk includes other files on the same volume.',
      'Die CPU-Last wird über fünf Sekunden gemittelt. Linux zeigt die Host- oder Gruppenauslastung. Prozesse können sich ein Gruppenlimit teilen. Das Laufwerk umfasst auch andere Dateien.')),
    el('h3','',t('Outbound data · UTC month','Ausgehende Daten · UTC-Monat')),
    info([[t('Tracking since','Erfasst seit'),date(m.since)],
      [t('Served by relay','Vom Relay gesendet'),bytes(m.responses)],
      [t('Sent to other relays','An andere Relays'),bytes(m.forwarded)],
      [t('Estimated total','Geschätzte Summe'),bytes(outbound)],
      [t('Warning target','Zielwert'),m.goal?bytes(m.goal):t('Not set','Nicht festgelegt')]]),
    small(t('The estimate covers response data and requests to other relays. Provider totals can include other traffic. The target only triggers a warning.',
      'Erfasst werden Inhalte von Antworten und Anfragen an andere Relays. Dein Anbieter kann weitere Daten abrechnen. Der Zielwert löst nur eine Warnung aus.')),
    owner()?buttons(btn(t('Edit monthly target','Monatsziel ändern'),()=>{
      go('access')
      $('transferGiB').focus()
    },'outline')):null,
    el('h3','',t('When to resize','Wann mehr Leistung nötig ist')),
    para(t('Watch for repeated warnings during busy hours. Check backups and application limits first. If CPU or memory stays high, increase those resources while keeping the disk size fixed so you can scale down again.',
      'Achte auf wiederholte Warnungen zu Stoßzeiten. Prüfe zuerst Sicherungen und Anwendungslimits. Bleibt die CPU- oder Speicherauslastung hoch, erhöhe diese Ressourcen bei gleicher Festplattengröße, um später wieder verkleinern zu können.'))
  ]
  modal(usageDetails,...parts)
}

function usagePanel(){
  const r=snapshot.resources
  if(!r||!snapshot.traffic)return null
  const m={...snapshot.traffic,goal:(policy().transferGiB||0)*2**30}
  const gauge=(label,percent,detail,fallback,hot)=>{
    const card=div('readout',div('line',text(label),bold(percent==null?fallback:pct(percent))))
    if(percent!=null){
      const bar=el('progress')
      bar.max=100;bar.value=Math.min(percent,100)
      bar.setAttribute('aria-label',label)
      bar.setAttribute('aria-valuetext',pct(percent))
      card.append(bar)
    }
    card.append(small(detail))
    if(hot)card.classList.add('pressure')
    return card
  }
  const memory=r.memory, disk=r.disk, total=m.responses+m.forwarded
  const since=new Date(m.since*1000).toLocaleDateString(document.documentElement.lang,{day:'numeric',month:'short',timeZone:'UTC'})
  const month=new Date(snapshot.now*1000).toLocaleDateString(document.documentElement.lang,{month:'short',timeZone:'UTC'})
  const values=div('usageGrid',
    gauge('CPU',r.cpuPercent,(scopeName[r.cpuScope]||unavailable)+' · 5 s',r.cpuScope?t('Sampling…','Messung…'):unavailable,r.sustainedCPU),
    gauge(t('Memory','RAM'),fraction(memory),memory?.total?spaceText(memory):scopeName[memory?.scope]||unavailable,spaceText(memory),fraction(memory)>=90),
    gauge(t('Disk','Laufwerk'),fraction(disk),spaceText(disk),unavailable,fraction(disk)>=90),
    gauge(t('Sent','Versand')+' · '+month,m.goal?100*total/m.goal:null,m.goal?bytes(total)+' / '+bytes(m.goal):t('Since ','Seit ')+since+' · UTC',bytes(total),m.goal&&total>=.9*m.goal))
  const card=box(heading(usageTitle,btn(usageDetails,()=>showUsage(r,m),'text')),values,...usageNotes(r,m).map(warning))
  card.classList.add('usagePanel')
  return card
}

function overview(){
  const s=snapshot,all=devices(),body=$('body'),p=policy()
  const pending=all.filter(m=>m.state==='pending').sort((a,b)=>a.joined-b.joined)
  const active=all.filter(m=>m.state==='active')
  const used=all.filter(m=>m.state!=='revoked').length
  if(s.security?.bootstrap)body.append(protectBanner())
  body.append(div('box stats',
    metric('devices',t('Active devices','Aktive Geräte'),active.length,t('Recently signed in · ','Kürzlich angemeldet · ')+s.sessions),
    metric('pending',t('Pending requests','Offene Anfragen'),pending.length,pending.length?words.pending:t('All reviewed','Alle geprüft')),
    metric('invitations',t('Invitations','Einladungen'),invites().length,t('Unused codes','Ungenutzte Codes')),
    metric('queue',t('Queued messages','In Zustellung'),s.queued,bytes(s.queuedBytes)+t(' encrypted',' verschlüsselt'))))
  if(s.peers?.some(p=>['limited','backoff','held','paused'].includes(p.state))){
    const notice=warning(t('Some relay connections are on hold or limited. ','Einige Relay-Verbindungen sind pausiert oder begrenzt. '))
    notice.append(btn(t('Review relays','Relays prüfen'),()=>go('service'),'text'))
    body.append(notice)
  }
  if((s.snapshotLimit&&s.snapshotUsed>=s.snapshotLimit*.9)||used>=p.members||s.slots>=s.capacity||s.full||s.storageError||s.mailError||(s.mediaTransferLimit&&s.mediaTransferred>=s.mediaTransferLimit*.9)||s.media.bytes>=s.mediaLimit){
    body.append(warning(t('A limit or service issue needs attention. ','Ein Limit oder Dienst erfordert Aufmerksamkeit. ')))
    body.lastChild.append(btn(pages.service,()=>go('service'),'text'))
  }
  if(methodsOn().includes('open')){
    const note=warning(p.review?
      t('Anyone with the address can request access.','Jeder mit der Adresse kann Zugang anfragen.'):
      t('Open access is on. Anyone with the relay address can join.','Offener Zugang ist aktiv. Jeder mit der Relay-Adresse kann beitreten.'))
    note.append(btn(pages.access,()=>go('access'),'text'))
    body.append(note)
  }
  if(!methodsOn().length)body.append(hint(t('Registration is closed. Existing devices can still connect.','Registrierung geschlossen. Aktive Geräte bleiben zugelassen.')))
  const list=pending.length?pending:all.sort((a,b)=>b.joined-a.joined)
  const title=pending.length?words.pending:t('Recent devices','Letzte Geräte')
  const card=div('box',heading(title,btn(words.view,()=>go('devices',pending.length?'pending':'all'),'text')))
  if(pending.length&&registrar())card.append(div('requestTip',t('Choose Review to match a request to someone you know. A device name can be chosen by anyone.',
    'Wähle „Prüfen“, um eine Anfrage zuzuordnen. Gerätenamen sind frei wählbar.')))
  if(list.length)card.append(...deviceRows(list.slice(0,4)))
  else card.append(div('empty',bold(t('No devices yet','Noch keine Geräte')),
    para(t('Choose who can join, then share your relay address and an invitation if needed.','Lege den Zugang fest und teile die Relay-Adresse und bei Bedarf einen Code.')),
    btn(pages.access,()=>go('access'),'text')))
  const usage=usagePanel()
  if(usage)body.append(usage)
  body.append(browserNotifications(true),card,div('split',capacity(),box(heading(pages.activity,btn(words.view,()=>go('activity'),'text')), ...eventRows(4))))
}
function deviceRows(items){
  const columns=div('columns',text(words.device),text(words.enrollment),text(t('Status','Status')))
  const rows=items.map(m=>{
    const name=m.label||m.name
    const heading=div('name',text(initials(name),'avatar'),div('',el('strong','ellipsis',name),sub(t('Ref ','Nr. ')+requestRef(m.id))))
    heading.title=name
    const channel=div('',method(m.via),sub(date(m.joined)))
    const button=btn(m.state==='pending'?words.review:words.details,()=>deviceDetails(m),'outline')
    button.title=name
    return div('item',heading,channel,badge(m.state),button)
  })
  return [columns,...rows]
}
function paged(target,list,renderRows,empty,size=10){
  const last=Math.max(0,Math.ceil(list.length/size)-1)
  page=Math.min(last,page)
  const from=page*size
  target.replaceChildren()
  if(!list.length){target.append(div('empty',para(empty)));return}
  target.append(...renderRows(list.slice(from,from+size)))
  if(!last)return
  const to=n=>{page=n;paged(target,list,renderRows,empty,size);target.scrollIntoView({block:'start'})}
  const prev=btn(t('Previous','Zurück'),()=>to(page-1),'outline')
  const next=btn(t('Next','Weiter'),()=>to(page+1),'outline')
  prev.disabled=page===0;next.disabled=page===last
  target.append(div('pager',small((from+1)+'–'+Math.min(from+size,list.length)+' / '+list.length),buttons(prev,next)))
}
function devicePage(){
  const search=input('search',t('Search by name, email or request code','Name, E-Mail oder Anfragecode suchen'),'search',query)
  search.placeholder=search.getAttribute('aria-label')
  const options=select('filter',t('Device status','Gerätestatus'),Object.entries(labels))
  options.value=filter
  const rows=div('box');rows.id='devices'
  const list=devices().sort((a,b)=>(b.state==='pending')-(a.state==='pending')||b.joined-a.joined)
  function show(){
    const key=cleanCode(query)
    const match=m=>/^[a-f0-9]{64}$/.test(key)?m.id===key:
      m.id.startsWith(key)||[m.label,m.name,m.id,m.subject,m.verifiedEmail].some(s=>s?.toLowerCase().includes(query.trim().toLowerCase()))
    paged(rows,list.filter(m=>(filter==='all'||filter===m.state)&&match(m)),deviceRows,t('No matching devices.','Keine passenden Geräte.'))
  }
  search.oninput=()=>{query=search.value;page=0;show()}
  options.onchange=()=>{filter=options.value;page=0;show()}
  $('body').append(div('tools',search,options),rows,
    small(t('Names and short references help you find a request. Always check the full code with the person before approving.','Namen und Kurznummern helfen beim Suchen. Prüfe vor der Freigabe den vollständigen Code mit der Person.')))
  show()
}
const explanation={
  suspend:t('Stops access immediately and signs this device out. Its mailboxes are retained under normal expiry rules. You can restore access.','Meldet das Gerät ab. Postfächer bleiben bis zum regulären Ablauf erhalten. Du kannst den Zugang wiederherstellen.'),
  revoke:t('Permanently blocks this key and voids its unused sponsored invitations. Its paired mailboxes and queued messages will be removed. Delivered copies remain.','Sperrt den Schlüssel dauerhaft und entwertet seine offenen Einladungen. Postfächer und wartende Nachrichten werden entfernt. Zugestellte Kopien bleiben.'),
  deny:t('This request can never be approved again. If you’re unsure, cancel and leave it waiting. The person may still be able to apply from a new profile.','Dieser Geräteschlüssel wird dauerhaft gesperrt. Je nach Richtlinie ist eine Neuanmeldung mit neuem Schlüssel möglich.'),
  resume:t('This device will be able to sign in again using its existing key.','Das Gerät kann sich mit seinem bisherigen Schlüssel erneut anmelden.')
}
// The short reference helps find a row. Only the complete code identifies a device.
const requestRef=id=>id.slice(0,8).toUpperCase().match(/.{4}/g).join(' ')
const groupCode=id=>id.toUpperCase().match(/.{4}/g).join(' ')
const cleanCode=value=>value.replace(/\s/g,'').toLowerCase()
const nicknameHelp=t('Optional. A reminder for the admin team, like “Petra’s phone”. People using the chat won’t see it.',
  'Optional. Eine Merkhilfe für das Verwaltungsteam, etwa „Petras Handy“. Im Chat ist sie nicht sichtbar.')
function nickname(m){
  const field=input('privateLabel',words.label,'text',m.label||'')
  field.placeholder=t('e.g. Petra’s phone','z. B. Petras Handy')
  return field
}
function deviceInfo(m){
  const rows=[
    [t('Name from device','Name vom Gerät'),m.name],
    [words.enrollment,method(m.via)],
    m.subject&&[m.via==='trusted'?t('Profile key hash','Profil-Prüfsumme'):t('Sign-in identifier','Anmeldekennung'),m.subject],
    m.sponsor&&[t('Invited by','Eingeladen von'),snapshot.registry.devices[m.sponsor]?.label||m.sponsor],
    [t('Connections used','Verbindungen'),(snapshot.connections[m.id]||0)+' / '+policy().pairs]]
  const extra=el('details','deviceInfo',el('summary','',t('Device details','Gerätedetails')),info(rows))
  if(m.state!=='pending'||!registrar()){
    extra.append(bold(words.id),el('code','dialogCode',m.id),copyButton(m.id,t('Copy ID','ID kopieren')))
  }
  return extra
}
function reviewRequest(m,label,decline){
  const value=input('requestCode',t('Full request code','Vollständiger Anfragecode'))
  value.placeholder=t('Paste the code here','Code hier einfügen')
  value.removeAttribute('maxlength')
  value.spellcheck=false
  value.autocapitalize='off'
  const pasted=cleanCode(query)
  if(pasted===m.id)value.value=pasted
  const codeField=field(value.getAttribute('aria-label'),value)
  const change=btn(t('Change code','Code ändern'),()=>{
    value.value=''
    update()
    value.focus()
  },'text')
  const feedback=div('matchResult')
  const result=div('codeResult',feedback,change)
  feedback.setAttribute('role','status')
  feedback.id='matchResult'
  value.setAttribute('aria-describedby',feedback.id)
  const manual=el('details','compare',el('summary','',t('Compare in person instead','Vor Ort vergleichen')),
    para(t('Have them open their request on their own device. Compare every group of letters and numbers with this screen. Stop if anything differs.',
      'Lass dir die Anfrage auf dem Gerät der Person zeigen. Vergleiche alle Zeichenblöcke. Bei Abweichungen nicht freigeben.')),
    el('code','dialogCode',groupCode(m.id)))
  const confirm=input('verified','','checkbox')
  confirm.removeAttribute('aria-label')
  const consent=text('')
  const check=el('label','check',confirm,consent)
  const approve=btn(verbs.approve,()=>{
    if(!verified()||!confirm.checked)return
    const data={id:m.id}
    if(label.value!==(m.label||'')){
      data.previousLabel=m.label||''
      data.label=label.value
    }
    run('approve',data,t('Access approved. Ask them to tap “Check approval” in Sprigs.','Zugang freigegeben. Die Person kann jetzt in Sprigs auf „Freigabe prüfen“ tippen.'))
  },'primary')
  const matched=()=>cleanCode(value.value)===m.id
  const verified=()=>matched()||(!value.value.trim()&&manual.open)
  function update(){
    const filled=!!value.value.trim(),ok=matched()
    confirm.checked=false
    approve.disabled=true
    codeField.hidden=ok
    change.hidden=!ok
    manual.hidden=filled
    if(filled)manual.open=false
    result.hidden=!filled
    feedback.className='matchResult '+(ok?'matched':'mismatch')
    feedback.textContent=!filled?'':ok?t('Code matches this request.','Code passt zu dieser Anfrage.'):
      t('No match. Ask for the full code or check another request.','Keine Übereinstimmung. Bitte um den vollständigen Code oder prüfe eine andere Anfrage.')
    value.setAttribute('aria-invalid',String(filled&&!ok))
    consent.textContent=ok?t('I got this code from the person I want to approve.','Ich habe den Code von der Person erhalten, die ich freigeben möchte.'):
      t('I checked every group on their screen. They all match.','Ich habe alle Blöcke auf dem Gerät verglichen. Alle stimmen überein.')
    check.hidden=!verified()
  }
  value.oninput=()=>{
    update()
    if(matched())confirm.focus()
  }
  manual.ontoggle=update
  confirm.onchange=()=>{approve.disabled=!verified()||!confirm.checked}
  update()
  return [
    para(t('Ask the person to tap “Copy request code” in Sprigs and send it in a private chat you already share.',
      'Bitte die Person, in Sprigs auf „Anfragecode kopieren“ zu tippen und ihn dir in eurem bisherigen Chat zu schicken.')),
    codeField,result,manual,check,
    field(words.label,label,nicknameHelp),
    el('details','compare',el('summary','',t('Why check the code?','Warum den Code prüfen?')),
      para(t('Anyone can choose a name. The short number helps you find a request. The full code identifies the device. Only trust a code from the person’s own Sprigs screen, sent through a channel you already trust.',
        'Namen sind frei wählbar. Die Kurznummer hilft beim Suchen. Der ganze Code kennzeichnet das Gerät. Vertraue nur dem Code vom Sprigs-Bildschirm der Person, den du über einen bekannten Weg erhältst.'))),
    small(t('Unsure who asked? Choose Later. Declining permanently blocks this device’s current registration.',
      'Unsicher? Schließe das Fenster und entscheide später. Ablehnen sperrt diesen Geräteschlüssel dauerhaft.')),
    buttons(btn(verbs.deny,decline,'danger'),btn(t('Later','Später'),close,'outline'),approve)]
}
function deviceDetails(m){
  const pending=m.state==='pending'
  const title=pending?t('Review request','Anfrage prüfen'):m.label||m.name
  const parts=[div('line',pending?bold(t('Request ','Anfrage ')+requestRef(m.id)):badge(m.state),small(date(m.joined)))]
  if(m.verifiedEmail)parts.push(info([[t('Verified email','Bestätigte E-Mail'),m.verifiedEmail]]))
  if(!registrar())return modal(title,...parts,pending?small(t('Only admins who manage access can review requests.','Nur die Zugangsverwaltung kann Anfragen bearbeiten.')):null,deviceInfo(m))
  const label=nickname(m)
  const action=k=>{
    ask(verbs[k]+'?',stack(bold(m.label||m.name),code(requestRef(m.id)),para(explanation[k])),verbs[k],()=>run(k,{id:m.id},t('Access updated.','Zugang aktualisiert.')),k!=='resume')
  }
  if(pending){
    parts.push(...reviewRequest(m,label,()=>action('deny')))
  }else{
    const edit=btn(t('Save nickname','Spitznamen speichern'),()=>run('label',{id:m.id,label:label.value},t('Nickname saved.','Spitzname gespeichert.')),'outline')
    edit.disabled=true
    label.oninput=()=>{edit.disabled=label.value===(m.label||'')}
    parts.push(field(words.label,label,nicknameHelp),buttons(edit))
    if(owner()&&m.state!=='revoked'){
      const k=m.state==='active'?'suspend':'resume'
      parts.push(buttons(btn(verbs.revoke,()=>action('revoke'),'danger'),btn(verbs[k],()=>action(k),'outline')))
    }
  }
  modal(title,...parts,deviceInfo(m))
}
function inviteForm(){
  if(devices().filter(m=>m.state!=='revoked').length>=policy().members){
    modal(words.invite,para(issues.deviceLimit),buttons(btn(pages.access,()=>go('access'),'primary')))
    return
  }
  if(!canInvite()){
    modal(words.invite,para(issues.noTickets),buttons(btn(pages.access,()=>go('access'),'primary')))
    return
  }
  const verify=methodsOn().some(verification)
  const label=input('inviteLabel',words.label)
  label.maxLength=80
  const email=input('email',t('Verified email','Bestätigte E-Mail'),'email')
  email.placeholder='name@example.org';email.maxLength=254
  const duration=select('ttl',t('Valid for','Gültig für'),[[1,t('1 hour','1 Stunde')],[24,'24 '+words.hour],[72,t('3 days','3 Tage')],[168,t('7 days','7 Tage')]])
  duration.value='24'
  const form=el('form','stack')
  form.id='invite'
  form.append(para(t('Share the code and service address privately with one person. They’ll need a separate code for each device.','Der Code gilt für ein Gerät. Teile ihn privat zusammen mit der Relay-Adresse.')),
    field(words.label,label,nicknameHelp),
    field(t('Valid for','Gültig für'),duration))
  if(verify){
    form.append(field(t('Restrict to a verified email','Auf bestätigte E-Mail beschränken'),email,
      t('Optional. The recipient must use a verification method that returns this address.','Optional. Die Person muss diese Adresse über einen Anbieter bestätigen.')))
    if(methodsOn().some(k=>!verification(k))||(!policy().requireTicket&&methodsOn().some(k=>verification(k)&&!snapshot.providers[k]?.requireInvite))){
      form.append(warning(t('Other ways to join may still work without this code.','Andere aktive Zugangswege können die Anmeldung ohne diesen Code erlauben.')))
    }
  }else form.append(hint(t('If you send a code to the wrong person, cancel the invitation before they use it.','An die falsche Person gesendet? Ziehe die Einladung zurück, bevor sie eingelöst wird.')))
  const submit=el('button','primary',t('Create code','Code erstellen'))
  form.append(buttons(btn(words.cancel,close,'outline'),submit))
  form.onsubmit=event=>{
    event.preventDefault()
    run('invite',{label:label.value,email:email.value,hours:Number(duration.value),version:snapshot.version})
  }
  modal(words.invite,form)
}
function ticket(data){
  const out=el('output','',data.ticket)
  out.id='result'
  const url=snapshot.publicURL
  const destination=url?stack(bold(t('Relay address','Relay-Adresse')),code(url)):
    hint(t('Send the relay address separately. Never send the console address or admin access key.','Teile die Relay-Adresse separat. Teile nie die Verwaltungsadresse oder den Verwaltungsschlüssel.'))
  const details=url?copyButton(url+'\n'+words.inviteTicket+' '+data.ticket+'\n'+words.time+' '+date(data.until),t('Copy address and code','Adresse und Code kopieren')):null
  modal(t('Invitation ready','Einladung bereit'),
    para(t('Copy the code now. You won’t be able to see it again after closing this window.','Kopiere den Code jetzt. Er wird nur einmal angezeigt.')),
    destination,out,small(words.time+' · '+date(data.until)),buttons(btn(t('Done','Fertig'),close),copyButton(data.ticket,words.copy),details))
}
function invitePage(){
  const list=invites()
  const rows=div('box')
  rows.id='invites'
  if(!canInvite())$('body').append(hint(issues.noTickets))
  $('body').append(para(t('Unused codes disappear after redemption or expiry. See Activity for past changes.','Eingelöste und abgelaufene Codes verschwinden. Änderungen findest du unter Aktivität.')),rows)
  paged(rows,list,items=>items.map(i=>{
    const detail=i.sponsor?t('Sponsored','Durch Kontakt'):i.email?t('Email bound','E-Mail-Bindung'):t('Single use','Einmalig')
    const name=i.label||i.email||short(i.id)
    const disabled=i.sponsor?(!methodsOn().includes('trusted')||snapshot.registry.devices[i.sponsor]?.state!=='active'):
      !canInvite()||(i.email&&!methodsOn().some(verification))
    const row=div('item',div('name',text(icon('invitations'),'avatar'),div('',bold(name),sub(disabled?t('Inactive','Inaktiv'):detail))),
      div('',sub(words.time),date(i.until)),code(short(i.id)),
      btn(words.details,()=>modal(words.details,info([[words.label,i.label||'—'],['Email',i.email||'—'],
        [t('Sponsor ID','Einladende ID'),i.sponsor||'—'],[t('Profile key hash','Profil-Prüfsumme'),i.target||'—'],[words.time,date(i.until)]]),
        !registrar()?null:buttons(btn(verbs.cancel,()=>ask(verbs.cancel+'?',stack(bold(name),para(t('This invitation code will stop working immediately.','Dieser Code wird sofort ungültig.'))),
          verbs.cancel,()=>run('cancel',{id:i.id},t('Invitation cancelled.','Einladung zurückgezogen.')),true),'danger'))),'outline'))
    return row
  }),t('No unused invitations.','Keine ungenutzten Einladungen.'))
}

function accessPage(){
  const p=policy()
  editingVersion=snapshot.version
  const form=el('form','stack')
  form.id='settings'
  const name=input('name',t('Relay name','Relay-Name'),'text',p.name)
  name.maxLength=80
  name.required=true
  const group=div('settingsGrid');group.id='methods'
  for(const key of snapshot.options){
    const provider=snapshot.providers[key]
    const extra=provider?[
      provider.restricted?t('Only selected accounts can join.','Eingeschränkter Personenkreis.'):t('Anyone with an account here can join.','Alle Konten des Anbieters sind zulässig.'),
      provider.requireInvite?t('They also need an invitation code.','Code ebenfalls erforderlich.'):''
    ].join(' '):methods[key][1]
    const cb=input('method-'+key,method(key),'checkbox',key)
    cb.checked=methodsOn().includes(key)
    group.append(el('label','check',cb,div('',method(key),small(extra))))
  }
  const enabled=()=>Array.from(group.querySelectorAll('input:checked'),cb=>cb.value)
  const review=input('review',t('Review all new devices','Alle neuen Geräte prüfen'),'checkbox')
  review.checked=p.review
  const strict=input('strict',t('Require sign-in and an invitation code','Bestätigte Identität und Code verlangen'),'checkbox')
  strict.checked=!!p.requireTicket
  const risk=div('warning')
  const template=(label,choice)=>btn(label,()=>{
    for(const cb of group.querySelectorAll('input'))cb.checked=cb.value===choice
    review.checked=false;strict.checked=false
    dirty=true;update()
  },'outline')
  const shortcuts=el('details','',el('summary','',t('Quick setup','Schnelleinrichtung')),
    para(t('For friends and family, try Invitation only. If people should ask you first, choose Approve each request. Review the choices below and save to apply.','Für Familie und Freunde eignet sich „Nur Einladung“. Für einzelne Anfragen nutze „Jede Anfrage prüfen“. Prüfe die Auswahl und speichere sie.')),
    buttons(template(t('Invitation only','Nur Einladung'),'invite'),
      template(t('Approve each request','Jede Anfrage prüfen'),'manual'),
      template(t('Close registration','Registrierung schließen'),'')))
  const description=div('stack',el('label','check',review,div('',t('Review all new devices','Alle neuen Geräte prüfen'),
    small(t('New devices wait for approval regardless of how they join.','Alle neuen Geräte warten auf Freigabe.')))))
  if(strict.checked||snapshot.options.some(verification)){
    description.append(el('label','check',strict,div('',t('Require sign-in and an invitation code','Bestätigte Identität und Code verlangen'),
      small(t('First turn off all options except email and sign-in services. This makes people show a code as well as signing in.','Nur E-Mail und Identitätsanbieter sind damit kombinierbar.')))))
  }
  const limits=div('limits')
  for(const [key,label,max] of [
    ['members',t('Device limit','Gerätelimit'),10000],['pairs',t('Connections per device','Verbindungen pro Gerät'),512],
    ['hours',t('Keep for (hours)','Speicherdauer in Stunden'),720]
  ]){
    const node=input(key,label,'number',p[key])
    node.min=1;node.max=max;node.required=true
    limits.append(field(label,node))
  }
  const targetLabel=t('Monthly data warning (GiB)','Monatliches Sendeziel (GiB)')
  const target=input('transferGiB',targetLabel,'number',p.transferGiB||0)
  target.min=0;target.max=4194304;target.required=true
  const save=el('button','primary',words.save)
  const cancel=btn(t('Reset edits','Zurücksetzen'),()=>{dirty=false;render()},'outline')
  const conflict=()=>strict.checked&&enabled().some(k=>!verification(k))
  function update(){
    const choices=enabled()
    const issues=[]
    if(conflict())issues.push(t('Keep only email or sign-in services if you require an invitation as well.','Deaktiviere alle Zugangswege außer E-Mail oder Identitätsanbietern.'))
    else if(p.requireTicket&&!strict.checked&&choices.length)issues.push(
      t('People may now join without both signing in and providing an invitation code.','Neue Geräte brauchen nicht mehr zwingend einen Identitätsnachweis und einen Code.'))
    else if(choices.includes('open'))issues.push(review.checked?
      t('Anyone with the address can request access, even if other methods require an invitation.','Jeder mit der Adresse kann Zugang anfragen.'):
      t('Anyone with the address can register without an invitation or identity check.','Jeder mit der Adresse kann sich ohne Einladung oder Identitätsprüfung anmelden.'))
    else if(choices.some(verification)&&choices.some(k=>!verification(k)))issues.push(
      t('People can skip sign-in. For a company, keep only the company sign-in option.','Einige Wege umgehen die Identitätsprüfung. Für Firmen nur deren Anbieter wählen.'))
    if(!choices.length)issues.push(t('Registration will close. Current devices and pending requests are unchanged.','Registrierung wird geschlossen. Geräte und offene Anfragen bleiben unverändert.'))
    if(choices.length===1&&choices[0]==='trusted'&&!devices().some(m=>m.state==='active'))issues.push(t('Nobody can send the first invitation. Allow requests to get started.','Kein aktives Mitglied kann das erste Gerät einladen.'))
    if(Number($('members').value)<devices().filter(m=>m.state!=='revoked').length)issues.push(t('Current devices exceed this limit. New registrations will be blocked.','Aktuelle Geräte überschreiten das Limit. Neuanmeldungen werden blockiert.'))
    if(Number($('hours').value)<p.hours)issues.push(t('Shortening this time can permanently delete files still on the server.','Eine kürzere Speicherdauer kann vorhandene Anhänge endgültig löschen.'))
    risk.hidden=!issues.length
    risk.textContent=issues.join(' ')
    save.disabled=!dirty||conflict()
    cancel.disabled=!dirty
  }
  form.append(box(el('h2','',t('Registration','Registrierung')),field(t('Relay name','Relay-Name'),name),
    para(t('People can use any one of the checked options. Uncheck everything to stop new people joining.','Jeder aktive Zugangsweg genügt einzeln. Entferne alle Haken, um die Registrierung zu schließen.')),
    shortcuts,group,description,risk,
    hint(t('Missing email or work sign-in? Set up the email or sign-in service on the server first.','Für E-Mail oder Firmenanmeldung muss der Dienst zuerst auf dem Server eingerichtet werden.'))),
    box(el('h2','',t('Device and storage limits','Kapazität und Speicherdauer')),limits,
      small(t('Storage time applies to new messages waiting for delivery and all files on the server. People keep their downloaded copies.','Die Dauer gilt für neue wartende Nachrichten und alle Dateien auf dem Server. Gespeicherte Kopien bleiben erhalten.')),
      field(targetLabel,target,t('Warn at 90% of estimated data sent this UTC month. Zero turns off the warning. Delivery continues at any level.',
        'Warnung ab 90 % des geschätzten Datenversands im UTC-Monat. Null deaktiviert die Warnung. Die Zustellung läuft weiter.'))),
    buttons(save,cancel))
  $('body').append(form)
  update()
  if(!owner()){for(const control of form.elements)control.disabled=true;return}
  form.oninput=()=>{dirty=true;update()}
  form.onsubmit=event=>{
    event.preventDefault()
    if(!dirty||conflict())return
    const next={name:name.value,methods:enabled(),review:review.checked,requireTicket:strict.checked}
    for(const k of ['members','pairs','hours','transferGiB'])next[k]=Number($(k).value)
    const apply=()=>run('policy',{policy:next,version:editingVersion},t('Changes saved.','Änderungen gespeichert.'))
    if(!risk.hidden)ask(t('Confirm access changes','Zugangsänderungen bestätigen'),warning(risk.textContent),words.save,apply)
    else apply()
  }
}

const eventText={
  enableWebPush:t('Browser notifications enabled or updated','Browser-Mitteilungen aktiviert oder geändert'),
  disableWebPush:t('Browser notifications turned off','Browser-Mitteilungen ausgeschaltet'),
  joined:t('Device admitted','Gerät zugelassen'),requested:t('Access requested','Zugang angefragt'),
  approve:t('Device approved','Gerät freigegeben'),deny:t('Request declined','Anfrage abgelehnt'),
  suspend:t('Access suspended','Zugang pausiert'),resume:t('Access restored','Zugang wiederhergestellt'),
  revoke:t('Access revoked','Zugang gesperrt'),label:t('Nickname updated','Spitzname geändert'),
  issued:t('Invitation created','Einladung erstellt'),cancel:t('Invitation cancelled','Einladung zurückgezogen'),
  redeemed:t('Invitation used','Einladung eingelöst'),policy:t('Settings changed','Einstellungen geändert'),
  pausePeer:t('Relay paused','Relay pausiert'),resumePeer:t('Relay pause removed','Relay-Pause aufgehoben'),
  cleanup:t('Cleanup completed','Bereinigung beendet')
}
const events=()=>[...(snapshot.registry.events||[])].reverse()
function eventRows(limit,list=events()){
  if(!list.length)return [para(t('You’ll see new requests and admin changes here.','Neue Anmeldungen und Änderungen erscheinen hier.'))]
  return list.slice(0,limit).map(e=>{
    const m=snapshot.registry.devices[e.ref]
    const name=m?.label||m?.name
    const who=e.kind.startsWith('admin.')?[e.ref,e.detail].filter(Boolean).join(' · '):e.kind==='policy'?e.detail?.split(',').map(method).join(', ')||t('Registration closed','Registrierung geschlossen'):
      e.ref?((name?name+' · ':'')+(m?requestRef(e.ref):short(e.ref))):''
    const glyph=['issued','cancel','redeemed'].includes(e.kind)?'invitations':m?'devices':'access'
    const when=el('time','',date(e.at));when.dateTime=new Date(e.at*1000).toISOString()
    return div('event',text(icon(glyph),'avatar'),div('',bold(eventText[e.kind]||adminEventName(e.kind)||e.kind),text([e.actor,who].filter(Boolean).join(' · '),'sub ellipsis')),when)
  })
}
function activityPage(){
  const list=events()
  const rows=box()
  $('body').append(para(t('The latest 150 access changes are saved on this relay. The log excludes messages, invitation codes and sign-in codes.','Die letzten 150 Zugangsänderungen werden gespeichert. Nachrichten, Einladungscodes und Anmeldecodes sind ausgeschlossen.')),rows)
  paged(rows,list,items=>eventRows(15,items),t('No changes recorded.','Keine Änderungen protokolliert.'),15)
}
function exportLog(){
  const blob=new Blob([JSON.stringify(events(),null,2)],{type:'application/json'})
  const url=URL.createObjectURL(blob)
  const link=el('a')
  link.download='relay-activity.json';link.href=url
  link.click()
  setTimeout(()=>URL.revokeObjectURL(url),2000)
}
function federationPanel(s){
  const status={
    allowed:t('Allowed','Zugelassen'),paused:t('Paused here','Hier pausiert'),
    backoff:t('Retrying later','Späterer Versuch'),limited:t('Limit reached','Limit erreicht'),
    held:t('Address paused','Adresse pausiert'),retired:t('Removed · pause retained','Entfernt · Pause bleibt bestehen')
  }
  const panel=box(el('h2','',t('Other relays','Andere Relays')),
    small(t('Members can chat with people on these services. Pausing one stops new exchanges here. Waiting messages may be sent when you reconnect.',
      'Mitglieder können mit Personen auf diesen Diensten chatten. Eine Pause stoppt den Austausch hier. Beim Fortsetzen können wartende Nachrichten zugestellt werden.')))
  for(const p of s.peers){
    const paused=['paused','retired'].includes(p.state)
    const label=paused?t('Remove pause','Pause aufheben'):t('Pause relay','Relay pausieren')
    const summary=div('peerIdentity',bold(p.origin),sub((p.writer?t('Manages shared usernames · ','Verwaltet gemeinsame Nutzernamen · '):'')+status[p.state]),
      small(t('Queued ','Wartend ')+number(p.queued)+' · '+t('Refused ','Abgelehnt ')+number(p.denied)))
    if(p.state==='backoff')summary.append(small(p.retryAt>s.now?t('Next attempt after ','Neuer Versuch nach ')+date(p.retryAt):t('Waiting for next delivery','Nächste Zustellung abwarten')))
    const key=el('details','',el('summary','',t('Public key','Öffentlicher Schlüssel')),code(p.key))
    summary.append(key)
    const change=()=>{
      const message=paused?
        t('Unexpired mail may leave this relay immediately if the signed policy still permits this key. Check the operator and key first.',
          'Gültige Nachrichten können sofort weitergeleitet werden, wenn der Schlüssel noch zugelassen ist. Prüfe zuerst Betreiber und Schlüssel.'):
        t('Stop exchanging private mail and requests with this relay. This also pauses connections to its address. Already delivered copies remain.',
          'Private Nachrichten und Anfragen mit diesem Relay werden angehalten. Dies gilt auch für seine Adresse. Zugestellte Kopien bleiben erhalten.')
      const body=stack(bold(p.origin),el('code','dialogCode',p.key),para(message))
      if(p.writer&&!paused)body.append(warning(t('Pausing the writer also suspends shared lookup and new requests until trust is restored.',
        'Eine Pause der Verzeichnisleitung stoppt auch die gemeinsame Suche und neue Anfragen, bis das Vertrauen wiederhergestellt ist.')))
      ask(label+'?',body,label,()=>run(paused?'resumePeer':'pausePeer',{id:p.key,peerRevision:s.peerRevision},
        paused?t('Pause removed.','Pause aufgehoben.'):t('Relay paused here.','Relay hier pausiert.')),true)
    }
    panel.append(div('peerLine',summary,owner()&&p.state!=='held'?btn(label,change,paused?'outline':'danger'):null))
  }
  return panel
}
function servicePage(){
  const s=snapshot
  const admin=s.isolated?t('Private admin address','Separater lokaler Port'):t('Shared with relay','Gemeinsamer Port')
  const check=k=>k?t('Configured','Konfiguriert'):t('Not configured','Nicht konfiguriert')
  const limits=devices().filter(m=>m.state!=='revoked').length>=policy().members||s.slots>=s.capacity||s.media.bytes>=s.mediaLimit||s.full
  if(s.snapshotLimit&&s.snapshotUsed>=s.snapshotLimit*.9)
    $('body').append(warning(t('The directory download budget is nearly used up. Check mirror freshness.','Das Downloadlimit des Verzeichnisses ist fast erreicht. Prüfe die Aktualität der Kopien.')))
  if(s.mediaTransferLimit&&s.mediaTransferred>=s.mediaTransferLimit*.9)
    $('body').append(warning(t('Media traffic is near or at the monthly limit. An undelivered file may hold later messages in the same queue.','Das monatliche Medienlimit ist fast oder ganz erreicht. Eine ausstehende Datei kann spätere Nachrichten derselben Warteschlange aufhalten.')))
  if(limits)$('body').append(warning(t('A device, connection, queue or attachment limit is full. Check capacity below.','Ein Limit für Geräte, Verbindungen, Warteschlangen oder Anhänge ist erreicht.')))
  if(s.storageError)$('body').append(warning(issues.storage))
  if(s.mailError)$('body').append(warning(t('The last email code didn’t go through. Check the email settings on the server.','Die letzte Bestätigungsmail konnte nicht versendet werden. Prüfe SMTP.')))
  if(s.directoryExpiry&&s.directoryExpiry-s.now<30*86400)
    $('body').append(warning(t('Renew the signed directory policy. Expired policies pause lookup, requests and delivery between relays.','Verzeichnisrichtlinie erneuern. Bei Ablauf pausieren Suche, Anfragen und die Zustellung zwischen Relays.')))
  const directory={local:t('This service only','Nur dieser Dienst'),issuer:t('Shared directory · primary','Gemeinsames Verzeichnis · primär'),mirror:t('Shared directory · mirror','Gemeinsames Verzeichnis · Kopie'),stale:t('Updates needed','Aktualisierung erforderlich')}
  const diagnostics=box(el('h2','',t('Relay status','Relay-Status')),
    el('details','',el('summary','',t('What can people do here?','Was ist hier möglich?')),
      para(s.federation?t('People can request a private chat across approved services. Both people still have to agree.','Private Chats sind zwischen zugelassenen Diensten möglich. Beide Personen müssen zustimmen.'):
        t('People need to use this service to chat with each other. You can still invite someone to join.','Für gemeinsame Chats brauchen beide diesen Dienst. Du kannst andere dazu einladen.')),
      para(t('A handle is a name like @petra. A shared directory helps people find names on other services. Finding a name never grants access to a chat.',
        'Ein Nutzername wie @petra kann über ein gemeinsames Verzeichnis auch auf anderen Diensten gefunden werden. Das gibt keinen Zugang zum Chat.')),
      para(t('HTTPS protects the connection to this server. Only share an address that opens with https:// and shows no security warning.',
        'HTTPS schützt die Verbindung zum Server. Teile nur Adressen, die mit https:// beginnen und ohne Sicherheitswarnung geöffnet werden.'))),
    info([[t('Handles','Nutzernamen'),directory[s.directory]||words.none],s.directoryExpiry&&[t('Directory policy expires','Verzeichnisrichtlinie endet'),date(s.directoryExpiry)],s.directoryExpiry&&[t('Directory version / revision','Verzeichnisversion / Stand'),s.checkpoint],s.publicURL&&[t('Relay address','Relay-Adresse'),s.publicURL],[t('Started','Gestartet'),date(s.started)],[t('Last refresh','Letzte Aktualisierung'),date(s.now)],
      [t('Private chats','Private Chats'),s.federation?t('Across participating relays','Zwischen teilnehmenden Relays'):t('This relay only','Nur dieses Relay')],
      [t('Connection','Transport'),s.tls?'HTTPS':'HTTP'],[t('Administration','Verwaltung'),admin],
      [t('Email delivery','E-Mail-Versand'),check(s.options.includes('email'))],
      [t('Sign-in services','Anmeldedienste'),Object.keys(s.providers).map(method).join(', ')||words.none]]),
    small(t('Sign-in details and security certificates stay on the server. Send a test message to check delivery.','Zugangsdaten verbleiben auf dem Server. Die Konfiguration garantiert keine Zustellung.')))
  const clean=btn(verbs.cleanup,()=>ask(verbs.cleanup+'?',para(t('Removes expired data and permanently revoked mailboxes. Active conversations and suspended devices keep their unexpired data.','Entfernt abgelaufene Daten und gesperrte Postfächer. Gültige Daten aktiver und pausierter Geräte bleiben.')),
    verbs.cleanup,()=>run('cleanup',{},t('Cleanup completed.','Bereinigung beendet.'))),'outline')
  const delivery=box(heading(t('Storage and delivery','Speicher und Zustellung'),owner()?clean:null),
    info([[t('Requests limited since startup','Begrenzte Anfragen seit Start'),number(s.declined||0)],
      [t('Queued messages','Nachrichten in Zustellung'),s.queued+' · '+bytes(s.queuedBytes)],
      (s.federation||s.forwarding)&&[t('Waiting for other relays','Warten auf andere Relays'),s.forwarding],
      [t('Message alerts','Push-Dienst'),s.push?.enabled?t('Enabled','Aktiv'):t('Off','Aus')],
      s.push?.methods?.length>0&&[t('Push options','Push-Optionen'),s.push.methods.map(v=>({apns:'Apple',fcm:'Firebase',unified:'UnifiedPush',web:'Web Push',simulated:t('Simulation only','Nur Simulation')})[v]).join(', ')],
      s.push?.enabled&&[t('Devices signed up for alerts','Geräte mit Hinweisen'),s.push.registrations],
      s.push?.enabled&&[t('Accepted / failed / dropped','Angenommen / Fehler / verworfen'),[s.push.sent,s.push.failed,s.push.dropped].join(' / ')],
      s.peerRevision&&[t('Monthly directory downloads','Monatliche Verzeichnisdownloads'),s.snapshotLimit?bytes(s.snapshotUsed)+' / '+bytes(s.snapshotLimit):t('No limit','Kein Limit')],
      [t('Monthly media budget','Monatliches Downloadlimit'),s.mediaTransferLimit?bytes(s.mediaTransferLimit):t('No limit','Kein Limit')],
      [t('Full queues','Volle Warteschlangen'),s.full],[t('Unclaimed connections','Unbestätigte Verbindungen'),s.unclaimed],
      [t('Stored attachments','Gespeicherte Anhänge'),s.media.count],[t('Expired records and files','Abgelaufene Einträge und Dateien'),s.expired+s.media.expired],
      [t('Keep undelivered messages for','Aufbewahrung offener Nachrichten'),policy().hours+' '+words.hour]]),
    small(t('Automatic cleanup runs every minute. Limits are 256 records per mailbox and 8 MiB per file.','Automatische Bereinigung jede Minute. Maximal 256 Einträge je Postfach und 8 MiB je Datei.')))
  const credits=el('a','',t('Licenses and credits','Lizenzen und Mitwirkende'))
  credits.href='legal/credits.txt'
  credits.target='_blank'
  credits.rel='noopener noreferrer'
  diagnostics.append(credits)
  $('body').append(browserNotifications())
  const usage=usagePanel()
  if(usage)$('body').append(usage)
  if(s.peers?.length)$('body').append(federationPanel(s))
  $('body').append(div('split',diagnostics,capacity()),delivery,
    box(el('h2','',t('Backup and recovery','Sicherung und Wiederherstellung')),
      para(t('For Docker, run bash sprigs backup in the deployment folder and secure backup.key separately. For other installations, stop the relay, then back up the entire private data directory and operator token separately. Restore them together to one host before restarting. Never run two writers against the same directory.','Für Docker nutze bash sprigs backup im Installationsordner und verwahre backup.key separat. Sonst stoppe das Relay. Sichere Datenverzeichnis und Verwaltungsschlüssel getrennt. Stelle beides gemeinsam auf einem Host wieder her. Nur ein Prozess darf das Verzeichnis nutzen.'))))
}

$('context').textContent=t('Relay administration','Relay-Verwaltung')
$('nav').setAttribute('aria-label',$('context').textContent)
$('welcome').textContent=location.search==='?setup'?t('Set up your relay','Relay einrichten'):t('Manage this relay','Relay verwalten')
$('keyLabel').textContent=t('Admin access key','Verwaltungsschlüssel')
$('unlock').textContent=t('Unlock','Entsperren')
$('helpTitle').textContent=t('Where do I find my access key?','Wo finde ich den Schlüssel?')
$('helpText').textContent=t('Use the private key for the dashboard, never a chat invitation. With Docker, run bash sprigs token in the installation folder on the server. If another admin set this up, ask for your own access.','Für Docker verwende bash sprigs token im Installationsordner. Verwende deinen persönlichen Schlüssel oder bei Einzelverwaltung die private Datei aus -operator-file oder den Wert RELAY_ADMIN auf dem Server. Ein Einladungscode gibt keinen Zugriff.')
if(location.search==='?setup'){
  $('helpText').textContent=t('In the deployment folder, run bash sprigs token on the server. Keep this key private. You will need it again to manage the relay.',
    'Führe auf dem Server im Installationsordner bash sprigs token aus. Bewahre diesen Schlüssel für die spätere Verwaltung sicher auf.')
}
$('destination').textContent=location.host
$('host').append(icon('service'),location.host)
$('idleText').textContent=t('Locks after 10 minutes of inactivity','Sperre nach 10 Minuten Inaktivität')
control($('lock'),words.lock,'lock')
control($('lockCompact'),words.lock,'lock',true)
control($('menu'),t('Navigation','Navigation'),'menu',true)
control($('refresh'),words.refresh,'refresh')
control($('close'),words.close,'close',true)
$('close').onclick=close
dialog.oncancel=e=>{e.preventDefault();if(!$('savedCode'))close()}
$('menu').onclick=()=>menu(!$('rail').classList.contains('expanded'))
document.addEventListener('keydown',e=>{if(e.key==='Escape')menu(false)})
$('signin').onsubmit=e=>{
  e.preventDefault()
  if(flight||$('tokenForm').hidden)return
  $('signinError').textContent=''
  token=$('secret').value.trim()
  $('secret').value=''
  if(!token)return
  lastActive=0
  active()
  run()
}
$('lock').onclick=$('lockCompact').onclick=()=>lock()
$('refresh').onclick=()=>withoutEdits(()=>run())
for(const event of ['pointerdown','keydown','input'])window.addEventListener(event,active,{capture:true})
window.addEventListener('pagehide',()=>lock())
document.addEventListener('visibilitychange',()=>{
  if(!document.hidden&&token&&Date.now()-lastActive>=idleMs)lock()
})
window.addEventListener('beforeunload',event=>{
  if(dirty){event.preventDefault();event.returnValue=true}
})
function refreshUsage(){
  if(!document.hidden&&snapshot&&!flight&&!dialog.open&&!dirty&&['overview','service'].includes(section)&&!$('body').contains(document.activeElement)&&!$('body').querySelector('details[open]'))run('status',{},null,true)
}
setInterval(refreshUsage,30000)
