// The name and photo people share about themselves. A card never travels by
// itself: its owner sends it, and it shows only after the other person accepts.
// It proves nothing. Keys and the safety code are untouched by all of this.
export const photoBytes=8000
export const validName=n=>typeof n==='string'&&n.length>0&&n.length<=40&&n===n.trim()&&!/\p{Cc}/u.test(n)&&new TextEncoder().encode(n).length<=120
// Only a small JPEG, written as plain base64. Everything else is refused.
export function validPhoto(p){
  if(typeof p!=='string'||p.length>Math.ceil(photoBytes/3)*4||!/^\/9j\/[A-Za-z0-9+/]+={0,2}$/.test(p)||p.length%4)return false
  return true
}
export const cardBody=({name,photo})=>JSON.stringify({name,photo:photo||''})
export function readCard(body){
  try{
    const c=JSON.parse(body)
    return validName(c?.name)&&(c.photo===''||validPhoto(c.photo))?{name:c.name,photo:c.photo}:null
  }catch{return null}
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
// Someone else already goes by this name here.
export const sameName=(state,p,name)=>state.peers.find(o=>o!==p&&!o.ended&&[o.nick,o.name].some(n=>n?.toLocaleLowerCase()===name.toLocaleLowerCase()))
