import {offerCard,cardBody} from './card.js'
import {databaseName} from './profiles.js'

// The managed relay speaks the same envelopes to Web Crypto, CryptoKit and JCA.
const api = crypto.subtle, curve = {name:'ECDSA',namedCurve:'P-256'}
const dh = {...curve,name:'ECDH'}, sha = 'SHA-256'
const utf = s => new TextEncoder().encode(s)
const decode = a => new TextDecoder('utf-8',{fatal:true}).decode(a)
const bytes = a => new Uint8Array(a)
const random = n => crypto.getRandomValues(bytes(n))
const hex = data => Array.from(data,x=>x.toString(16).padStart(2,'0')).join('')
const sum = async data => bytes(await api.digest(sha,data))
const b64 = a => btoa(String.fromCharCode(...a)).replaceAll('+','-').replaceAll('/','_').replaceAll('=','')
const bin = s => Uint8Array.from(atob(s.replaceAll('-','+').replaceAll('_','/')),c=>c.charCodeAt(0))
function concat(...arr){
  const out=bytes(arr.reduce((n,a)=>n+a.length,0))
  let i=0
  for(const a of arr){out.set(a,i); i+=a.length}
  return out
}
export function check(value){if(!value)throw Error('Invalid data')}
async function seal(key,data,aad){
  const iv=random(12)
  return concat(iv, bytes(await api.encrypt({name:'AES-GCM',iv,additionalData:aad},key,data)))
}
async function open(key,data,aad){
  return bytes(await api.decrypt({name:'AES-GCM',iv:data.slice(0,12),additionalData:aad},key,data.slice(12)))
}
async function generate(agreement=false){
  const keys=await api.generateKey(agreement?dh:curve,true,agreement?['deriveBits']:['sign','verify'])
  const exportKey=async (format,key)=>b64(bytes(await api.exportKey(format,key)))
  return {pub:await exportKey(agreement?'raw':'spki',keys.publicKey),secret:await exportKey('pkcs8',keys.privateKey)}
}
// Web Crypto uses IEEE P1363. The other clients exchange canonical ASN.1 DER.
function der(raw){
  function integer(v){
    while(v.length>1&&!v[0])v=v.slice(1)
    if(v[0]&128)v=concat([0],v)
    return concat([2,v.length],v)
  }
  const tuple=concat(integer(raw.slice(0,32)),integer(raw.slice(32)))
  return concat([48,tuple.length],tuple)
}
function raw(proof){
  const data=bin(proof),out=bytes(64)
  let i=2
  for(const end of [32,64]){
    check(data[i++]===2)
    const n=data[i++]
    check(n>=1&&n<=33&&i+n<=data.length)
    out.set(data.slice(i+Math.max(0,n-32),i+n),end-Math.min(n,32))
    i+=n
  }
  check(b64(der(out))===proof)
  return out
}
async function sign(pair,text){
  const key=await api.importKey('pkcs8',bin(pair.secret),curve,false,['sign'])
  return b64(der(bytes(await api.sign({name:'ECDSA',hash:sha},key,utf(text)))))
}
export async function profile(name){
  check(name&&name.length<=40&&utf(name).length<=120&&!/\p{Cc}/u.test(name))
  return {name,identity:await generate(),device:await generate(),peers:[],groups:[],blocked:[]}
}

