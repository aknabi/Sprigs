// MLS state and exact outbound bytes live in the encrypted group record.
// Existing verified pair channels carry enrollment controls only.
import {shownAs,nameFor} from './card.js'
import {check,ready,groupRequest} from './wire.js'

let transition
export function install(engine){transition=engine}
export const available=()=>!!transition
const random=()=>crypto.getRandomValues(new Uint8Array(32))
const b64=data=>btoa(String.fromCharCode(...data)).replaceAll('+','-').replaceAll('/','_').replaceAll('=','')
const token=()=>b64(random())
const hex=id=>id.replaceAll('-','')
const packetID=()=>hex(crypto.randomUUID())
const wireID=id=>id==='main'?id:b64(hex(id).match(/../g).map(s=>parseInt(s,16)))
function localID(value){
  if(value==='main')return value
  const raw=atob(value.replaceAll('-','+').replaceAll('_','/'))
  check(raw.length===16)
  return Array.from(raw,c=>c.charCodeAt(0).toString(16).padStart(2,'0')).join('')
    .replace(/(.{8})(.{4})(.{4})(.{4})(.{12})/,'$1-$2-$3-$4-$5')
}
function run(request){
  check(transition)
  const result=JSON.parse(transition(JSON.stringify(request)))
  check(!result.error)
  return result
}
function identity(state){
  if(!state.foundation){
    const person=run({op:'key'}),device=run({op:'key'})
    const listing=run({op:'authorize',private:person.private,listing:{person:person.public,
      revision:1,devices:[device.public],routes:[],signature:''}})
    state.foundation={person,device,listing}
  }
  return state.foundation
}
function step(state,g,op,args={}){
  const me=identity(state),m=g.mls
  return run({op,private:me.device.private,person:me.person.public,group:m.route,
    direct:m.direct,owner:m.owner,roster:m.roster.map(entry=>entry.listing),state:m.checkpoint,...args})
}
function control(peer,g,type,fields){
  check(peer&&ready(peer)&&!peer.federated)
  const record={type,group:g.id,foundation:fields}
  check(new TextEncoder().encode(JSON.stringify(record)).length<=14000)
  peer.out.push(record)
}
const contact=(s,id)=>s.peers.find(p=>p.id===id)
const publicCard=(s,name)=>({name,listing:identity(s).listing})
function verifyCard(card){
  check(typeof card.name==='string'&&card.name.length>0&&card.name.length<=40)
  const verified=run({op:'verify',person:card.listing.person,listing:card.listing,after:0})
  check(verified.devices.length===1)
  return {name:card.name,listing:verified}
}
export function invite(state,g,peer){
  check(!peer.federated&&!g.host&&!g.members.some(m=>m.id===peer.id)&&g.members.length<(g.mls.direct?1:20))
  const m=g.mls
  control(peer,g,'mlsInvite',{name:g.name,route:m.route,card:publicCard(state,shownAs(state,g)),direct:m.direct})
  g.members.push({id:peer.id,name:peer.name,active:false})
}
export function create(state,name,peers,direct=false){
  check(name&&name.length<=64&&peers.length&&peers.length<=(direct?1:20)&&peers.every(p=>ready(p)&&!p.federated))
  const as=nameFor(state,peers),m={route:token(),target:token(),owner:identity(state).device.public,direct,roster:[publicCard(state,as)],pending:[]}
  const g={id:crypto.randomUUID(),group:true,me:'owner',name,as,joined:true,
    mls:m,created:Date.now(),members:[],lines:[],drafts:[]}
  m.checkpoint=step(state,g,'create').state
  m.pending.push({action:'create',target:m.target})
  state.groups.push(g)
  for(const p of peers)invite(state,g,p)
  return g
}
export function join(state,g){
  const m=g.mls
  check(!m.checkpoint&&g.host&&!g.ended&&m.roster.length===1)
  m.roster.push(publicCard(state,shownAs(state,g)))
  const offer=step(state,g,'offer')
  m.checkpoint=offer.state
  m.pending.push({action:'offer',target:m.target})
  m.offer=offer.wire
}
function announce(state,g){
  for(const member of g.members)if(member.active){
    control(contact(state,member.id),g,'mlsRoster',{roster:g.mls.roster})
  }
}
function queue(m,action,result,target){
  m.checkpoint=result.state
  m.pending.push({action,id:packetID(),target,epoch:result.epoch,wire:result.wire,welcome:result.welcome})
}
export function expel(state,g,member){
  check(!g.host&&g.members.includes(member))
  if(member.active){
    const result=step(state,g,'remove',{device:member.device})
    queue(g.mls,'remove',result,member.target)
    g.mls.roster=g.mls.roster.filter(p=>p.listing.person!==member.person)
  }
  g.members=g.members.filter(x=>x!==member)
  const peer=contact(state,member.id)
  if(peer&&ready(peer))control(peer,g,'mlsClose',{})
  announce(state,g)
}
export function incoming(state,p,e){
  if(!ready(p)||p.federated||!available()||typeof e.group!=='string'||!/^[a-f0-9-]{36}$/.test(e.group))return
  e={...e.foundation,type:e.type,group:e.group}
  const g=state.groups.find(c=>c.id===e.group)
  if(e.type==='mlsInvite'&&!g){
    check(typeof e.name==='string'&&e.name.length>0&&e.name.length<=64&&typeof e.direct==='boolean')
    check(typeof e.route==='string'&&/^[\w-]{43}$/.test(e.route)&&!state.groups.some(c=>c.mls?.route===e.route))
    const card=verifyCard(e.card)
    if(p.mlsPerson)check(p.mlsPerson===card.listing.person)
    const mls={owner:card.listing.devices[0],route:e.route,roster:[card],pending:[],direct:e.direct,target:token()}
    state.groups.push({id:e.group,group:true,host:p.id,mls,name:e.name,joined:false,created:Date.now(),members:[],lines:[],drafts:[]})
    return
  }
  if(!g?.mls||g.ended)return
  const m=g.mls
  if(g.host===p.id){
    if(e.type==='mlsClose'){g.ended=true;delete m.checkpoint;m.pending=[]}
    if(e.type==='mlsRoster'&&m.checkpoint){
      check(Array.isArray(e.roster)&&e.roster.length>=2&&e.roster.length<=(m.direct?2:21))
      const list=e.roster.map(verifyCard)
      check(list[0].listing.devices[0]===m.owner&&list.some(x=>x.listing.person===state.foundation.person.public))
      m.confirmed=true
      m.roster=list
      g.members=list.map(x=>({name:x.name,id:x.listing.person,active:true}))
    }
  }else if(!g.host){
    const member=g.members.find(x=>x.id===p.id)
    if(!member)return
    if(e.type==='mlsLeave'){expel(state,g,member);return}
    if(e.type!=='mlsOffer'||member.active)return
    const card=verifyCard(e.card),device=card.listing.devices[0]
    check(typeof e.target==='string'&&/^[\w-]{43}$/.test(e.target))
    if(p.mlsPerson)check(p.mlsPerson===card.listing.person)
    const roster=[...m.roster,card]
    const result=step(state,g,'add',{wire:e.wire,accept:device,roster:roster.map(x=>x.listing)})
    p.mlsPerson=card.listing.person
    Object.assign(member,{device,person:p.mlsPerson,target:e.target,active:true})
    m.roster=roster
    queue(m,'add',result,e.target)
    announce(state,g)
  }
}
export function post(state,g,e){
  const action={text:1,move:2,recall:3}[e.type]
  check(action&&g.joined&&!g.ended)
  const event={version:4,event_id:wireID(crypto.randomUUID()),message_id:wireID(e.id),
    action,revision:e.revision??0,body:e.body,topic:action===3?'':wireID(e.topic),
    title:action===3?'':e.title,reply_to:e.replyTo?wireID(e.replyTo):'',attachment:e.file?JSON.stringify(e.file):''}
  const result=step(state,g,'send',{event})
  queue(g.mls,'send',result)
  g.mls.pending.at(-1).localMessage=e.id
}
function project(state,g,result){
  const change=result.change
  if(!change)return
  const id=localID(change.key.split('/')[1])
  const prior=g.lines.find(l=>l.id===id)
  if(prior?.mine||prior&&prior.author!==result.author)return
  if(change.recalled){
    if(prior)Object.assign(prior,{body:'',file:null,recalled:true,unread:false})
    return
  }
  if(!change.post||(!prior&&!change.new))return
  const e=change.post
  if(prior&&e.action===2){prior.topic=localID(e.topic);prior.title=e.title;return}
  if(prior&&e.action===4){prior.body=e.body;return}
  const person=g.mls.roster.find(x=>x.listing.person===result.author)
  const line=prior||{id,author:result.author,writer:person?.name||'Member',mine:false,unread:true,time:Date.now()}
  let file=null
  if(e.attachment){
    try{file=JSON.parse(e.attachment)}catch{ /* Ignore invalid media without stalling the inbox. */ }
  }
  Object.assign(line,{body:e.body,topic:localID(e.topic),title:e.title,file,
    replyTo:e.reply_to?localID(e.reply_to):''})
  if(!prior)g.lines.push(line)
}
export async function leave(state,g){
  if(!g.ended){
    if(g.host)control(contact(state,g.host),g,'mlsLeave',{})
    else await groupRequest(state,g.mls.route,{action:'close'})
  }
  state.groups=state.groups.filter(c=>c!==g)
}
export async function sync(state,g,save){
  const m=g.mls
  if(g.ended||!m.checkpoint)return false
  let changed=false
  const send=q=>groupRequest(state,m.route,q)
  // Reissue an interrupted ACK before opening any new packet.
  if(m.ack){await send({action:'ack',id:m.ack});delete m.ack;await save()}
  if(m.pending.length)await save()
  while(m.pending.length){
    const {localMessage,...command}=m.pending[0]
    try{await send(command)}catch(error){
      if(!localMessage||error.message!=='409')throw error
      // An old epoch may already have reached its original recipients.
      // Never re-seal for a different membership without the user's choice.
      const line=g.lines.find(l=>l.mine&&l.id===localMessage)
      if(line)line.unconfirmed=true
    }
    if(localMessage)changed=true
    m.pending.shift()
    if(m.offer){
      const peer=contact(state,g.host)
      control(peer,g,'mlsOffer',{card:publicCard(state,shownAs(state,g)),wire:m.offer,target:m.target})
      peer.mlsPerson=m.roster[0].listing.person
      delete m.offer
    }
    await save()
  }
  if(!g.joined&&!m.confirmed)return changed
  for(let n=0;n<32;n++){
    const packet=await send({action:'read'})
    if(!packet)break
    const result=step(state,g,g.joined?'receive':'join',{wire:packet.wire})
    project(state,g,result)
    g.joined=true
    m.checkpoint=result.state
    m.ack=packet.id
    await save()
    changed=true
    await send({action:'ack',id:m.ack})
    delete m.ack
    await save()
  }
  return changed
}
