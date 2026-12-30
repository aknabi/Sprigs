import {product} from './brand.js'
import {storage,pushTarget,deviceID} from './wire.js'
import {receiveMail} from './mail.js'
import './notification-click.js'
import {badge,lockName,profileOfScope} from './profiles.js'
import {messageIDs,deliveryAlerts,rememberAlert,stillWaiting} from './conversations.js'
import {hush,mustShow} from './quiet.js'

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
  const found=deliveryAlerts(state,before)
  await badge(profile,found.count,await deviceID(state))
  const {quiet,changed,ordinary}=hush(state,found,target=>stillWaiting(state,target))
  const soundless=quiet&&found.ordinary&&mustShow()
  // Seen without sound already, so quiet time needs no alert about it afterwards.
  if(soundless)delete state.missed
  if(changed)await vault.save(state)
  if(ordinary||soundless){
    const data=rememberAlert(state,ordinary||found.ordinary)
    await vault.save(state)
    await self.registration.showNotification(product,{data,silent:quiet,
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
