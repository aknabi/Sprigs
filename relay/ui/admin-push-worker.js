// A separate subscription for owner-initiated diagnostics. No inbox or storage access.
importScripts('./notification-click.js')
self.addEventListener('push',event=>event.waitUntil((async()=>{
  let status='sprigs-test-shown'
  try{
    await self.registration.showNotification(self.location.host,{
      body:navigator.language.startsWith('de')?'Testmitteilung':'Test notification',
      tag:'sprigs-admin-test',icon:'mark.svg'
    })
  }catch{status='sprigs-test-blocked'}
  const tabs=await self.clients.matchAll({type:'window',includeUncontrolled:true})
  for(const tab of tabs)if(new URL(tab.url).pathname==='/ui/admin.html')tab.postMessage(status)
})()))
