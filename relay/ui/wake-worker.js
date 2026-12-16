import {product} from './brand.js'
import {storage,pushTarget} from './wire.js'
import {receiveMail} from './mail.js'
import {messageIDs,deliveryAlerts} from './conversations.js'

async function wake(){
  // No fetch interception or caching. The open inbox owns its writer lock.
  return navigator.locks.request('messenger-store',{ifAvailable:true},async lock=>{
    if(!lock){
      const tabs=await self.clients.matchAll({type:'window',includeUncontrolled:true})
      for(const tab of tabs)if(tab.url.startsWith(self.registration.scope))tab.postMessage('wake')
      return
    }
    const vault=await storage()
    const state=vault.value
    if(!state?.registered||!state.alerts||!state.webPush)return
    const before=messageIDs(state)
    await receiveMail(state,()=>vault.save(state))
    const {count,ordinary}=deliveryAlerts(state,before)
    if(count)await navigator.setAppBadge?.(count).catch(()=>{})
    else await navigator.clearAppBadge?.().catch(()=>{})
    if(ordinary){
      await self.registration.showNotification(product,{
        body:navigator.language.startsWith('de')?'Neue Nachricht':'New message',
        tag:'inbox',icon:'mark.svg'
      })
    }
  })
}
self.addEventListener('push',event=>event.waitUntil(wake()))
self.addEventListener('pushsubscriptionchange',event=>{
  event.waitUntil((async()=>{
    const state=(await storage()).value
    if(state?.webPush&&state.alerts)await pushTarget(state,event.newSubscription?.endpoint)
  })())
})
self.addEventListener('notificationclick',event=>{
  event.notification.close()
  event.waitUntil((async()=>{
    const tabs=await self.clients.matchAll({type:'window',includeUncontrolled:true})
    const home=self.registration.scope
    const tab=tabs.find(client=>client.url===home)
    return tab?tab.focus():self.clients.openWindow(home)
  })())
})
