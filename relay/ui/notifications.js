import {pushKey,pushTarget,check} from './wire.js'
import {scopeOf} from './profiles.js'

// A separate registration gives each profile its own push address. A relay
// would otherwise see two devices share one address and connect them.
let profile=''
export const useProfile=id=>{profile=id}
export const workerFor=()=>navigator.serviceWorker?.getRegistration(scopeOf(profile)).then(reg=>
  reg?.scope===new URL(scopeOf(profile),location.href).href?reg:undefined)
async function registration(){
  const reg=await navigator.serviceWorker.register('./wake-worker.js',{type:'module',scope:scopeOf(profile)})
  if(!profile)return navigator.serviceWorker.ready
  // The page sits outside this scope, so ready would wait for the wrong worker.
  const worker=reg.active||reg.waiting||reg.installing
  if(!reg.active)await new Promise((resolve,reject)=>{
    const done=()=>{
      if(worker.state==='activated')resolve()
      else if(worker.state==='redundant')reject(Error('unavailable'))
    }
    worker.addEventListener('statechange',done)
    done()
  })
  return reg
}

export const webPush={
  supported:()=>!!(navigator.serviceWorker&&window.PushManager&&window.Notification),
  async enable(state){
    check(await Notification.requestPermission()==='granted')
    const key=await pushKey(state)
    const reg=await registration()
    const subscription=await reg.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:key})
    try{await pushTarget(state,subscription.endpoint)}
    catch(e){await subscription.unsubscribe().catch(()=>{});throw e}
    state.webPush=true
  },
  async renew(state){
    const reg=await registration()
    let subscription=await reg.pushManager.getSubscription()
    check(Notification.permission==='granted')
    if(!subscription)subscription=await reg.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:await pushKey(state)})
    await pushTarget(state,subscription.endpoint)
  },
  async disable(state){
    delete state.webPush
    delete state.inboxAlert
    const reg=await workerFor()?.catch(()=>null)
    if(reg){
      const sub=await reg.pushManager.getSubscription().catch(()=>null)
      await sub?.unsubscribe().catch(()=>{})
      for(const item of await reg.getNotifications().catch(()=>[]))item.close()
    }
    await pushTarget(state,null).catch(()=>{})
  }
}

// Browser timer grants exist only in the open writer tab. Never serialize them.
export function temporary(product,t){
  const grants=new Map()
  let shown
  const key=(c,k)=>c.id+'/'+k
  function stop(c,k){
    if(c)grants.delete(key(c,k))
    else grants.clear()
    shown?.close()
    shown=null
  }
  function until(c,k){
    const g=grants.get(key(c,k))
    if(!g)return 0
    const left=Math.min(g.end-Date.now(),g.elapsed-performance.now())
    if(left<=0||Date.now()<g.start){stop(c,k);return 0}
    return Date.now()+left
  }
  return {until,stop,
    start(c,k,hours){
      check([1,4,12,24].includes(hours)&&c.muted?.[k]&&!c.linked)
      const ms=hours*3600000
      const value={start:Date.now(),end:Date.now()+ms,elapsed:performance.now()+ms}
      grants.set(key(c,k),value)
      setTimeout(()=>{if(grants.get(key(c,k))===value)stop(c,k)},ms)
    },
    notify(){
      if(!document.hidden||window.Notification?.permission!=='granted')return
      try{
        shown=new Notification(product,{body:t('New message','Neue Nachricht'),tag:'temporary'})
        shown.onclick=()=>{window.focus();shown?.close()}
      }catch{/* No preview fallback on platforms that reject desktop notifications. */}
    }
  }
}
