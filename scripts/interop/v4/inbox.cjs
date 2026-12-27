// Drives an ordinary Chromium UI. The test pipe carries only enrollment data and progress.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const fs=require('node:fs')
const {createInterface}=require('node:readline')
const lines=createInterface({input:process.stdin})[Symbol.asyncIterator]()
;(async()=>{
  const browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']})
  try{
    const p=await browser.newPage({locale:'en-GB'})
    p.setDefaultTimeout(28000)
    p.on('pageerror',console.error)
    const click=name=>p.getByRole('button',{name,exact:true}).click()
    await p.goto(process.argv[2]+'/ui/')
    const mixed=process.argv[3]==='group'
    await p.fill('#name',mixed?'Jo':'Petra')
    await p.click('#create')
    await p.click('#connect')
    await click('Invite someone')
    console.log((await p.innerText('code')).replaceAll(' ',''))
    const approve=p.getByText('Codes match · Accept',{exact:true})
    await approve.waitFor()
    console.log(await p.innerText('code'))
    assert.equal((await lines.next()).value,'accept')
    await approve.click()
    await p.waitForSelector('#message')
    console.log('ready')
    await p.locator('nav .row').filter({hasText:'Weekend'}).click()
    await click('Join group')
    await p.waitForSelector('#message')
    if(mixed){
      console.log('joined')
      // A single poll can deliver both the original and a reply quoting it.
      for(const [author,text] of [['Pat','Park at ten?'],['Petra','Yes, by the fountain.']]){
        await p.locator(`.line:has(> strong:text-is("${author}"))`).filter({hasText:text}).waitFor()
      }
      assert.equal(await p.locator('nav .rowHeading strong').filter({hasText:/^Petra$/}).count(),0)
      assert.equal(await p.locator('.line .quote').filter({hasText:'Park at ten?'}).count(),1)
      await p.fill('#message','See you there 🍊')
      await p.click('#send')
      await p.locator('.line').filter({hasText:'See you there 🍊'}).waitFor()
      await p.locator('.line').filter({hasText:'All set'}).waitFor()
      console.log('complete')
      return
    }
    await p.fill('#message','How about Friday?')
    await p.click('#send')
    await p.locator('.line').filter({hasText:'plan.bin'}).click()
    const download=p.waitForEvent('download')
    await click('Download')
    const bytes=fs.readFileSync(await (await download).path())
    assert.equal(bytes.length,600000)
    assert.ok(bytes.every((v,i)=>v===i%223))
    await p.setInputFiles('#file',{name:'copy.bin',mimeType:'application/octet-stream',buffer:bytes})
    await p.locator('.line').filter({hasText:'Confirmed'}).waitFor()
    console.log('complete')
  }finally{await browser.close();process.stdin.destroy()}
})().catch(err=>{console.error(err);process.exit(1)})
