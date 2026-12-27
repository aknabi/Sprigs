// Synthetic integration harness. Private checkpoints cross this test process,
// never an HTTP boundary. Use the actual host language adapters and browser.
const {chromium}=require('playwright')
const {spawn}=require('node:child_process')
const {randomBytes}=require('node:crypto')
const {createInterface}=require('node:readline')
const {once}=require('node:events')
const {setTimeout:delay}=require('node:timers/promises')
const assert=require('node:assert/strict')
const fs=require('node:fs'),os=require('node:os'),net=require('node:net')
const stop=require('./stop-child.cjs')
const dir=fs.mkdtempSync(os.tmpdir()+'/sprigs-mls-')
const root=process.cwd()+'/build/foundation/'
const token=()=>randomBytes(32).toString('base64url')
const id=()=>randomBytes(16).toString('hex')
const group=token(),admin=token()
const children=[]
let browser,base
function native(cmd,args){
  const child=spawn(cmd,args,{stdio:['pipe','pipe','inherit']})
  children.push(child)
  const input=createInterface({input:child.stdout})[Symbol.asyncIterator]()
  return async request=>{
    child.stdin.write(JSON.stringify(request)+'\n')
    const response=await input.next()
    assert(!response.done,'host adapter stopped')
    return JSON.parse(response.value)
  }
}
async function web(){
  browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']})
  const page=await browser.newPage()
  await page.route('**/*',route=>{
    const url=new URL(route.request().url())
    if(url.origin!==base)return route.abort()
    if(url.pathname==='/')return route.fulfill({contentType:'text/html',body:'<title>Isolated MLS peer</title>'})
    if(['/sprigs_engine.js','/sprigs_engine_bg.wasm'].includes(url.pathname)){
      return route.fulfill({path:root+'browser'+url.pathname})
    }
    return route.abort()
  })
  await page.goto(base)
  await page.evaluate(async()=>{
    const api=await import('/sprigs_engine.js')
    await api.default()
    window.step=q=>JSON.parse(api.transition(JSON.stringify(q)))
  })
  return q=>page.evaluate(q=>window.step(q),q)
}
async function call(path,method,headers,body,want=200){
  const r=await fetch(base+path,{method,headers,body,redirect:'error',signal:AbortSignal.timeout(10000)})
  assert.equal(r.status,want,method+' '+path+' returned '+r.status+' instead of '+want)
  return r
}
async function control(route,data,status=200){
  const headers={'Content-Type':'application/json'}
  if(route==='admin')headers.Authorization='Bearer '+admin
  return (await call('/v3/'+route,'POST',headers,JSON.stringify(data),status)).json()
}
const {enroll,peer}=require('./pilot-devices.cjs')(control,call)
async function user(run,n){
  const session=await enroll(n)
  const device=await run({op:'key'}),identity=await run({op:'key'})
  const listing=await run({op:'authorize',private:identity.private,listing:{
    person:identity.public,devices:[device.public],routes:[],revision:1,signature:''}})
  const target=token()
  let state
  const user={session,listing,target,device:device.public,
    async process(op,fields={},reject=false){
      const response=await run({op,state,private:device.private,person:identity.public,
        group,direct:false,roster:user.roster,...fields})
      if(reject){assert(response.error,op+' should fail');return}
      if(response.error)throw Error(op+' failed: '+response.error)
      state=response.state
      return response
    },
    async route(action,fields={},status=204){
      const r=await call('/v4/group','POST',{'Content-Type':'application/json','X-Device':session},
        JSON.stringify({group,action,...fields}),status)
      if(status===200)return r.json()
    },
    async receive(join=false){
      const incoming=await user.route('read',{},200)
      const reply=await user.process(join?'join':'receive',{wire:incoming.wire})
      await user.route('ack',{id:incoming.id})
      return reply
    },
    async send(event){
      const {epoch,wire}=await user.process('send',{event})
      const q={id:id(),epoch,wire}
      await user.route('send',q,201)
      await user.route('send',q)
      return q
    }
  }
  return user
}
async function run(){
  const server=net.createServer().listen(0,'127.0.0.1')
  await once(server,'listening')
  const addr='127.0.0.1:'+server.address().port
  base='http://'+addr
  server.close()
  await once(server,'close')
  const relay=spawn(root+'relay',['-managed','-registration','invite','-listen',addr,'-data',dir],
     {env:{RELAY_ADMIN:admin},stdio:['ignore','ignore','inherit']})
  children.push(relay)
  for(let n=0;n<100;n++){
    if(await call('/healthz','GET',{},null,204).catch(()=>false))break
    await delay(50)
  }
  const owner=await user(native('java',['-jar',root+'jvm.jar']),1)
  const petra=await user(native(root+'apple',[]),2)
  const pat=await user(await web(),3)
  const users=[owner,petra,pat]
  for(const u of users)u.roster=users.map(v=>v.listing)
  await owner.process('create')
  await owner.route('create',{target:owner.target})
  for(const [index,u] of [petra,pat].entries()){
    await u.route('offer',{target:u.target},403)
    const code=['ABCDEFGHJKLM','MNPQRSTUVWXYZ'.slice(0,12)][index]
    await peer(code,owner.session,'invite')
    await peer(code,u.session,'join')
    const offer=await u.process('offer',{owner:owner.device})
    await u.route('offer',{target:u.target})
    await u.route('read',{},403)
    const {epoch,wire,welcome}=await owner.process('add',{accept:u.device,wire:offer.wire})
    const publish={target:u.target,wire,welcome,epoch,id:id()}
    await u.route('add',publish,403)
    await owner.route('add',publish,201)
    await owner.route('add',publish)
    if(index)await petra.receive()
    await u.receive(true)
  }
  console.log('PASS Kotlin owner, Swift and Chromium WebAssembly agree on MLS membership and reject unauthorized enrollment')
  const uuid=()=>randomBytes(16).toString('base64url')
  const post=()=>({version:4,event_id:uuid(),message_id:uuid(),action:1,topic:'main',body:'Thursday at seven? 🍊'})
  const text=post()
  const msg=await petra.send(text)
  const first=await pat.receive()
  assert.equal(first.change.post.body,text.body)
  await pat.process('receive',{wire:msg.wire},true)
  await pat.route('read')
  await pat.send(post())
  assert.equal((await petra.receive()).author,pat.listing.person)
  assert(!require('./mail-test.cjs')(dir).includes(text.body))
  console.log('PASS owner offline, peer-to-peer group replies, exact retries, replay rejection and opaque mailbox')
  await owner.receive();await owner.receive()
  const recall={version:4,event_id:uuid(),action:3,revision:1,message_id:text.message_id}
  await petra.send(recall)
  assert.equal((await pat.receive()).change.post,null)
  await owner.receive()
  const {epoch,wire}=await owner.process('remove',{device:pat.device})
  await owner.route('remove',{target:pat.target,id:id(),epoch,wire},201)
  await petra.receive()
  await petra.route('send',{...msg,id:id()},409)
  const fresh=await petra.send(post())
  await pat.route('read',{},403)
  await pat.process('receive',{wire:fresh.wire},true)
  assert((await owner.receive()).change.new)
  console.log('PASS recall, removal, stale epoch rejection and post-removal key isolation')
}
const timeout=setTimeout(()=>{for(const child of children)child.kill();process.exit(2)},90000)
run().catch(e=>{console.error(e);process.exitCode=1}).finally(async()=>{
  await browser?.close()
  await Promise.all(children.map(stop))
  fs.rmSync(dir,{recursive:true,force:true})
  clearTimeout(timeout)
})
