import * as mls from './foundation.js'
import {check,ready} from './wire.js'
import {strip} from './voice-rules.js'
import {offerCard,readCard,shownAs,nameFor} from './card.js'
const uuid=()=>crypto.randomUUID()
const isID=id=>typeof id==='string'&&/^[a-f0-9-]{36}$/i.test(id)
const text=(s,n)=>typeof s==='string'&&s.length<=n
const frame=(type,group='',fields={})=>({type,group,id:'',topic:'',title:'',body:'',author:'',writer:'',replyTo:'',members:[],...fields})
const fits=e=>new TextEncoder().encode(JSON.stringify(e)).length<=14000
export function topicTitle(raw){
  const name=raw.trim()
  return name.length<=64&&!['main','allgemein'].includes(name.toLowerCase())?name:''
}
export function available(c){return c.linked?!c.ended:c.group?c.joined&&!c.ended:ready(c)}
export function topics(c){
  const list=new Map([['main','Main']])
  for(const item of [...c.lines,...c.drafts])if(item.topic!=='main')list.set(item.topic,item.title)
  return list
}
export function label(c,k){
  return c.aliases?.[k]||topics(c).get(k)
}
export function renameTopic(c,k,raw){
  const all=topics(c)
  check(!c.linked&&k!=='main'&&all.has(k))
  const value=raw.trim()?topicTitle(raw):all.get(k)
  check(value&&![...all.keys()].some(id=>id!==k&&label(c,id).toLowerCase()===value.toLowerCase()))
  c.aliases??={}
  if(value===all.get(k))delete c.aliases[k]
  else c.aliases[k]=value
}
export function mayArchive(c,k){
  return k!=='main'&&!c.linked&&!c.lines.some(l=>l.topic===k&&l.unread)&&!c.drafts.some(d=>d.topic===k&&d.body.trim())
}
export function archiveTopic(c,k,archived){
  check(topics(c).has(k)&&mayArchive(c,k))
  c.archived??={}
  if(archived)c.archived[k]=true
  else delete c.archived[k]
}
export function clearTopic(state,c,k){
  const name=topics(c).get(k)
  check(!c.linked&&name)
  const ids=new Set(c.lines.filter(l=>l.topic===k).map(l=>l.id))
  check(!state.peers.some(p=>p.out.some(e=>ids.has(e.id))))
  if(c.group&&!c.host){
    c.removedAuthors??={}
    for(const l of c.lines)if(ids.has(l.id))c.removedAuthors[l.id]=l.author
  }
  c.lines=c.lines.filter(l=>l.topic!==k)
  reply(c,k,null)
  draft(c,k,name,'')
}
// A move changes the topic, never the chat or message ID. Scope IDs separately
// for people and groups, even if a refresh replaces the underlying objects.
const chatKey=c=>(c.group?'group/':'peer/')+c.id
export function messageIDs(state){
  const before=new Map()
  for(const c of [...state.peers,...state.groups]){
    if(c.linked)continue
    const ids=new Set()
    for(const line of c.lines)ids.add(line.id)
    before.set(chatKey(c),ids)
  }
  return before
}
const alertChat=c=>!c.linked&&!c.hidden&&available(c)
const alertLine=(c,line)=>line.unread&&!line.mine&&!line.recalled&&!c.hiddenTopics?.[line.topic]
export function deliveryAlerts(state,before,active){
  let count=0,ordinary=false,temporary=false,newest=-Infinity
  for(const c of [...state.peers,...state.groups]){
    if(!alertChat(c))continue
    const known=before?.get(chatKey(c))
    for(const line of c.lines){
      if(!alertLine(c,line))continue
      const muted=c.muted?.[line.topic]
      if(!muted)count++
      if(!before||known?.has(line.id))continue
      if(muted){
        if(active?.(c,line.topic))temporary=true
      }else if((line.time??0)>=newest){
        newest=line.time??0
        ordinary={chat:chatKey(c),message:line.id}
      }
    }
  }
  return {count,ordinary,temporary}
}
// One generic inbox notification replaces its predecessor. Keep its only
// destination inside the local encrypted index, never in the OS or a URL.
export function rememberAlert(state,target){
  const token=uuid()
  state.inboxAlert={token,...target}
  return token
}
export function alertDestination(state,token){
  const target=state.inboxAlert
  if(!state.alerts||!token||target?.token!==token)return
  const c=[...state.peers,...state.groups].find(item=>chatKey(item)===target.chat)
  if(!c||!alertChat(c))return
  const line=c.lines.find(item=>item.id===target.message)
  // Follow edits and moves only if the message is still safe to display.
  if(!line||!alertLine(c,line)||c.muted?.[line.topic]||c.archived?.[line.topic])return
  return {c,line}
}
export function preferred(c,unreadOnly=false){
  const draft=!unreadOnly&&drafts(c).findLast(d=>d.body.trim())
  return draft?.topic||c.lines.findLast(l=>l.unread)?.topic||'main'
}
export function activity(c){
  return Math.max(c.lines.at(-1)?.time||0,c.drafts.findLast(d=>d.body.trim())?.edited||0,c.created||0)
}
export function quoted(c,topic,id){
  return id&&c.lines.find(l=>l.id===id&&l.topic===topic&&!l.recalled)
}
export function replying(c,topic){
  return quoted(c,topic,c.replying?.[topic])
}
export function reply(c,topic,id){
  if(!c.replying)c.replying={}
  if(!id)delete c.replying[topic]
  else if(quoted(c,topic,id))c.replying[topic]=id
}
// Words on their way keep their place among the drafts until they are stored as a message,
// so nothing loses them. They are no draft any more: what is typed next is its own.
export const drafts=c=>c.drafts.filter(d=>!d.sending)
export const drafted=(c,topic)=>drafts(c).find(d=>d.topic===topic)
export function hold(c,topic,id,body){
  const quote=replying(c,topic)?.id||'',words={topic,title:topic==='main'?'':topics(c).get(topic)||'',body,replyTo:quote,edited:Date.now(),sending:id}
  c.drafts=[...c.drafts.filter(d=>d.topic!==topic||d.sending),words]
  reply(c,topic,null)
  return words
}
// They were stored, or they become a draft again, before anything written since.
export function settle(c,words){
  // By its ID, because clearing a chat that fails puts copies back.
  if(!c.drafts.some(d=>d.sending===words.sending))return
  c.drafts=c.drafts.filter(d=>d.sending!==words.sending)
  if(c.lines.some(l=>l.id===words.sending))return
  const {topic,title,edited}=words,other=drafted(c,topic)
  const body=[words,other].filter(d=>d?.body).sort((a,b)=>a.edited-b.edited).map(d=>d.body).join('\n')
  c.drafts=[...c.drafts.filter(d=>d!==other),{topic,title,body,edited}]
  if(!replying(c,topic))reply(c,topic,words.replyTo)
}
// After a restart nothing is on its way.
export function settleAll(state){
  let n=0
  for(const c of [...state.peers,...state.groups,...state.peers.map(p=>p.link)])for(const words of c?.drafts?.filter(d=>d.sending)||[]){settle(c,words);n++}
  return n>0
}
export function draft(c,topic,title,body){
  c.drafts=c.drafts.filter(d=>d.topic!==topic||d.sending)
  if(body||(!c.lines.some(l=>l.topic===topic)&&topic!=='main'))c.drafts.push({topic,title,body,edited:Date.now()})
}
export function contact(state,id){return state.peers.find(p=>p.id===id)}
function enqueue(state,g,id,e){
  const generation=g.host?g.generation:g.generations?.[id]
  contact(state,id).out.push(generation?{...e,generation}:e)
}
function circulate(state,c,e,except){
  if(!c.group)c.out.push(e)
  else if(c.host)enqueue(state,c,c.host,e)
  else for(const m of c.members){
    if(m.id!==except&&m.active)enqueue(state,c,m.id,e)
  }
}
function roster(state,g){
  const members=[{id:'owner',name:shownAs(state,g),active:true},...g.members.filter(m=>m.active)]
  circulate(state,g,frame('roster',g.id,{members}))
}
export function invite(state,g,p){
  if(g.mls)return mls.invite(state,g,p)
  check(g.group&&!g.host&&!g.ended&&ready(p)&&g.members.length<20&&!g.members.some(m=>m.id===p.id))
  g.members.push({id:p.id,name:p.name,active:false})
  enqueue(state,g,p.id,frame('invite',g.id,{title:g.name,author:p.id}))
}
export function expel(state,g,member){
  if(g.mls)return mls.expel(state,g,member)
  check(g.group&&!g.host&&!g.ended&&g.members.some(m=>m.id===member.id))
  enqueue(state,g,member.id,frame('close',g.id))
  removeMember(state,g,member.id)
}
function removeMember(state,g,id){
  g.members=g.members.filter(m=>m.id!==id)
  g.generations??={}
  g.generations[id]=(g.generations[id]??0)+1
  roster(state,g)
}
export function group(state,name,peers){
  check(peers.length>0&&peers.length<=20&&name.trim()&&text(name,64))
  const g={id:uuid(),group:true,me:'owner',name,joined:true,created:Date.now(),members:[],lines:[],drafts:[]}
  for(const p of peers)invite(state,g,p)
  g.as=nameFor(state,peers)
  state.groups.push(g)
  return g
}
export function join(state,g){
  if(g.mls)return mls.join(state,g)
  check(!g.joined&&!g.ended&&ready(contact(state,g.host)))
  circulate(state,g,frame('join',g.id))
  g.joined=true
}
export function leave(state,g){
  if(g.mls)return mls.leave(state,g)
  if(g.host){
    state.departed??={}
    state.departed[g.id]={host:g.host,generation:g.generation??0}
  }
  if(!g.ended){
    if(g.host)circulate(state,g,frame('leave',g.id))
    else for(const m of g.members)enqueue(state,g,m.id,frame('close',g.id))
  }
  state.groups=state.groups.filter(c=>c!==g)
}
export function detach(state,p){
  if(p.link)endLink(p)
  p.offer=null
  for(const g of state.groups){
    if(g.host===p.id)g.ended=true
    if(!g.host&&g.members.some(m=>m.id===p.id)){
      if(g.mls)mls.expel(state,g,g.members.find(m=>m.id===p.id))
      else removeMember(state,g,p.id)
    }
  }
}
// Titles normally live on messages. Keep an empty topic when its last
// message moves or is deleted, without replacing an in-progress draft.
function keepTopic(c,topic,title){
  if(!topics(c).has(topic))draft(c,topic,title,'')
}
export function removeLine(c,line){
  if(c.replying?.[line.topic]===line.id)reply(c,line.topic,null)
  if(c.group&&!c.host){
    c.removedAuthors??={}
    c.removedAuthors[line.id]=line.author
  }
  c.lines=c.lines.filter(l=>l!==line)
  keepTopic(c,line.topic,line.title)
}
// A delayed original can follow a recall or a move. Keep only the mutation,
// scoped to the authenticated author. Never cache supplied bodies or media.
function deferChange(c,e,author){
  if(e.type!=='move'&&e.type!=='recall')return false
  if(e.type==='move'&&e.topic!=='main'&&(!isID(e.topic)||!topicTitle(e.title)))return false
  const key=author+'/'+e.id
  c.deferred??={}
  const old=c.deferred[key]
  if(!old&&Object.keys(c.deferred).length>=256)return false
  if(old?.type==='recall'||(e.type==='move'&&old&&old.revision>(e.revision??0)))return false
  c.deferred[key]={type:e.type,id:e.id,topic:e.topic,title:e.title,revision:e.revision??0}
  return true
}
function authorized(c,e,author,line){
  if(!isID(e.id)||!Number.isSafeInteger(e.revision??0)||(e.revision??0)<0)return false
  const previous=line?.author??c.removedAuthors?.[e.id]
  if(!previous&&e.type!=='text')return deferChange(c,e,author)
  if(e.type==='recall')return previous===author&&!line?.recalled
  if(e.topic!=='main'&&(!isID(e.topic)||!topicTitle(e.title)))return false
  if(e.type==='move')return previous===author&&!line?.recalled&&(!line?.revision||e.revision>line.revision)
  return e.type==='text'&&!previous&&!!e.body.trim()
}
function apply(c,e,author,writer,mine=false){
  const line=c.lines.find(l=>l.id===e.id)
  if(!authorized(c,e,author,line))return false
  return applyLocally(c,e,author,writer,line,mine)
}
function applyLocally(c,e,author,writer,line,mine=false){
  if(e.type!=='text'&&!line)return false
  if(e.type==='recall'){
    if(c.replying?.[line.topic]===line.id)reply(c,line.topic,null)
    strip(line)
    delete line.cleaned
    Object.assign(line,{recalled:true,body:'',file:null,unread:false})
    return true
  }
  if(c.archived)delete c.archived[e.topic]
  if(e.type==='move'){
    if(c.replying?.[line.topic]===line.id)reply(c,line.topic,null)
    const {topic,title}=line
    Object.assign(line,{topic:e.topic,title:e.title,revision:e.revision??0})
    keepTopic(c,topic,title)
    return true
  }
  const key=author+'/'+e.id,early=c.deferred?.[key]
  if(early)delete c.deferred[key]
  c.lines.push({id:e.id,topic:e.topic,title:e.title,body:e.body,replyTo:isID(e.replyTo)?e.replyTo:"",file:e.file,author,writer,mine,unread:!mine,time:Date.now()})
  if(early)applyLocally(c,early,author,writer,c.lines.at(-1),mine)
  return true
}
// Runs `change` and answers how to take exactly that back from these objects. They stay
// the same objects. What someone else changed in them since stays too.
export function reversible(objects,change){
  const old=new Map([...objects].filter(Boolean).map(o=>[o,Array.isArray(o)?[...o]:{...o}])),back=[]
  const undo=()=>{for(const step of back)step()}
  const compare=()=>{
    for(const [o,was] of old){
      if(Array.isArray(o)){
        if(o.length===was.length&&o.every((v,i)=>v===was[i]))continue
        back.push(()=>{o.length=0;for(const v of was)o.push(v)})
      }else for(const k of new Set([...Object.keys(was),...Object.keys(o)])){
        const now=o[k]
        if(now===was[k]&&k in o===k in was)continue
        back.push(()=>{if(o[k]!==now)return;if(k in was)o[k]=was[k];else delete o[k]})
      }
    }
  }
  try{change()}catch(e){compare();undo();throw e}
  compare()
  return undo
}
// All that sending, moving or recalling can change: this chat, one line and the queues it
// goes into. No other chat's history, however long.
export function touches(state,c,id){
  const to=c.linked?[contact(state,c.host)]:!c.group?[c]:c.mls?[]:c.host?[contact(state,c.host)]:c.members.map(m=>contact(state,m.id))
  return new Set([c,c.lines,c.archived,c.deferred,c.replying,c.mls,c.mls?.pending,c.lines.find(l=>l.id===id),...to.map(p=>p?.out)])
}
// `quote` is what its writer was answering then. Drafts and answers begun since stay.
export function send(state,c,topic,body,file=null,action='text',id=uuid(),quote){
  check(available(c))
  if(c.linked){
    const phone=contact(state,c.host)
    check(c.expires>Date.now()&&phone?.link===c&&ready(phone)&&action==='text'&&!file&&topic==='main'&&!body.startsWith('sprigs://'))
    const event=frame('linkSend','',{id,topic:c.scope,body})
    check(new TextEncoder().encode(body).length<=12000&&fits(event))
    phone.out.push(event)
    c.lines.push({id,topic:'main',title:'',body,author:'self',mine:true,unread:false,time:Date.now(),waiting:true})
    if(quote===undefined)draft(c,'main','','')
    return
  }
  const e=frame(action,c.group?c.id:'',{id,topic,title:topic==='main'?'':topics(c).get(topic),body,replyTo:action==='text'?(quote===undefined?replying(c,topic):quoted(c,topic,quote))?.id||'':'',author:c.me||'owner',writer:shownAs(state,c),file})
  if(action!=='text')e.revision=(c.lines.find(l=>l.id===id)?.revision??0)+1
  check(text(e.title,64)&&new TextEncoder().encode(body).length<=12000&&fits(e))
  if(c.mls){
    check(authorized(c,e,e.author,c.lines.find(l=>l.id===id)))
    mls.post(state,c,e)
  }
  check(apply(c,e,e.author,e.writer,true))
  if(!c.mls)circulate(state,c,e)
  if(action==='text'&&!file&&quote===undefined){draft(c,topic,e.title,'');reply(c,topic,null)}
}
export function sendCard(p,body){
  const e=frame('card','',{id:uuid(),body})
  check(ready(p)&&readCard(body)&&fits(e))
  // One that hasn't left yet is replaced, so only the newest choice goes out.
  p.out=[...p.out.filter(o=>o.type!=='card'),e]
  return e.id
}
// Whether the last card for this contact is still here. Nobody learns more than
// that it was handed over, because the other person's choice is theirs.
export const cardWaits=p=>!!p.told&&(p.out.some(e=>e.id===p.told.id)||p.pending.some(e=>e.card===p.told.id))
// Whether an alert kept during quiet time still has a reason.
export function stillWaiting(state,target){
  const c=[...state.peers,...state.groups].find(item=>chatKey(item)===target.chat)
  const line=c&&alertChat(c)&&c.lines.find(item=>item.id===target.message)
  return !!line&&alertLine(c,line)&&!c.muted?.[line.topic]
}
export function receive(state,p,e){
  if(e&&typeof e.type==='string'&&e.type.startsWith('mls')){
    try{mls.incoming(state,p,e)}catch{ /* Reject malformed enrollment without changing delivery mode. */ }
    return
  }
  if(!ready(p)||!e||!text(e.type,12)||!text(e.body,12000)||!text(e.title,64)||!text(e.writer,40)||
     !text(e.author,36)||!text(e.topic,36)||!fits(e))return
  if(e.group===''&&e.type.startsWith('link')){
    if(e.type==='linkStart'&&p.offer&&p.offer.expires>Date.now()&&isID(e.topic)&&e.title&&text(e.body,64)){
      p.offer=null
      const now=Date.now()
      const expires=Math.min(now+86400000,Number.isSafeInteger(e.linkUntil)?e.linkUntil:now+86400000)
      if(expires<=now||p.link)return
      p.link={id:uuid(),host:p.id,scope:e.topic,linked:true,name:e.title,subtitle:e.body,created:now,expires,lines:[],drafts:[]}
      return
    }
    const l=p.link
    if(!l||l.ended||l.scope!==e.topic)return
    if(e.type==='linkEnd'||l.expires<=Date.now()){endLink(p);return}
    if(!isID(e.id))return
    const old=l.lines.find(item=>item.id===e.id)
    if(e.type==='linkRecall'&&old)Object.assign(old,{body:'',recalled:true,unread:false})
    if(e.type==='linkPost'&&['self','peer'].includes(e.author)&&e.body){
      if(old){if(e.author==='self'&&old.mine)old.waiting=false;return}
      const mine=e.author==='self'
      l.lines.push({id:e.id,topic:'main',title:'',body:e.body,author:e.author,mine,unread:!mine,time:Date.now()})
    }
    return
  }
  if(e.group===''&&e.type==='card'){offerCard(p,e.body);return}
  if(e.group===''){apply(p,e,p.id,p.name);return}
  const generation=e.generation??0
  if(!isID(e.group)||!Number.isSafeInteger(generation)||generation<0)return
  const g=state.groups.find(g=>g.id===e.group)
  if(g?.mls)return
  if(e.type==='invite'){
    if(!e.title.trim()||!isID(e.author))return
    const prior=g??state.departed?.[e.group]
    if(prior&&(prior.host!==p.id||generation<=(prior.generation??0)))return
    if(g&&g.me!==e.author)return
    const invitation=g??{id:e.group,group:true,me:e.author,host:p.id,name:e.title,created:Date.now(),lines:[],drafts:[]}
    Object.assign(invitation,{generation,joined:false,ended:false,members:[]})
    if(!g)state.groups.push(invitation)
    if(state.departed)delete state.departed[e.group]
    return
  }
  if(!g||g.ended)return
  if(g.host){
    if(p.id!==g.host||generation!==(g.generation??0))return
    if(e.type==='close'){g.ended=true;return}
    if(!g.joined)return
    if(e.type==='roster'){
      if(Array.isArray(e.members)&&e.members.length<=21&&e.members.every(m=>m&&text(m.name,40)&&text(m.id,36)&&m.active===true)&&
        e.members.some(m=>m.id===g.me)&&e.members.some(m=>m.id==='owner'))g.members=e.members
      return
    }
    const m=g.members.find(m=>m.id===e.author&&m.active)
    if(m&&m.id!==g.me)apply(g,e,m.id,m.name)
    return
  }
  const m=g.members.find(m=>m.id===p.id)
  if(!m||generation!==(g.generations?.[p.id]??0))return
  if(e.type==='join'&&!m.active){m.active=true;roster(state,g)}
  else if(e.type==='leave')removeMember(state,g,m.id)
  else if(m.active){
    const line=g.lines.find(l=>l.id===e.id)
    if(!authorized(g,e,p.id,line))return
    applyLocally(g,e,p.id,p.name,line)
    const {id,topic,title,body,file,replyTo}=e
    const outbound=frame(e.type,g.id,{id,topic,title,author:p.id,writer:p.name})
    if(e.revision)outbound.revision=e.revision
    if(e.type==='text')Object.assign(outbound,{body,file,replyTo})
    circulate(state,g,outbound,p.id)
  }
}

export function offer(p,code){
  check(ready(p)&&(!p.link||p.link.ended))
  p.offer={code,expires:Date.now()+300000}
  p.out.push(frame('linkOffer','',{body:code}))
}
// Drop both the local projection and any queued sends for this delegation.
// The phone independently checks scope, visibility and expiry on every send.
function endLink(p){
  const c=p.link
  if(!c)return
  p.out=p.out.filter(e=>e.topic!==c.scope)
  p.pending=p.pending.filter(e=>e.linkScope!==c.scope)
  Object.assign(c,{ended:true,name:'',subtitle:'',lines:[],drafts:[],replying:{}})
  p.link=null
}
export function expireLinks(state){
  let changed=false
  for(const p of state.peers)if(p.link&&(p.link.ended||p.ended||!p.link.expires||p.link.expires<=Date.now())){
    endLink(p)
    changed=true
  }
  return changed
}
export function unlink(state,c){
  const p=contact(state,c.host)
  check(p.link===c)
  endLink(p)
  if(ready(p))p.out.push(frame('linkEnd','',{topic:c.scope}))
}
