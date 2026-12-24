// Opens a dashboard page in a test and says why it did not start. Everything it
// prints comes from the fixed lists below. Addresses, page texts, messages,
// stacks, header values and identifiers can carry credentials, so none is quoted.
const files=['admin.html','admin.js','admin-setup.js','admin-alerts.js','admin-security.js']
const network=['ABORTED','BLOCKED_BY_CLIENT','BLOCKED_BY_CSP','BLOCKED_BY_RESPONSE','CERT_AUTHORITY_INVALID','CERT_COMMON_NAME_INVALID','CERT_DATE_INVALID',
 'CONNECTION_ABORTED','CONNECTION_CLOSED','CONNECTION_REFUSED','CONNECTION_RESET','CONNECTION_TIMED_OUT','CONTENT_LENGTH_MISMATCH','EMPTY_RESPONSE','FAILED',
 'HTTP2_PROTOCOL_ERROR','HTTP2_SERVER_REFUSED_STREAM','HTTP_RESPONSE_CODE_FAILURE','INCOMPLETE_CHUNKED_ENCODING','NAME_NOT_RESOLVED','NETWORK_CHANGED',
 'SOCKET_NOT_CONNECTED','SSL_PROTOCOL_ERROR','TIMED_OUT','TOO_MANY_REDIRECTS'].map(code=>'net::ERR_'+code)
const types=['text/html','text/plain','text/css','application/json','application/octet-stream']
const categories=['AssertionError','DOMException','EvalError','RangeError','ReferenceError','SyntaxError','TimeoutError','TypeError','URIError']
const pick=(list,value,other)=>list.find(item=>item===value)||other

// True only after the file's own statements have run to its end or close to it.
// A function declaration proves nothing: it exists before the first statement.
// Reading a let or const that was never reached throws, which counts as false.
const finished={
 'admin-setup.js':"typeof startSetup==='function'", // Contains nothing else.
 'admin.js':"typeof document.getElementById('refresh').onclick==='function'",
 'admin-alerts.js':"typeof pendingTestClick==='boolean'",
 'admin-security.js':"typeof adminEvents==='object'&&(initialLink===null)"
}

function file(url){
 try{
  const {pathname}=new URL(url)
  if(pathname==='/admin')return 'admin'
  if(pathname.startsWith('/ui/'))return pick(files,pathname.slice(4),'another file')
 }catch{}
 return 'another file'
}
// Playwright and Node name the category in different places.
const category=err=>pick(categories,err?.name,pick(categories,err?.constructor?.name,'Error'))
// The one follow-up error that a missing admin.js always causes.
const pageError=err=>category(err)+(err?.message==='t is not defined'?' t is not defined':'')

class StartError extends Error{}
function watch(p,origins){
 const problems=[],errors=[]
 const own=r=>{try{return ['document','script'].includes(r.resourceType())&&origins.includes(new URL(r.url()).origin)}catch{return false}}
 p.on('pageerror',err=>errors.push(pageError(err)))
 p.on('requestfailed',r=>{
  if(own(r))problems.push(file(r.url())+' '+pick(network,r.failure()?.errorText,'another network error'))
 })
 p.on('response',r=>{
  if(!own(r.request()))return
  const type=(r.headers()['content-type']||'').split(';')[0].trim().toLowerCase()
  if(r.status()>=400)problems.push(file(r.url())+' HTTP '+Number(r.status()))
  else if(r.status()===200&&r.request().resourceType()==='script'&&!['text/javascript','application/javascript'].includes(type)){
   problems.push(file(r.url())+' served as '+(type?pick(types,type,'another type'):'no type'))
  }
 })
 return {errors,async open(url){
  const seen=errors.length
  problems.length=0
  const loaded=await p.goto(url).then(()=>true,()=>false)
  // The load event comes after every script element has run or failed.
  const missing=[]
  if(loaded)for(const [name,done] of Object.entries(finished)){
   if(await p.evaluate(done).catch(()=>false)!==true)missing.push(name+' did not finish')
  }
  const found=[...new Set([...problems,...missing,...errors.slice(seen)])]
  if(!loaded&&!found.length)found.push('no response')
  if(found.length)throw new StartError('Dashboard did not start: '+found.join(', '))
 }}
}

// Where a test stopped: its category and the line in that test, nothing it quotes.
function describe(err,script){
 if(err instanceof StartError)return err.message
 let line=0
 for(const row of String(err?.stack||'').split('\n')){
  const at=row.lastIndexOf('/'+script+':')
  if(at>=0&&(line=parseInt(row.slice(at+script.length+2),10)||0))break
 }
 return 'Stopped with '+category(err)+(line?' at '+script+':'+line:'')
}
// Also covers event handlers and promises nobody waits for. Node would print them whole.
function guard(script){
 for(const event of ['uncaughtException','unhandledRejection'])process.on(event,err=>{
  console.error(describe(err,script))
  process.exitCode=1
  setImmediate(()=>process.exit(1))
 })
}
// Which part of the page is showing. Names the elements, never their text.
const shown=p=>p.evaluate(()=>['gate','setup','panel','dialog','signinError','modalError','notice'].filter(id=>{
 const node=document.getElementById(id)
 return node&&!node.hidden&&(node.tagName!=='DIALOG'||node.open)&&(!/Error$/.test(id)||node.textContent)
})).then(ids=>'Showing '+(ids.join(', ')||'nothing'),()=>'Page unavailable')
module.exports={watch,describe,guard,shown,pick}
