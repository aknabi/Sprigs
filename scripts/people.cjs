/*
 * Local QA, synthetic identities only. Browser contexts have independent Kotlin
 * objects. Playwright forwards selected commands via a disposable Go mailbox.
 * The runner controls delivery order. This is not a real client sync protocol.
 */
const {chromium}=require('playwright');
const {randomBytes,createCipheriv,createDecipheriv}=require('node:crypto');
const stopChild=require('./stop-child.cjs')
const {spawn}=require('node:child_process');
const fs=require('node:fs');
const os=require('node:os');
const {once}=require('node:events');
const assert=require('node:assert/strict');
const admin=randomBytes(32).toString('hex');
const dir=fs.mkdtempSync(os.tmpdir()+'/messenger-qa-');
const url=process.env.APP_URL||'http://127.0.0.1:3000/app/';
const port=process.env.TEST_RELAY_PORT||'18787';
const relay=spawn(process.env.TEST_RELAY||'./build/bin/relay-linux-amd64',['-listen','127.0.0.1:'+port,'-data',dir],{
 env:{...process.env,RELAY_ADMIN:admin},stdio:['ignore','pipe','inherit']
});
const relayBase='http://127.0.0.1:'+port;
const lines=[];
const log=s=>{lines.push(s);console.log(s)};
async function request(method,path,key,slot='',data,extra={}) {
 const res=await fetch(relayBase+'/v1/'+path,{method,headers:{authorization:'Bearer '+key,'X-Slot':slot,...extra},body:data});
 if(!res.ok)throw Error(method+' '+path+' '+res.status);
 return res;
}
const button=(p,name)=>p.getByRole('button',{name,exact:true});
const click=(p,name)=>button(p,name).click();
const conversation=p=>p.locator('.conversation');
const chat=async(p,name)=>{
 await navigation(p);
 await p.locator('.chat').filter({hasText:name}).first().click();
};
const navigation=async p=>{
 if(!await p.locator('aside').isVisible())await click(p,'Chats');
};
const chooseBranch=async(p,name)=>{
 await navigation(p);
 await p.locator('.selected .branch').filter({hasText:name}).first().click();
};
const send=async(p,text)=>{await p.locator('#text').fill(text);await click(p,'Send')};
const has=async(p,text)=>assert.ok((await conversation(p).innerText()).includes(text),text);
const absent=async(p,text)=>assert.ok(!(await conversation(p).innerText()).includes(text),text);
let browser;
const errors=[];
async function user(name,width){
 const context=await browser.newContext({viewport:{width,height:820},locale:'en-US'});
 const p=await context.newPage();
 p.on('pageerror',err=>errors.push(err.message));
 p.setDefaultTimeout(3000);
 await p.goto(url);
 if(name!=='you'){
  if(width<=740)await click(p,'Chats');
  await click(p,'Switch person');
  await p.locator('dialog [data-id="'+name+'"]').click();
 }
 // Test-only interception of successful shared actions. Local preferences and
 // drafts must never be copied between people.
 await p.evaluate(()=>{
  const original=app.act.bind(app);
  window.sent=[];
  window.receive=args=>{original(...args);render(false)};
  app.act=(...args)=>{
   const result=original(...args);
   if(['send','start','move','recall','request','accept','block','close'].includes(args[2]))window.sent.push(args);
   return result;
  };
 });
 const box=await (await request('POST','slots',admin)).json();
 return {p,context,box,key:randomBytes(32),name};
}
async function route(source,...targets){
 const batch=await source.p.evaluate(()=>window.sent.splice(0));
 assert.ok(batch.length,'No user action to relay');
 for(const args of batch){
  assert.equal(args[1],source.name);
  for(const {box,key} of targets){
   // Test-runner wrapping only. The fixture knows all keys. No production crypto claim.
   const nonce=randomBytes(12);
   const cipher=createCipheriv('aes-256-gcm',key,nonce);
   const bytes=Buffer.concat([nonce,cipher.update(JSON.stringify(args)),cipher.final(),cipher.getAuthTag()]);
   const path='envelopes/'+randomBytes(16).toString('hex');
   assert.equal((await request('PUT',path,box.write,box.slot,bytes)).status,201);
   assert.equal((await request('PUT',path,box.write,box.slot,bytes)).status,204);
  }
 }
}
async function fetchFor({p,box,key},expected) {
 let n=0;
 for(;;){
  const res=await request('GET','envelopes',box.read,box.slot);
  if(res.status===204)break;
  const bytes=Buffer.from(await res.arrayBuffer());
  const cipher=createDecipheriv('aes-256-gcm',key,bytes.subarray(0,12));
  cipher.setAuthTag(bytes.subarray(-16));
  const args=JSON.parse(Buffer.concat([cipher.update(bytes.subarray(12,-16)),cipher.final()]).toString());
  await p.evaluate(a=>window.receive(a),args);
  await request('POST','ack',box.read,box.slot,null,{'X-Envelope-ID':res.headers.get('X-Envelope-ID')});
  n++;
 }
 assert.equal(n,expected);
}
async function submitTopic(p,title,text) {
 await navigation(p);
 await p.locator('.selected .branch.add').click();
 await p.locator('[name=name]').fill(title);
 await p.locator('[name=body]').fill(text);
 await p.locator('#create .primary').click();
}
async function run(){
 await Promise.race([once(relay.stdout,'data'),once(relay,'exit').then(()=>{throw Error('Relay stopped')})]);
 browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium'});
 const alex=await user('you',390),petra=await user('petra',1100),mina=await user('mina',760),jo=await user('jo',430);
 const a=alex.p,b=petra.p,c=mina.p,d=jo.p;
 // Each scenario uses synthetic fixture data only.
 await click(a,'Chats'); await click(a,'New connection'); await click(a,'Accept');
 await route(alex,jo);await fetchFor(jo,1);
 await chat(d,'Alex');await send(d,'Thanks for connecting!');
 await route(jo,alex);await fetchFor(alex,1);await has(a,'Thanks for connecting!');
 log('PASS  Jo can reply after Alex accepts the seeded request.');
 await chat(a,'Petra Weber');await chat(b,'Alex');
 await chooseBranch(a,'Drinks');await chooseBranch(b,'Drinks');
 await a.locator('#text').fill('Draft for Thursday');
 await chooseBranch(a,'Job hunting');await send(a,'I got an interview!');
 await route(alex,petra);await fetchFor(petra,1);await absent(b,'I got an interview!');
 await chooseBranch(b,'Job hunting');await has(b,'I got an interview!');
 await send(b,'Good luck!');await route(petra,alex);await fetchFor(alex,1);await has(a,'Good luck!');
 await chooseBranch(a,'Drinks');assert.equal(await a.locator('#text').inputValue(),'Draft for Thursday');
 await chooseBranch(b,'Drinks');await absent(b,'Draft for Thursday');
 log('PASS  Replies reach the right topic. Alex’s unsent draft stays private.');
 // The same four replicas have different histories at this point.
 const [aa,hh,mm,jj]=[alex,petra,mina,jo];
 const [x,y,z,j]=[a,b,c,d];
 for(const p of [x,y,z])await chat(p,'Book club');
 assert.doesNotMatch(await j.locator('.chats').textContent(),/Book club/);
 await mm.context.setOffline(true);
 await submitTopic(x,'Meetup','Shall we meet Sunday?');
 await route(aa,hh,mm);await fetchFor(hh,1);
 await chooseBranch(y,'Meetup');await has(y,'Shall we meet Sunday?');
 await send(y,'Sunday at four works for me.');
 await route(hh,aa,mm);await fetchFor(aa,1);
 await has(x,'Sunday at four works for me.');
 assert.doesNotMatch(await z.locator('.branches').innerText(),/Meetup/);
 await mm.context.setOffline(false);await fetchFor(mm,2);await chooseBranch(z,'Meetup');await has(z,'Shall we meet Sunday?');await has(z,'Sunday at four works for me.');
 assert.equal(await z.locator('.bubble').count(),2);
 await send(z,'I’ll bring the book.');await route(mm,aa,hh);await fetchFor(aa,1);await fetchFor(hh,1);
 await has(x,'I’ll bring the book.');await has(y,'I’ll bring the book.');
 await fetchFor(jj,0);
 const groupId=await x.evaluate(()=>chatId);
 const outsiderRejected=await j.evaluate(id=>{try{app.act('personal','jo','send',id,'main','oops','','09:00',crypto.randomUUID());return false}catch{return true}},groupId);
 assert.ok(outsiderRejected);
 log('PASS  Three group members, two delayed messages, duplicate upload retries and no delivery or posting access for Jo.');
 await y.screenshot({path:'build/book-club.png'});
 await y.locator('.bubble').filter({hasText:'Sunday at four'}).click();await y.locator('dialog [data-action=move][data-id=main]').click();
 await route(hh,aa,mm);await fetchFor(aa,1);await fetchFor(mm,1);
 await absent(x,'Sunday at four');await chooseBranch(x,'Main');await has(x,'Sunday at four');
 await y.locator('.bubble').filter({hasText:'Sunday at four'}).click();await click(y,'Recall for everyone');await click(y,'Confirm');
 await route(hh,aa,mm);await fetchFor(aa,1);await fetchFor(mm,1);
 await absent(x,'Sunday at four');await has(x,'Message recalled');
 await chooseBranch(z,'Main');await has(z,'Message recalled');
 log('PASS  Petra moves her own message and recalls it. Alex and Mina see the change.');
 await chat(x,'Petra Weber');await click(x,'More');await click(x,'Block contact');await click(x,'Confirm');
 await route(aa,hh,mm);await fetchFor(hh,1);await fetchFor(mm,1);
 for(const p of [x,y,z]){
  await chat(p,'Book club');assert.equal(await p.locator('#text').count(),0);
  assert.match(await p.locator('.composer').innerText(),/closed/);
 }
 log('PASS  Simulated block freezes the group. The harness bypasses real membership rekeying.');
 assert.deepEqual(errors,[]);
}
run().catch(e=>{console.error(e);process.exitCode=1}).finally(async()=>{
 if(browser)await browser.close();
 await stopChild(relay);
 fs.rmSync(dir,{recursive:true,force:true});
});
