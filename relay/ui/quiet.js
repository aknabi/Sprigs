// Quiet time of one profile. While it lasts nothing alerts: no chat, no topic
// and no temporary alert. Messages still arrive and count as unread.
const week=10080
export const planLimit=8
const minute=n=>Number.isInteger(n)&&n>=0&&n<1440
export const validPlan=p=>!!p&&typeof p.on==='boolean'&&minute(p.from)&&minute(p.to)&&Array.isArray(p.days)&&p.days.length>0&&p.days.length<8&&
  new Set(p.days).size===p.days.length&&p.days.every(d=>Number.isInteger(d)&&d>=0&&d<7)
// How many minutes from this one stay quiet. A plan that crosses midnight belongs
// to the day it starts on. The same start and end last a whole day. -1 is always.
export function quietLeft(plans,at){
  const covered=m=>{
    let best=0
    for(const p of plans)if(p.on){
      const length=p.to>p.from?p.to-p.from:p.to-p.from+1440
      for(const d of p.days){
        const since=(((m-d*1440-p.from)%week)+week)%week
        if(since<length)best=Math.max(best,length-since)
      }
    }
    return best
  }
  let total=0
  for(let more;(more=covered((at+total)%week));){
    total+=more
    if(total>=week)return -1
  }
  return total
}
const step=60000,offset=t=>new Date(t).getTimezoneOffset()
// The first minute after `from` with another clock offset, up to `to`, or 0.
function shift(from,to){
  for(let lo=from;lo<to;){
    let hi=Math.min(lo+1440*step,to)
    if(offset(lo)===offset(hi)){lo=hi;continue}
    while(hi-lo>step){
      const mid=lo+Math.floor((hi-lo)/2/step)*step
      if(offset(mid)===offset(lo))lo=mid;else hi=mid
    }
    return hi
  }
  return 0
}
// By the wall clock of this device. The first real minute whose wall clock isn't
// quiet ends it, also when that clock skips or repeats an hour.
function planned(list,now){
  const plans=(list||[]).filter(validPlan)
  for(let t=Math.floor(now/step)*step;;){
    const d=new Date(t),left=quietLeft(plans,(d.getDay()+6)%7*1440+d.getHours()*60+d.getMinutes())
    if(left<0)return Infinity
    if(!left)return t>now?t:0
    t=shift(t,t+left*step)||t+left*step
  }
}
// The end of the quiet time, Infinity if it has none, or 0 if it isn't quiet.
// A clock set back ends what was started by hand, rather than prolonging it.
export function quietUntil(quiet,now=Date.now()){
  const {timed,skip,plans}=quiet||{}
  const byHand=timed&&now>=timed.since&&(timed.until===null||now<timed.until)?timed.until??Infinity:0
  if(byHand===Infinity)return byHand
  if(!byHand&&skip&&now>=skip.since&&now<skip.until)return 0
  const start=byHand||now,rest=planned(plans,start)
  return Math.max(byHand,rest)
}
export const quietFor=(quiet,hours,now=Date.now())=>({plans:quiet?.plans||[],timed:{since:now,until:hours?now+hours*3600000:null}})
// Ends what was started by hand, and skips the rest of a plan that is running.
// Where the clock repeats an hour soon, the same rest isn't started once more.
export function endQuiet(quiet,now=Date.now()){
  const next={plans:quiet?.plans||[]}
  let rest=planned(next.plans,now)
  if(rest&&rest!==Infinity){
    const from=Math.floor(now/step)*step,again=shift(from,rest+120*step),repeated=again?offset(again)-offset(from):0
    for(let m=0;m<repeated;m++){
      const later=planned(next.plans,again+m*step)
      if(later){rest=Math.max(rest,later);break}
    }
  }
  if(rest)next.skip={since:now,until:rest===Infinity?now+86400000:rest}
  return next
}
// What to do with new messages. During quiet time only the last destination is
// kept. The first check afterwards alerts once, if that message is still unread.
export function hush(state,alerts,waiting,now=Date.now()){
  if(quietUntil(state.quiet,now)){
    if(alerts.ordinary)state.missed=alerts.ordinary
    return {quiet:true,changed:!!alerts.ordinary}
  }
  const missed=state.missed
  delete state.missed
  return {quiet:false,changed:!!missed,ordinary:alerts.ordinary||(missed&&waiting(missed)?missed:false),temporary:alerts.temporary}
}
// Safari ends push for a page that stays silent after a push. It must show
// something for each message, so that one takes the place of the later alert.
export const mustShow=()=>/AppleWebKit/.test(navigator.userAgent)&&!/Chrom/.test(navigator.userAgent)
