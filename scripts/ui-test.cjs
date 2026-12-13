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
 // Compare rendered colors in the default view. Walk transparent wrappers up to the painted surface.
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
 await click('Collapse Hans Weber');assert.equal(await nav.locator('.branch').count(),0);
 await click('Expand Hans Weber');await click('Expand Book club');
 await nav.locator('.tree').filter({hasText:'Book club'}).locator('.add').click();
 assert.match(await p.locator('#create .desc').innerText(),/Everyone in Book club/);
 await p.locator('#create input').fill('AI');await p.locator('#create textarea').fill('Group discussion only');
 await p.locator('#create button').click();
 assert.equal(await p.locator('.head h2').innerText(),'Book club');
 assert.match(await p.locator('.conversation').innerText(),/Group discussion only/);
 await p.getByRole('searchbox').fill('AI');
 assert.equal(await nav.locator('.branch .clip').filter({hasText:/^AI$/}).count(),2);
 await nav.locator('.tree').filter({hasText:'Hans Weber'}).locator('.branch .clip').filter({hasText:/^AI$/}).click();
 assert.doesNotMatch(await p.locator('.conversation').innerText(),/Group discussion only/);
 await p.getByRole('searchbox').fill('august');
 assert.equal(await nav.locator('.chat').count(),1);
 await chooseBranch('August picks');
 assert.equal(await p.locator('.head h2').innerText(),'Book club');
 await p.getByRole('searchbox').fill('drinks');await chooseBranch('Drinks');
 assert.equal(await p.locator('.head h2').innerText(),'Hans Weber');
 await p.locator('#text').fill('Drinks draft');
 await chooseBranch('Job hunting'); assert.equal(await p.locator('#text').inputValue(),'');
 await chooseBranch('Drinks');assert.equal(await p.locator('#text').inputValue(),'Drinks draft');
 await click('Send');await p.getByText('Drinks draft',{exact:false}).first().waitFor();
 await click('New sprig');assert.match(await p.locator('#create .desc').innerText(),/Hans Weber/);await p.locator('[name=name]').fill('Hiking');await p.locator('[name=body]').fill('Saturday?');await p.locator('dialog .primary').click();
 assert.equal(await p.locator('.branch.active').innerText(),'Hiking');
 await click('Switch person');await p.locator('dialog [data-id=hans]').click();
 assert.match(await p.locator('.conversation').innerText(),/Saturday/);
 await p.locator('#text').fill('Yes!');await click('Send');
 await p.locator('.bubble').filter({hasText:'Yes!'}).click();await click('Recall for everyone');await click('Confirm');
 assert.match(await p.locator('.conversation').innerText(),/Message recalled/);
 await click('Switch person');await p.locator('dialog [data-id=you]').click();
 await click('Connection requests');await click('Accept');
 assert.equal(await p.locator('.head h2').innerText(),'Jo Ellis');
 await p.locator('.footer .flex').first().click();await click('Work');
 assert.equal(await p.locator('.chat').count(),1);
 assert.doesNotMatch(await p.locator('.branches').innerText(),/Hiking/);
 await click('Deutsch');assert.equal(await p.locator('.branch.active').innerText(),'Allgemein');
 await click('Neuer Sprig');await p.locator('#create input').fill('Allgemein');await p.locator('#create textarea').fill('Hallo');
 await p.locator('#create button').click();assert.ok(await p.locator('#create .warn').innerText());await click('Schließen');
 await p.setViewportSize({width:390,height:844});await p.reload();
 await p.evaluate(()=>document.fonts.ready);
 await p.screenshot({path:'build/mobile.png'});
 await p.locator('#text').fill('Mobile draft');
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
 await p.setViewportSize({width:1100,height:800});
 await p.reload();
 await click('Connection requests');await click('Accept');
 await p.locator('.chat').filter({hasText:'Book club'}).click();
 await click('New sprig');assert.equal(await p.locator('#create .desc').innerText(),'Everyone in Book club can see this sprig.');await click('Close');
 await click('More');await click('Invite member');
 await p.locator('dialog [data-id=jo]').click();await click('Close');
 await click('Switch person');await p.locator('dialog [data-id=jo]').click();
 await click('New connection');await click('Join');
 assert.equal(await p.locator('.bubble').count(),0);
 await p.locator('#text').fill('Just joined');await click('Send');
 assert.equal(await p.locator('.chat').count(),2);
 await click('Switch person');await p.locator('dialog [data-id=hans]').click();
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
