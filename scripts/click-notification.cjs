// Playwright has no OS Notification Center. Deliver its click event to the
// actual worker with the actual notification. For a cold launch, navigate a
// spare tab to the URL the worker requests (synthetic clicks lack activation).
const assert=require('node:assert/strict')
module.exports=async function clickNotification(page,script,tag,coldURL){
  const worker=page.context().serviceWorkers().find(w=>w.url().endsWith('/'+script))
  assert.ok(worker,script)
  await worker.evaluate(async ({tag,cold})=>{
    const [item]=await self.registration.getNotifications({tag})
    if(!item)throw Error('Missing notification '+tag)
    if(cold){
      self.requestedURL=null
      self.clients.openWindow=async url=>{
        self.requestedURL=url
        for(let i=0;i<100;i++){
          const clients=await self.clients.matchAll({includeUncontrolled:true,type:'window'})
          const tab=clients.find(c=>c.url===url)
          if(tab)return tab
          await new Promise(resolve=>setTimeout(resolve,50))
        }
        throw Error('New window not found')
      }
    }
    const click=new NotificationEvent('notificationclick',{notification:item})
    self.clickTask=null
    click.waitUntil=task=>{self.clickTask=task}
    self.dispatchEvent(click)
    if(!self.clickTask)throw Error('Click was ignored')
  },{tag,cold:!!coldURL})
  if(coldURL){
    const url=await worker.evaluate(async()=>{
      for(let i=0;i<100&&!self.requestedURL;i++)await new Promise(resolve=>setTimeout(resolve,25))
      return self.requestedURL
    })
    assert.equal(url,coldURL)
    await page.goto(url)
  }
  await worker.evaluate(async()=>{try{await self.clickTask}finally{delete self.clients.openWindow}})
}
