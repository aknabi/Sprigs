// Feed ordinary application events between the production browser reducers in memory.
import * as chat from '../relay/ui/conversations.js'
import {readFileSync} from 'node:fs'
import {test} from 'node:test'
import {strict as assert} from 'node:assert'
import {runInNewContext} from 'node:vm'
import {parseInvitation,activeInvites,oneTime} from '../relay/ui/invitations.js'
import {readCard,same,shownAs,nameFor,keepNames} from '../relay/ui/card.js'
import {quietLeft,quietUntil,quietFor,endQuiet,validPlan,hush} from '../relay/ui/quiet.js'
import {peaks,clean,keptParts} from '../relay/ui/voice-rules.js'
import {cleanLook,accents,initials} from '../relay/ui/identity.js'
function examples(name){
  return JSON.parse(readFileSync(new URL('../protocol/fixtures/'+name+'.json',import.meta.url)))
}
function person(name) {return {name,peers:[],groups:[]}}
function endpoint(state,other){
  const peer={id:crypto.randomUUID(), name:other.name, identity:'fixture',approved:true,confirmed:true,out:[]}
  state.peers.push(peer)
  return peer
}
function groupFixture(){
  const owner=person('Owner'), alex=person('Alex'), petra=person('Petra')
  const a=endpoint(owner,alex), h=endpoint(owner,petra), o1=endpoint(alex,owner), o2=endpoint(petra,owner)
  const edges=[[a,alex,o1],[h,petra,o2],[o1,owner,a],[o2,owner,h]]
  function sync(){
    for(let i=0;i<5;i++){
      for(const [sender,target,receiver] of edges)while(sender.out.length)
        chat.receive(target,receiver,structuredClone(sender.out.shift()))
    }
  }
  const group=chat.group(owner,"Picnic",[a,h])
  sync()
  chat.join(alex,alex.groups[0])
  chat.join(petra,petra.groups[0])
  sync()
  assert(group.members.every(m=>m.active))
  return {owner,alex,petra,group,h,a,sync,o2}
}

test('deleting a local copy keeps author recall working',()=>{
  const {owner,alex,petra,group,sync}=groupFixture()
  chat.send(alex,alex.groups[0],"main","sample")
  sync()
  const msg=group.lines.at(-1)
  assert.equal(msg.id,petra.groups[0].lines.at(-1).id)
  chat.removeLine(group,msg)
  chat.send(alex,alex.groups[0],"main","",null,"recall",msg.id)
  sync()
  assert(petra.groups[0].lines.at(-1).recalled)
  assert.equal(group.lines.length,0)
})
test('a later invitation requires consent and skips intervening history',()=>{
  const {owner,petra,group,h,sync,o2}=groupFixture()
  chat.expel(owner,group,group.members.find(m=>m.id===h.id))
  sync()
  assert(petra.groups[0].ended)
  chat.invite(owner,group,h)
  sync()
  const fresh=petra.groups[0]
  assert(!fresh.ended && !fresh.joined)
  chat.send(owner,group,'main','before consent')
  sync()
  chat.join(petra,fresh)
  sync()
  chat.send(owner,group,'main','after consent')
  sync()
  assert.deepEqual(fresh.lines.map(m=>m.body),['after consent'])
})
test('topic titles follow the cross-platform contract',()=>{
  for(const {input,expected} of examples('titles'))assert.equal(chat.topicTitle(input),expected,input)
})

test('deleted text cannot be replayed or edited by a different member',()=>{
  const {owner,alex,group,a,h,sync}=groupFixture()
  chat.send(alex,alex.groups[0],"main","sample")
  sync()
  const msg=group.lines.at(-1)
  chat.removeLine(group,msg)
  for(const {type,sender,forward} of examples('deleted-group-post')){
    const frame={...msg,type,group:group.id,topic:crypto.randomUUID(),title:'Moved'}
    chat.receive(owner,sender==='alex'?a:h,frame)
    assert.equal(h.out.pop()?.type,forward?type:undefined)
    assert.equal(group.lines.length+a.out.length+h.out.length,0)
  }
})
test('old joins, invites and closures do not change a newer membership',()=>{
  const {owner,petra,group,h,sync,o2}=groupFixture()
  chat.expel(owner,group,group.members.find(m=>m.id===h.id))
  const old=h.out[0]
  delete old.generation // v1
  sync()
  chat.leave(petra,petra.groups[0])
  chat.receive(petra,o2,{...old,type:'invite',title:group.name,author:h.id})
  assert.equal(petra.groups.length,0)
  chat.invite(owner,group,h)
  const invite=h.out[0]
  sync()
  chat.receive(owner,h,{...old,type:'join'})
  assert.equal(group.members.find(m=>m.id===h.id).active,false)
  chat.join(petra,petra.groups[0])
  sync()
  chat.receive(petra,o2,old)
  chat.receive(petra,o2,invite)
  assert(chat.available(petra.groups[0]))
})

