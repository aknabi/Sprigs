// TEMPORARY measurement, removed before review. Replaces the test container and
// records, relative to its start, when host addresses change and when Chromium
// drops a loopback request that is in flight. Prints interface kinds, no addresses.
const {chromium}=require('playwright'),fs=require('node:fs'),http=require('node:http'),{execFileSync,spawn}=require('node:child_process')
const table=()=>{try{return fs.readFileSync('/proc/net/if_inet6','utf8').trim().split('\n').map(l=>l.trim().split(/\s+/)).map(f=>[f[5].replace(/[0-9a-f]{4,}|\d+$/,'')+'#'+parseInt(f[1],16),parseInt(f[4],16)&0x40?'checking':'ready'])}catch{return[]}}
const compose=['compose','-f','compose.yaml','-f','compose.https.yaml']
const wait=ms=>new Promise(r=>setTimeout(r,ms))
async function run(){
 const server=require('node:http2').createSecureServer({key:fs.readFileSync(process.argv[2]+'/key'),cert:fs.readFileSync(process.argv[2]+'/cert')},(q,r)=>{if(q.url==='/page'){r.writeHead(200,{'Content-Type':'text/html'});r.end('<p>probe');return};r.writeHead(200,{'Content-Type':'text/plain','Cache-Control':'no-store'});const t=setInterval(()=>r.write('.'),15);const end=setTimeout(()=>r.end(),20000);r.on('close',()=>{clearInterval(t);clearTimeout(end)})})
 await new Promise(d=>server.listen(0,'127.0.0.1',d))
 const url='https://127.0.0.1:'+server.address().port+'/'
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM,args:['--no-sandbox','--no-proxy-server','--ignore-certificate-errors-spki-list='+process.env.TEST_ADMIN_SPKI]})
 const p=await browser.newPage();const events=[]
 await p.goto(url+'page')
 p.on('requestfailed',r=>events.push([Date.now(),'browser '+(r.failure()?.errorText||'')]))
 console.log('Chromium',browser.version(),'IPv6 table entries',table().length)
 for(let i=0;i<6;i++){
  events.length=0;let before=JSON.stringify(table()),on=true
  await p.evaluate(url=>{window.go=true;(async()=>{while(window.go)await fetch('/').then(r=>r.text()).catch(()=>new Promise(r=>setTimeout(r,30)))})()},url)
  await wait(400)
  const watcher=(async()=>{while(on){const now=table(),text=JSON.stringify(now);if(text!==before){const old=new Map(JSON.parse(before));for(const[k,v]of now)if(old.get(k)!==v)events.push([Date.now(),'address '+k+' '+v]);for(const k of old.keys())if(!now.some(([n])=>n===k))events.push([Date.now(),'address '+k+' gone']);before=text}await wait(5)}})()
  await new Promise(d=>spawn('docker',[...compose,'up','-d','--force-recreate'],{stdio:'ignore'}).on('exit',d))
  const id=execFileSync('docker',[...compose,'ps','-q','relay'],{encoding:'utf8'}).trim()
  const start=Date.parse(execFileSync('docker',['inspect','--format','{{.State.StartedAt}}',id],{encoding:'utf8'}).trim())
  await wait(4000);on=false;await watcher
  await p.evaluate(()=>{window.go=false});await p.goto(url+'page')
  console.log('PROBE run',i+1,events.filter(([t])=>t<start+3950).map(([t,e])=>(t-start>=0?'+':'')+(t-start)+'ms '+e).join(' | '))
 }
 await browser.close();process.exit()
}
run().catch(e=>{console.error('PROBE failed',e.name);process.exitCode=1})
