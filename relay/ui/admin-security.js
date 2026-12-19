'use strict'

// Only a server-issued, short-lived session stays in page memory. Enrollment
// fragments are cleared before any WebAuthn ceremony or external navigation.
const securityURL='/v3/console'
let initialLink=new URLSearchParams(location.hash.slice(1)).get('join')
if(location.hash)history.replaceState(null,'',location.pathname+location.search)
const securityRoles=[['viewer',t('Read only','Nur Lesen')],['registrar',t('Registration','Zulassung')],['owner',t('Owner','Inhaber')]]
const roleName=value=>securityRoles.find(([r])=>r===value)?.[1]
const passkeyMessages={
 invalidPasskey:t('The link or credential is invalid or expired. Try again with a fresh link or the right passkey.','Link oder Schlüssel ungültig oder abgelaufen. Verwende einen neuen Link oder den passenden Passkey.'),
 badDomain:t('Use a separate hostname such as manage.example.org.','Verwende einen anderen Hostnamen wie manage.example.org.'),
 badName:t('Choose a unique name, 1–48 letters or digits. Dots, hyphens and underscores are allowed.','Wähle einen eindeutigen Namen mit 1–48 Zeichen. Erlaubt sind Buchstaben, Ziffern, Punkt, Bindestrich und Unterstrich.'),
 cannotChange:t('This change is unavailable. Check your permissions and refresh.','Änderung nicht möglich. Prüfe deine Rechte und aktualisiere.'),
 unavailable:t('Use Safari on your iPhone or a browser with passkey support.','Nutze Safari auf dem iPhone oder einen Browser mit Passkey-Unterstützung.'),
 denied:t('Sign-in failed or expired. Please sign in again.','Anmeldung fehlgeschlagen oder abgelaufen. Bitte erneut anmelden.'),
 storage:issues.storage
}
function securityProblem(err){
 if(err.name==='NotAllowedError'||err.name==='AbortError')return t('Cancelled. Try again when ready.','Abgebrochen. Du kannst es erneut versuchen.')
 if(err.name==='InvalidStateError')return t('This passkey already exists. Try a different device or security key.','Dieser Passkey existiert bereits. Nutze ein anderes Gerät.')
 return passkeyMessages[err.message]||t('Could not complete the request. Check the connection and try again.','Vorgang fehlgeschlagen. Prüfe die Verbindung und versuche es erneut.')
}
const raw64=value=>Uint8Array.from(atob(value.replaceAll('-','+').replaceAll('_','/')),ch=>ch.charCodeAt(0))
const as64=value=>btoa(String.fromCharCode(...new Uint8Array(value))).replaceAll('/','_').replaceAll('+','-').replaceAll('=','')
function credentialData(key){
 const r=key.response,response={clientDataJSON:as64(r.clientDataJSON)}
 if(r.attestationObject){
  response.attestationObject=as64(r.attestationObject)
  if(r.getTransports)response.transports=r.getTransports()
 }else{
  response.authenticatorData=as64(r.authenticatorData)
  response.signature=as64(r.signature)
  if(r.userHandle)response.userHandle=as64(r.userHandle)
 }
 return {id:key.id,type:key.type,rawId:as64(key.rawId),clientExtensionResults:key.getClientExtensionResults(),
   authenticatorAttachment:key.authenticatorAttachment||undefined,response}
}
let ceremony=null
async function usePasskey(ticket,create=false){
 if(!window.PublicKeyCredential||!navigator.credentials)throw Error('unavailable')
 const options=ticket.options.publicKey
 const pk={...options,challenge:raw64(options.challenge)}
 if(pk.user)pk.user={...pk.user,id:raw64(pk.user.id)}
 for(const k of ['allowCredentials','excludeCredentials']){
  if(pk[k])pk[k]=pk[k].map(o=>({...o,id:raw64(o.id)}))
 }
 ceremony=new AbortController()
 const controller=ceremony,serial=epoch
 try{
  const args={publicKey:pk,signal:controller.signal}
  const key=create?await navigator.credentials.create(args):await navigator.credentials.get(args)
  if(serial!==epoch||!key)throw Error('denied')
  return await securityPost({action:'finish',id:ticket.challenge,credential:credentialData(key)})
 }finally{if(ceremony===controller)ceremony=null}
}
async function securityPost(data,keepalive=false){
 const serial=epoch
 const res=await fetch(securityURL,{method:'POST',headers:{'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},
  body:JSON.stringify(data),redirect:'error',cache:'no-store',credentials:'same-origin',keepalive})
 const reply=await res.json().catch(()=>({}))
 if(serial!==epoch)throw Error('denied')
 if(!res.ok){
  if(res.status===404&&data.action==='options')return {legacy:true}
  if(res.status===403&&token&&snapshot?.security?.user)lock(passkeyMessages.denied)
  throw Error(reply.error||(res.status===403?'denied':'offline'))
 }
 return reply
}
async function verifyChange(intent){
 const serial=epoch
 const ticket=await securityPost({action:'beginStep',intent})
 if(serial!==epoch)throw Error('denied')
 await usePasskey(ticket)
}
function leaveConsole(){
 ceremony?.abort()
 if(token&&snapshot?.security?.user)securityPost({action:'logout'},true).catch(()=>{})
 $('passkeyGate').replaceChildren()
}
const formButton=(label,fn,style='primary')=>btn(label,async ev=>{
 const b=ev.currentTarget
 if(b.disabled)return
 const serial=epoch
 b.disabled=true
 $('signinError').textContent=''
 try{await fn()}catch(err){
  if(serial!==epoch)return
  if(gate.hidden||dialog.open)message(securityProblem(err),true)
  else $('signinError').textContent=securityProblem(err)
 }finally{b.disabled=false}
},style)
function passkeyPanel(title,...parts){
 $('tokenForm').hidden=true
 $('welcome').textContent=title
 $('passkeyGate').hidden=false
 $('passkeyGate').replaceChildren(stack(...parts))
}
function recoveryCard(secret,done){
 const saved=input('savedCode',t('I saved my recovery code','Code sicher verwahrt'),'checkbox')
 const proceed=btn(t('Continue','Weiter'),done,'primary')
 proceed.disabled=true
 saved.onchange=()=>{proceed.disabled=!saved.checked}
 return stack(para(t('Keep this one-use code offline, separate from your devices and backups. It can replace all your passkeys.','Verwahre den Einmalcode offline, getrennt von Geräten und Backups. Er kann alle deine Passkeys ersetzen.')),
  el('output','dialogCode',secret),copyButton(secret,t('Copy recovery code','Code kopieren')),
  el('label','check',saved,t('I saved my recovery code','Ich habe den Code sicher verwahrt')),proceed)
}
async function signedIn(reply){
 if(!reply.session)throw Error('denied')
 token=reply.session;lastActive=0;active()
 $('passkeyGate').replaceChildren()
 await run()
 if(reply.recovery&&snapshot)modal(t('Save your recovery code','Notfallcode sichern'),recoveryCard(reply.recovery,close))
}
function registrationScreen(invitation){
 const recover=!invitation
 const codeBox=input('recoveryCode',t('Recovery code','Notfallcode'),'password')
 const label=input('keyName',t('Passkey name','Passkey-Name'),'text',/iPhone/.test(navigator.userAgent)?'iPhone':t('My passkey','Mein Passkey'))
 label.maxLength=48
 const start=formButton(t('Create passkey','Passkey erstellen'),async()=>{
  const ticket=await securityPost({action:recover?'beginRecover':'beginJoin',label:label.value.trim(),code:invitation||codeBox.value.trim()})
  const proof=await usePasskey(ticket,true)
  codeBox.value=''
  passkeyPanel(t('Confirm your passkey','Passkey bestätigen'),para(t('Sign in once to verify your new passkey before saving it.','Melde dich zur Bestätigung einmal mit dem neuen Passkey an.')),
   formButton(t('Confirm passkey','Passkey bestätigen'),async()=>signedIn(await usePasskey(proof))),
   btn(words.cancel,()=>location.reload(),'outline'))
 })
 passkeyPanel(recover?t('Recover access','Zugang wiederherstellen'):t('Set up your passkey','Passkey einrichten'),
  para(recover?t('A new passkey will replace your previous keys, work sign-in and active sessions.','Ein neuer Passkey ersetzt deine bisherigen Schlüssel, Firmenanmeldung und aktiven Sitzungen.'):
  t('Use Face ID, Touch ID or your device lock to manage this relay. Your biometric data stays on your device.','Nutze Face ID, Touch ID oder die Gerätesperre. Biometrische Daten bleiben auf deinem Gerät.')),
  recover?field(codeBox.getAttribute('aria-label'),codeBox):null,
  field(label.getAttribute('aria-label'),label),start,
  btn(words.cancel,()=>location.reload(),'outline'))
}
async function loginOptions(join){
 const serial=epoch
 if(join){registrationScreen(join);return}
 if(location.search==='?setup')return
 try{
  const options=await securityPost({action:'options'})
  if(serial!==epoch||token)return
  if(!options.enabled&&!options.remote){$('tokenForm').hidden=false;return}
  if(options.origin&&options.origin!==location.origin){
   const link=el('a','consoleLink',t('Open dashboard','Verwaltung öffnen'));link.href=options.origin+'/admin'
   passkeyPanel(t('Passkeys enabled','Passkeys aktiviert'),para(t('Use your registered address to sign in.','Melde dich über die registrierte Adresse an.')),link)
   return
  }
  if(!options.enabled){passkeyPanel(t('Complete setup','Einrichtung abschließen'),para(t('Open the one-use link from the private console.','Öffne den Einmallink aus der privaten Verwaltung.')));return}
  passkeyPanel(t('Relay administration','Relay-Verwaltung'),
   para(t('Sign in with Face ID, Touch ID or your device lock.','Melde dich mit Face ID, Touch ID oder deiner Gerätesperre an.')),
   formButton(t('Sign in with a passkey','Mit Passkey anmelden'),async()=>signedIn(await usePasskey(await securityPost({action:'beginLogin'})))),
   options.work?formButton(t('Use work account','Firmenkonto nutzen'),async()=>{location.assign((await securityPost({action:'workStart'})).url)},'outline'):null,
   btn(t('Use recovery code','Notfallcode verwenden'),()=>registrationScreen(''),'text'))
  if(location.search==='?work'||location.search==='?denied'){
   const success=location.search==='?work';history.replaceState(null,'',location.pathname)
   if(success)await signedIn(await securityPost({action:'workFinish'}))
   else $('signinError').textContent=passkeyMessages.denied
  }
 }catch(err){
  if(serial===epoch&&$('tokenForm').hidden)$('signinError').textContent=securityProblem(err)
 }
}
function protectBanner(){
 return div('box protect',div('',bold(t('Secure your dashboard','Verwaltung absichern')),sub(t('Create a passkey to sign in from your phone or computer.','Melde dich per Passkey auf deinem Handy oder Computer an.'))),
  btn(t('Set up passkeys','Passkeys einrichten'),()=>go('security'),'primary','security'))
}
function showLink(result){
 const qr=result.qr?el('img','joinQR'):null
 if(qr){qr.src='data:image/png;base64,'+result.qr;qr.alt=t('One-use setup link','Einmallink zur Einrichtung')}
 const open=el('a','consoleLink',t('Open on this device','Auf diesem Gerät öffnen'))
 open.href=result.link;open.target='_blank';open.rel='noreferrer noopener'
 modal(t('Register a passkey','Passkey registrieren'),
  para(qr?t('Scan with the iPhone Camera and open in Safari.','Mit der iPhone-Kamera scannen und in Safari öffnen.'):t('Use this link on the computer with the private connection.','Auf dem Computer mit der privaten Verbindung öffnen.')),
  qr,small(t('One use · expires ','Einmalig · gültig bis ')+date(result.until)),
  hint(t('Anyone with this link can enroll. Share it privately with the intended administrator only.','Jeder mit dem Link kann sich anmelden. Teile ihn nur privat mit der vorgesehenen Person.')),
  buttons(copyButton(result.link,t('Copy setup link','Einrichtungslink kopieren')),open))
}
function bootstrapPanel(){
 const name=input('adminName',t('Your administrator name','Dein Verwaltungsname'),'text')
 name.maxLength=48;name.autocapitalize='none';name.spellcheck=false
 const domain=input('adminDomain',t('Dashboard hostname','Hostname der Verwaltung'),'text')
 domain.maxLength=253;domain.autocapitalize='none';domain.spellcheck=false;domain.placeholder='manage.example.org'
 const remote=input('phoneAccess',t('Enable iPhone access','iPhone-Zugang aktivieren'),'checkbox')
 const terms=input('adminTerms',t('I control this domain','Ich verwalte diese Domain'),'checkbox')
 const more=stack(field(domain.getAttribute('aria-label'),domain,t('Create a DNS-only record pointing to this server. Use a separate hostname from the chat address.','Lege einen DNS-Eintrag direkt für diesen Server an. Verwende eine andere Adresse als für den Chat.')),
  el('label','check',terms,t('I control this name and accept the Let’s Encrypt terms. The dashboard sign-in page and hostname will be public.','Ich verwalte diese Domain und akzeptiere die Bedingungen von Let’s Encrypt. Anmeldeseite und Hostname werden öffentlich.')))
 more.hidden=true
 remote.onchange=()=>{more.hidden=!remote.checked}
 const action=formButton(t('Get setup link','Einrichtungslink erstellen'),async()=>{
  if(remote.checked&&(!terms.checked||!domain.value.trim()))throw Error('badDomain')
  const result=await securityPost({action:'bootstrap',name:name.value.trim(),domain:remote.checked?domain.value.trim():'',terms:remote.checked})
  showLink(result)
 })
 return box(el('h2','',t('Create the first owner','Ersten Inhaber anlegen')),
  para(t('Use Face ID, Touch ID or your screen lock to sign in. After you confirm your first passkey, the old admin access key stops working.','Melde dich per Face ID, Touch ID oder Gerätesperre an. Nach dem Bestätigen des ersten Passkeys gilt der Verwaltungsschlüssel nicht mehr.')),
  field(name.getAttribute('aria-label'),name),snapshot.security.phone?
  el('label','check',remote,t('Enable iPhone access with a separate HTTPS address','iPhone-Zugang über eigene HTTPS-Adresse aktivieren')):null,
  more,small(t('If you only manage this from your computer, leave phone access off. Choose an address you can keep. Save the recovery code somewhere safe.','Ohne iPhone-Zugang bleibt die Verwaltung auf localhost über die private Verbindung. Sichere anschließend deinen Notfallcode.')),
  action)
}

const adminEvents={
 login:['Signed in','Angemeldet'],enrolled:['Administrator enrolled','Verwaltung eingerichtet'],addedKey:['Passkey added','Passkey hinzugefügt'],
 recovered:['Access recovered','Zugang wiederhergestellt'],newAdmin:['Administrator invited','Verwaltungseinladung erstellt'],addKey:['Passkey link created','Passkey-Link erstellt'],
 cancelGrant:['Setup link cancelled','Einrichtungslink widerrufen'],removeAdmin:['Administrator removed','Verwaltungszugang entfernt'],
 changeRole:['Role changed','Rolle geändert'],removeKey:['Passkey removed','Passkey entfernt'],renameKey:['Passkey renamed','Passkey umbenannt'],
 workAccount:['Work sign-in changed','Firmenanmeldung geändert'],rotateRecovery:['Recovery code replaced','Notfallcode ersetzt'],endSession:['Session ended','Sitzung beendet']
}
function adminEventName(kind){const pair=adminEvents[kind.replace(/^admin\./,'')];return pair?t(...pair):''}
async function securityChange(data){
 const serial=epoch
 await verifyChange(JSON.stringify(data))
 if(serial!==epoch)return
 const result=await securityPost(data)
 if(serial!==epoch)return
 close()
 if(data.action==='workAccount'&&data.id===snapshot.security.user){lock();return}
 await run()
 if(!snapshot)return
 if(result.recovery)modal(t('Save your recovery code','Notfallcode sichern'),recoveryCard(result.recovery,close))
 else if(result.link)showLink(result)
 else message(adminEventName('admin.'+data.action))
}
function confirmSecurity(title,explanation,data,danger=false){
 modal(title,para(explanation),small(t('Confirm this change with your passkey.','Bestätige die Änderung mit deinem Passkey.')),
  buttons(btn(words.cancel,close,'outline'),formButton(title,()=>securityChange(data),danger?'danger':'primary')))
}
function inviteAdmin(){
 const name=input('newName',t('Administrator name','Verwaltungsname'))
 name.maxLength=48;name.autocapitalize='none'
 const role=select('newRole',t('Role','Rolle'),securityRoles)
 modal(t('Invite administrator','Zur Verwaltung einladen'),field(name.getAttribute('aria-label'),name),field(role.getAttribute('aria-label'),role),
  para(t('Read only can view devices and logs. Registration can also approve devices and issue tickets. Owners have full control.','Nur Lesen zeigt Geräte und Protokolle. Zulassung darf auch Geräte freigeben und Codes ausstellen. Inhaber haben vollen Zugriff.')),
  formButton(t('Create setup link','Einrichtungslink erstellen'),()=>securityChange({action:'newAdmin',name:name.value.trim(),role:role.value})))
}
function keySettings(user,key){
 const name=input('renameKey',t('Passkey name','Passkey-Name'),'text',key.label)
 name.maxLength=48
 const data={id:user.id,code:key.id}
 modal(key.label,field(name.getAttribute('aria-label'),name),
  formButton(t('Rename passkey','Passkey umbenennen'),()=>securityChange({...data,action:'renameKey',label:name.value.trim()}),'outline'),
  key.current||user.keys.length===1?small(t('Keep one passkey and sign in with a different one before removing the current key.','Ein Passkey muss bleiben. Melde dich vor dem Entfernen mit einem anderen Schlüssel an.')):
  btn(t('Remove passkey','Passkey entfernen'),()=>confirmSecurity(t('Remove passkey','Passkey entfernen'),
    t('All copies of this passkey and sessions using it will lose access.','Alle Kopien dieses Passkeys und seine Sitzungen verlieren den Zugriff.'),{...data,action:'removeKey'},true),'danger'))
}
function managePerson(u){
 const mine=u.id===snapshot.security.user
 const parts=[]
 if(!mine){
  const role=select('adminRole',t('Role','Rolle'),securityRoles)
  role.value=u.role
  parts.push(field(role.getAttribute('aria-label'),role),formButton(t('Change role','Rolle ändern'),()=>securityChange({action:'changeRole',id:u.id,role:role.value}),'outline'))
 }
 for(const key of u.keys)parts.push(btn(key.label,()=>keySettings(u,key),'outline','security'))
 if(snapshot.security.work){
  const subject=input('subject',t('Work account identifier','Firmenkonto-Kennung'))
  subject.maxLength=255;subject.autocapitalize='none';subject.spellcheck=false
  if(!u.work)parts.push(field(subject.getAttribute('aria-label'),subject,t('Ask your IT team for the exact “sub” value for this person and Sprigs. Don’t guess or enter their email address.','Verwende den exakten sub-Wert des Identitätsanbieters. Prüfe ihn direkt mit der IT.')))
  parts.push(formButton(u.work?t('Disconnect work account','Firmenkonto trennen'):t('Connect work account','Firmenkonto verbinden'),()=>{
   if(!u.work&&!subject.value.trim())throw Error('cannotChange')
   return securityChange({action:'workAccount',id:u.id,subject:u.work?'':subject.value.trim()})
  },'outline'))
 }
 if(!mine)parts.push(btn(t('Remove administrator','Verwaltungszugang entfernen'),()=>confirmSecurity(t('Remove administrator','Verwaltungszugang entfernen'),
  u.name+t(' will lose access immediately, including active sessions.',' verliert sofort den Zugriff, auch in aktiven Sitzungen.'),{action:'removeAdmin',id:u.id},true),'danger'))
 modal(u.name+' · '+roleName(u.role),...parts)
}
function securityPage(){
 const state=snapshot.security,body=$('body')
 if(state.bootstrap){body.append(bootstrapPanel());return}
 const me=state.users.find(u=>u.id===state.user)
 const row=(title,detail,action)=>div('securityRow',div('',bold(title),sub(detail)),action)
 const keys=box(heading(t('My passkeys','Meine Passkeys')),small(t('A synced passkey may be available on several devices. Removing it blocks every copy.','Ein synchronisierter Passkey kann auf mehreren Geräten liegen. Entfernen sperrt alle Kopien.')))
 for(const key of me.keys)keys.append(row(key.label+(key.current?t(' · In use',' · In Gebrauch'):''),t('Last verified ','Zuletzt bestätigt ')+date(key.used),
  btn(t('Manage','Verwalten'),()=>keySettings(me,key),'outline')))
 keys.append(buttons(btn(t('Add passkey','Passkey hinzufügen'),()=>confirmSecurity(t('Add passkey','Passkey hinzufügen'),
  t('Create a one-use link for a device you control.','Erstelle einen Einmallink für dein eigenes Gerät.'),{action:'addKey'}),'outline','plus')))
 if(owner()){
  const team=box(heading(t('Team access','Zugriffsrechte')),small(t('Only owners can invite administrators or change roles. Role and work account changes sign the affected person out.','Nur Inhaber ändern Rollen und laden ein. Änderungen an Rolle und Firmenkonto melden die Person ab.')))
  for(const u of state.users.sort((a,b)=>a.name.localeCompare(b.name)))team.append(row(u.name+(u.id===me.id?t(' · You',' · Du'):''),roleName(u.role)+(u.work?' · SSO':''),btn(t('Manage','Verwalten'),()=>managePerson(u),'outline')))
  team.append(buttons(btn(t('Invite administrator','Zur Verwaltung einladen'),inviteAdmin,'primary','plus')))
  if(state.work)team.append(small(t('Work sign-in is available. Choose Manage to connect an account.','Firmenanmeldung verfügbar. Wähle Verwalten, um ein Konto zu verbinden.')))
  body.append(team)
 }
 if(state.pending.length){
  const pending=box(heading(t('Pending setup links','Offene Einrichtungslinks')))
  for(const p of state.pending)pending.append(row(p.name,roleName(p.role)+' · '+date(p.until),btn(words.cancel,()=>confirmSecurity(t('Cancel link','Link widerrufen'),p.name,{action:'cancelGrant',id:p.id},true),'outline')))
  body.append(pending)
 }
 body.append(keys)
 const sessions=box(heading(t('Active sessions','Aktive Sitzungen')),small(t('Sessions expire after 10 minutes of inactivity or 8 hours in total. Lock ends the current session.','Sitzungen laufen nach 10 Minuten Inaktivität oder 8 Stunden ab. Sperren beendet die aktuelle Sitzung.')))
 for(const ss of state.sessions.sort((a,b)=>b.active-a.active)){
  const name=state.users.find(u=>u.id===ss.user)?.name
  sessions.append(row(name+' · '+ss.label,date(ss.active),ss.current?text(t('This session','Diese Sitzung'),'tag'):
   btn(t('End session','Sitzung beenden'),()=>confirmSecurity(t('End session','Sitzung beenden'),name+' · '+ss.label,{action:'endSession',id:ss.id},true),'outline')))
 }
 body.append(sessions,box(heading(t('Emergency recovery','Wiederherstellung')),para(t('Keep your code offline. Owners also need a code valid at the time of a backup to restore it.','Verwahre deinen Code offline. Inhaber benötigen zur Wiederherstellung auch den zum Sicherungszeitpunkt gültigen Code.')),
  buttons(btn(t('Replace recovery code','Notfallcode ersetzen'),()=>confirmSecurity(t('Replace recovery code','Notfallcode ersetzen'),
   t('Your old code will stop working for sign-in. Keep it with your offline records for older backups.','Der alte Code verliert seine Gültigkeit für die Anmeldung. Verwahre ihn für ältere Sicherungen.'),{action:'rotateRecovery'}),'outline'))))
}
if(location.protocol==='https:'&&location.pathname==='/ui/admin.html')$('tokenForm').hidden=true
loginOptions(initialLink)
initialLink=null