test('moves, recalls and new arrivals are independent of badge changes',()=>{
  const existing={id:'a',topic:'main',unread:true}
  const group={group:true,id:'group',joined:true,lines:[existing],muted:{jobs:true}}
  const state={peers:[],groups:[group]}
  const before=chat.messageIDs(state)
  existing.topic='jobs'
  assert.deepEqual(chat.deliveryAlerts(structuredClone(state),before,()=>true),{count:0,ordinary:false,temporary:false})
  const quiet=chat.messageIDs(state)
  existing.topic='main'
  assert.deepEqual(chat.deliveryAlerts(state,quiet),{count:1,ordinary:false,temporary:false})
  existing.recalled=true
  group.lines.push({id:'b',topic:'main',unread:true})
  assert.deepEqual(chat.deliveryAlerts(state,before),{count:1,ordinary:{chat:'group/group',message:'b'},temporary:false})
  group.lines[1].topic='jobs'
  assert.deepEqual(chat.deliveryAlerts(state,before,()=>true),{count:0,ordinary:false,temporary:true})
  assert.deepEqual(chat.deliveryAlerts(state,before),{count:0,ordinary:false,temporary:false})
})

test('the same ID in a different chat is new, linked and inactive chats stay silent',()=>{
  const line={id:'a',topic:'main',unread:true}
  const group={group:true,id:'one',joined:true,lines:[line]}
  const state={peers:[],groups:[group]}
  const before=chat.messageIDs(state)
  const peer={...group,group:false,identity:'fixture',approved:true,confirmed:true}
  assert.deepEqual(chat.deliveryAlerts({peers:[peer],groups:[]},before),{count:1,ordinary:{chat:'peer/one',message:'a'},temporary:false})
  const other={...group,id:'two'}
  state.groups.push(other)
  assert.deepEqual(chat.deliveryAlerts(state,before),{count:2,ordinary:{chat:'group/two',message:'a'},temporary:false})
  for(const flags of [{linked:true},{ended:true},{joined:false}]){
    state.groups[1]={...other,...flags}
    assert.deepEqual(chat.deliveryAlerts(state,before),{count:1,ordinary:false,temporary:false})
  }
})

test('early recall and move survive reload and only affect the original author',()=>{
  const state=person('Alex'),p=endpoint(state,'Petra')
  p.lines=[];p.drafts=[]
  const id=crypto.randomUUID(),topic=crypto.randomUUID()
  const e={id,type:'text',group:'',author:'owner',writer:'Petra',topic:'main',body:'Hello',title:''}
  chat.receive(state,p,{...e,type:'recall',body:''})
  const peer=structuredClone(p)
  chat.receive(state,peer,e)
  assert.equal(peer.lines.some(l=>l.body||l.unread),false)
  const other={...e,id:crypto.randomUUID()}
  const move={...other,topic,title:'Drinks',type:'move',body:'',revision:2}
  chat.receive(state,peer,move)
  chat.receive(state,peer,{...move,revision:1,topic:'main'})
  chat.receive(state,peer,other)
  assert.equal(peer.lines.find(l=>l.id===other.id).topic,topic)
})

