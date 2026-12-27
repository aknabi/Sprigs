const {chromium}=require('playwright');
const assert=require('node:assert/strict');
(async()=>{
 const browser=await chromium.launch({executablePath:process.env.CHROMIUM || '/usr/bin/chromium', args:['--no-sandbox']});
 try{
 const p=await browser.newPage({viewport:{width:1200,height:800},locale:'en-US'});
 const errors=[];
 p.on('pageerror',err=>errors.push(err.message));
 p.setDefaultTimeout(2500);
 await p.goto(process.env.APP_URL || 'http://127.0.0.1:3000/app/');
 await p.evaluate(()=>document.fonts.ready);
 await p.screenshot({path:'build/desktop.png'});
 assert.deepEqual(errors,[]);
 const icons=await p.evaluate(async()=>{
  const sizes={};
  for(const rel of ['icon','apple-touch-icon']){
   const image=new Image();
   image.src=document.querySelector('link[rel="'+rel+'"]').href;
   await image.decode();
   sizes[rel]=[image.naturalWidth,image.naturalHeight];
   if(rel==='icon'&&!getComputedStyle(document.querySelector('.brand'),'::before').backgroundImage.includes(image.src)){
    throw Error('Sidebar and tab use different icons');
   }
  }
  return sizes;
 });
 assert.deepEqual(icons,{'icon':[40,40],'apple-touch-icon':[180,180]});
 const btn=name=>p.getByRole('button',{name,exact:true});
 const click=name=>btn(name).click();
 const chooseBranch=name=>p.locator('.branch').filter({hasText:name}).first().click();
 const nav=p.locator('aside');
 const brand=require('node:fs').readFileSync('shared/src/commonMain/kotlin/messaging/Prototype.kt','utf8').match(/PRODUCT_NAME = "([^"]+)"/)[1];
 assert.equal(await p.locator('.brand h1').innerText(),brand);
 assert.equal(await p.title(),brand+' · Local demo');
 const openName=name=>nav.locator('.chat').getByText(name,{exact:true}).click();
 const expectMain=async name=>{
  assert.equal(await p.locator('.head .open-chat .clip').innerText(),name);
  assert.equal(await p.locator('.subject').innerText(),'Main');
  assert.equal(await nav.locator('.branch.active').getAttribute('data-id'),'main');
 };
 // Compare rendered colors in the default view. Walk transparent wrappers up to the painted surface.
 const initials = await p.locator('.avatar:not(.group)').evaluateAll(items=>items.map(item=>{
  const style=getComputedStyle(item);
  return [style.backgroundColor,style.fontFamily];
 }));
 assert.ok(initials.length>=4);
 for(const [bg,font] of initials){
  assert.equal(bg,'rgb(248, 120, 50)');
  assert.match(font,/DM Sans.*sans-serif/);
 }
 const contrast=await p.evaluate(()=>{
  function luminance(css){
   return css.match(/[0-9.]+/g).slice(0,3).reduce((sum,c,i)=>{
    const v=c/255;
    return sum+[0.2126,0.7152,0.0722][i]*(v<=0.04045?v/12.92:((v+0.055)/1.055)**2.4);
   },0);
  }
  return ['.brand h1','.demo','.search input','.requests','.requests .count','.category h2','.chat .desc',
   '.branch.active','.branch.add','.muted+.count','.avatar','.head h2','.subject','.date',
   '.bubble','.bubble time','.mine','.mine time','.compose textarea'].map(selector=>{
    const item=document.querySelector(selector);
    let bg;
    for(let parent=item;parent;parent=parent.parentElement){
     bg=getComputedStyle(parent).backgroundColor;
     if(bg!=='rgba(0, 0, 0, 0)')break;
    }
    const fg=getComputedStyle(item,item.matches('input,textarea')?'::placeholder':null).color;
    const a=luminance(bg),b=luminance(fg);
    return [selector,(Math.max(a,b)+0.05)/(Math.min(a,b)+0.05)];
   });
 });
 for(const [selector,ratio] of contrast)assert.ok(ratio>=4.5,selector+' contrast '+ratio);
 console.log('Checked '+contrast.length+' text colors. Minimum contrast '+Math.min(...contrast.map(i=>i[1])).toFixed(2)+':1');
 assert.ok(await p.evaluate(()=>document.fonts.check('16px "DM Sans"')&&document.fonts.check('28px Newsreader')));
 await p.keyboard.press('Control+k');assert.ok(await p.getByRole('searchbox').evaluate(el=>el===document.activeElement));
 assert.equal(await nav.locator('.chat').count(),4);
 assert.equal(await nav.locator('.requests .count').innerText(),'1');
 assert.equal(await p.locator('section .branch').count(),0);
 assert.deepEqual(await nav.locator('.branch .clip').allTextContents(),['Main','Drinks next week','AI','Job hunting']);
 const boxes=await nav.locator('.branch').evaluateAll(rows=>rows.map(r=>r.getBoundingClientRect().top));
 assert.ok(boxes.every((top,i)=>!i||top>boxes[i-1]));
 const headerName=p.locator('.head .open-chat .clip');
 const latest=p.locator('.head .unread-jump');
 const arrived=p.locator('.bubble.arrival');
 assert.equal(await latest.innerText(),'4');
 assert.equal(await nav.locator('.selected .unread-jump').innerText(),'4');
 await openName('Petra Weber');
 assert.equal(await p.locator('.subject').innerText(),'Job hunting');
 assert.match(await arrived.innerText(),/introduce/);
 assert.equal(await latest.innerText(),'2');
 await headerName.click();
 assert.equal(await p.locator('.subject').innerText(),'AI');
 assert.equal(await latest.innerText(),'1');
 await headerName.click();
 await expectMain('Petra Weber');
 assert.match(await arrived.innerText(),/Hey, how/); // Newest incoming, even with a later outgoing message.
 assert.equal(await latest.count(),0);
 await chooseBranch('Job hunting');await headerName.click();await expectMain('Petra Weber');
 await openName('Book club');
 assert.match(await arrived.innerText(),/mystery/);
 assert.equal(await latest.innerText(),'1');
 await p.locator('#text').fill('Club draft');
 await latest.click();
 await expectMain('Book club');
 assert.match(await arrived.innerText(),/read next/);
 await headerName.click();
 assert.equal(await p.locator('#text').inputValue(),'Club draft');
 for(const [name,topic] of [['Petra Weber','Drinks next week'],['Book club','August picks']]){
  await openName(name);
  await chooseBranch('Main');
  await p.locator('#text').fill('Main draft for '+name);
  await chooseBranch(topic);
  await p.locator('#text').fill('Unsent in '+topic);
  assert.equal(await nav.locator('.selected .branch .draft').count(),2);
  await chooseBranch('Main');await expectMain(name);
  assert.equal(await p.locator('#text').inputValue(),'Main draft for '+name);
  await headerName.click();
  assert.equal(await p.locator('.subject').innerText(),topic);
  assert.equal(await p.locator('#text').inputValue(),'Unsent in '+topic);
  assert.ok(await p.locator('#text').evaluate(el=>el===document.activeElement));
  await p.locator('#text').fill('');
  await openName(name);await expectMain(name);
  assert.equal(await p.locator('#text').inputValue(),'Main draft for '+name);
  await p.locator('#text').fill('');
  await chooseBranch(topic);await openName(name);await expectMain(name);
 }
 await openName('Petra Weber');await chooseBranch('Drinks');
 await click('Collapse Petra Weber');assert.equal(await nav.locator('.branch').count(),0);
 await click('Expand Petra Weber');await click('Expand Book club');
 assert.equal(await p.locator('.subject').innerText(),'Drinks next week');
 await nav.locator('.tree').filter({hasText:'Book club'}).locator('.add').click();
 assert.match(await p.locator('#create .desc').innerText(),/Everyone in Book club/);
 await p.locator('#create input').fill('AI');await p.locator('#create textarea').fill('Group discussion only');
 await p.locator('#create button').click();
 assert.equal(await p.locator('.head h2 .clip').innerText(),'Book club');
 assert.match(await p.locator('.conversation').innerText(),/Group discussion only/);
 await p.getByRole('searchbox').fill('AI');
 assert.equal(await nav.locator('.branch .clip').filter({hasText:/^AI$/}).count(),2);
 await nav.locator('.tree').filter({hasText:'Petra Weber'}).locator('.branch .clip').filter({hasText:/^AI$/}).click();
 assert.doesNotMatch(await p.locator('.conversation').innerText(),/Group discussion only/);
 await p.getByRole('searchbox').fill('august');
 assert.equal(await nav.locator('.chat').count(),1);
 await chooseBranch('August picks');
 assert.equal(await p.locator('.head h2 .clip').innerText(),'Book club');
 await p.getByRole('searchbox').fill('drinks');await chooseBranch('Drinks');
 assert.equal(await p.locator('.head h2 .clip').innerText(),'Petra Weber');
 await p.locator('#text').fill('Drinks draft');
 await chooseBranch('Job hunting'); assert.equal(await p.locator('#text').inputValue(),'');
 await chooseBranch('Drinks');assert.equal(await p.locator('#text').inputValue(),'Drinks draft');
 await click('Send');await p.getByText('Drinks draft',{exact:false}).first().waitFor();
 await click('New topic');assert.match(await p.locator('#create .desc').innerText(),/Petra Weber/);await p.locator('[name=name]').fill('Hiking');await p.locator('[name=body]').fill('Saturday?');await p.locator('dialog .primary').click();
 assert.equal(await p.locator('.branch.active').innerText(),'Hiking');
 await click('Switch person');await p.locator('dialog [data-id=petra]').click();
 assert.match(await p.locator('.conversation').innerText(),/Saturday/);
 await p.locator('#text').fill('Yes!');await click('Send');
 await p.locator('.bubble').filter({hasText:'Yes!'}).click();await click('Recall for everyone');await click('Confirm');
 assert.match(await p.locator('.conversation').innerText(),/Message recalled/);
 await click('Switch person');await p.locator('dialog [data-id=you]').click();
 await click('Connection requests');await click('Accept');
 assert.equal(await p.locator('.head h2 .clip').innerText(),'Jo Ellis');
 await p.locator('.footer .flex').first().click();await click('Work');
 assert.equal(await p.locator('.chat').count(),1);
 assert.doesNotMatch(await p.locator('.branches').innerText(),/Hiking/);
 await click('Deutsch');assert.equal(await p.locator('.branch.active').innerText(),'Allgemein');
 await chooseBranch('Project planning');
 await p.getByRole('button',{name:'Petra Weber · Allgemein öffnen',exact:true}).last().click();
 assert.equal(await p.locator('.subject').innerText(),'Allgemein');
 assert.equal(await p.locator('.brand h1').innerText(),brand);
 await click('Neues Thema');await p.locator('#create input').fill('Allgemein');await p.locator('#create textarea').fill('Hallo');
 await p.locator('#create button').click();assert.ok(await p.locator('#create .warn').innerText());await click('Schließen');
 await p.setViewportSize({width:390,height:844});await p.reload();
 await p.evaluate(()=>document.fonts.ready);
 await p.screenshot({path:'build/mobile.png'});
 await p.locator('#text').fill('Mobile draft');
 await latest.click();
 assert.equal(await p.locator('.subject').innerText(),'Job hunting');
 assert.ok(await nav.isHidden());
 await headerName.click();
 assert.equal(await p.locator('.subject').innerText(),'Drinks next week');
 assert.equal(await p.locator('#text').inputValue(),'Mobile draft');
 await click('Chats');
 await p.screenshot({path:'build/mobile-nav.png'});
 assert.ok(await nav.isVisible());
 assert.ok(await p.locator('section').evaluate(el=>el.inert));
 for(const width of [320,390,430]){
  await p.setViewportSize({width,height:844});
  assert.ok(await nav.evaluate(el=>el.scrollWidth===el.clientWidth));
 }
 await p.setViewportSize({width:390,height:844});
 await chooseBranch('Job hunting');assert.equal(await p.locator('#text').inputValue(),'');
 await click('Chats');await chooseBranch('Drinks');
 assert.equal(await p.locator('#text').inputValue(),'Mobile draft');
 assert.ok(await nav.isHidden());
 await click('Chats');await p.keyboard.press('Escape');assert.ok(await nav.isHidden());
 await click('More');await p.locator('dialog [data-action=create]').click();await p.locator('[name=name]').fill('Main');await p.locator('[name=body]').fill('Hello');await p.locator('dialog .primary').click();
 assert.ok(await p.locator('dialog .warn').innerText());await click('Close');
 await p.locator('#text').fill('<img src=x>');await click('Send');
 assert.equal(await p.locator('.conversation img').count(),0);
 await click('Chats');await openName('Book club');
 assert.equal(await p.locator('.subject').innerText(),'August picks');
 await p.locator('.open-chat .clip').click();
 assert.equal(await p.locator('.subject').innerText(),'Main');
 assert.ok(await nav.isHidden());
 await p.setViewportSize({width:1100,height:800});
 await p.reload();
 await click('Connection requests');await click('Accept');
 await p.locator('.chat').filter({hasText:'Book club'}).click();
 await click('New topic');assert.equal(await p.locator('#create .desc').innerText(),'Everyone in Book club can see this topic.');await click('Close');
 await click('More');await click('Invite member');
 await p.locator('dialog [data-id=jo]').click();await click('Close');
 await click('Switch person');await p.locator('dialog [data-id=jo]').click();
 await click('New connection');await click('Join');
 assert.equal(await p.locator('.bubble').count(),0);
 await p.locator('#text').fill('Just joined');await click('Send');
 assert.equal(await p.locator('.chat').count(),2);
 await click('Switch person');await p.locator('dialog [data-id=petra]').click();
 assert.match(await p.locator('.conversation').innerText(),/Just joined/);
 assert.doesNotMatch(await p.locator('.chats').textContent(),/Jo Ellis/);
 await click('More');assert.equal(await p.locator('[data-action=choose]').count(),0);await click('Close');
 await click('New connection');await p.locator('dialog [data-id=jo]').click();
 await p.locator('dialog [data-action=actors]').click();await p.locator('dialog [data-id=jo]').click();
 assert.equal(await p.locator('.chat').count(),2);
 await click('Connection requests');await click('Accept');
 assert.equal(await p.locator('.chat').count(),3);
 await click('New group');
 await p.locator('#group input').fill('Study group');await p.locator('#group button').click();
 assert.equal(await p.locator('dialog [data-action=invite]').count(),2);
 assert.deepEqual(errors,[]);
 console.log('Desktop and mobile browser scenarios passed');
 }finally{await browser.close()}
})().catch(err=>{console.error(err);process.exitCode=1});
