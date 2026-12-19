'use strict'

// Loaded after the console helpers. This browser never receives a member's
// delivery address, or the private key the relay uses to contact providers.
const alertsTitle=t('Browser notifications','Browser-Mitteilungen')
const alertTest=t('Send test notification','Testmitteilung senden')
const enableAlerts=t('Enable browser notifications','Browser-Mitteilungen aktivieren')
const alertKeyHelp=t('Check the private data volume and restore the original web-push.pem from backup. Chat still works.',
  'Prüfe den privaten Datenspeicher und stelle web-push.pem aus der Sicherung wieder her. Der Chat funktioniert weiterhin.')
Object.assign(issues,{
  alertContact:t('Enter a contact email with a domain, such as admin@example.org.','Gib eine Kontaktadresse ein, etwa admin@example.org.'),
  alertKey:alertKeyHelp,
  alertCooldown:t('Wait 30 seconds between tests.','Warte 30 Sekunden zwischen Tests.'),
  alertTarget:t('This browser’s delivery service is unavailable. Refresh and try a supported browser.','Der Zustelldienst dieses Browsers ist nicht verfügbar. Aktualisiere die Seite und versuche einen anderen Browser.'),
  alertFailed:t('The relay could not deliver the test. Try again in a minute.','Das Relay konnte den Test nicht zustellen. Versuche es in einer Minute erneut.')
})

function testFailure(detail){
  if(!detail)return issues.alertFailed
  const {kind,status,reason}=detail
  switch(kind){
    case 'dns':return t('The relay could not find the delivery service. Check DNS on the relay server.',
      'Das Relay konnte den Zustelldienst nicht finden. Prüfe die DNS-Einstellungen des Servers.')
    case 'certificate':return t('The relay could not verify the delivery service’s certificate. Check the server clock and trusted certificates.',
      'Die Zertifikatsprüfung ist fehlgeschlagen. Prüfe Serverzeit und vertrauenswürdige Zertifikate.')
    case 'timeout':return t('The delivery service did not respond in time. Wait a minute and try again.',
      'Der Zustelldienst hat nicht rechtzeitig geantwortet. Warte eine Minute und versuche es erneut.')
    case 'connection':return t('The relay could not connect to the delivery service. Check outgoing HTTPS connections on the server.',
      'Das Relay konnte den Dienst nicht erreichen. Prüfe ausgehende HTTPS-Verbindungen am Server.')
    case 'prepare':return t('The relay could not prepare the test. Check the relay signing key.',
      'Das Relay konnte den Test nicht vorbereiten. Prüfe den Signaturschlüssel.')
    case 'address':return issues.alertTarget
  }
  if(!Number.isInteger(status))return issues.alertFailed
  const service=kind==='apple'?'Apple':kind==='gateway'?t('Push gateway','Push-Gateway'):t('Delivery service','Zustelldienst')
  let advice=t('The test was rejected. Share this error code with support.','Test abgelehnt. Teile dem Support diesen Fehlercode mit.')
  if(status===404||status===410||reason==='BadPath'||reason==='VapidPkHashMismatch'){
    advice=t('This delivery address is no longer valid for the relay. Reload the dashboard and try again.',
      'Diese Zustelladresse ist für das Relay ungültig. Lade die Seite neu und versuche es erneut.')
  }else if(status===401||status===403||reason==='BadJwtToken'){
    advice=t('The delivery service rejected the relay’s credentials. Check the contact email in Change settings and the server clock.',
      'Die Anmeldung des Relays wurde abgelehnt. Prüfe die Kontaktadresse unter Einstellungen ändern und die Serverzeit.')
  }else if(status===429||status>=500||reason==='IdleTimeout'){
    advice=t('The service is busy or unavailable. Wait a few minutes and try again.',
      'Der Dienst ist ausgelastet oder nicht verfügbar. Versuche es in einigen Minuten erneut.')
  }
  return advice+' ('+[service,'HTTP '+status,reason].filter(Boolean).join(' · ')+')'
}

