// The real dashboard files with one broken response. Each fault must be named at
// once, and nothing secret may reach the output.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const fs=require('node:fs'),http=require('node:http'),path=require('node:path')
const {randomBytes}=require('node:crypto')
const {watch,redact,pageError}=require('./page-start.cjs')
const ui=path.resolve(__dirname,'../relay/ui')
const secret=randomBytes(32).toString('base64url'),invitation='ABCD2345EFGH'
const js={'Content-Type':'text/javascript'}
const faults={
 none:[null],
 'HTTP 429':[r=>{r.writeHead(429,{'Retry-After':'5'});r.end(secret)},'admin.js HTTP 429'],
 'HTTP 404':[r=>{r.writeHead(404);r.end()},'admin.js HTTP 404'],
 reset:[r=>r.destroy(),/admin\.js net::ERR_[A-Z_]+/],
 truncated:[r=>{r.writeHead(200,{...js,'Content-Length':9000});r.write('const x=1');setImmediate(()=>r.destroy())},/admin\.js net::ERR_[A-Z_]+/],
 empty:[r=>{r.writeHead(200,js);r.end()},'admin.js did not run'],
 'wrong type':[r=>{r.writeHead(200,{'Content-Type':'text/html'});r.end('<p>'+secret)},'admin.js served as text/html'],
 'broken script':[r=>{r.writeHead(200,js);r.end('const oops=;//'+secret)},'SyntaxError'],
 'throwing script':[r=>{r.writeHead(200,js);r.end('throw Error("'+secret+' '+invitation+'")')},'admin.js:1 Error']
}
async function run(){
 let fault
 const server=http.createServer((req,res)=>{
  const name=new URL(req.url,'http://x').pathname
  if(name==='/ui/admin.js'&&fault)return fault(res)
  const file=path.join(ui,path.normalize(name).replace(/^\/ui\//,''))
  if(!name.startsWith('/ui/')||!file.startsWith(ui+path.sep)||!fs.existsSync(file)){res.writeHead(404);res.end();return}
  const type={'.html':'text/html','.js':'text/javascript','.css':'text/css','.svg':'image/svg+xml'}[path.extname(file)]||'application/octet-stream'
  res.writeHead(200,{'Content-Type':type});res.end(fs.readFileSync(file))
 })
 await new Promise(done=>server.listen(0,'127.0.0.1',done))
 const origin='http://127.0.0.1:'+server.address().port
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox','--no-proxy-server']})
 try{
  for(const [name,[answer,expected]] of Object.entries(faults)){
   fault=answer
   const p=await browser.newPage(),page=watch(p,[origin])
   const text=await page.open(origin+'/ui/admin.html?code='+invitation+'#join='+secret).then(()=>'',e=>e.message)
   if(!expected)assert.deepEqual([text,page.errors],['',[]])
   else assert.match(text,expected instanceof RegExp?expected:new RegExp(expected.replaceAll('.','\\.')),name)
   for(const hidden of [secret,invitation,'#join','?code'])assert.ok(!(text+page.errors).includes(hidden),name+' leaks')
   if(expected==='admin.js did not run')assert.match(text,/admin-security\.js:\d+ ReferenceError t is not defined/)
   await p.close()
  }
 }finally{await browser.close();server.closeAllConnections();server.close()}
 // What the test runner itself may quote.
 const quoted='page.goto: net::ERR_HTTP_RESPONSE_CODE_FAILURE at https://manage.example.test/ui/admin.html#join='+secret+'\nAuthorization: Bearer '+secret+' code '+invitation+' short pin-77\nCall log:\n '+secret
 const safe=redact(quoted,['pin-77'])
 for(const hidden of [secret,invitation,'pin-77'])assert.ok(!safe.includes(hidden))
 assert.match(safe,/net::ERR_HTTP_RESPONSE_CODE_FAILURE at https:\/\/manage\.example\.test\/ui\/admin\.html#…/)
 assert.equal(pageError(Object.assign(Error(secret),{name:secret,stack:secret})),'Error')
 console.log('PASS dashboard startup faults named without credentials, codes or addresses')
}
run().catch(e=>{console.error(redact(e.stack,[secret,invitation]));process.exitCode=1})
