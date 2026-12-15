// Synthetic device keys and direct connections for isolated relay tests.
const {generateKeyPairSync,sign,randomBytes}=require('node:crypto')
const assert=require('node:assert/strict')
async function enroll(control,index){
  const {ticket}=await control('admin',{action:'invite'},201)
  const {privateKey,publicKey}=generateKeyPairSync('ec',{namedCurve:'prime256v1'})
  const key=publicKey.export({format:'der',type:'spki'}).toString('base64url')
  const {nonce}=await control('nonce',{})
  const signature=sign('sha256',Buffer.from('Sprigs/access/v1/'+nonce),privateKey).toString('base64url')
  const {session}=await control('session',{mode:'invite',ticket,key,nonce,signature,name:'Sample '+index})
  assert.ok(session)
  return session
}
async function peer(call,code,session,action){
  const response=await call('/v2/'+action,'POST',{'X-Device':session,'X-Invitation':code,
    Authorization:'Bearer '+randomBytes(32).toString('base64url')})
  const [,mine,reader,theirs,writer]=(await response.text()).trim().split('.')
  return {
    read:{'X-Device':session,'X-Slot':mine,Authorization:'Bearer '+reader},
    write:{'X-Device':session,'X-Slot':theirs,Authorization:'Bearer '+writer}
  }
}
module.exports=(control,call)=>({
  enroll:index=>enroll(control,index),
  peer:(...args)=>peer(call,...args)
})
