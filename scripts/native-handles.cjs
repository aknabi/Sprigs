// Interoperate with the native engine using the actual connected browser controls.
const {chromium}=require('playwright')
const {createInterface}=require('node:readline')
const assert=require('node:assert/strict')
const origin=process.argv[2]
assert(/^http:\/\/127\.0\.0\.1:\d+$/.test(origin))
async function test(){
  const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']})
  try{
    const p=await browser.newPage({locale:'en-GB',viewport:{width:390,height:844}})
    await p.route(/^https?:/,r=>new URL(r.request().url()).origin===origin?r.continue():r.abort())
    p.setDefaultTimeout(8000)
    const click=name=>p.getByRole('button',{name,exact:true}).click()
    const closed=()=>p.locator('#sheet').waitFor({state:'hidden'})
    await p.goto(origin+'/ui/')
    await p.fill('#name','Taylor')
    await p.click('#create')
    await p.locator('#app').waitFor()
    await p.click('#settings')
    await click('My handle')
    await p.fill('#content input','taylor')
    await p.selectOption('#content select','public')
    await click('Claim handle')
    await closed()
    console.log('ok')
    for await(const command of createInterface({input:process.stdin})){
      if(command==='reply'){
        await p.click('#settings')
        await click('Message requests')
        await p.getByText('Meet on Thursday?',{exact:true}).waitFor()
        await click('Reply once')
        await p.fill('#content textarea','Thursday works')
        await click('Reply once')
      }else if(command==='send'){
        await p.click('#connect')
        await click('Find by handle')
        await p.fill('#content input','@alex')
        await click('Find')
        await click('Send message')
        await p.fill('#content textarea','See you Thursday')
        await click('Send message')
      }else break
      await closed()
      console.log('ok')
    }
  }finally{await browser.close()}
}
test().catch(error=>{console.error(error);process.exitCode=1})