test('one opaque alert picks the latest eligible arrival, follows a move and never guesses a different destination',()=>{
  const peer={id:'same',identity:'test',approved:true,confirmed:true,lines:[]}
  const group={group:true,id:'same',joined:true,lines:[],muted:{quiet:true}}
  const state={peers:[peer],groups:[group],alerts:true}
  const before=chat.messageIDs(state)
  const incoming={id:'same-line',topic:'drinks',unread:true,time:2}
  peer.lines.push({...incoming,time:1})
  group.lines.push(incoming,{id:'silent',topic:'quiet',time:4,unread:true})
  const {ordinary}=chat.deliveryAlerts(state,before)
  const token=chat.rememberAlert(state,ordinary)
  assert.match(token,/^[0-9a-f-]{36}$/)
  incoming.topic='new-place'
  assert.deepEqual(chat.alertDestination(state,token),{c:group,line:incoming})
  for(const flags of [{linked:true},{hidden:true},{hiddenTopics:{'new-place':true}},{muted:{'new-place':true}},{ended:true},{joined:false},{lines:[]}]){
    assert.equal(chat.alertDestination({...state,groups:[{...group,...flags}]},token),undefined)
  }
  for(const flags of [{unread:false},{mine:true},{recalled:true}]){
    assert.equal(chat.alertDestination({...state,groups:[{...group,lines:[{...incoming,...flags}]}]},token),undefined)
  }
  assert.equal(chat.alertDestination({...state,alerts:false},token),undefined)
  assert.equal(chat.alertDestination({...state,groups:[]},token),undefined)
  const next=chat.rememberAlert(state,{chat:'peer/same',message:'same-line'})
  assert.equal(chat.alertDestination(state,token),undefined)
  assert.equal(chat.alertDestination(state,next).c,peer)
})

test('invitation links are read as written, like in the apps',()=>{
  for(const {text,code,origin} of examples('invitation-links')){
    const found=parseInvitation(text)
    assert.deepEqual(found?[found.code,found.origin]:['',''],[code,origin],JSON.stringify(text))
  }
  for(const host of ['127.1','0x7f.1','2130706433'])assert.equal(parseInvitation('https://'+host+'/ui/connect#ABCDEFGHJKLM'),null)
})

test('an opened link is scrubbed at once and handed over only if exact',()=>{
  const source=readFileSync(new URL('../relay/ui/invite-link.js',import.meta.url),'utf8')
  const code='ABCDEFGHJKLM',site='https://chat.example.test'
  let again
  const open=address=>{
    let at=new URL(address)
    const window={},went=[],status={nodes:[],replaceChildren(...n){this.nodes=n}}
    let failed
    class HTMLScriptElement{}
    runInNewContext(source,{window,decodeURIComponent,HTMLScriptElement,navigator:{language:'en-GB'},
      get location(){return {href:at.href,hash:at.hash,pathname:at.pathname,replace:to=>went.push(new URL(to,at).href),reload:()=>went.push('reload')}},
      history:{replaceState:(a,b,to)=>{at=new URL(to,at)}},
      document:{getElementById:id=>id==='status'?status:null,createElement:()=>({})},
      addEventListener:(name,fn,capture)=>{assert.deepEqual([name,capture],['error',true]);failed=fn}})
    // Only a script that didn't load leaves the page empty.
    failed({target:{}})
    assert.deepEqual(status.nodes,[])
    const retry=()=>{
      failed({target:new HTMLScriptElement})
      assert.match(status.nodes[0],/couldn’t load/)
      status.nodes[1].onclick()
      return went.pop()
    }
    again=[retry(),retry()]
    const taken=[window.takeInvitation(),window.takeInvitation()]
    again.push(retry())
    return [at.href,...taken]
  }
  assert.deepEqual(open(site+'/ui/connect#'+code),[site+'/ui/',code,''])
  // Trying again opens exactly the same link, until the inbox has taken it once.
  assert.deepEqual(again,[site+'/ui/connect#'+code,site+'/ui/connect#'+code,'reload'])
  assert.deepEqual(open(site+'/ui/connect#abcd-efgh-jklm'),[site+'/ui/','abcd-efgh-jklm',''])
  assert.deepEqual(open(site+'/ui/#'+code),[site+'/ui/',code,''])
  assert.deepEqual(open(site+'/ui/connect'),[site+'/ui/','',''])
  assert.deepEqual(open(site+'/ui/#settings'),[site+'/ui/#settings','',''])
  for(const bad of ['connect?#','connect?other=1#','connect?a=b?#','%63onnect#','?#','?x=1#']){
    assert.deepEqual(open(site+'/ui/'+bad+code),[site+'/ui/','invalid',''],bad)
  }
  assert.deepEqual(open(site+'/ui/connect#'+code.repeat(6)),[site+'/ui/','invalid',''])
  assert.deepEqual(again,['reload','reload','reload'])
})

