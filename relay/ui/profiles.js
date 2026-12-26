// Several people-facing identities can share one browser without sharing keys,
// contacts, notes, relay sessions or notification addresses. Every profile has
// its own database, wrapping key, writer lock and service worker registration.
// The first profile keeps the original database name, so existing inboxes open
// in place without a copy or conversion, and the previous release still works.
const api=crypto.subtle,aad=new TextEncoder().encode('profiles/v1')
const tabKey='sprigs-profile',shareKey='sprigs-share',changes='sprigs-profiles'
const prefix='sprigs-v4-'
export const limit=8
const valid=id=>id===''||typeof id==='string'&&/^[0-9a-f]{32}$/.test(id)
export const databaseName=id=>id?prefix+id:'sprigs-v4'
export const lockName=id=>id?'messenger-store/'+id:'messenger-store'
export const scopeOf=id=>id?'./profile/'+id+'/':'./'
export function profileOfScope(scope){
  const found=/\/ui\/profile\/([0-9a-f]{32})\/$/.exec(new URL(scope).pathname)
  return found?found[1]:''
}
const result=r=>new Promise((resolve,reject)=>{r.onsuccess=()=>resolve(r.result);r.onerror=()=>reject(r.error)})

async function open(){
  const req=indexedDB.open('sprigs-profiles',1)
  req.onupgradeneeded=()=>req.result.createObjectStore('list')
  return result(req)
}
// Only names a tab may reach live here. Encrypt them like the inbox itself.
async function read(db){
  const get=id=>result(db.transaction('list').objectStore('list').get(id))
  const key=await get('key'),data=await get('index')
  if(!key||!data)return {profiles:[],last:''}
  const plain=await api.decrypt({name:'AES-GCM',iv:data.slice(0,12),additionalData:aad},key,data.slice(12))
  const value=JSON.parse(new TextDecoder().decode(plain))
  if(!Array.isArray(value.profiles)||!value.profiles.every(p=>valid(p.id)&&typeof p.name==='string'))throw Error('Invalid data')
  return value
}
async function write(db,value){
  let key=await result(db.transaction('list').objectStore('list').get('key'))
  const fresh=!key
  key??=await api.generateKey({name:'AES-GCM',length:256},false,['encrypt','decrypt'])
  const iv=crypto.getRandomValues(new Uint8Array(12))
  const sealed=new Uint8Array(await api.encrypt({name:'AES-GCM',iv,additionalData:aad},key,new TextEncoder().encode(JSON.stringify(value))))
  const data=new Uint8Array(12+sealed.length)
  data.set(iv);data.set(sealed,12)
  await new Promise((resolve,reject)=>{
    const tx=db.transaction('list','readwrite',{durability:'strict'})
    tx.oncomplete=resolve
    tx.onabort=()=>reject(tx.error)
    if(fresh)tx.objectStore('list').put(key,'key')
    tx.objectStore('list').put(data,'index')
  })
}
// A damaged list must never hide an inbox. Find the databases again and let
// each profile restore its own name the next time it opens.
async function recover(value){
  const known=await indexedDB.databases?.().catch(()=>null)
  for(const {name} of known||[]){
    const id=name?.startsWith(prefix)?name.slice(prefix.length):null
    if(id&&valid(id)&&!value.profiles.some(p=>p.id===id))value.profiles.push({id,name:''})
  }
  return value
}
async function change(fn){
  return navigator.locks.request(changes,async()=>{
    const db=await open()
    try{
      let value
      try{value=await read(db)}catch{value=await recover({profiles:[],last:''})}
      const answer=await fn(value)
      await write(db,value)
      return answer
    }finally{db.close()}
  })
}
export async function list(){
  return navigator.locks.request(changes,async()=>{
    const db=await open()
    try{return await read(db)}
    catch{return recover({profiles:[],last:''})}
    finally{db.close()}
  })
}
export const newID=()=>Array.from(crypto.getRandomValues(new Uint8Array(16)),b=>b.toString(16).padStart(2,'0')).join('')