function browserNotifications(compact=false){
  const p=snapshot.push,enabled=p.methods.includes('web'),stats=p.web||{}
  const editable=owner()&&['dashboard','repair'].includes(p.control)
  const status=p.control==='repair'?t('Needs attention','Prüfung nötig'):enabled?t('On','An'):t('Off','Aus')
  const label=text(status,'tag dot '+(enabled?'active':p.control==='repair'?'pending':''))
  const details=btn(t('Manage alerts','Hinweise verwalten'),()=>{
    go('service')
    $('webAlerts')?.scrollIntoView({block:'start'})
  },'outline')
  const subtitle=enabled?t('Browsers signed up · ','Angemeldete Browser · ')+number(p.webRegistrations):
    t('People need an open chat tab for alerts.','Für Hinweise ist ein offener Chat-Tab nötig.')
  if(compact)return div('box pad alertBar',div('stack',div('line',bold(alertsTitle),label),small(subtitle)),details)
  const card=box(heading(alertsTitle,label))
  card.id='webAlerts'
  if(testOpened&&owner()){
    const receipt=hint(t('You opened the test notification on this device.','Du hast die Testmitteilung auf diesem Gerät geöffnet.'))
    receipt.id='testOpened'
    receipt.setAttribute('role','status')
    card.append(receipt)
  }
  if(p.control==='repair')card.append(warning(alertKeyHelp))
  else if(p.control==='local')card.append(para(t('Use an HTTPS address for people joining from other devices. This local trial keeps notifications in the open tab.',
    'Für andere Geräte brauchst du eine HTTPS-Adresse. Im lokalen Test gibt es Hinweise nur im offenen Tab.')))
  else if(!enabled)card.append(para(t('Let people receive alerts when their chat tab is closed. Each person chooses whether to turn them on.',
    'Ermögliche Hinweise bei geschlossenem Chat-Tab. Jede Person entscheidet selbst, ob sie diese aktiviert.')))
  if(p.control==='external')card.append(small(t('Managed by your server’s push configuration. Change the provider file on the server to update it.',
    'Die Einstellungen werden über die Push-Konfiguration auf dem Server verwaltet.')))
  if(!enabled&&editable)card.append(buttons(btn(enableAlerts,()=>configureWebAlerts(false),'primary')))
  if(enabled){
    card.append(div('alertCounts',...[
      [t('Browsers signed up','Angemeldete Browser'),p.webRegistrations],
      [t('Accepted','Angenommen'),stats.accepted],
      [t('Failed','Fehler'),stats.failed],
      [t('Expired addresses','Verfallene Adressen'),stats.retired]
    ].map(([title,value])=>div('',bold(number(value||0)),small(title)))),
    small(t('Since restart, excluding tests. Accepted means the browser’s delivery service took the request. The phone may still be offline or silent.',
      'Seit dem Neustart, ohne Tests. Angenommen bedeutet, dass der Zustelldienst die Anfrage erhalten hat. Das Gerät kann offline oder stumm sein.')))
    if(!p.webRegistrations)card.append(hint(t('In the chat app, open Settings and choose “Get alerts with this tab closed”.',
      'Aktiviere in den Einstellungen der Chat-App Hinweise bei geschlossenem Tab.')))
    if(stats.lastFailure>(stats.lastAccepted||0))card.append(warning(t('The latest request failed. Check outbound HTTPS on the server and try a test here.','Die letzte Anfrage ist fehlgeschlagen. Prüfe ausgehendes HTTPS und sende einen Test.')))
    if(owner())card.append(alertControls(editable))
  }
  if(stats.tests||stats.accepted||stats.failed||stats.retired||stats.dropped){
    card.append(el('details','',el('summary','',t('Delivery details','Zustelldetails')),
      info([[t('Last accepted','Zuletzt angenommen'),stats.lastAccepted?date(stats.lastAccepted):'—'],
        [t('Last failure','Letzter Fehler'),stats.lastFailure?date(stats.lastFailure):'—'],
        [t('Skipped when busy','Bei Überlastung übersprungen'),stats.dropped],
        [t('Tests accepted / sent','Tests angenommen / gesendet'),stats.testAccepted+' / '+stats.tests]])))
  }
  card.append(el('details','',el('summary','',t('Not seeing an alert?','Keine Mitteilung?')),
    stack(para(t('On Mac, open System Settings → Notifications. Choose the dashboard website and enable banners or alerts and sound. Check Focus if alerts only appear in Notification Center.',
      'Auf dem Mac unter Systemeinstellungen → Mitteilungen die Website der Verwaltung auswählen. Banner oder Hinweise und Ton aktivieren. Wenn nur die Mitteilungszentrale etwas zeigt, prüfe Fokus.')),
    para(t('On iPhone, use Safari → Share → Add to Home Screen, then open Sprigs from its icon. Use iOS 16.4 or later. On Android, install the app from your browser menu.',
      'Auf dem iPhone ab iOS 16.4 in Safari „Teilen“ → „Zum Home-Bildschirm“ wählen. Öffne Sprigs über das Symbol. Auf Android über das Browsermenü installieren.')),
    para(t('Allow notifications in browser and phone settings. Check Focus or Do Not Disturb, battery restrictions and muted chats. A fully quit browser may stop receiving alerts.',
      'Erlaube Mitteilungen im Browser und auf dem Gerät. Prüfe Fokus, Energiesparmodus und stumme Chats. Nach vollständigem Beenden kann der Empfang aussetzen.')),
    para(t('Reopen the inbox at least weekly to keep its delivery address active. If needed, turn closed-tab alerts off and on again. Avoid clearing site data, which also removes your chats.',
      'Öffne den Posteingang mindestens wöchentlich. Schalte Hinweise bei Bedarf aus und wieder ein. Das Löschen der Websitedaten entfernt auch deine Chats.')))))
  return card
}