test('active invitations count every code that could still reach a profile',()=>{
  const now=1e12,min=60000
  const state={invites:[{state:'open',until:now+5*min},{state:'open',until:now-1},{state:'creating',created:now-min,seconds:900},{state:'used',until:now+min},{state:'revoked',until:now+min}],
    peers:[{invitation:'A',created:now-min},{invitation:'A',created:now-16*min},{invitation:'A',ended:true,created:now},{invitation:'',created:now}]}
  assert.deepEqual(activeInvites(state,now),[now+5*min,now+14*min,now+14*min])
  assert.deepEqual(activeInvites({peers:[]},now),[])
  // Spent with the first key, before a name is known. A reply's code is for one person.
  const code={invitation:'A',created:now-min}
  for(const [extra,want] of [[{},'live'],[{created:now-16*min},'expired'],[{remote:'k'},'claimed'],[{remote:'k',created:now-16*min},'claimed'],
    [{source:'handle'},'reserved'],[{federated:true},'reserved'],[{identity:'i',remote:'k'},''],[{ended:true},''],[{invitation:''},'']]){
    assert.equal(oneTime({...code,...extra},now),want,JSON.stringify(extra))
    assert.equal(activeInvites({peers:[{...code,...extra}]},now).length,want==='live'?1:0)
  }
})

test('labels and initials keep whole characters',()=>{
  const family='👨‍👩‍👧‍👦',flag='🇳🇱'
  assert.equal(initials(family+' '+flag),family+flag)
  assert.equal(initials('e\u0301mile alba'),'E\u0301A')
  assert.equal(initials('  '),'')
  for(const {name,initials:want} of examples('initials'))assert.equal(initials(name),want,name)
  assert.equal(cleanLook({label:'x'.repeat(20)+family}).label,'x'.repeat(20))
  assert.equal(cleanLook({label:'x'.repeat(20)+flag+'y'}).label,'x'.repeat(20)+flag)
})

test('a damaged look falls back to the plain one',()=>{
  const plain={label:'',accent:accents[0],symbol:'',photo:''}
  for(const bad of [undefined,null,7,'x',{label:7,accent:'red',symbol:'constructor',photo:'https://example.test/a.jpg'},{photo:'data:image/svg+xml;base64,AAAA'},{photo:'data:image/jpeg;base64,'+'A'.repeat(48000)}])assert.deepEqual(cleanLook(bad),plain)
  assert.deepEqual(cleanLook({label:' Work\u0007 ',accent:'teal',symbol:'work',photo:'data:image/jpeg;base64,AAAA'}),{label:'Work',accent:'teal',symbol:'work',photo:'data:image/jpeg;base64,AAAA'})
})

test('quiet hours follow the wall clock, across midnight, joined plans and a clock set back',()=>{
  const {cases}=JSON.parse(readFileSync(new URL('../protocol/fixtures/quiet-hours.json',import.meta.url),'utf8'))
  assert.ok(cases.length>15)
  for(const c of cases){
    assert.ok(c.plans.every(validPlan))
    assert.equal(quietLeft(c.plans,c.minute),c.left,c.why)
  }
  for(const bad of [null,{},{on:true,days:[],from:0,to:1},{on:true,days:[7],from:0,to:1},{on:true,days:[1,1],from:0,to:1},{on:true,days:[1],from:-1,to:1},{on:true,days:[1],from:0,to:1440},{on:1,days:[1],from:0,to:1}])assert.ok(!validPlan(bad))
  const at=(...a)=>new Date(...a).getTime(),night={on:true,days:[0,1,2,3,4,5,6],from:22*60,to:7*60}
  const now=at(2026,11,24,23,15,30)
  assert.equal(quietUntil(undefined,now),0)
  assert.equal(quietUntil({plans:[night]},now),at(2026,11,25,7))
  // Clocks change in this night in Europe. It still ends at seven.
  assert.equal(quietUntil({plans:[night]},at(2026,2,28,23)),at(2026,2,29,7))
  // By hand. It joins a plan that starts before it ends.
  assert.equal(quietUntil(quietFor({},1,now),now),now+3600000)
  assert.equal(quietUntil(quietFor({plans:[night]},4,at(2026,11,24,19)),at(2026,11,24,20)),at(2026,11,25,7))
  assert.equal(quietUntil(quietFor({},0,now),now+1e12),Infinity)
  assert.equal(quietUntil(quietFor({},4,now),now-1),0)
  // Ending it early skips this night only.
  const skipped=endQuiet({plans:[night]},now)
  assert.equal(quietUntil(skipped,now+60000),0)
  assert.equal(quietUntil(skipped,at(2026,11,25,22)),at(2026,11,26,7))
  assert.equal(quietUntil(quietFor(skipped,1,now),now),at(2026,11,25,7))
})