// Each tab keeps its own choice. A new tab starts with the last one used.
export async function selected(){
  let id=null
  try{id=sessionStorage.getItem(tabKey)}catch{/* Blocked storage falls back to the list. */}
  if(id==='default')return ''
  if(id&&valid(id))return id
  const {profiles,last}=await list().catch(()=>({profiles:[],last:''}))
  return profiles.some(p=>p.id===last)?last:''
}
export function switchTo(id){
  sessionStorage.setItem(tabKey,id||'default')
  location.replace('./')
}
// An ID says where a profile is stored, not who it is. A new identity can take
// the place of an erased one, even with the same name. Whatever acts on a
// profile seen earlier names its device too, and is refused once that differs.
const seen=(value,id,device)=>{
  const item=value.profiles.find(p=>p.id===id)
  if(!item||item.device!==device)throw Error('gone')
  return item
}
// Open the profile on a card. "Show QR" also asks for its invitations.
export async function choose({id,device},share=false){
  const {profiles}=await list()
  seen({profiles},id,device)
  if(share)sessionStorage.setItem(shareKey,(id||'default')+'/'+device)
  switchTo(id)
}
// Take the wish at once. It counts only for this same device, so a blocked or
// reloaded tab, or another identity in that place, never acts on it.
export function wantsToShare(id){
  try{
    const wish=sessionStorage.getItem(shareKey)||''
    sessionStorage.removeItem(shareKey)
    const [place,device]=wish.split('/')
    return place===(id||'default')?device:''
  }catch{return ''}
}
export function forget(){try{sessionStorage.removeItem(tabKey)}catch{/* Nothing stored. */}}
export const remember=(id,name,device)=>change(value=>{
  let item=value.profiles.find(p=>p.id===id)
  if(!item)value.profiles.push(item={id})
  // Another identity inherits neither the look nor the facts of the last one.
  if(item.device&&item.device!==device)for(const key of ['look','styled','alerts','invites','quiet','unread'])delete item[key]
  Object.assign(item,{name,device})
  value.last=id
})
// What another profile's card may say while this one is closed. Never create an
// entry here, because the profile may have been erased a moment ago.
const update=(id,device,fields)=>change(value=>{Object.assign(seen(value,id,device),fields)})
// `quiet` is null for a profile without any. An entry of an earlier release has no
// such field, which means unknown and never none.
export const summarize=(id,device,{alerts,invites,quiet})=>update(id,device,{alerts,invites,quiet:quiet??null})
// Saving can wait for a picture. A look chosen later, in any tab, must not give
// way to it, so the time of the choice decides and not the time of the write.
export const decorate=(id,device,look,at)=>change(value=>{
  const item=seen(value,id,device)
  if(item.styled>=at)return false
  Object.assign(item,{look,styled:at})
  return true
})
export const remove=id=>change(value=>{
  value.profiles=value.profiles.filter(p=>p.id!==id)
  if(value.last===id)value.last=value.profiles[0]?.id??''
  if(value.trays)delete value.trays[id]
})
// The app icon is shared. Add the counts instead of letting one replace another.
export async function badge(id,count,device){
  const total=await change(value=>{
    const item=value.profiles.find(p=>p.id===id&&(!p.device||p.device===device))
    if(item)item.unread=count
    return value.profiles.reduce((n,p)=>n+(p.unread||0),0)
  }).catch(()=>count)
  if(total)await navigator.setAppBadge?.(total).catch(()=>{})
  else await navigator.clearAppBadge?.().catch(()=>{})
}
// Each profile has its own tray for invitations and one alert. A second item
// joins the first and never replaces an invitation. The tray is encrypted and
// stays until that profile has saved its contents, so a closed tab, a busy
// inbox or two tabs at once cannot lose one. Never put either value in a URL.
const trayLimit=8,trayLife=2592000000
export const handOver=(id,{invite,alert},device)=>change(value=>{
  if(device)seen(value,id,device)
  const trays=value.trays??={},tray=trays[id]??={invites:[]}
  if(invite){
    tray.invites=tray.invites.filter(i=>i.code!==invite)
    if(tray.invites.length>=trayLimit)throw Error('full')
    tray.invites.push({code:invite,received:Date.now()})
  }
  if(alert)tray.alert={token:alert,until:Date.now()+600000}
})
export async function waiting(id){
  const {trays}=await list(),tray=trays?.[id]
  return {invites:(tray?.invites||[]).filter(i=>i.received>Date.now()-trayLife),
    alert:tray?.alert?.until>Date.now()?tray.alert.token:''}
}
// Call this only after the profile's own store has committed these items.
export const settle=(id,{invites,alert})=>change(value=>{
  const tray=value.trays?.[id]
  if(!tray)return
  tray.invites=tray.invites.filter(i=>!invites.some(done=>done.code===i.code)&&i.received>Date.now()-trayLife)
  if(alert&&tray.alert?.token===alert)delete tray.alert
  if(!tray.invites.length&&!tray.alert)delete value.trays[id]
})
