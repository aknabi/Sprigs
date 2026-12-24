// The real dashboard files with one broken response. Each fault must be named at
// once, and nothing that varies may reach the output, however it is spelled.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const {spawnSync}=require('node:child_process')
const fs=require('node:fs'),http=require('node:http'),path=require('node:path')
const {watch,describe,guard,shown}=require('./page-start.cjs')
guard('page-start-test.cjs')
const ui=path.resolve(__dirname,'../relay/ui')
// Synthetic values in every shape a credential, code or name can have.
const canaries=['Qm9ndXNTZWNyZXRWYWx1ZUZvclRlc3RpbmdPbmx5MDE','ABCDEFGHJKLMNPQRSTUV','ABCDEFGHJKLM','ABCD EFGH JKLM','abcd-efgh-jklm','abcd2345efgh','CanaryError','pin77']
const quoted=canaries.join(' ')
const [secret,,word]=canaries
const js={'Content-Type':'text/javascript'}
const admin=fs.readFileSync(path.join(ui,'admin.js'),'utf8')
const late="$('refresh').onclick="
assert.equal(admin.split(late).length,2)
const send=(head,body,status=200)=>r=>{r.writeHead(status,head);r.end(body)}
const missing=['admin.js did not finish','admin-alerts.js did not finish','admin-security.js did not finish','ReferenceError t is not defined']
const faults=[
 ['none',null,[]],
 ['status 429',send({'Retry-After':'5'},quoted,429),['admin.js HTTP 429','admin.js net::ERR_ABORTED',...missing]],
 ['status 404',send({},quoted,404),['admin.js HTTP 404','admin.js net::ERR_ABORTED',...missing]],
 ['reset',r=>r.destroy(),['admin.js net::ERR_EMPTY_RESPONSE',...missing]],
 ['truncated',r=>{r.writeHead(200,{...js,'Content-Length':9000});r.write('const x=1');setImmediate(()=>r.destroy())},['admin.js net::ERR_CONTENT_LENGTH_MISMATCH',...missing]],
 ['empty',send(js,''),missing],
 ['known type',send({'Content-Type':'text/html; name='+word},'<p>'+quoted),['admin.js served as text/html',...missing.slice(0,3),'SyntaxError',missing[3]]],
 ['unknown type',send({'Content-Type':'application/x-'+word},''),['admin.js served as another type',...missing]],
 ['syntax error',send(js,'const oops=;//'+quoted),[...missing.slice(0,3),'SyntaxError',missing[3]]],
 // Its functions are hoisted and exist, although it stopped half way.
 ['stops before its end',send(js,admin.replace(late,'throw Error('+JSON.stringify(quoted)+');'+late)),['admin.js did not finish','Error']],
 ['unknown name',send(js,admin.replace(late,word+';'+late)),['admin.js did not finish','ReferenceError']],
 ['unknown category',send(js,admin.replace(late,'throw Object.assign(Error('+JSON.stringify(quoted)+'),{name:"CanaryError"});'+late)),['admin.js did not finish','Error']]
]
const silent=(text,name)=>{for(const canary of [...canaries,...canaries.map(encodeURIComponent)])assert.ok(!text.includes(canary),name+' quotes a canary')}
async function run(){
 // The test process itself, with failures nobody catches.
 if(process.argv[2]){
  const err=Object.assign(Error(quoted),{name:'CanaryError'})
  if(process.argv[2]==='throw')setImmediate(()=>{throw err})
  if(process.argv[2]==='reject')void Promise.reject(err)
  if(process.argv[2]==='assert')assert.equal(quoted,'something else')
  return new Promise(done=>setTimeout(done,2000))
 }
 for(const [kind,expected] of [['throw',/^Stopped with Error at page-start-test\.cjs:\d+\n$/],['reject',/^Stopped with Error at page-start-test\.cjs:\d+\n$/],['assert',/^Stopped with AssertionError at page-start-test\.cjs:\d+\n$/]]){
  const child=spawnSync(process.execPath,[__filename,kind],{encoding:'utf8',env:{PATH:process.env.PATH}})
  assert.equal(child.status,1,kind)
  assert.match(child.stdout+child.stderr,expected)
  silent(child.stdout+child.stderr,kind)
 }
 assert.equal(describe({name:word,message:quoted,stack:'/'+word+'/page-start-test.cjs:'+word},'page-start-test.cjs'),'Stopped with Error')
 let fault,extra=''
 const server=http.createServer((req,res)=>{
  const name=new URL(req.url,'http://x').pathname
  if(name==='/ui/admin.js'&&fault)return fault(res)
  const file=path.join(ui,path.normalize(name).replace(/^\/ui\//,''))
  if(!name.startsWith('/ui/')||!file.startsWith(ui+path.sep)||!fs.existsSync(file)){res.writeHead(404);res.end(quoted);return}
  const type={'.html':'text/html','.js':'text/javascript','.css':'text/css','.svg':'image/svg+xml'}[path.extname(file)]||'application/octet-stream'
  res.writeHead(200,{'Content-Type':type});res.end(extra&&name.endsWith('.html')?fs.readFileSync(file,'utf8').replace('</body>',extra+'</body>'):fs.readFileSync(file))
 })
 await new Promise(done=>server.listen(0,'127.0.0.1',done))
 const origin='http://127.0.0.1:'+server.address().port
 const start=origin+'/ui/admin.html?code='+encodeURIComponent(quoted)+'#join='+secret
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox','--no-proxy-server']})
 try{
  for(const [name,answer,expected] of faults){
   fault=answer
   const p=await browser.newPage(),page=watch(p,[origin])
   const text=await page.open(start).then(()=>'',e=>describe(e,'page-start-test.cjs'))
   assert.equal(text,expected.length?'Dashboard did not start: '+expected.join(', '):'',name)
   if(!expected.length)assert.deepEqual(page.errors,[])
   await p.evaluate(text=>{document.getElementById('signinError').textContent=text},quoted)
   const state=await shown(p)
   assert.equal(state,'Showing gate, signinError')
   silent(text+page.errors+state,name)
   await p.close()
  }
  fault=null
  const p=await browser.newPage(),page=watch(p,[origin])
  // A file this page never uses, and an address without an answer.
  extra='<script src="abcd2345efgh.js?'+word+'"></script>'
  const text=await page.open(start).then(()=>'',e=>e.message)
  assert.equal(text,'Dashboard did not start: another file HTTP 404, another file net::ERR_ABORTED')
  const gone=await page.open('http://127.0.0.1:1/ui/admin.html#'+secret).then(()=>'',e=>e.message)
  assert.equal(gone,'Dashboard did not start: no response')
  silent(text+gone,'unknown file')
 }finally{await browser.close();server.closeAllConnections();server.close()}
 console.log('PASS dashboard startup faults named from fixed words, without quoting pages, addresses or errors')
}
run().catch(e=>{console.error(describe(e,'page-start-test.cjs'));process.exitCode=1})
