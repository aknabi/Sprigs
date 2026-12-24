// One parser for pasted, scanned and opened invitations. Anything outside the
// exact expected shape is rejected. A match still redeems nothing.
const quick=/^[A-HJ-NP-Z2-9]{12}$/,reusable=/^[A-HJ-NP-Z2-9]{20}$/
export const isReusable=code=>reusable.test(code)
export const validCode=code=>quick.test(code)||reusable.test(code)
export const grouped=code=>code.match(/.{4}/g).join(' ')
// End times of everything a code could still reach, one-time codes included. An
// unconfirmed invitation counts, because the service may already have it.
export function activeInvites(state,now=Date.now()){
  const reusable=(state.invites||[]).filter(i=>['open','creating'].includes(i.state)).map(i=>i.until||i.created+i.seconds*1000)
  const quick=state.peers.filter(p=>oneTime(p,now)==='live').map(p=>p.created+quickLife)
  return [...reusable,...quick].filter(end=>end>now).sort((a,b)=>a-b)
}
export const quickLife=900000
// "Open" is the service's last word, which can be old. The end time still counts.
// A one-time code is spent as soon as someone's key arrives, before their name
// does. One made as an answer to a message request belongs to that person.
export function oneTime(p,now=Date.now()){
  if(!p.invitation||p.ended||p.identity)return ''
  if(p.remote)return 'claimed'
  if(p.federated||p.source==='handle')return 'reserved'
  return p.created+quickLife>now?'live':'expired'
}
export const shareable=(item,now=Date.now())=>item.state==='open'&&item.until>now
export const inviteLink=(origin,code)=>origin+'/ui/connect#'+code
// The text as written. URL() would first resolve dots in the path, drop an empty
// query, skip extra slashes, and rewrite hosts such as 0x7f.1 to 127.0.0.1.
const written=/^[A-Za-z]+:\/\/([A-Za-z0-9._-]+|\[[0-9A-Fa-f:.]+\])(?::(\d*))?\/ui\/connect#[^\s\\]+$/
const loose=s=>s.toUpperCase().replace(/[\s-]/g,'')

export function parseInvitation(raw){
  const value=raw.trim()
  if(!value||value.length>400)return null
  if(value.startsWith('sprigs://relay/'))return {service:true}
  if(/^sprigs:\/\/connect\//i.test(value)){
    const code=loose(value.slice(17))
    return quick.test(code)?{code,origin:''}:null
  }
  if(/^https?:\/\//i.test(value)){
    const [,host,port]=written.exec(value)||[]
    if(!host||port&&!+port)return null
    let url
    try{url=new URL(value)}catch{return null}
    if(url.hostname!==host.toLowerCase())return null
    const local=url.protocol==='http:'&&url.hostname==='127.0.0.1'
    if(url.protocol!=='https:'&&!local)return null
    const code=loose(url.hash.slice(1))
    return validCode(code)?{code,origin:url.origin}:null
  }
  const code=loose(value)
  return validCode(code)?{code,origin:''}:null
}
