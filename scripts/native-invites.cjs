// Browser side of a cross-client invitation test. A native client drives it over
// stdin. Creates one reusable invitation and opens the other client's link.
const {chromium}=require('playwright')
const {createInterface}=require('node:readline')
const assert=require('node:assert/strict')
const host=process.argv[2]
assert.match(host,/^http:\/\/127\.0\.0\.1:\d+$/)
const lines=createInterface({input:process.stdin})[Symbol.asyncIterator]()
const say=text=>process.stdout.write(text+'\n')
const click=(p,name)=>p.getByRole('button',{name,exact:true}).click()
const accept='Codes match · Accept'
let browser
async function run(){
  browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']})
  const page=await browser.newPage({locale:'en-GB',viewport:{width:1130,height:860}})
  page.setDefaultTimeout(20000)
  await page.route(/^https?:/,route=>new URL(route.request().url()).origin===host?route.continue():route.abort())
  const create=async()=>{
    await page.fill('#name','Hans')
    await page.click('#create')
    await page.waitForSelector('#app:not([hidden])')
  }
  await page.goto(host+'/ui/')
  await create()
  await page.click('#connect')
  await click(page,'Reusable invitations')
  await click(page,'Create invitation')
  await page.getByLabel('Label, only for you').fill('Never leaves the browser')
  await click(page,'Create')
  await page.locator('#content .qr').waitFor()
  const code=(await page.locator('#content code').innerText()).replaceAll(' ','')
  await page.click('#close')
  say(host+'/ui/connect#'+code)
  const {value:link}=await lines.next()
  await page.goto(link)
  assert.equal(page.url(),host+'/ui/')
  await page.getByRole('heading',{name:'Review invitation'}).waitFor()
  await click(page,'Request connection')
  say('asked')
  const codes=[]
  for(const name of ['Alex','Lea']){
    await page.locator('nav .row').filter({hasText:name}).first().click()
    await page.getByRole('button',{name:accept,exact:true}).waitFor()
    codes.push(await page.locator('#history code').innerText())
  }
  say(codes.sort().join('|'))
  assert.equal((await lines.next()).value,'accept')
  for(const name of ['Alex','Lea']){
    await page.locator('nav .row').filter({hasText:name}).first().click()
    await click(page,accept)
  }
  for(const name of ['Alex','Lea']){
    await page.locator('nav .row').filter({hasText:name}).first().click()
    await page.waitForSelector('#composer:not([hidden])')
    await page.click('#info')
    await click(page,'Add private note')
    await page.getByLabel('Private note').fill('Never leaves the browser')
    await click(page,'Save')
    await page.locator('#sheet').waitFor({state:'hidden'})
    await page.fill('#message','From the browser')
    await page.click('#send')
  }
  say('sent')
  for(const name of ['Alex','Lea']){
    await page.locator('nav .row').filter({hasText:name}).first().click()
    await page.locator('.line').filter({hasText:'From Kotlin'}).waitFor()
  }
  say('complete')
}
run().catch(e=>{console.error(e);process.exitCode=1}).finally(async()=>{await browser?.close();process.stdin.destroy()})
