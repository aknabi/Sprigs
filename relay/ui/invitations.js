// One parser for pasted, scanned and opened invitations. Anything outside the
// exact expected shape is rejected. A match still redeems nothing.
const quick=/^[A-HJ-NP-Z2-9]{12}$/,reusable=/^[A-HJ-NP-Z2-9]{20}$/
export const isReusable=code=>reusable.test(code)
export const validCode=code=>quick.test(code)||reusable.test(code)
export const grouped=code=>code.match(/.{4}/g).join(' ')
export const inviteLink=(origin,code)=>origin+'/ui/connect#'+code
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
    let url
    try{url=new URL(value)}catch{return null}
    const local=url.protocol==='http:'&&url.hostname==='127.0.0.1'
    if(url.protocol!=='https:'&&!local||url.username||url.password||url.search||url.pathname!=='/ui/connect')return null
    const code=loose(url.hash.slice(1))
    return validCode(code)?{code,origin:url.origin}:null
  }
  const code=loose(value)
  return validCode(code)?{code,origin:''}:null
}