function configureWebAlerts(editing){
  const revision=snapshot.push.revision
  const email=input('contactEmail',t('Contact email','Kontaktadresse'),'email',snapshot.alertEmail||'')
  email.required=true
  email.maxLength=254
  email.placeholder='admin@example.org'
  const save=el('button','primary',editing?words.save:enableAlerts)
  const form=el('form','stack',
    para(t('Sprigs creates and keeps the signing key on this server. You won’t need an Apple or Firebase account.',
      'Sprigs erstellt und speichert den Signaturschlüssel auf diesem Server. Ein Apple- oder Firebase-Konto ist nicht nötig.')),
    field(email.getAttribute('aria-label'),email,t('Use a service address. Browser providers receive it to reach you about delivery problems.',
      'Nimm eine Dienstadresse. Browseranbieter erhalten sie für Rückfragen zur Zustellung.')),
    small(t('Providers receive a wake-up request and a browser address. Message text and sender names stay private.',
      'Anbieter erhalten eine Weckanfrage und die Browseradresse. Text und Absender bleiben privat.')),
    buttons(btn(words.cancel,close,'outline'),save))
  form.onsubmit=e=>{
    e.preventDefault()
    run('enableWebPush',{email:email.value.trim(),webRevision:revision},t('Browser notifications are on. Each person can now opt in from Settings.',
      'Browser-Mitteilungen sind an. Jede Person kann sie jetzt in den Einstellungen aktivieren.'))
  }
  if(editing){
    const pause=t('Turn off for everyone','Für alle ausschalten')
    form.append(btn(pause,()=>ask(pause+'?',para(t('Browser alerts will stop. Messages still arrive when people open the app. Existing registrations can resume if you turn alerts back on before they expire.',
      'Browser-Hinweise stoppen. Nachrichten kommen beim Öffnen an. Bei erneuter Aktivierung gelten noch gültige Anmeldungen weiter.')),pause,
      ()=>run('disableWebPush',{webRevision:revision},t('Browser notifications are off.','Browser-Mitteilungen sind aus.')),true),'danger'))
  }
  modal(alertsTitle,form)
}

