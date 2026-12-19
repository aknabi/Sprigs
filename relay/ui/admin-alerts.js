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
  alertFailed:t('The delivery service did not accept the test. Check the server’s internet connection and try again.','Der Zustelldienst hat den Test nicht angenommen. Prüfe den Internetzugang des Servers.')
})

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
    if(owner())card.append(buttons(btn(alertTest,showAlertTest,'primary'),
      editable?btn(t('Change settings','Einstellungen ändern'),()=>configureWebAlerts(true),'outline'):null))
  }
  if(stats.tests||stats.accepted||stats.failed||stats.retired||stats.dropped){
    card.append(el('details','',el('summary','',t('Delivery details','Zustelldetails')),
      info([[t('Last accepted','Zuletzt angenommen'),stats.lastAccepted?date(stats.lastAccepted):'—'],
        [t('Last failure','Letzter Fehler'),stats.lastFailure?date(stats.lastFailure):'—'],
        [t('Skipped when busy','Bei Überlastung übersprungen'),stats.dropped],
        [t('Tests accepted / sent','Tests angenommen / gesendet'),stats.testAccepted+' / '+stats.tests]])))
  }
  card.append(el('details','',el('summary','',t('Not seeing an alert?','Keine Mitteilung?')),
    stack(para(t('On iPhone, use Safari → Share → Add to Home Screen, then open Sprigs from its icon. Use iOS 16.4 or later. On Android, install the app from your browser menu.',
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

// The test subscription has its own scope. It cannot replace the inbox worker.
function showAlertTest(){
  const serial=epoch,key=snapshot.alertKey,revision=snapshot.push.revision
  const result=para('')
  result.setAttribute('role','status')
  const test=btn(t('Test this browser','Diesen Browser testen'),async()=>{
    test.disabled=true
    result.textContent=t('Waiting for this browser…','Warte auf diesen Browser …')
    let subscription,registration
    const controller=new AbortController()
    const timer=setTimeout(()=>{
      controller.abort()
      if(result.isConnected)result.textContent=t('Test timed out. Check browser permissions and try again.','Zeit abgelaufen. Prüfe die Berechtigungen und versuche es erneut.')
    },120000)
    const current=()=>epoch===serial&&result.isConnected&&dialog.open
    dialog.addEventListener('close',()=>controller.abort(),{once:true})
    try{
      if(await Notification.requestPermission()!=='granted')throw Error('permission')
      if(!current()||controller.signal.aborted)return
      registration=await navigator.serviceWorker.register('./admin-push-worker.js',{scope:'./admin-test/'})
      if(!current()||controller.signal.aborted)return
      const worker=registration.installing||registration.waiting||registration.active
      if(worker.state!=='activated')await new Promise((resolve,reject)=>{
        worker.onstatechange=()=>{
          if(worker.state==='activated')resolve()
          if(worker.state==='redundant')reject(Error('worker'))
        }
        controller.signal.onabort=()=>reject(Error('timeout'))
      })
      const raw=raw64(key)
      if(!current()||controller.signal.aborted)return
      const old=await registration.pushManager.getSubscription()
      if(old)await old.unsubscribe()
      subscription=await registration.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:raw})
      if(!current()||controller.signal.aborted)return
      let received=false
      navigator.serviceWorker.addEventListener('message',e=>{
        if(e.source===registration.active&&e.data==='sprigs-test-shown'){
          received=true
          result.textContent=t('This browser received the test and requested an alert.','Dieser Browser hat den Test erhalten und eine Mitteilung angefordert.')
        }
      },{signal:controller.signal})
      await request('testWebPush',{webRevision:revision,endpoint:subscription.endpoint},controller.signal)
      if(!received)result.textContent=t('The provider accepted the test. Waiting for the browser…','Test angenommen. Warte auf den Browser …')
      for(let n=0;n<60&&!received&&current()&&!controller.signal.aborted;n++)await new Promise(resolve=>setTimeout(resolve,1000))
      if(!received&&current())result.textContent=t('No confirmation from this browser. Check notification permissions and Focus settings.','Keine Browserbestätigung. Prüfe Berechtigungen und Fokus.')
    }catch(err){
      if(current()){
        if(err.message==='unauthorized')return lock()
        result.textContent=issues[err.message]||t('Couldn’t send the test. Allow notifications for this site and try a supported browser.','Test nicht möglich. Erlaube Mitteilungen und versuche einen unterstützten Browser.')
      }
    }finally{
      clearTimeout(timer)
      controller.abort()
      await subscription?.unsubscribe().catch(()=>{})
      await registration?.unregister().catch(()=>{})
      test.disabled=false
      if(epoch===serial&&token&&!dirty)await run()
    }
  },'primary')
  const supported=window.isSecureContext&&navigator.serviceWorker&&window.PushManager&&window.Notification
  modal(alertTest,para(t('Send one sample alert to this dashboard browser. No chat member will be contacted. Keep this window open for up to a minute.',
    'Eine Testmitteilung geht nur an diesen Verwaltungsbrowser. Mitglieder erhalten nichts. Lass dieses Fenster bis zu einer Minute offen.')),
    supported?result:hint(t('Use a browser with notifications over HTTPS or localhost. On iPhone, open the dashboard from the Home Screen.','Nutze einen Browser mit Mitteilungen über HTTPS oder localhost. Auf dem iPhone über den Home-Bildschirm öffnen.')),
    buttons(btn(words.close,close,'outline'),supported?test:null))
}
