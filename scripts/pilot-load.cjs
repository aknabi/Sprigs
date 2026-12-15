// Private operator sizing exercise. Starts its own empty loopback service only.
// 100 throwaway device keys, 50 pairs, concurrent opaque 1 KiB uploads and reads.
const {spawn}=require('node:child_process')
const {generateKeyPairSync,sign,randomBytes}=require('node:crypto')
const {setTimeout:delay}=require('node:timers/promises')
const {once}=require('node:events')
const fs=require('node:fs'),os=require('node:os'),assert=require('node:assert/strict')
const net=require('node:net')
const dir=fs.mkdtempSync(os.tmpdir()+'/sprigs-pilot-')
const simulate=process.argv.includes('--push')
const secret=randomBytes(32).toString('hex')
let relay,base
async function call(path,method='GET',headers={},body,want=200){
  const res=await fetch(base+path,{method,headers,body,redirect:'error',signal:AbortSignal.timeout(30000)})
  assert.equal(res.status,want,method+' '+path+' returned '+res.status)
  return res
}
async function control(route,data,status=200){
  const headers={'Content-Type':'application/json'}
  if(route==='admin')headers.Authorization='Bearer '+secret
  return (await call('/v3/'+route,'POST',headers,JSON.stringify(data),status)).json()
}
async function enroll(index){
  const {ticket}=await control('admin',{action:'invite'},201)
  const {privateKey,publicKey}=generateKeyPairSync('ec',{namedCurve:'prime256v1'})
  const key=publicKey.export({format:'der',type:'spki'}).toString('base64url')
  const {nonce}=await control('nonce',{})
  const signature=sign('sha256',Buffer.from('Sprigs/access/v1/'+nonce),privateKey).toString('base64url')
  const {session}=await control('session',{mode:'invite',ticket,key,nonce,signature,name:'Sample '+index})
  assert.ok(session)
  return session
}
async function peer(code,session,action){
  const response=await call('/v2/'+action,'POST',{'X-Device':session,'X-Invitation':code,
    Authorization:'Bearer '+randomBytes(32).toString('base64url')})
  const [,mine,reader,theirs,writer]=(await response.text()).trim().split('.')
  return {
    read:{'X-Device':session,'X-Slot':mine,Authorization:'Bearer '+reader},
    write:{'X-Device':session,'X-Slot':theirs,Authorization:'Bearer '+writer}
  }
}
async function run(){
  const socket=net.createServer()
  socket.listen(0,'127.0.0.1')
  await once(socket,'listening')
  const address='127.0.0.1:'+socket.address().port
  base='http://'+address
  socket.close()
  await once(socket,'close')
  if(simulate)fs.writeFileSync(dir+'/push.json',JSON.stringify({simulated:true}),{mode:0o600})
  relay=spawn(process.env.TEST_RELAY||'build/bin/relay-linux-amd64',['-managed','-registration','invite',
    ...(simulate?['-push-config',dir+'/push.json']:[]),'-data',dir,'-listen',address],{env:{RELAY_ADMIN:secret},stdio:['ignore','ignore','inherit']})
  for(let i=0;i<80;i++){
    if(relay.exitCode!==null)throw Error('Relay exited')
    if(await call('/healthz','GET',{},null,204).catch(()=>false))break
    await delay(50)
  }
  if(simulate){
    const features=async()=> (await call('/v3/capabilities')).json()
    const before=await features()
    assert.deepEqual(before,{push:['simulated'],directory:'local',peers:[],chat:'same-relay'})
    const a=await enroll(0),b=await enroll(1)
    const code='ABCDEFGHJKLM'
    const sender=await peer(code,a,'invite'),recipient=await peer(code,b,'join')
    const push=(session,method='GET',body,status=200)=>call('/v3/push',method,{'X-Device':session},body,status)
    const revision=async s=>(await (await push(s)).json()).revision
    await push(secret,'GET',null,401)
    const token=randomBytes(32).toString('base64url')
    const register=value=>push(b,'POST',JSON.stringify({provider:'simulated',token:value}),204)
    await register(token)
    assert.deepEqual(await features(),before)
    assert.equal((await (await push(a)).json()).registered,'')
    const mine=await (await push(b)).json()
    assert.equal(mine.registered,'simulated')
    assert.ok(!JSON.stringify(mine).includes(token))
    const envelope='/v1/envelopes/'+randomBytes(16).toString('hex')
    const bytes=randomBytes(1024)
    await call(envelope,'PUT',sender.write,bytes,201)
    for(let i=0;i<60&&!await revision(b);i++)await delay(20)
    const first=await revision(b)
    assert.equal(first.length,43)
    assert.equal(await revision(a),'')
    const status=await control('admin',{action:'status'})
    assert.ok(!JSON.stringify(status).includes(token))
    assert.equal(status.push.sent,1)
    assert.deepEqual(Buffer.from(await (await call('/v1/envelopes','GET',recipient.read)).arrayBuffer()),bytes)
    await register(randomBytes(32).toString('base64url'))
    assert.equal(await revision(b),'')
    await push(b,'DELETE',null,204)
    assert.equal((await (await push(b)).json()).registered,'')
    await call('/v1/envelopes/'+randomBytes(16).toString('hex'),'PUT',sender.write,bytes,201)
    assert.equal((await control('admin',{action:'status'})).push.registrations,0)
    assert.equal(await revision(b),'')
    console.log('PASS simulated recipient wake, opaque payload, authentication, admin redaction, rotation and withdrawal')
    return
  }
  const peers=[]
  for(let i=0;i<50;i++){
    // The operator test uses one address and respects the nonce/session budget.
    const a=await enroll(2*i)
    await delay(710)
    const b=await enroll(2*i+1)
    const code=Array.from(randomBytes(12),n=>'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'[n%32]).join('')
    peers.push(await peer(code,a,'invite'),await peer(code,b,'join'))
    await delay(710)
  }
  await call('/v3/admin','POST',{Authorization:'Bearer '+secret,'Content-Type':'application/json'},'{"action":"invite"}',409)
  const timings=[]
  const start=performance.now()
  await Promise.all(peers.map(async(p,i)=>{
    const id=randomBytes(16).toString('hex')
    const body=randomBytes(1024)
    const then=performance.now()
    await call('/v1/envelopes/'+id,'PUT',p.write,body,201)
    const other=peers[i^1]
    const res=await call('/v1/envelopes','GET',other.read)
    assert.equal(res.headers.get('X-Envelope-ID'),id)
    assert.deepEqual(Buffer.from(await res.arrayBuffer()),body)
    await call('/v1/ack','POST',{...other.read,'X-Envelope-ID':id},null,204)
    timings.push(performance.now()-then)
  }))
  const elapsed=performance.now()-start
  const status=await control('admin',{action:'status'})
  assert.equal(status.queued,0)
  assert.equal(status.slots,100)
  assert.equal(Object.keys(status.registry.devices).length,100)
  timings.sort((a,b)=>a-b)
  console.log(JSON.stringify({devices:100,pairs:50,envelopes:100,bytesEach:1024,queued:0,
    elapsedMs:Math.round(elapsed),medianMs:Math.round(timings[49]),p95Ms:Math.round(timings[94]),
    snapshotBytes:fs.statSync(dir+'/spool.json').size}))
}
run().catch(e=>{console.error(e);process.exitCode=1}).finally(async()=>{
  if(relay&&relay.exitCode===null){relay.kill();await once(relay,'exit')}
  fs.rmSync(dir,{recursive:true,force:true})
})