// Only the status survives a dashboard redraw. The subscription belongs to
// one attempt and never becomes a member registration.
let alertAttempt,testOpened=false,pendingTestClick=false
// A click never supplies credentials, extends a session or discards edits.
navigator.serviceWorker?.addEventListener('message',e=>{
  if(e.data?.type!=='open-test-alert'||e.source?.scriptURL!==new URL('./admin-push-worker.js',location.href).href)return
  e.ports[0]?.postMessage('received')
  if(token&&Date.now()-lastActive>=idleMs)lock()
  pendingTestClick=true
  showTestClick()
})
function showTestClick(){
  if(!pendingTestClick||!snapshot||gate.hidden===false||dirty||dialog.open)return
  pendingTestClick=false
  if(!owner())return
  testOpened=true
  go('service')
  $('testOpened')?.scrollIntoView({block:'center'})
}
function clearAlertTest(){
  testOpened=pendingTestClick=false
  alertAttempt?.controller?.abort()
  alertAttempt=null
}
function alertControls(editable){
  const supported=window.isSecureContext&&navigator.serviceWorker&&window.PushManager&&window.Notification
  const send=btn(alertTest,testBrowser,'primary')
  send.id='sendBrowserTest'
  send.disabled=!supported||!!alertAttempt?.controller
  const status=el('div','hint',alertAttempt?.message)
  status.id='browserTestStatus'
  status.setAttribute('role','status')
  status.hidden=!alertAttempt
  const help=supported?t('Only this browser will receive the test. Confirm with your passkey if asked.',
    'Nur dieser Browser erhält den Test. Bestätige bei Bedarf mit deinem Passkey.'):
    t('Use a browser with notifications over HTTPS or localhost. On iPhone, open the dashboard from the Home Screen.',
    'Nutze einen Browser mit Mitteilungen über HTTPS oder localhost. Auf dem iPhone über den Home-Bildschirm öffnen.')
  return stack(buttons(send,editable?btn(t('Change settings','Einstellungen ändern'),()=>configureWebAlerts(true),'outline'):null),
    small(help),status)
}

async function testWorker(registration,signal){
  const worker=registration.installing||registration.waiting||registration.active
  if(!worker)throw Error('worker')
  if(worker.state==='activated')return
  return new Promise((resolve,reject)=>{
    const check=()=>{
      if(worker.state==='activated')resolve()
      if(worker.state==='redundant'||signal.aborted)reject(Error('worker'))
    }
    worker.addEventListener('statechange',check,{signal})
    signal.addEventListener('abort',check,{once:true})
    check()
  })
}