// Keep one non-exportable wrapping key per browser profile. Same-origin code
// can use this key. This is not a defense against a compromised origin.
export async function storage(profile=''){
  const req=indexedDB.open(databaseName(profile),1)
  req.onupgradeneeded=()=>req.result.createObjectStore('vault')
  const result=r=>new Promise((resolve,reject)=>{
    r.onsuccess=()=>resolve(r.result)
    r.onerror=()=>reject(r.error)
  })
  const db=await result(req)
  const read=id=>result(db.transaction('vault').objectStore('vault').get(id))
  const write=(changes,removed=[])=>new Promise((resolve,reject)=>{
    const tx=db.transaction('vault','readwrite',{durability:'strict'})
    tx.oncomplete=resolve
    tx.onabort=()=>reject(tx.error||Error('abort'))
    const vault=tx.objectStore('vault')
    // A call that throws doesn't end the transaction. What came before it would be
    // stored alone, and a profile without its old rows can't be opened any more.
    try{
      for(const [id,value] of changes)vault.put(value,id)
      for(const id of removed)vault.delete(id)
    }catch(e){
      reject(e)
      tx.abort()
    }
  })
  let key=await read('key')
  const data=await read('index'),aad=utf('profile/v4')
  if(!key){
    check(!data)
    key=await api.generateKey({name:'AES-GCM',length:256},false,['encrypt','decrypt'])
    await write([['key',key]])
  }
  // Random row keys are authenticated by the private index. Neither the chat
  // ID nor a plaintext digest is a public IndexedDB key.
  let previous=new Map(),value=null
  const sections=['peers','groups']
  if(data){
    value=JSON.parse(decode(await open(key,data,aad)))
    for(const section of sections){
      value[section]=await Promise.all(value[section].map(async id=>{
        const plain=await open(key,await read(id),utf('row/4/'+section+'/'+id))
        const item=JSON.parse(decode(plain))
        previous.set(section+'/'+item.id,{id,hash:hex(await sum(plain))})
        return item
      }))
    }
  }
  return {
    value,
    close:()=>db.close(),
    // Kept files, as the service had them. Each opens only with the key in its message.
    media:{
      get:hash=>read('media/'+hash),
      put:(hash,data)=>write([['media/'+hash,data]]),
      async size(){
        const range=IDBKeyRange.bound('media/','media0'),store=db.transaction('vault').objectStore('vault')
        return (await result(store.getAll(range))).reduce((n,d)=>n+d.length,0)
      },
      async sweep(needed){
        const keys=await result(db.transaction('vault').objectStore('vault').getAllKeys(IDBKeyRange.bound('media/','media0')))
        const old=keys.filter(k=>!needed.has(k.slice(6)))
        if(old.length)await write([],old)
      }
    },
    async save(state){
      const index=structuredClone(state),next=new Map(),changed=[]
      for(const section of sections){
        index[section]=await Promise.all(index[section].map(async item=>{
          const name=section+'/'+item.id,plain=utf(JSON.stringify(item))
          const hash=hex(await sum(plain)),prior=previous.get(name)
          if(prior?.hash===hash){
            next.set(name,prior)
            return prior.id
          }
          const id=b64(random(24))
          changed.push([id,await seal(key,plain,utf('row/4/'+section+'/'+id))])
          next.set(name,{id,hash})
          return id
        }))
      }
      changed.push(['index',await seal(key,utf(JSON.stringify(index)),aad)])
      const removed=[]
      for(const [name,old] of previous)if(next.get(name)!==old)removed.push(old.id)
      await write(changed,removed)
      previous=next
    }
  }
}
// A point-in-time device move is bound to the exact trusted origin.
// Never include a phone's temporary linked history or an outstanding offer.
const moveHeader=utf('sprigs-browser-1')
const moveContext=()=>concat(moveHeader,utf(location.origin))
export async function exportProfile(state){
  check(state.registered&&!state.foundation)
  const copy=structuredClone(state)
  delete copy.alerts
  delete copy.webPush
  delete copy.inboxAlert
  for(const p of copy.peers){
    check(!p.pending.length&&!p.out.length&&!p.link)
    delete p.offer
  }
  const secret=random(32)
  const key=await api.importKey('raw',secret,'AES-GCM',false,['encrypt'])
  const data=utf(JSON.stringify(copy))
  check(data.length<=64*1024*1024)
  const file=new Blob([moveHeader,await seal(key,data,moveContext())],{type:'application/octet-stream'})
  return {file,code:b64(secret)}
}
export async function importProfile(file,code){
  check(canonicalToken(code)&&file.size<=64*1024*1024+moveHeader.length+28)
  const data=bytes(await file.arrayBuffer())
  check(moveHeader.every((b,i)=>data[i]===b))
  const key=await api.importKey('raw',bin(code),'AES-GCM',false,['decrypt'])
  const state=JSON.parse(decode(await open(key,data.slice(moveHeader.length),moveContext())))
  check(!state.foundation&&state.registered&&state.name&&Array.isArray(state.groups)&&Array.isArray(state.peers)&&state.peers.every(p=>!p.link&&!p.out.length&&!p.pending.length))
  const challenge=b64(random(32))
  for(const pair of [state.identity,state.device])await checkSignature(pair.pub,challenge,await sign(pair,challenge))
  check((await enroll(state,{mode:'resume'})).status==='active')
  delete state.alerts
  delete state.webPush
  delete state.inboxAlert
  return state
}
// How far this device's clock is from the service's. Nothing is cleaned up in doubt.
let skew=Infinity
export const clockAgrees=()=>skew<86400000
async function request(path,method='POST',headers={},body){
  const r=await fetch(path,{method,headers,body,redirect:'error',cache:'no-store',credentials:'omit',signal:AbortSignal.timeout(15000)})
  if(r.status===401)expires=0
  const date=Date.parse(r.headers.get('Date'))
  if(date)skew=Math.abs(date-Date.now())
  if(!r.ok)throw Error(String(r.status))
  return r
}
async function post(route,payload={}){
  return (await request('/v3/'+route,'POST',{'Content-Type':'application/json'},JSON.stringify(payload))).json()
}
let grant='',expires=0
export const discover=()=>post('nonce')
export async function enroll(state,fields={}){
  const {nonce}=await discover()
  check(/^[\w-]{43}$/.test(nonce))
  const res=await post('session',{...fields,name:'Browser',key:state.device.pub,nonce,
    signature:await sign(state.device,'Sprigs/access/v1/'+nonce)})
  if(res.status==='pending')check(res.id===hex(await sum(bin(state.device.pub))))
  if(res.status==='active'){
    check(/^[\w-]{43}$/.test(res.session))
    grant=res.session
    expires=Date.now()+830000
  }
  return res
}
async function device(state){
  if(Date.now()>=expires)check((await enroll(state,{mode:'resume'})).status==='active')
  return {'X-Device':grant}
}
export async function capabilities(){
  const data=await (await request('/v3/capabilities','GET')).json()
  check(['same-relay','federated'].includes(data.chat)&&['off','local','shared','stale'].includes(data.directory))
  check(Array.isArray(data.push)&&Array.isArray(data.peers)&&data.peers.length<=63)
  check(data.directory==='shared'||(!data.peers.length&&data.chat==='same-relay'))
  data.peers=data.peers.map(displayOrigin)
  return data
}
function displayOrigin(s){
  check(typeof s==='string'&&s.length<=512&&/^[!-~]+$/.test(s))
  const url=new URL(s)
  check(!url.username&&!url.password&&url.pathname==='/'&&!url.search&&!url.hash)
  check(url.protocol==='https:'||url.protocol==='http:'&&url.hostname==='127.0.0.1')
  return url.origin
}
export async function pushStatus(state){
  return (await request('/v3/push','GET',await device(state))).json()
}
export async function pushKey(state){
  const {key}=await pushStatus(state)
  check(key&&bin(key).length===65)
  return bin(key)
}
export async function pushTarget(state,endpoint){
  const headers={...await device(state),'Content-Type':'application/json'}
  await request('/v3/push',endpoint?'POST':'DELETE',headers,endpoint?JSON.stringify({provider:'web',token:endpoint}):undefined)
}
export async function waitForChange(state,revision){
  const headers={...await device(state),'X-Revision':revision}
  const response=await request('/v3/wait','GET',headers)
  const next=response.headers.get('X-Revision')
  check(/^[A-Za-z0-9_-]{43}$/.test(next))
  return next
}
export const code=()=>Array.from(random(12),i=>'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'[i%32]).join('')
const idPattern=/^[\da-f]{32}$/
async function rendezvous(state,invitation,action,intro){
  check(/^[A-HJ-NP-Z2-9]{12}$/.test(invitation))
  if(intro)check(idPattern.test(intro))
  return request('/v2/'+(intro?'federated-':'')+action,'POST',{...await device(state),...(intro?{'X-Introduction':intro}:{}),
    'X-Invitation':invitation,Authorization:'Bearer '+b64(await sum(bin(state.device.pub)))})
}
export const reusableCode=()=>Array.from(random(20),i=>'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'[i%32]).join('')
export const deviceID=async state=>hex(await sum(bin(state.device.pub)))
export async function pair(state,invitation,create,intro){
  const peer=await preparePeer(state,invitation,create,intro)
  if(!state.peers.includes(peer))state.peers.push(peer)
  return peer
}
async function preparePeer(state,invitation,create,intro){
  const r=await rendezvous(state,invitation,create?'invite':'join',intro)
  const {mine,reader,theirs,writer}=mailboxes(await r.text(),intro?'sprf':'spr1')
  // A retry after saving the connection but losing the dismissal must
  // preserve the same key and handshake, even if another chat was added.
  const prior=state.peers.find(p=>p.mine===mine)
  if(prior){
    check(intro&&!create&&prior.federated&&!prior.ended&&prior.theirs===theirs&&prior.reader===reader&&prior.writer===writer)
    return prior
  }
  return newPeer({mine,theirs,reader,writer,federated:!!intro,invitation:create?invitation:'',source:intro?'handle':create?'code':'joined'})
}
function mailboxes(text,version){
  const [v,mine,reader,theirs,writer,...rest]=text.trim().split('.')
  check(v===version&&!rest.length&&idPattern.test(mine)&&idPattern.test(theirs)&&mine!==theirs&&
    reader!==writer&&[reader,writer].every(x=>/^[\w-]{43}$/.test(x)))
  return {mine,reader,theirs,writer}
}
async function newPeer(fields){
  const key=await generate(true)
  return {id:crypto.randomUUID(),key,...fields,
    created:Date.now(),accepted:{},out:[],lines:[],drafts:[],pending:[{id:hex(random(16)),wire:b64(concat([1],bin(key.pub)))}]}
}

