// Opens a chat from the inbox. What isn't a chat yet is in Pending instead, so
// this looks in both, as its reader would, until one of them has the name.
const {setTimeout:delay}=require('node:timers/promises')
module.exports=async(p,name)=>{
  const named=where=>p.locator(where).filter({has:p.getByText(name,{exact:true})}).first()
  const row=named('nav .row'),pending=p.locator('.directoryRow').filter({hasText:/^(Pending|Ausstehend)/}),entry=named('#content .choice')
  for(let i=0;i<75;i++){
    if(await row.isVisible())return row.click()
    if(await pending.isVisible()){
      await pending.click()
      if(await entry.isVisible())return entry.click()
      await p.click('#close')
    }
    await delay(200)
  }
  throw Error('Neither the inbox nor Pending has this name')
}
