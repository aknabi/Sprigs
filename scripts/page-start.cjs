// Opens a dashboard page in a test and says why it did not start. Reports only
// known file names, status codes and browser error names. Page messages, URLs,
// queries and fragments can carry credentials and never reach the log as they are.
const files=/^\/(?:admin|ui\/(?:[a-z0-9-]+\/)*[a-z0-9-]+\.(?:html|js))$/
const kinds=new Set(['document','script'])
// The last thing each script defines. Present only if the whole file has run.
const scripts={'admin-setup.js':'startSetup','admin.js':'refreshUsage','admin-alerts.js':'pendingTestClick','admin-security.js':'adminEvents'}

function file(url){
 try{const {pathname}=new URL(url);if(files.test(pathname))return pathname.split('/').pop()}catch{}
 return 'other request'
}
function pageError(err){
 const name=/^[A-Z][A-Za-z]{2,30}$/.test(err?.name)?err.name:'Error'
 // Our own identifier, never data.
 const missing=name==='ReferenceError'?/^[A-Za-z_$][\w$]{0,30} is not defined$/.exec(err.message)?.[0]:''
 const [,script,line]=/\/ui\/([a-z0-9-]+\.js):(\d+)/.exec(err?.stack)||[]
 return (script?script+':'+line+' ':'')+name+(missing?' '+missing:'')
}
// For errors of the test itself. Playwright quotes addresses, and assertions quote values.
function redact(text,secrets=[]){
 let out=String(text).split('Call log:')[0]
 for(const s of secrets)if(s?.length>5)out=out.replaceAll(s,'…')
 return out.replace(/#[^\s"'`)]+/g,'#…').replace(/\bBearer\s+\S+/g,'Bearer …')
  .replace(/(net::ERR_[A-Z_]+)|[A-Za-z0-9_-]{24,}|\b[A-HJ-NP-Z2-9]{12}\b/g,(all,known)=>known||'…')
}
function watch(p,origins){
 const problems=[],errors=[]
 const own=r=>{try{return kinds.has(r.resourceType())&&origins.includes(new URL(r.url()).origin)}catch{return false}}
 p.on('pageerror',err=>errors.push(pageError(err)))
 p.on('requestfailed',r=>{
  if(own(r))problems.push(file(r.url())+' '+(/^net::ERR_[A-Z_]+$/.exec(r.failure()?.errorText)?.[0]||'failed'))
 })
 p.on('response',r=>{
  if(!own(r.request()))return
  const type=/^[a-z]+\/[a-z0-9.+-]{1,40}/.exec(r.headers()['content-type'])?.[0]||'no type'
  if(r.status()>=400)problems.push(file(r.url())+' HTTP '+r.status())
  else if(r.status()===200&&r.request().resourceType()==='script'&&!/javascript$/.test(type))problems.push(file(r.url())+' served as '+type)
 })
 return {errors,async open(url){
  const seen=errors.length
  problems.length=0
  const loaded=await p.goto(url).then(()=>true,()=>false)
  // The load event comes after every script element has run or failed.
  const silent=[]
  if(loaded)for(const [name,last] of Object.entries(scripts)){
   if(!await p.evaluate('typeof '+last).then(t=>t!=='undefined',()=>false))silent.push(name+' did not run')
  }
  const found=[...new Set([...problems,...silent,...errors.slice(seen)])]
  if(!loaded&&!found.length)found.push('page did not load')
  if(found.length)throw Error('Dashboard did not start: '+found.join(', '))
 }}
}
module.exports={watch,redact,pageError}