// Reusable contact invitations. Codes and labels stay in the encrypted
// profile. The relay receives a digest, a limit and an end time.
async function contacts(state,body){
  const res=await request('/v4/contacts','POST',{'Content-Type':'application/json',...await device(state)},JSON.stringify(body))
  return res.status===204?null:res.json()
}
const refused=e=>['400','403','404','409','410','429'].includes(e.message)
export async function createInvite(state,{label,uses,seconds},save){
  check(typeof label==='string'&&label.length<=40&&!/\p{Cc}/u.test(label))
  const item={id:hex(random(16)),code:reusableCode(),label,uses,seconds,created:Date.now(),state:'creating',used:0}
  state.invites??=[]
  state.invites.push(item)
  // Save first. A lost response can be repeated with the same ID and code.
  await save()
  await registerInvite(state,item)
  await save()
  return item
}
async function registerInvite(state,item){
  const digest=hex(await sum(utf('Sprigs/contact-invite/v1/'+item.code)))
  try{updateInvite(item,await contacts(state,{action:'create',id:item.id,digest,uses:item.uses,seconds:item.seconds}))}
  catch(e){
    if(refused(e))state.invites=state.invites.filter(i=>i!==item)
    throw e
  }
}
function updateInvite(item,report){
  check(report.id===item.id&&['open','used','expired','revoked'].includes(report.state)&&
    Number.isSafeInteger(report.until)&&Number.isSafeInteger(report.used)&&report.used>=0&&report.used<=report.uses)
  const before=JSON.stringify(item)
  Object.assign(item,{state:report.state,until:report.until*1000,used:report.used,uses:report.uses})
  if(item.state!=='open')item.code=''
  return before!==JSON.stringify(item)
}
export async function revokeInvite(state,item){
  if(item.state==='creating')await registerInvite(state,item)
  updateInvite(item,await contacts(state,{action:'revoke',id:item.id}))
}
// Withdraw everything a code could still reach. Return what the relay did not
// confirm, with the time it ends by itself. A quick code that was just used is
// a pending request, no longer an invitation.
export async function withdrawInvites(state,save){
  const left=[]
  for(const item of [...(state.invites||[])]){
    if(!['open','creating'].includes(item.state))continue
    try{await revokeInvite(state,item)}
    catch(e){
      // A relay rolled back to a release without this feature also answers 404,
      // and keeps the invitation for its next update. Believe only its list.
      const gone=['404','409'].includes(e.message)&&
        await contacts(state,{action:'list'}).then(r=>!r.invites.some(i=>i.id===item.id),()=>false)
      if(!gone)left.push(item.until||item.created+item.seconds*1000)
    }
  }
  for(const p of state.peers){
    if(!p.invitation||p.ended||p.created+900000<Date.now())continue
    try{
      await rendezvous(state,p.invitation,'cancel')
      p.ended=true;p.invitation='';p.pending=[];p.out=[]
    }catch(e){if(!['404','409'].includes(e.message))left.push(p.created+900000)}
  }
  await save()
  return left
}
// Local time only hides a code. Someone may have used it before it ended, while
// this inbox was closed. Only the relay's own answer lets it go.
export async function unused(state,p){
  if(p.remote||p.identity||p.created+900000>Date.now())return false
  return await (await rendezvous(state,p.invitation,'invitation-status')).text()==='expired'
}
export async function claimInvite(state,code){
  check(/^[A-HJ-NP-Z2-9]{20}$/.test(code))
  const route=mailboxes((await contacts(state,{action:'claim',code})).setup,'spr1')
  const prior=state.peers.find(p=>p.mine===route.mine)
  if(prior)return prior
  // The relay repeats an old pairing for this device. Its keys are gone here.
  if(state.closedRoutes?.includes(route.mine))throw Error('410')
  const peer=await newPeer({...route,federated:false,invitation:'',reusable:true,source:'joined'})
  state.peers.push(peer)
  return peer
}
export function closeRoute(state,p){
  if(!p.reusable||!p.mine)return
  state.closedRoutes=[...(state.closedRoutes||[]),p.mine].slice(-256)
}
// Turn each new claim into its own request with fresh keys. Save the key before
// settling, so an interruption repeats the same mailbox and never loses a guest.
export async function syncInvites(state,save){
  if(!state.invites?.length)return false
  let changed=false
  for(const item of state.invites.filter(i=>i.state==='creating')){
    try{await registerInvite(state,item)}catch(e){if(!refused(e))throw e}
    changed=true
  }
  const {invites}=await contacts(state,{action:'list'})
  // 8 open, 16 ended and at most one more for each of the 512 contacts a relay
  // may allow, because an unanswered request keeps its invitation listed.
  check(Array.isArray(invites)&&invites.length<=600)
  for(const item of [...state.invites]){
    const report=invites.find(r=>r.id===item.id)
    if(!report){
      state.invites=state.invites.filter(i=>i!==item)
      changed=true
      continue
    }
    if(updateInvite(item,report))changed=true
    check(Array.isArray(report.claims)&&report.claims.length<=20)
    for(const claim of report.claims){
      if(claim.state!=='waiting')continue
      check(idPattern.test(claim.id))
      let route
      try{route=mailboxes((await contacts(state,{action:'collect',id:item.id,claim:claim.id})).setup,'spr1')}
      catch(e){if(e.message!=='410')throw e}
      if(route&&!state.peers.some(p=>p.mine===route.mine)&&!state.closedRoutes?.includes(route.mine)){
        state.peers.push(await newPeer({...route,federated:false,invitation:'',reusable:true,source:'invite',via:item.label,inviteId:item.id}))
        changed=true
      }
      await save()
      await contacts(state,{action:'settle',id:item.id,claim:claim.id})
    }
  }
  return changed
}
async function material(p,id,sending){
  const key=await api.importKey('pkcs8',bin(p.key.secret),dh,false,['deriveBits'])
  const other=await api.importKey('raw',bin(p.remote),dh,false,[])
  const secret=await api.deriveBits({name:'ECDH',public:other},key,256)
  const hkdf=await api.importKey('raw',secret,'HKDF',false,['deriveKey'])
  const route=sending?[p.mine,p.theirs]:[p.theirs,p.mine]
  const aad=utf('Sprigs/envelope/v1/'+route.join('/')+'/'+id)
  const aes=await api.deriveKey({name:'HKDF',hash:sha,salt:bin(p.salt),info:aad},hkdf,{name:'AES-GCM',length:256},false,['encrypt','decrypt'])
  return {aes,aad}
}
async function queue(p,body,linkScope,media,card){
  const id=hex(random(16)),{aes,aad}=await material(p,id,true)
  const wire=b64(concat([2],await seal(aes,body,aad)))
  p.pending.push({id,wire,linkScope,media:p.federated?media:undefined,card})
}
async function introduce(state,p,other){
  check(!p.remote&&other.length===65&&other[0]===4&&p.key.pub!==b64(other))
  await api.importKey('raw',other,dh,false,[])
  const a=concat(utf(p.mine),bin(p.key.pub)),b=concat(utf(p.theirs),other)
  const salt=await sum(concat(utf('Sprigs/pair/v1'),...p.mine<p.theirs?[a,b]:[b,a]))
  p.salt=b64(salt)
  p.remote=b64(other)
  p.fingerprint=hex(salt.slice(0,16)).match(/.{4}/g).join(' ')
  const label=b64(utf(state.name))
  const sig=await sign(state.identity,['Sprigs/profile/v2',p.fingerprint,p.mine,label].join('/'))
  await queue(p,concat([3],utf(['sp2',state.identity.pub,sig,label].join('.'))))
}
async function identify(state,p,card){
  const [v,pub,signature,label,...extra]=card.split('.')
  check(v==='sp2'&&!extra.length&&(!p.identity||p.identity===pub)&&pub.length===122&&pub===b64(bin(pub)))
  const name=decode(bin(label))
  check(name.trim()&&name.length<=40&&!/\p{Cc}/u.test(name))
  const key=await api.importKey('spki',bin(pub),curve,false,['verify'])
  const signed=utf(['Sprigs/profile/v2',p.fingerprint,p.theirs,label].join('/'))
  check(await api.verify({name:'ECDSA',hash:sha},key,raw(signature),signed))
  if(state.blocked.includes(pub)){p.ended=true;return}
  // Earlier Android versions sign and send a changed name to everyone. After the
  // safety code was accepted it waits for its reader like any other new name.
  if(p.identity&&p.approved)offerCard(p,cardBody({name,photo:p.photo}))
  else Object.assign(p,{name,identity:pub,invitation:''})
}
export const ready=p=>p.identity&&p.approved&&p.confirmed&&!p.ended
export async function approve(p){
  check(p.identity&&!p.approved&&!p.ended)
  await queue(p,bytes([1]))
  p.approved=true
  p.approvedAt=Date.now()
}
async function process(state,p,id,data,onEvent){
  if(data[0]===1)return introduce(state,p,data.slice(1))
  check(data[0]===2&&data.length>=30&&data.length<=16543)
  const {aes,aad}=await material(p,id,false)
  const payload=await open(aes,data.slice(1),aad)
  if(payload[0]===3)return identify(state,p,decode(payload.slice(1)))
  if(payload.length===1&&payload[0]===4){p.ended=true;return}
  if(payload.length===1&&payload[0]===1){check(p.identity&&!p.confirmed);p.confirmed=true;return}
  check(ready(p)&&payload[0]===2&&payload[1]===0)
  let event
  try {event=JSON.parse(decode(payload.slice(2)))}catch{return}
  onEvent(p,event)
}
// Checkpoint the exact wire bytes before upload and applied events before ACK.
export async function sync(state,p,save,onEvent){
  if(p.ended&&!p.pending.length)return
  const headers=await device(state)
  const auth=put=>({...headers,'X-Slot':put?p.theirs:p.mine,Authorization:'Bearer '+(put?p.writer:p.reader)})
  async function flush(){
    while(p.out.length){
      check(ready(p))
      const data=utf(JSON.stringify(p.out[0]))
      check(data.length<=16384)
      await queue(p,concat([2,0],data),p.out[0].type==='linkSend'?p.out[0].topic:undefined,p.out[0].file?.hash,p.out[0].type==='card'?p.out[0].id:undefined)
      p.out.shift()
    }
    if(!p.pending.length)return
    await save()
    while(p.pending.length){
      const {id,wire,media}=p.pending[0]
      const upload=auth(true)
      if(media&&p.federated){check(/^[a-f0-9]{64}$/.test(media));upload['X-Media']=media}
      await request('/v1/envelopes/'+id,'PUT',upload,bin(wire))
      p.pending.shift()
      await save()
    }
  }
  await flush()
  for(let n=0;n<32&&!p.ended;n++){
    const r=await request('/v1/envelopes','GET',auth(false))
    if(r.status===204)break
    const id=r.headers.get('X-Envelope-ID'),data=bytes(await r.arrayBuffer())
    check(idPattern.test(id)&&data.length<=65536)
    const hash=hex(await sum(data))
    if(p.accepted[id])check(p.accepted[id]===hash)
    else{
      check(Object.keys(p.accepted).length<16384)
      await process(state,p,id,data,onEvent)
      p.accepted[id]=hash
    }
    await save()
    await request('/v1/ack','POST',{...auth(false),'X-Envelope-ID':id})
    await flush()
  }
}
export async function disconnect(state,p){
  if(p.invitation){
    const headers={...await device(state),'X-Invitation':p.invitation,Authorization:'Bearer '+b64(await sum(bin(state.device.pub)))}
    await request('/v2/cancel','POST',headers)
    p.ended=true
    p.pending=[]
    p.out=[]
  }else if(p.remote&&!p.ended){
    p.out=[];p.pending=[]
    await queue(p,bytes([4]))
    p.ended=true
  }
}
const partSize=512*1024
const chunkAAD=(type,size,i)=>utf('Sprigs/media/4/'+size+'/'+i+'/'+type)
async function uploadParts(state,file,type,conversation,save){
  const digest=hex(await sum(await file.arrayBuffer()))
  let pending=conversation.upload
  if(!pending||pending.digest!==digest||pending.type!==type||Date.now()-pending.started>900000){
    pending=conversation.upload={started:Date.now(),digest,type,key:b64(random(32)),chunks:[]}
    await save()
  }
  const key=await api.importKey('raw',bin(pending.key),'AES-GCM',false,['encrypt'])
  for(let i=pending.chunks.length;i*partSize<file.size;i++){
    const block=await file.slice(i*partSize,(i+1)*partSize).arrayBuffer()
    const blob=await seal(key,block,chunkAAD(type,file.size,i))
    const hash=hex(await sum(blob))
    await request('/v3/media/'+hash,'PUT',await device(state),blob)
    pending.chunks.push(hash)
    await save()
  }
  delete conversation.upload
  return {chunks:pending.chunks,key:pending.key,type,size:file.size}
}
export async function upload(state,file,conversation,save){
  check(file.size>0&&file.size<=8388608)
  const type=/^[\w.+-]+\/[\w.+-]{1,90}$/.test(file.type)?file.type:'application/octet-stream'
  if(conversation)return uploadParts(state,file,type,conversation,save)
  const secret=random(32),key=await api.importKey('raw',secret,'AES-GCM',false,['encrypt'])
  const blob=await seal(key,bytes(await file.arrayBuffer()),utf(type))
  const hash=hex(await sum(blob))
  await request('/v3/media/'+hash,'PUT',await device(state),blob)
  return {hash,key:b64(secret),type,size:file.size}
}
// `kept` holds copies on this device. With `keep` it gets one of every part.
export async function download(state,file,kept,keep=false){
  check(Number.isSafeInteger(file.size)&&file.size>0&&file.size<=8388608)
  const {chunks,size,type}=file
  const parts=chunks??[file.hash]
  check(Array.isArray(parts)&&parts.length===(chunks?Math.ceil(size/partSize):1))
  check(parts.every(hash=>typeof hash==='string'&&/^[a-f0-9]{64}$/.test(hash)))
  check(typeof type==='string'&&type.length<=120&&/^[\w.+-]+\/[\w.+-]+$/.test(type)&&/^[\w-]{43}$/.test(file.key))
  const key=await api.importKey('raw',bin(file.key),'AES-GCM',false,['decrypt'])
  const result=[]
  for(const [i,hash] of parts.entries()){
    let data=await kept?.get(hash)
    const here=!!data
    if(!data)data=bytes(await (await request('/v3/media/'+hash,'GET',await device(state))).arrayBuffer())
    const length=chunks?Math.min(partSize,size-i*partSize):size
    check(data.length===length+28&&hex(await sum(data))===hash)
    if(keep&&!here)await kept.put(hash,data)
    result.push(await open(key,data,chunks?chunkAAD(type,size,i):utf(type)))
  }
  return new Blob(result,{type:'application/octet-stream'})
}

