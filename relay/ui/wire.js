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
export async function storage(){
  const req=indexedDB.open('messenger-v3',1)
  req.onupgradeneeded=()=>req.result.createObjectStore('vault')
  const result=r=>new Promise((resolve,reject)=>{
    r.onsuccess=()=>resolve(r.result)
    r.onerror=()=>reject(r.error)
  })
  const db=await result(req)
  const read=id=>result(db.transaction('vault').objectStore('vault').get(id))
  const write=(id,value)=>new Promise((resolve,reject)=>{
    const tx=db.transaction('vault','readwrite')
    tx.oncomplete=resolve
    tx.onabort=()=>reject(tx.error)
    tx.objectStore('vault').put(value,id)
  })
  let key=await read('key')
  const data=await read('data'),aad=utf('profile/v1')
  if(!key){
    check(!data)
    key=await api.generateKey({name:'AES-GCM',length:256},false,['encrypt','decrypt'])
    await write('key',key)
  }
  return {
    value:data?JSON.parse(decode(await open(key,data,aad))):null,
    async save(state){await write('data',await seal(key,utf(JSON.stringify(state)),aad))}
  }
}
async function request(path,method='POST',headers={},body){
  const r=await fetch(path,{method,headers,body,redirect:'error',cache:'no-store',credentials:'omit',signal:AbortSignal.timeout(15000)})
  if(r.status===401)expires=0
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
export const code=()=>Array.from(random(12),i=>'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'[i%32]).join('')
const idPattern=/^[\da-f]{32}$/
export async function pair(state,invitation,create){
  check(/^[A-HJ-NP-Z2-9]{12}$/.test(invitation))
  const r=await request('/v2/'+(create?'invite':'join'),'POST',{...await device(state),
    'X-Invitation':invitation,Authorization:'Bearer '+b64(await sum(bin(state.device.pub)))})
  const [v,mine,reader,theirs,writer,...rest]=(await r.text()).trim().split('.')
  check(v==='spr1'&&!rest.length&&idPattern.test(mine)&&idPattern.test(theirs)&&mine!==theirs&&
    reader!==writer&&[reader,writer].every(x=>/^[\w-]{43}$/.test(x)))
  check(!state.peers.some(p=>p.mine===mine))
  const key=await generate(true)
  state.peers.push({id:crypto.randomUUID(),key,mine,theirs,reader,writer,invitation:create?invitation:'',
    created:Date.now(),accepted:{},out:[],lines:[],drafts:[],pending:[{id:hex(random(16)),wire:b64(concat([1],bin(key.pub)))}]})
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
async function queue(p,body,linkScope){
  const id=hex(random(16)),{aes,aad}=await material(p,id,true)
  const wire=b64(concat([2],await seal(aes,body,aad)))
  p.pending.push({id,wire,linkScope})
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
  Object.assign(p,{name,identity:pub,invitation:''})
}
export const ready=p=>p.identity&&p.approved&&p.confirmed&&!p.ended
export async function approve(p){
  check(p.identity&&!p.approved&&!p.ended)
  await queue(p,bytes([1]))
  p.approved=true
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
      await queue(p,concat([2,0],data),p.out[0].type==='linkSend'?p.out[0].topic:undefined)
      p.out.shift()
    }
    if(!p.pending.length)return
    await save()
    while(p.pending.length){
      const {id,wire}=p.pending[0]
      await request('/v1/envelopes/'+id,'PUT',auth(true),bin(wire))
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
export async function upload(state,file){
  check(file.size>0&&file.size<=8388608)
  const type=/^[\w.+-]+\/[\w.+-]{1,90}$/.test(file.type)?file.type:'application/octet-stream'
  const secret=random(32),key=await api.importKey('raw',secret,'AES-GCM',false,['encrypt'])
  const blob=await seal(key,bytes(await file.arrayBuffer()),utf(type))
  const hash=hex(await sum(blob))
  await request('/v3/media/'+hash,'PUT',await device(state),blob)
  return {hash,key:b64(secret),type,size:file.size}
}
export async function download(state,file){
  check(/^[a-f0-9]{64}$/.test(file.hash)&&file.size>0&&file.size<=8388608)
  const r=await request('/v3/media/'+file.hash,'GET',await device(state))
  const data=bytes(await r.arrayBuffer())
  check(data.length===file.size+28&&hex(await sum(data))===file.hash)
  const key=await api.importKey('raw',bin(file.key),'AES-GCM',false,['decrypt'])
  return new Blob([await open(key,data,utf(file.type))],{type:'application/octet-stream'})
}
