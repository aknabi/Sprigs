'use strict'

// Reuse the private operator session. No account, URL token or browser storage.
function startSetup(options){
  const root=$('setup'),serial=epoch
  const titles=[t('Relay address','Relay-Adresse'),t('Access & limits','Zugang & Limits'),t('Review','Prüfen')]
  const header=div('setupHead',$('signin').querySelector('.brand').cloneNode(true),
    btn(words.lock,()=>lock(),'outline','lock'))
  const progress=el('ol','setupSteps')
  progress.setAttribute('aria-label',t('Setup steps','Einrichtung'))
  const form=el('form','box setupForm')
  const error=div('warning')
  error.hidden=true
  error.setAttribute('role','alert')
  const next=el('button','primary')
  const back=btn(t('Back','Zurück'),()=>show(step-1),'outline')
  const name=input('relayName',t('Relay name','Relay-Name'),'text',t('Friends','Freunde'))
  name.required=true;name.maxLength=80
  const host=input('relayHost',t('Domain name','Domainname'))
  host.required=true;host.maxLength=253;host.placeholder='chat.example.org'
  host.autocapitalize='none';host.spellcheck=false
  const terms=input('terms',t('Accept certificate terms','Zertifikatsbedingungen akzeptieren'),'checkbox')
  terms.required=true
  const link=el('a','',t('Let’s Encrypt terms','Bedingungen von Let’s Encrypt'))
  link.href='https://letsencrypt.org/repository/'
  link.target='_blank';link.rel='noopener noreferrer'
  const addressHelp=el('details','',el('summary','',t('Where do I get this address?','Woher bekomme ich diese Adresse?')),
    para(t('Pick a name under a domain you own, such as chat.example.org. At your domain provider, create an A record that points to this server’s public IP address. If you use Cloudflare, choose DNS only.',
      'Wähle einen Namen unter deiner Domain, etwa chat.example.org. Lege beim Anbieter einen A-Eintrag mit der öffentlichen IP-Adresse des Servers an. Bei Cloudflare wähle „Nur DNS“.')),
    para(t('Allow incoming connections on TCP port 443 in your firewall. Sprigs will request and renew the security certificate that protects the connection.',
      'Erlaube eingehende Verbindungen über TCP-Port 443 in der Firewall. Sprigs besorgt und erneuert das Zertifikat für die sichere Verbindung.')))
  const first=stack(
    para(options.https?t('Give your community a name and a secure address.','Gib deiner Gruppe einen Namen und eine sichere Adresse.'):
      t('Try messaging on this computer. You can invite people using separate browser profiles.',
        'Teste Nachrichten auf diesem Computer. Nutze für jede Person ein eigenes Browserprofil.')),
    field(name.getAttribute('aria-label'),name,t('People see this when they join.','Beim Beitritt ist dieser Name sichtbar.')))
  if(options.https){
    first.append(field(host.getAttribute('aria-label'),host,t('Enter the name people will use to reach this server. Leave out https:// and any slashes.',
      'Gib den Namen ein, unter dem der Server erreichbar ist. Lass https:// und Schrägstriche weg.')),
      addressHelp,el('label','check',terms,div('',t('I control this domain and accept the ','Ich verwalte diese Domain und akzeptiere die '),link,
        small(t('A public certificate lists this domain in public logs. Renewal is automatic.',
          'Öffentliche Zertifikate machen die Domain in öffentlichen Protokollen sichtbar. Verlängerung erfolgt automatisch.')))))
  }else{
    first.append(hint(t('Local only · 127.0.0.1:8790','Nur lokal · 127.0.0.1:8790')))
  }
  const access=select('joinMethod',t('Who can join','Zugangsweg'),[
    ['invite',t('People with an invitation','Personen mit Einladung')],
    ['manual',t('People I approve','Personen nach meiner Freigabe')]])
  const help=small('')
  const describe=()=>{help.textContent=access.value==='invite'?t('Good for friends and family. Send a different invitation code to each device. Anyone with the code can use it once.','Gut für Familie und Freunde. Sende jedem Gerät einen eigenen Code. Wer ihn hat, kann ihn einmal einlösen.'):
    t('Anyone with the address can ask. You’ll match each request code with the person before letting them in.','Alle mit der Adresse können anfragen. Vergleiche vor jeder Freigabe den Anfragecode mit der Person.')}
  access.onchange=describe;describe()
  const numberField=(id,label,value,min,max)=>{
    const node=input(id,label,'number',value)
    node.min=min;node.max=max;node.required=true
    return node
  }
  const devices=numberField('deviceMax',t('Device limit','Gerätelimit'),10,1,10000)
  const days=numberField('retain',t('Keep for (days)','Speicherdauer in Tagen'),7,1,30)
  const storage=numberField('storage',t('File storage (MiB)','Dateispeicher (MiB)'),512,128,65536)
  const media=numberField('media',t('File downloads (GiB)','Dateidownloads (GiB)'),50,0,1048576)
  const goal=numberField('target',t('Outbound target (GiB)','Sendeziel (GiB)'),0,0,4194304)
  const directory=numberField('snapshots',t('Directory downloads (GiB)','Verzeichnisdownloads (GiB)'),10,0,1048576)
  const pair=(a,b)=>div('setupPair',...[a,b].map(n=>field(n.getAttribute('aria-label'),n)))
  const advanced=el('details','setupExtra',el('summary','',t('Storage, traffic and services','Speicher, Traffic und Dienste')))
  const more=stack(pair(storage,media),field(goal.getAttribute('aria-label'),goal),
    small(t('Downloads stop at the monthly file limit. The outbound target only warns at 90%. Zero turns off the corresponding limit or warning. Both reset each UTC month.',
      'Dateidownloads stoppen am Monatslimit. Das Sendeziel warnt bei 90 %. Null deaktiviert das jeweilige Limit. Beide zählen je UTC-Monat.')))
  const network=input('enableNetwork',t('Chat across services','Dienstübergreifende Chats'),'checkbox')
  const push=input('enablePush',t('Push notifications','Push-Mitteilungen'),'checkbox')
  if(options.https&&options.network){
    const budget=field(directory.getAttribute('aria-label'),directory)
    budget.hidden=true;directory.disabled=true
    network.onchange=()=>{budget.hidden=directory.disabled=!network.checked}
    more.append(el('label','check',network,t('Let people chat with members of other approved services','Chats mit anderen zugelassenen Diensten erlauben')),budget)
  }
  if(options.push)more.append(el('label','check',push,t('Send new message alerts when the app is closed','Hinweise bei geschlossener App senden')))
  more.append(small(t('Only services set up on this server appear here. For a first trial, leave these settings as they are.',
    'Nur eingerichtete Dienste erscheinen hier. Für einen ersten Test kannst du die Vorgaben übernehmen.')))
  advanced.append(more)
  const second=stack(field(access.getAttribute('aria-label'),access),help,pair(devices,days),
    small(t('Each phone or browser counts as a device. Seven days lets someone catch up after a week away. You can change these limits later.','Jedes Handy und jeder Browser zählt als Gerät. Sieben Tage lassen Zeit, wartende Nachrichten abzurufen. Die Limits sind später änderbar.')),advanced)
  for(const node of more.querySelectorAll('input'))node.addEventListener('invalid',()=>{advanced.open=true})
  const settings=()=>({
    name:name.value.trim(),domain:host.value.trim().toLowerCase(),terms:terms.checked,access:access.value,
    devices:devices.valueAsNumber,hours:days.valueAsNumber*24,mediaMiB:storage.valueAsNumber,
    downloadsMiB:media.valueAsNumber*1024,transferGiB:goal.valueAsNumber,
    network:network.checked,push:push.checked,snapshotsMiB:network.checked?directory.valueAsNumber*1024:0
  })
  const review=()=>{
    const s=settings(),enabled=on=>on?t('On','An'):t('Off','Aus')
    return stack(info([
      [t('Name','Name'),s.name],[t('Address','Adresse'),s.domain?'https://'+s.domain:'http://127.0.0.1:8790'],
      [t('Who can join','Wer beitreten kann'),access.selectedOptions[0].text],[devices.getAttribute('aria-label'),s.devices],
      [t('Keep waiting messages for','Wartende Nachrichten aufbewahren'),s.hours/24+t(' days',' Tage')],
      [t('File storage','Dateispeicher'),bytes(s.mediaMiB*2**20)],
      [t('File downloads / month','Downloads / Monat'),s.downloadsMiB?bytes(s.downloadsMiB*2**20):t('No cap','Ohne Limit')],
      [t('Monthly target','Monatsziel'),s.transferGiB?bytes(s.transferGiB*2**30):words.none],
      [t('Chat across services','Dienstübergreifende Chats'),enabled(s.network)],
      s.network&&[t('Directory / month','Verzeichnis / Monat'),s.snapshotsMiB?bytes(s.snapshotsMiB*2**20):t('No cap','Ohne Limit')],
      [t('Message alerts','Nachrichtenhinweise'),enabled(s.push)]
    ]),hint(t('Double-check the address, file limits and optional services. You can’t change these from the dashboard after you start. Use sample data only.',
      'Prüfe Adresse und Limits. Adresse, Dateilimits und Dienste stehen nach dem Start fest. Nutze nur Beispieldaten.')))
  }
  let step=0
  function show(index){
    step=index
    progress.replaceChildren(...titles.map((title,i)=>{
      const item=el('li',i<step?'done':'',text(i<step?icon('check'):String(i+1)),title)
      if(i===step)item.setAttribute('aria-current','step')
      return item
    }))
    back.hidden=step===0
    next.textContent=step===2?t('Start relay','Relay starten'):t('Continue','Weiter')
    const heading=el('h1','',[t('Your first relay','Dein erstes Relay'),t('Who can join?','Wer darf beitreten?'),t('Ready to start?','Bereit zum Start?')][step])
    heading.tabIndex=-1
    error.hidden=true
    form.replaceChildren(text(t('Private setup','Private Einrichtung')+'  /  0'+(step+1),'eyebrow'),heading,
      step===0?first:step===1?second:review(),error,buttons(back,next))
    heading.focus({preventScroll:true})
    window.scrollTo(0,0)
  }
  function fail(message){
    error.textContent=message;error.hidden=false
  }
  form.oninput=()=>{error.hidden=true}
  form.onsubmit=async event=>{
    event.preventDefault()
    if(flight)return
    if(step===0){
      if(!name.value.trim())return fail(t('Enter a relay name.','Gib einen Relay-Namen ein.'))
      if(options.https&&!/^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$/i.test(host.value.trim()))
        return fail(t('Enter a domain such as chat.example.org without a URL path.','Gib eine Domain wie chat.example.org ohne URL-Pfad ein.'))
    }
    if(step<2)return show(step+1)
    const controller=new AbortController()
    flight=controller
    const timeout=setTimeout(()=>controller.abort(),30000)
    form.inert=true
    next.textContent=t('Starting…','Startet…')
    let saved=false
    try{
      await request('initialize',{settings:settings()},controller.signal)
      saved=true
      for(let i=0;i<50;i++){
        const res=await fetch('/ready',{cache:'no-store',credentials:'omit',signal:controller.signal})
        if(res.status===204)break
        await new Promise(resolve=>setTimeout(resolve,200))
      }
    }catch(err){
      if(serial!==epoch)return
      if(err.message==='unauthorized')return lock()
      fail(saved||err.message==='starting'?t('Reopen the console to check whether setup finished.','Öffne die Verwaltung erneut und prüfe den Start.'):
        issues[err.message]||t('Check the settings and any service files on the server.','Prüfe die Einstellungen und Dienstdateien auf dem Server.'))
      return
    }finally{
      clearTimeout(timeout)
      if(serial===epoch)flight=null
      form.inert=false
      next.textContent=t('Start relay','Relay starten')
    }
    if(serial===epoch)await run('status',{},options.https?
      t('Relay started. Open your HTTPS address to verify the certificate before sharing invitations.','Relay gestartet. Öffne die HTTPS-Adresse und prüfe das Zertifikat vor dem Einladen.'):
      t('Relay started. Open http://127.0.0.1:8790/ui/ in a second profile to try an invitation.','Relay gestartet. Teste eine Einladung unter http://127.0.0.1:8790/ui/ in einem zweiten Profil.'))
  }
  root.replaceChildren(header,div('setupLayout',progress,form))
  root.hidden=false
  show(0)
}