async function testBrowser(){
  if(alertAttempt?.controller||!owner())return
  const controller=new AbortController(),signal=controller.signal
  testOpened=false
  $('testOpened')?.remove()
  const attempt=alertAttempt={controller}
  const key=snapshot.alertKey,revision=snapshot.push.revision
  const update=message=>{
    if(alertAttempt!==attempt||signal.aborted)return
    attempt.message=message
    const status=$('browserTestStatus')
    if(status){
      status.textContent=message
      status.hidden=false
    }
  }
  $('sendBrowserTest').disabled=true
  let subscription,registration,verifying=false,sending=false,timer
  const timeout=setTimeout(()=>{
    update(t('The test timed out. Check the connection and try again.','Zeitüberschreitung. Prüfe die Verbindung und versuche es erneut.'))
    controller.abort()
  },120000)
  try{
    if(Notification.permission!=='granted'){
      update(t('Allow notifications for this dashboard.','Erlaube Mitteilungen für diese Verwaltung.'))
      if(Notification.permission==='denied'||await Notification.requestPermission()!=='granted')throw Error('permission')
    }
    signal.throwIfAborted()
    update(t('Preparing this browser…','Browser wird vorbereitet …'))
    registration=await navigator.serviceWorker.register('./admin-push-worker.js',{scope:'./admin-test/'})
    await testWorker(registration,signal)
    signal.throwIfAborted()
    const old=await registration.pushManager.getSubscription()
    if(old)await old.unsubscribe()
    signal.throwIfAborted()
    subscription=await registration.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:raw64(key)})
    signal.throwIfAborted()
    const confirmation=new Promise(resolve=>{
      navigator.serviceWorker.addEventListener('message',e=>{
        if(e.source!==registration.active)return
        if(e.data==='sprigs-test-shown')resolve('shown')
        if(e.data==='sprigs-test-blocked')resolve('blocked')
      },{signal})
      signal.addEventListener('abort',()=>resolve('stopped'),{once:true})
    })
    const progress=confirming=>{
      verifying=confirming
      update(confirming?t('Confirm with your passkey to send the test.','Bestätige den Test mit deinem Passkey.'):
        t('Sending the test…','Test wird gesendet …'))
    }
    sending=true
    progress(false)
    const result=await request('testWebPush',{webRevision:revision,endpoint:subscription.endpoint},signal,false,progress)
    if(!result.accepted)throw Error('alertFailed')
    clearTimeout(timeout)
    update(t('The provider accepted the test. Waiting up to a minute for this browser…',
      'Der Dienst hat den Test angenommen. Warte bis zu einer Minute auf diesen Browser …'))
    const outcome=await Promise.race([confirmation,new Promise(resolve=>{timer=setTimeout(()=>resolve('late'),60000)})])
    if(outcome==='shown')update(t('This browser received the test and requested an alert. If it was silent, check Focus and system notification settings.',
      'Dieser Browser hat den Test erhalten und eine Mitteilung angefordert. Prüfe bei Bedarf Fokus und Systemmitteilungen.'))
    if(outcome==='blocked')update(t('This browser received the test but could not display it. Check system notification settings.',
      'Dieser Browser konnte die erhaltene Mitteilung nicht anzeigen. Prüfe die Systemeinstellungen.'))
    if(outcome==='late')update(t('The provider accepted the test, but this browser did not confirm delivery. Check its connection and notification settings.',
      'Der Dienst hat den Test angenommen, aber der Browser hat den Empfang nicht bestätigt. Prüfe Verbindung und Mitteilungen.'))
  }catch(err){
    if(signal.aborted)return
    if(err.message==='unauthorized')return lock()
    if(verifying||err.message==='verify')update(t('Passkey confirmation was cancelled or failed. No test was sent. Try again.',
      'Passkey-Bestätigung abgebrochen oder fehlgeschlagen. Kein Test gesendet. Versuche es erneut.'))
    else if(err.message==='permission')update(t('Allow notifications for this dashboard in your browser settings, then try again.',
      'Erlaube Mitteilungen für diese Verwaltung in den Browsereinstellungen und versuche es erneut.'))
    else if(err.message==='alertFailed')update(testFailure(err.diagnostic))
    else if(sending)update(issues[err.message]||issues.offline)
    else update(t('This browser could not set up a delivery address. Check the connection and browser support.',
      'Dieser Browser konnte keine Zustelladresse einrichten. Prüfe die Verbindung und die Browserunterstützung.'))
  }finally{
    clearTimeout(timeout)
    clearTimeout(timer)
    controller.abort()
    await subscription?.unsubscribe().catch(()=>{})
    // Leave the worker installed for a later click in Notification Center.
    // The test subscription itself has already been withdrawn.
    if(alertAttempt===attempt){
      attempt.controller=null
      if($('sendBrowserTest'))$('sendBrowserTest').disabled=false
      if(token&&!dirty&&!dialog.open)await run('status',{},null,true)
    }
  }
}
