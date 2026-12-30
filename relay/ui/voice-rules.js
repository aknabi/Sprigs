// What a voice message is, and what is kept of it on this device.
export const limit=120000,speeds=[1,1.5,2],bars=40
export const isVoice=l=>!!l.file&&typeof l.file.type==='string'&&l.file.type.startsWith('audio/')
// The loudest moment of each part, as one hex digit. The loudest of all is f.
export function peaks(samples,count=bars){
  const out=[]
  let top=0
  for(let i=0;i<count;i++){
    let most=0
    for(let j=Math.floor(i*samples.length/count);j<Math.floor((i+1)*samples.length/count);j++)most=Math.max(most,Math.abs(samples[j]))
    out.push(most)
    top=Math.max(top,most)
  }
  return out.map(v=>(top>0?Math.round(v/top*15):0).toString(16)).join('')
}
export const validWave=w=>typeof w==='string'&&/^[0-9a-f]{40}$/.test(w)
// Cleaning takes away the key, so nobody here can open the audio again. It is
// about messages someone has read. Keep wins, and so does a doubtful clock.
export const cleaningDays=[7,30,90]
export const cleanable=(l,days,now=Date.now())=>isVoice(l)&&!l.keep&&!l.unread&&cleaningDays.includes(days)&&l.time<=now-days*86400000
export function strip(l){
  for(const k of ['file','keep','wave','seconds','words'])delete l[k]
}
// `spared` are being kept right now.
export function clean(state,days=state.voiceDays,now=Date.now(),spared=()=>false){
  const found=[...state.peers,...state.groups].flatMap(c=>c.linked?[]:c.lines).filter(l=>cleanable(l,days,now)&&!spared(l)),old=found.map(l=>({...l}))
  for(const l of found){strip(l);l.cleaned=true}
  return {count:found.length,undo:()=>found.forEach((l,i)=>{delete l.cleaned;Object.assign(l,old[i])})}
}
export const partsOf=file=>file.chunks??[file.hash]
// Kept copies that no message here needs any more can go.
export const keptParts=state=>new Set([...state.peers,...state.groups].flatMap(c=>c.lines).filter(l=>l.keep&&l.file).flatMap(l=>partsOf(l.file)))
export const clock=s=>Math.floor(s/60)+':'+String(Math.floor(s%60)).padStart(2,'0')
