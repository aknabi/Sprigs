import {product} from './brand.js'
import {storage,pushTarget,deviceID} from './wire.js'
import {receiveMail} from './mail.js'
import './notification-click.js'
import {badge,lockName,profileOfScope} from './profiles.js'
import {messageIDs,deliveryAlerts,rememberAlert} from './conversations.js'

const profile=profileOfScope(self.registration.scope)
async function wake(){
  // No fetch interception or caching. The open inbox owns its writer lock.
  return navigator.locks.request(lockName(profile),{ifAvailable:true},async lock=>{
    if(!lock){
      const tabs=await self.clients.matchAll({type:'window',includeUncontrolled:true})
      const inbox=new URL('./',self.location).href
      for(const tab of tabs)if(tab.url.startsWith(inbox))tab.postMessage({type:'wake',profile})
      return
    }
    const vault=await storage(profile)
    try{await collect(vault)}finally{vault.close()}
  })
}
async function collect(vault){
  const state=vault.value
  if(!state?.registered||!state.alerts||!state.webPush)return
  const before=messageIDs(state)
  await receiveMail(state,()=>vault.save(state))
  const {count,ordinary}=deliveryAlerts(state,before)
  await badge(profile,count,await deviceID(state))
  if(ordinary){
    const data=rememberAlert(state,ordinary)
    await vault.save(state)
    await self.registration.showNotification(product,{data,
      body:navigator.language.startsWith('de')?'Neue Nachricht':'New message',
      tag:'inbox',icon:'mark.svg'
    })
  }
}
self.addEventListener('push',event=>event.waitUntil(wake()))
self.addEventListener('pushsubscriptionchange',event=>{
  event.waitUntil((async()=>{
    const vault=await storage(profile),state=vault.value
    try{if(state?.webPush&&state.alerts)await pushTarget(state,event.newSubscription?.endpoint)}
    finally{vault.close()}
  })())
})