// A public contact uses its own signing and receiving keys. No device,
// profile or pair private key is exported to the directory.
export async function names(state,body){
  const res=await request('/v3/names','POST',{'Content-Type':'application/json',...await device(state)},JSON.stringify(body))
  const reader=res.body.getReader(), chunks=[]
  let size=0
  for(;;){
    const {value,done}=await reader.read()
    if(done)break
    size+=value.length
    if(size>(body.action==='status'?262144:4096)){await reader.cancel();throw Error('changed')}
    chunks.push(value)
  }
  return JSON.parse(decode(concat(...chunks)))
}
export async function directoryKeys(){
  return {signer:await generate(),inbox:await generate(true),pins:{},outgoing:{}}
}
const binding=c=>['Sprigs/handle/v1',c.network,c.name,c.home,c.account,c.owner,c.box,c.mode,c.revision].join('/')
export async function claimName(state,info,name,mode){
  const d=state.directory
  if(info.mine)check(info.mine.name===name&&info.mine.owner===d.signer.pub&&info.mine.box===d.inbox.pub)
  const card={network:info.network,name,home:info.home,account:info.account,owner:d.signer.pub,
    box:d.inbox.pub,mode,revision:(info.mine?.revision||0)+1}
  card.proof=await sign(d.signer,binding(card))
  await names(state,{action:'claim',card})
}
async function checkSignature(pub,text,proof){
  const key=await api.importKey('spki',bin(pub),curve,false,['verify'])
  check(await api.verify({name:'ECDSA',hash:sha},key,raw(proof),utf(text)))
}
function canonicalToken(s,size=32){
  return typeof s==='string'&&s.length===Math.ceil(size*4/3)&&bin(s).length===size&&b64(bin(s))===s
}
async function pinCard(d,c){
  if(!/^[a-z][a-z0-9_]{2,23}$/.test(c.name)||!['closed','requests','public'].includes(c.mode)||
     !Number.isSafeInteger(c.revision)||c.revision<=0||c.network!==d.network||
     !canonicalToken(c.account)||!canonicalToken(c.home)||!canonicalToken(c.owner,91)||!canonicalToken(c.box,65))throw Error('changed')
  await checkSignature(c.owner,binding(c),c.proof)
  await api.importKey('raw',bin(c.box),dh,false,[])
  const key=c.network+'/'+c.name,old=d.pins[key],value=binding(c)
  // Revisions change contact policy only. The prefix includes both keys and the complete route.
  if(old){
    if(old.binding===value)return false
    if(c.revision<=old.revision||old.binding.split('/').slice(0,-2).join('/')!==value.split('/').slice(0,-2).join('/'))throw Error('changed')
  }
  d.pins[key]={owner:c.owner,revision:c.revision,binding:value}
  return true
}
export async function verifyDirectory(d,info){
  if(![info.network,info.home,info.account].every(x=>canonicalToken(x))||
     !Array.isArray(info.notes)||info.notes.length>40||typeof info.live!=='boolean'||typeof info.shared!=='boolean')throw Error('changed')
  if(!d){if(info.mine)throw Error('changed');return false}
  if(d.network!==info.network||d.home&&d.home!==info.home||d.account&&d.account!==info.account)throw Error('changed')
  let changed=!d.home||!d.account
  const mine=info.mine
  if(mine){
    if(mine.home!==info.home||mine.account!==info.account||mine.owner!==d.signer.pub||mine.box!==d.inbox.pub)throw Error('changed')
    changed=await pinCard(d,mine)||changed
  }else if(Object.values(d.pins).some(p=>p.owner===d.signer.pub))throw Error('changed')
  for(const [id,pending] of Object.entries(d.replies||{})){
    if(!info.notes.some(n=>n.id===id&&n.proof===pending.proof)){
      delete d.replies[id]
      changed=true
    }
  }
  d.home=info.home
  d.account=info.account
  return changed
}
export async function lookupName(state,info,name){
  const c=await names(state,{action:'lookup',name})
  check(c.network===info.network&&c.name===name&&['public','requests'].includes(c.mode)&&c.account!==info.account)
  await pinCard(state.directory,c)
  if(c.home===info.home)c.homeOrigin=location.origin
  else if(c.homeOrigin)c.homeOrigin=displayOrigin(c.homeOrigin)
  return c
}
const preface=n=>['Sprigs/introduction/v1',n.network,n.id,n.kind,n.from,n.account,n.to,n.recipient,n.target,
  n.revision,n.sender,n.key,n.returnKey,n.until].join('/')
