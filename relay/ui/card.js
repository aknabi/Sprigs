// The name and photo people share about themselves. A card never travels by
// itself: its owner sends it, and it shows only after the other person accepts.
// It proves nothing. Keys and the safety code are untouched by all of this.
export const photoBytes=8000
// Marks nobody sees could make one name pass for another. Joiners stay, because
// Persian and many emoji need them.
const invisible=/(?![\u200c\u200d])\p{Cf}/u
export const validName=n=>typeof n==='string'&&n.length>0&&n.length<=40&&n===n.trim()&&!/\p{Cc}/u.test(n)&&!invisible.test(n)&&new TextEncoder().encode(n).length<=120
// The size a JPEG states, or null. It is read before anything decodes the picture,
// because a few bytes can claim a huge one.
export function jpegSize(b){
  if(b[0]!==0xff||b[1]!==0xd8)return null
  let size=null
  for(let i=2;;){
    if(b[i]!==0xff)return null
    while(b[i]===0xff)i++
    const mark=b[i++],length=b[i]*256+b[i+1]
    if(!(mark>=0xc0&&mark<0xff)||(mark>=0xd0&&mark<=0xd9)||!(length>=2&&i+length<=b.length))return null
    if(mark===0xda)return size
    if(mark<=0xcf&&![0xc4,0xc8,0xcc].includes(mark)){
      if(size||mark>0xc2||length<8||b[i+2]!==8)return null
      size=[b[i+5]*256+b[i+6],b[i+3]*256+b[i+4]]
    }
    i+=length
  }
}
export const photoSide=512
// Only a small JPEG, written as plain base64. Everything else is refused.
export function validPhoto(p){
  if(typeof p!=='string'||p.length>Math.ceil(photoBytes/3)*4||p.length%4||!/^\/9j\/[A-Za-z0-9+/]+={0,2}$/.test(p))return false
  const data=Uint8Array.from(atob(p),c=>c.charCodeAt(0)),size=data.length<=photoBytes&&jpegSize(data)
  return !!size&&size.every(n=>n>0&&n<=photoSide)
}
export const cardBody=({name,photo})=>JSON.stringify({name,photo:photo||''})
export function readCard(body){
  try{
    const c=JSON.parse(body)
    return validName(c?.name)&&(c.photo===''||validPhoto(c.photo))?{name:c.name,photo:c.photo}:null
  }catch{return null}
}
// Every message, roster and group card names its sender. It names them the way
// that chat knows them, so a new name reaches nobody it wasn't sent to.
export const shownAs=(state,c)=>c.told?.name||c.as||(c.group&&c.host&&state.peers.some(p=>p.id===c.host)?shownAs(state,state.peers.find(p=>p.id===c.host)):state.name)
// A new group: the name all of its members know, or the present one.
export const nameFor=(state,peers)=>{
  const names=new Set(peers.map(p=>shownAs(state,p)))
  return names.size===1?[...names][0]:state.name
}
// Before a rename. Answers how to take it back.
export function keepNames(state){
  const all=[...state.peers.filter(p=>p.fingerprint),...state.groups].filter(c=>!c.as&&!c.told),names=all.map(c=>shownAs(state,c))
  all.forEach((c,i)=>{c.as=names[i]})
  return ()=>all.forEach(c=>{delete c.as})
}
export const photoURL=p=>'data:image/jpeg;base64,'+p
const historyLimit=100
export function log(state,entry,at=Date.now()){
  state.history=[{at,...entry},...(state.history||[])].slice(0,historyLimit)
}
// Keep the newest card until its reader decides. One that changes nothing ends
// an older one, because its sender has gone back.
export function offerCard(p,body,at=Date.now()){
  const card=readCard(body)
  if(!card)return false
  if(card.name===p.name&&card.photo===(p.photo||''))delete p.offered
  else p.offered={...card,at}
  return true
}
export function acceptCard(state,p){
  const {name,photo}=p.offered
  if(name!==p.name)log(state,{kind:'contact',who:p.id,from:p.name,to:name})
  if(photo!==(p.photo||''))log(state,{kind:'contactPhoto',who:p.id,to:photo?'set':'none'})
  p.name=name
  if(photo)p.photo=photo
  else delete p.photo
  delete p.offered
}
// Both read as the same name. Letters that only look alike are not recognized.
const plain=n=>n.normalize('NFKC').replace(/\p{Cf}/gu,'').replace(/\s+/g,' ').toLowerCase()
export const same=(a,b)=>plain(a)===plain(b)
// Someone else already goes by this name here.
export const sameName=(state,p,name)=>state.peers.find(o=>o!==p&&!o.ended&&[o.nick,o.name].some(n=>n&&same(n,name)))
