// Shared by the classic dashboard worker and the module inbox worker.
// Only open fixed, same-origin pages. No identifiers in history or referrers.
self.addEventListener('notificationclick',event=>{
  const notification=event.notification
  const dashboard=self.location.pathname==='/ui/admin-push-worker.js'
  if(notification.tag!==(dashboard?'sprigs-admin-test':'inbox'))return
  notification.close()
  const message=dashboard?{type:'open-test-alert'}:{type:'open-inbox-alert',token:notification.data}
  event.waitUntil(openNotification(dashboard,message))
})

async function openNotification(dashboard,message){
  const url=new URL(dashboard?'./admin.html':'./',self.location)
  const tabs=(await self.clients.matchAll({type:'window',includeUncontrolled:true})).filter(tab=>{
    const {pathname}=new URL(tab.url)
    return pathname===url.pathname||(!dashboard&&pathname===url.pathname+'index.html')
  })
  let tab=tabs[0]
  if(!dashboard&&tabs.length>1&&navigator.locks?.query){
    const locks=await navigator.locks.query().catch(()=>null)
    const writer=locks?.held.find(lock=>lock.name==='messenger-store')
    tab=tabs.find(client=>client.id===writer?.clientId)||tab
  }
  if(!tab)tab=await self.clients.openWindow(url.href)
  if(!tab)return
  // openWindow may resolve before the page has opened its encrypted store.
  // An acknowledgement stops retries. Repeated clicks cannot replay a route.
  for(let i=0;i<20;i++){
    const {port1,port2}=new MessageChannel()
    const received=new Promise(resolve=>{port1.onmessage=()=>resolve(true)})
    tab.postMessage(message,[port2])
    if(i===0)await tab.focus().catch(()=>{})
    const done=await Promise.race([received,new Promise(resolve=>setTimeout(resolve,250,false))])
    port1.close()
    if(done)return
  }
}