async function introKey(local,remote,header){
  const key=await api.importKey('pkcs8',bin(local.secret),dh,false,['deriveBits'])
  const other=await api.importKey('raw',bin(remote),dh,false,[])
  const secret=await api.deriveBits({name:'ECDH',public:other},key,256)
  const source=await api.importKey('raw',secret,'HKDF',false,['deriveKey'])
  return api.deriveKey({name:'HKDF',hash:sha,salt:await sum(utf(header)),info:utf('Sprigs/public-inbox/v1')},
    source,{name:'AES-GCM',length:256},false,['encrypt','decrypt'])
}
async function sealIntro(state,info,recipient,kind,text,invitation=''){
  const d=state.directory,reply=kind==='reply',k=await generate(true)
  if(reply){
    check(recipient.kind!=='reply')
    await readIntro(state,info,recipient)
  }else check(d.pins[info.network+'/'+recipient.name]?.binding===binding(recipient))
  const note={network:info.network,id:hex(random(16)),kind,from:info.home,account:info.account,
    to:reply?recipient.from:recipient.home,recipient:recipient.account,target:reply?recipient.id:recipient.name,
    revision:reply?0:recipient.revision,sender:d.signer.pub,key:k.pub,returnKey:d.inbox.pub,
    until:Math.floor(Date.now()/1000)+86400}
  const header=preface(note),aes=await introKey(k,reply?recipient.returnKey:recipient.box,header)
  const body=utf(JSON.stringify({name:state.name,text,invitation}))
  check(body.length<=1508)
  note.content=b64(await seal(aes,body,utf(header)))
  note.proof=await sign(d.signer,header+'/'+note.content)
  return note
}
export async function sendIntro(state,info,recipient,kind,text,save){
  check(kind==='message'||kind==='request')
  const d=state.directory,note=await sealIntro(state,info,recipient,kind,text)
  for(const [id,p] of Object.entries(d.outgoing))if((p.until+86460)*1000<Date.now())delete d.outgoing[id]
  d.outgoing[note.id]={owner:recipient.owner,name:recipient.name,account:recipient.account,home:recipient.home,until:note.until}
  await save()
  await names(state,{action:'send',note})
}
export async function readIntro(state,info,n){
  const d=state.directory
  check(n.network===info.network&&n.recipient===info.account&&n.to===info.home&&idPattern.test(n.id)&&
    Number.isSafeInteger(n.until)&&n.until*1000>Date.now()&&n.until*1000<=Date.now()+86460000&&
    canonicalToken(n.from)&&canonicalToken(n.account)&&canonicalToken(n.sender,91)&&
    canonicalToken(n.returnKey,65)&&canonicalToken(n.key,65)&&typeof n.content==='string'&&n.content.length<=2048)
  const header=preface(n)
  await checkSignature(n.sender,header+'/'+n.content,n.proof)
  const reply=n.kind==='reply',sent=reply&&d.outgoing[n.target]
  if(reply)check(idPattern.test(n.target)&&n.revision===0&&sent?.owner===n.sender&&n.until<=sent.until+86460&&
    sent.home===n.from&&sent.account===n.account)
  else check(info.mine?.name===n.target&&info.mine?.owner===d.signer.pub&&['message','request'].includes(n.kind)&&
    Number.isSafeInteger(n.revision)&&n.revision>0&&n.revision<=info.mine.revision&&
    (n.revision<info.mine.revision||info.mine.mode==='public'||info.mine.mode==='requests'&&n.kind==='request'))
  const aes=await introKey(d.inbox,n.key,header)
  const body=JSON.parse(decode(await open(aes,bin(n.content),utf(header))))
  check(typeof body.name==='string'&&body.name.trim()&&body.name.length<=40&&!/[\p{Cc}\p{Cf}]/u.test(body.name)&&typeof body.text==='string'&&body.text.length<=360)
  check(!body.invitation||reply&&(n.from===info.home||info.federation===true)&&/^[A-HJ-NP-Z2-9]{12}$/.test(body.invitation))
  return {name:reply?'@'+sent.name:body.name,text:n.kind==='request'?'':body.text,invitation:body.invitation}
}