test('quiet time ends at the first real minute that is not quiet, also when the clock changes',()=>{
  const {moments}=JSON.parse(readFileSync(new URL('../protocol/fixtures/quiet-hours.json',import.meta.url),'utf8'))
  const zone=process.env.TZ
  try{
    for(const c of moments){
      process.env.TZ=c.zone
      const now=Date.parse(c.at),end=c.until==='never'?Infinity:c.until?Date.parse(c.until):0
      assert.equal(quietUntil({plans:c.plans},now),end,c.why)
      if(!c.endedUntil)continue
      const ended=endQuiet({plans:c.plans},now)
      assert.equal(ended.skip.until,Date.parse(c.endedUntil),c.why)
      for(let t=now;t<ended.skip.until;t+=60000)assert.equal(quietUntil(ended,t),0,c.why)
    }
    // Against asking minute by minute.
    for(const [name,from] of [['Europe/Madrid','2026-10-24T20:00:00Z'],['Europe/Madrid','2026-03-28T20:00:00Z'],['Australia/Lord_Howe','2026-04-04T10:00:00Z']]){
      process.env.TZ=name
      const plans=[{on:true,days:[6],from:65,to:155},{on:true,days:[5],from:1400,to:110}],start=Date.parse(from)
      const inside=t=>{const d=new Date(t);return quietLeft(plans,(d.getDay()+6)%7*1440+d.getHours()*60+d.getMinutes())>0}
      for(let m=0;m<900;m+=7){
        let t=start+m*60000
        const got=quietUntil({plans},t)
        if(!inside(t)){assert.equal(got,0);continue}
        while(inside(t))t+=60000
        assert.equal(got,t,name+' '+new Date(start+m*60000).toISOString())
      }
    }
  }finally{if(zone===undefined)delete process.env.TZ;else process.env.TZ=zone}
})

test('a new name reaches nobody it was not sent to, in messages, groups or rosters',()=>{
  const state={...person('Ann'),registered:true}
  const ben=endpoint(state,{name:'Ben'}),cy=endpoint(state,{name:'Cy'}),dee=endpoint(state,{name:'Dee'})
  for(const p of [ben,cy,dee])Object.assign(p,{lines:[],drafts:[]})
  for(const p of [ben,cy])p.fingerprint='f'
  const old=chat.group(state,'Old group',[ben,cy])
  for(const m of old.members)m.active=true
  ben.out=[];cy.out=[]
  const undo=keepNames(state)
  undo()
  assert.ok(!ben.as&&shownAs(state,ben)==='Ann')
  keepNames(state)
  state.name='Secret-name'
  ben.told={name:'Annika'}
  chat.send(state,ben,'main','Hi')
  chat.send(state,cy,'main','Hi')
  chat.send(state,old,'main','Hi all')
  chat.expel(state,old,old.members.find(m=>m.id===ben.id))
  assert.ok(!JSON.stringify([ben.out,cy.out]).includes('Secret-name'))
  assert.equal(ben.out[0].writer,'Annika')
  assert.equal(cy.out[0].writer,'Ann')
  assert.deepEqual(cy.out.find(e=>e.type==='roster').members[0].name,'Ann')
  // Dee connected after the change and saw the new name then.
  assert.equal(shownAs(state,dee),'Secret-name')
  assert.equal(chat.group(state,'One',[cy]).as,'Ann')
  assert.equal(nameFor(state,[cy,dee]),'Secret-name')
})

