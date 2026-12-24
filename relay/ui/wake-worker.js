import {product} from './brand.js'
import {storage,pushTarget,deviceID} from './wire.js'
import {receiveMail} from './mail.js'
import './notification-click.js'
import {badge,lockName,profileOfScope} from './profiles.js'
import {messageIDs,deliveryAlerts,rememberAlert,stillWaiting} from './conversations.js'
import {hush} from './quiet.js'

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
  if(changed)await vault.save(state)
  // Safari ends push for a page that stays silent after a push. Show it there
  // without sound instead of losing every later alert.
  const strict=/AppleWebKit/.test(navigator.userAgent)&&!/Chrom/.test(navigator.userAgent)
  if(ordinary||quiet&&found.ordinary&&strict){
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
