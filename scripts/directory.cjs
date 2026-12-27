// Three isolated operator keys, an offline quorum, and separate browser stores.
const {chromium}=require('playwright')
const stopChild=require('./stop-child.cjs')
const {spawn,execFileSync}=require('node:child_process')
const {randomBytes}=require('node:crypto')
const {setTimeout:delay}=require('node:timers/promises')
const os=require('node:os'),fs=require('node:fs'),assert=require('node:assert/strict')
const path=require('node:path')
const relay=process.env.TEST_RELAY||'build/continuity/relay'
const federation=process.argv.includes('--federation')
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'sprigs-names-'))
const f=name=>path.join(dir,name)
const cli=(...args)=>execFileSync(relay,['directory',...args],{encoding:'utf8'}).trim()
const key=name=>cli('key','-key',f(name))
const roots=['root0','root1','root2'].map(key)
const nodes=['a','b','c'].map(key)
const hosts=[0,1,2,3].map(i=>'http://127.0.0.1:'+(18931+i))
const operator=hosts.map(()=>randomBytes(32).toString('hex'))
const procs=[],errors=[]
let browser
const config=idxs=>idxs.map(i=>nodes[i]+'='+hosts[i]).join(',')
function approve(file){
 for(let i=0;i<2;i++)cli('sign','-file',f(file),'-key',f('root'+i))
 cli('inspect','-file',f(file))
}
async function wait(fn){
 for(let i=0;i<100;i++){if(await fn().catch(()=>false))return;await delay(100)}
 throw Error('Timed out waiting for a test relay')
}
const stop=i=>stopChild(procs[i])
async function start(i,policy='net'){
 const args=['-managed','-registration','open','-data',f('data'+i),'-listen',hosts[i].slice(7)]
 if(federation)args.push('-push-config',f('push.json'))
 if(i<3)args.push('-directory',f(policy),'-directory-key',f('abc'[i]))
 procs[i]=spawn(relay,args,{env:{...process.env,RELAY_ADMIN:operator[i]},stdio:['ignore','ignore','inherit']})
 await wait(async()=>procs[i].exitCode===null&&(await fetch(hosts[i]+'/healthz')).ok)
 if(i<3)await wait(async()=>(await fetch(hosts[i]+'/directory/v1/snapshot')).ok)
}
async function person(i,name,width=390){
 const p=await browser.newPage({locale:'en-GB',viewport:{width,height:844}})
 p.setDefaultTimeout(federation?18000:7500)
 p.on('pageerror',e=>errors.push(e.message))
 p.on('response',r=>{if(r.status()>=400)console.log(r.status(),new URL(r.url()).pathname)})
 await p.route(/^https?:/,route=>{
  if(new URL(route.request().url()).origin===hosts[i])return route.continue()
  errors.push('client tried another origin')
  return route.abort()
 })
 await p.goto(hosts[i]+'/ui/')
 await p.click('.joinHelp > summary')
 await p.locator('#first .service').getByText(i===3?'Requests stay on this relay.':'Requests can reach listed relays.').waitFor()
 if(i===0){
   await p.locator('#first .service summary').click()
   await p.getByText(hosts[1],{exact:true}).waitFor()
   assert.equal(await p.getByText(hosts[3],{exact:true}).count(),0)
   await p.screenshot({path:'build/papers/relay-options.png'})
 }
 await p.fill('#name',name)
 await p.click('#create')
 await p.locator('#app').waitFor()
 return p
}
const click=(p,name)=>p.getByRole('button',{name,exact:true}).click()
const closed=p=>p.locator('#sheet').waitFor({state:'hidden'})
const visible=(p,value)=>p.locator('#content').getByText(value,{exact:false}).first().waitFor()
async function claim(p,name,mode,conflict=false){
 await p.click('#settings')
 await click(p,'My handle')
 const input=p.locator('#content input')
 await input.waitFor()
 const existing=await input.isEditable()===false
 if(!existing){
  assert.equal(await p.locator('#content select').inputValue(),'closed')
  await input.fill(name)
 }
 await p.selectOption('#content select',mode)
 if(mode==='public')await p.screenshot({path:'build/papers/handle.png'})
 await click(p,existing?'Save':'Claim handle')
 if(conflict){await visible(p,'Already claimed');await p.click('#close')}
 else await closed(p)
}
async function find(p,name){
 await p.click('#connect')
 await click(p,'Find by handle')
 await p.fill('#content input',name)
 await click(p,'Find')
}
async function inbox(p){
 await p.click('#settings')
 await click(p,'Message requests')
}
async function run(){
 fs.mkdirSync('build/papers',{recursive:true})
 if(federation)fs.writeFileSync(f('push.json'),'{"simulated":true}',{mode:0o600})
 cli('create',...(federation?['-federation']:[]),'-file',f('net'),'-nodes',config([0,1,2]),'-roots',roots.join(','),'-threshold','2','-primary',nodes[0])
 approve('net')
 await start(0)
 await start(1)
 await start(3)
 assert.equal((await fetch(hosts[3]+'/directory/v1/snapshot')).status,404)
 assert.equal((await fetch(hosts[0]+'/v3/names',{method:'POST',headers:{'Content-Type':'application/json'},body:'{"action":"status"}'})).status,401)
 browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']})
 if(federation){
  await require('./federation.cjs')({person,hosts,claim,click,inbox,closed,find,visible,wait,stop,start,f,operator})
  assert.deepEqual(errors,[])
  return
 }
 const petra=await person(1,'Petra'),alex=await person(0,'Alex',1100),local=await person(3,'Sam')
 await claim(petra,'@Petra','public')
 // Verify local trust decisions against a synthetic directory record offline.
 const checks=await petra.evaluate(async()=>{
  const wire=await import('./wire.js')
  const token=()=>btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32)))).slice(0,43).replaceAll('+','-').replaceAll('/','_')
  const info={network:token(),account:token(),home:token(),live:true,shared:true,notes:[]}
  const keys={...await wire.directoryKeys(),network:info.network}
  await wire.verifyDirectory(keys,info)
  async function refused(test){
    try{await wire.verifyDirectory(keys,test);return false}catch{return true}
  }
  const rejected=[]
  for(const field of ['network','account','home'])rejected.push(await refused({...info,[field]:token()}))
  rejected.push(await refused({...info,notes:Array(41).fill({})}))
  rejected.push(await refused({...info,mine:{...info,owner:keys.signer.pub,box:keys.inbox.pub,name:'petra',mode:'public',revision:1,proof:''}}))
  return rejected
 })
 assert.deepEqual(checks,[true,true,true,true,true])
 console.log('PASS browser directory continuity, own proof and inbox limits')
 await claim(alex,'petra','requests',true)
 await local.route('**/v3/capabilities',r=>r.fulfill({status:400,body:''}))
 await local.click('#settings')
 await visible(local,'Could not check relay features.')
 await local.click('#close')
 await local.unroute('**/v3/capabilities')
 await claim(local,'@petra','closed')
 await claim(local,'@petra','requests')
 const jo=await person(3,'Jo',1200)
 await find(jo,'@petra')
 await visible(jo,'Same relay.')
 await visible(jo,'Ask to connect')
 await claim(local,'@petra','public')
 await click(jo,'Ask to connect')
 await visible(jo,'Action refused')
 assert.equal(await jo.locator('#content input').inputValue(),'@petra')
 await click(jo,'Find')
 await visible(jo,'Send message')
 await jo.click('#close')
 await inbox(local)
 await visible(local,'No requests')
 await local.click('#close')
 console.log('PASS stale handle clears old action and requires a fresh lookup and explicit consent')
 await claim(local,'@petra','requests')
 await find(jo,'@petra')
 await click(jo,'Ask to connect')
 await closed(jo)
 await inbox(local)
 await visible(local,'Wants to connect')
 // Lose one successful response and then interrupt cleanup, using synthetic clients.
 const sent=[]
 let cleanups=0
 await local.route(hosts[3]+'/v3/names',async route=>{
   const body=route.request().postDataJSON()
   if(body.action==='send'&&body.note.kind==='reply'){
     sent.push(body.note)
     if(sent.length===1){assert.equal((await route.fetch()).status(),200);return route.abort()}
   }
   if(body.action==='dismiss'&&++cleanups===1)return route.fulfill({status:503,body:'{}'})
   return route.continue()
 })
 await click(local,'Invite to private chat')
 await visible(local,'Delivery unconfirmed')
 await local.click('#close')
 await inbox(local)
 await click(local,'Retry saved reply')
 await visible(local,'Reply sent.')
 await local.click('#close')
 await inbox(local)
 await click(local,'Finish removing request')
 await closed(local)
 assert.equal(sent.length,2)
 assert.deepEqual(sent[0],sent[1])
 assert.equal(cleanups,2)
 console.log('PASS exact invitation retry, cleanup-only retry and one private peer')
 await inbox(jo)
 await click(jo,'Use invitation')
 await closed(jo)
 const approveText='Codes match · Accept'
 for(const p of [jo,local])await p.getByRole('button',{name:approveText}).waitFor()
 assert.equal(await jo.innerText('code'),await local.innerText('code'))
 await click(jo,approveText)
 assert.equal(await jo.locator('#message').isVisible(),false)
 await click(local,approveText)
 await local.fill('#message','Now we have both agreed')
 await local.click('#send')
 await jo.getByText('Now we have both agreed',{exact:false}).first().waitFor({timeout:15000})
 console.log('PASS local request leads to private chat only after independent approvals')

 await find(alex,'@PETRA')
 await visible(alex,'Another relay.')
 await visible(alex,hosts[1])
 await alex.locator('#sheet').screenshot({path:'build/papers/cross-relay.png'})
 await click(alex,'Send message')
 const body='Greetings from the other relay.'
 await alex.fill('#content textarea',body)
 await click(alex,'Send message')
 await closed(alex)
 const stored=fs.readFileSync(f('data1/names/requests.json'),'utf8')
 assert(!stored.includes(body)&&!stored.includes('Alex'))
 const snapshot=await (await fetch(hosts[1]+'/directory/v1/snapshot')).text()
 assert(!snapshot.includes(body)&&!snapshot.includes('Alex')&&!snapshot.includes('Greetings'))
 await inbox(petra)
 await visible(petra,body)
 assert.equal(await petra.getByRole('button',{name:'Invite to private chat'}).count(),0)
 await petra.screenshot({path:'build/papers/intro.png'})
 assert.equal(await petra.locator('#message').isVisible(),false)
 await click(petra,'Reply once')
 await petra.fill('#content textarea','Hello from Petra')
 await click(petra,'Reply once')
 await closed(petra)
 await inbox(alex)
 await visible(alex,'Hello from Petra')
 await click(alex,'Dismiss')
 await closed(alex)
 console.log('PASS distinct private scope, conflicting name, cross-service encrypted request and one reply without a direct chat')
 await claim(petra,'petra','requests')
 await find(alex,'@petra')
 await click(alex,'Ask to connect')
 await closed(alex)
 await inbox(petra)
 await visible(petra,'Wants to connect')
 await click(petra,'Block sender')
 await closed(petra)
 await find(alex,'@petra')
 await click(alex,'Ask to connect')
 await closed(alex)
 await inbox(petra)
 await visible(petra,'No requests')
 await petra.click('#close')
 await claim(petra,'petra','closed')
 await find(alex,'@petra')
 await visible(alex,'No available handle')
 await alex.click('#close')
 await claim(petra,'petra','public')
 await start(2)
 const current=await (await fetch(hosts[1]+'/directory/v1/snapshot')).text()
 fs.writeFileSync(f('final'),current)
 await stop(0)
 await stop(1)
 await stop(2)
 cli('update','-file',f('net'),'-out',f('next'),'-nodes',config([1,2]),'-primary',nodes[1],'-checkpoint',f('final'))
 approve('next')
 await start(1,'next')
 // C still trusts the old file. The surviving mirror B provides the new chain.
 await start(2)
 await wait(async()=>(await (await fetch(hosts[2]+'/directory/v1/snapshot')).json()).chain.length===2)
 const ivy=await person(2,'Ivy')
 await find(ivy,'@petra')
 await click(ivy,'Send message')
 await ivy.fill('#content textarea','After recovery')
 await click(ivy,'Send message')
 await closed(ivy)
 await petra.reload()
 await inbox(petra)
 await visible(petra,'After recovery')
 await claim(ivy,'ivy','requests')
 assert.deepEqual(errors,[])
 console.log('PASS closed policy, requests-only mode, blocking, restart, offline quorum changes writer, old mirror discovers new directory and accepts a new registration')
}
run().catch(e=>{console.error(e);process.exitCode=1}).finally(async()=>{
 if(browser)await browser.close()
 await Promise.all(hosts.map((_,i)=>stop(i)))
 fs.rmSync(dir,{recursive:true,force:true})
})