test('voice messages: the same bars everywhere, and cleanup only of what was read, is old and is not kept',()=>{
  const {cases}=JSON.parse(readFileSync(new URL('../protocol/fixtures/voice-peaks.json',import.meta.url),'utf8'))
  for(const c of cases)assert.equal(peaks(c.samples,c.bars),c.wave,c.note)
  const day=86400000,now=100*day,audio=(id,days,more={})=>({id,topic:'main',body:'Voice.m4a',time:now-days*day,file:{type:'audio/mp4',hash:'h'+id,key:'k'},words:'hello',...more})
  const lines=[audio('old',31),audio('edge',30),audio('young',29),audio('kept',90,{keep:true}),audio('unread',90,{unread:true}),{id:'text',time:0,body:'Old text'},{id:'photo',time:0,body:'a.jpg',file:{type:'image/jpeg',hash:'x'}}]
  const state={peers:[{id:'a',lines}],groups:[]},before=structuredClone(lines)
  assert.equal(clean(state,undefined,now).count,0)
  assert.equal(clean(state,1,now).count,0)
  assert.equal(clean(structuredClone(state),30,now,l=>l.id==='old').count,1,'one that is being kept right now is spared')
  const {count,undo}=clean(state,30,now)
  assert.equal(count,2)
  assert.deepEqual(lines[0],{id:'old',topic:'main',body:'Voice.m4a',time:now-31*day,cleaned:true})
  assert.deepEqual(lines.slice(2),before.slice(2))
  assert.deepEqual([...keptParts(state)],['hkept'])
  undo()
  assert.deepEqual(lines,before)
})

test('taking back a refused change keeps everything else, also what changed meanwhile',()=>{
  const line={id:'a',body:'Hi'},c={id:'c',lines:[line],drafts:[],mls:{checkpoint:'one',pending:[{id:1}]}},p={id:'p',out:[]}
  const {lines,mls}=c,was=JSON.stringify([c,p]),all=[c,c.lines,c.mls,c.mls.pending,line,p.out,undefined]
  const change=()=>{
    c.lines.push({id:'b'})
    c.mls.checkpoint='two'
    c.mls.pending.push({id:2})
    p.out.push({id:'b'})
    line.recalled=true
    c.added=1
    c.drafts=[{topic:'x',body:''}]
  }
  const undo=chat.reversible(all,change)
  c.drafts=[{topic:'main',body:'typed meanwhile'}]
  undo()
  assert.ok(c.lines===lines&&c.mls===mls&&c.lines[0]===line,'the same objects')
  assert.equal(c.drafts[0].body,'typed meanwhile')
  c.drafts=[]
  assert.equal(JSON.stringify([c,p]),was)
  assert.throws(()=>chat.reversible(all,()=>{change();throw Error('no')}))
  assert.equal(JSON.stringify([c,p]),was)
})

test('a refused send, move or recall is taken back from exactly what it can change',()=>{
  const state={name:'Ann',peers:[],groups:[]}
  const ben=endpoint(state,{name:'Ben'}),cy=endpoint(state,{name:'Cy'}),dee=endpoint(state,{name:'Dee'})
  for(const p of [ben,cy,dee])Object.assign(p,{lines:[],drafts:[]})
  const own=chat.group(state,'Own',[ben,cy])
  for(const m of own.members)m.active=true
  const theirs={id:crypto.randomUUID(),group:true,host:cy.id,me:crypto.randomUUID(),name:'Theirs',joined:true,members:[],lines:[],drafts:[]}
  state.groups.push(theirs)
  for(const c of [ben,own,theirs]){
    chat.send(state,c,'main','First')
    const line=c.lines.at(-1),topic=crypto.randomUUID()
    chat.draft(c,topic,'Boats','')
    c.archived={main:line.id}
    c.replying={main:line.id}
    for(const [id,change] of [[undefined,()=>chat.send(state,c,'main','Second',null,'text',undefined,'')],
      [line.id,()=>chat.send(state,c,topic,'',null,'move',line.id)],[line.id,()=>chat.send(state,c,'main','',null,'recall',line.id)]]){
      const was=structuredClone(state),objects=chat.touches(state,c,id)
      assert.ok(!objects.has(dee.lines)&&!objects.has(dee.out),'nothing of someone else')
      assert.ok(c===ben?!objects.has(cy.lines)&&!objects.has(cy.out):!objects.has(ben.lines),'and no other history')
      const undo=chat.reversible(objects,change)
      assert.notDeepEqual(state,was)
      undo()
      assert.deepEqual(state,was)
    }
  }
})

