import init,{transition} from './engine/sprigs_engine.js'
import * as mls from './foundation.js'
export const initialized=transition?init().then(()=>mls.install(transition)).catch(()=>{}):Promise.resolve()
import * as net from './wire.js'
import * as chat from './conversations.js'

// Called by the open inbox or its service worker, under the same exclusive lock.
export async function receiveMail(state,save){
  await initialized
  let offline=false,changed=chat.expireLinks(state)
  try{if(await net.syncInvites(state,save))changed=true}catch{offline=true}
  for(const p of state.peers){
    const previous=Object.keys(p.accepted).length
    try{
      await net.sync(state,p,save,(src,e)=>chat.receive(state,src,e))
    }catch{offline=true}
    // The local checkpoint can succeed even when its acknowledgement is interrupted.
    if(previous!==Object.keys(p.accepted).length){
      if(p.ended)chat.detach(state,p)
      changed=true
    }
  }
  for(const g of state.groups)if(g.mls&&!g.ended){
    try{
      if(await mls.sync(state,g,save))changed=true
    }catch{offline=true}
  }
  if(changed)await save()
  return {changed,offline}
}