// Keep an unconfirmed reply and its invitation together in the encrypted browser
// profile. Only publish the new peer after the directory accepts the reply.
export async function answerIntro(state,info,item,save,{text='',invite=false,retry=false}={}){
  const original=info.notes.find(n=>n.id===item.id&&n.proof===item.proof)
  if(!original||original.kind==='reply')throw Error('expired')
  const replies=state.directory.replies??={}
  let saved=replies[item.id]
  if(saved){
    check(saved.proof===item.proof)
    if(!retry)throw Error(saved.sent?'cleanup':'pending')
    await readIntro(state,info,original)
  }else{
    check(!retry&&(invite?(original.from===info.home||info.federation===true):text.trim()))
    const invitation=invite?code():''
    const note=await sealIntro(state,info,original,'reply',text,invitation)
    saved={proof:item.proof,invitation,note,expires:Date.now()+900000}
    replies[item.id]=saved
    await save()
  }
  if(!saved.sent){
    if(saved.invitation){
      if(saved.expires<=Date.now()){
        const expired=!saved.peer||await (await rendezvous(state,saved.invitation,'invitation-status')).text()==='expired'
        if(expired){
          delete replies[item.id]
          await save()
          throw Error('expired')
        }
      }
      if(!saved.peer){
        saved.peer=await preparePeer(state,saved.invitation,true,original.from===info.home?undefined:original.id)
        saved.peer.source='handle'
        await save()
      }
    }
    try{await names(state,{action:'send',note:saved.note})}
    catch(e){
      if(!['400','403','404','409'].includes(e.message))throw Error('pending')
      if(saved.peer){
        try{await rendezvous(state,saved.invitation,'cancel')}
        catch(err){if(err.message!=='404')throw Error('pending')}
      }
      delete replies[item.id]
      await save()
      throw e
    }
    if(saved.peer){
      state.peers.push(saved.peer)
      saved.peerId=saved.peer.id
      delete saved.peer
    }
    saved.sent=true
    await save()
  }
  try{await names(state,{action:'dismiss',id:item.id})}
  catch(e){if(e.message!=='404')throw Error('cleanup')}
  delete replies[item.id]
  await save()
  return state.peers.find(p=>p.id===saved.peerId)
}

export async function groupRequest(state,group,command){
  const res=await request('/v4/group','POST',{'Content-Type':'application/json',...await device(state)},JSON.stringify({group,...command}))
  return res.status===200?res.json():null
}