test('words on their way are no draft, come back in order if refused, and take nothing written since',()=>{
  const state={name:'Ann',peers:[],groups:[]},ben=endpoint(state,{name:'Ben'})
  Object.assign(ben,{lines:[],drafts:[]})
  chat.send(state,ben,'main','Question')
  chat.send(state,ben,'main','Other question')
  const [q,other]=ben.lines
  const write=(body,to)=>{chat.draft(ben,'main','',body);if(to)chat.reply(ben,'main',to.id)}
  const clock=Date.now
  let now=clock()
  Date.now=()=>++now
  try{
    write('once',q)
    const one=chat.hold(ben,'main',crypto.randomUUID(),'once')
    assert.equal(chat.drafted(ben,'main'),undefined)
    assert.equal(chat.replying(ben,'main'),undefined)
    assert.equal(chat.preferred(ben),'main')
    write('newer',other)
    chat.send(state,ben,'main','once',null,'text',one.sending,one.replyTo)
    assert.equal(ben.lines.at(-1).replyTo,q.id)
    chat.settle(ben,one)
    chat.settle(ben,one)
    assert.deepEqual([ben.drafts.map(d=>d.body),chat.replying(ben,'main')],[['newer'],other])
    // Refused, with and without something newer.
    const two=chat.hold(ben,'main',crypto.randomUUID(),'newer')
    chat.settle(ben,two)
    assert.deepEqual([ben.drafts.map(d=>[d.body,d.sending]),chat.replying(ben,'main')],[[['newer',undefined]],other])
    ben.drafts=[...ben.drafts,{...two}]
    chat.settle(ben,two)
    assert.ok(!ben.drafts.some(d=>d.sending),'also a copy of it')
    chat.draft(ben,'main','','newer')
    const three=chat.hold(ben,'main',crypto.randomUUID(),'newer')
    write('newest',q)
    const four=chat.hold(ben,'main',crypto.randomUUID(),'newest')
    write('and more')
    chat.settle(ben,three)
    chat.settle(ben,four)
    assert.deepEqual(chat.drafted(ben,'main').body.split('\n').sort(),['and more','newer','newest'])
    assert.equal(chat.replying(ben,'main'),other)
    // A topic that only its first words hold stays a topic.
    const topic=crypto.randomUUID()
    chat.draft(ben,topic,'Boats','ahoy')
    const five=chat.hold(ben,topic,crypto.randomUUID(),'ahoy')
    assert.equal(chat.topics(ben).get(topic),'Boats')
    // A restart in the middle. What was stored as a message is one, and the rest is a draft.
    const stored=structuredClone(state)
    assert.ok(chat.settleAll(stored))
    assert.equal(chat.drafted(stored.peers[0],topic).body,'ahoy')
    chat.send(state,ben,topic,'ahoy',null,'text',five.sending,'')
    const later=structuredClone(state)
    assert.ok(chat.settleAll(later)&&!chat.settleAll(later))
    assert.equal(chat.drafted(later.peers[0],topic),undefined)
    assert.equal(later.peers[0].lines.filter(l=>l.body==='ahoy').length,1)
  }finally{Date.now=clock}
})

test('only small, complete cards with a real photo header are read',()=>{
  const {cases,same:names}=JSON.parse(readFileSync(new URL('../protocol/fixtures/cards.json',import.meta.url),'utf8'))
  assert.ok(cases.length>30)
  for(const c of cases)assert.equal(!!readCard(c.body),c.ok,c.note)
  for(const [a,b,alike] of names)assert.equal(same(a,b),alike,a+' / '+b)
})

test('nothing gets through quiet time, and one alert follows if it is still needed',()=>{
  const target={chat:'peer/a',message:'m'},alerts={ordinary:target,temporary:true}
  const state={quiet:{timed:{since:0,until:100}}}
  assert.deepEqual(hush(state,alerts,()=>true,50),{quiet:true,changed:true})
  assert.deepEqual(state.missed,target)
  assert.deepEqual(hush(state,{ordinary:false,temporary:true},()=>true,60),{quiet:true,changed:false})
  assert.deepEqual(hush(state,{ordinary:false,temporary:false},()=>true,100),{quiet:false,changed:true,ordinary:target,temporary:false})
  assert.equal(state.missed,undefined)
  state.missed=target
  assert.equal(hush(state,{ordinary:false,temporary:false},()=>false,100).ordinary,false)
  assert.equal(hush(state,{ordinary:false,temporary:false},()=>true,100).ordinary,false)
})
