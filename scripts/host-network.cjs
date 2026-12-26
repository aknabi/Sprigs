// Docker gives every container it starts a new host interface. Linux spends one
// to two seconds checking that nobody else uses its IPv6 address. The end of that
// check counts as a network change, and Chromium then closes its HTTP/2
// connections with everything in flight, even to this machine. Start a browser
// only when no address is still being checked.
const fs=require('node:fs')
const {setTimeout:delay}=require('node:timers/promises')
const tentative=0x40,failed=0x08

// Each row ends with flags and an interface name. See proc(5) and if_addr.h.
function checking(table){
 return table.split('\n').filter(row=>{
  const flags=parseInt(row.trim().split(/\s+/)[4],16)
  return flags&tentative&&!(flags&failed)
 }).length
}
function table(){
 try{return fs.readFileSync('/proc/net/if_inet6','utf8')}
 catch(err){if(err.code==='ENOENT')return '';throw err} // No IPv6, or not Linux.
}
async function hostNetworkReady({read=table,now=Date.now,wait=delay,limit=20000}={}){
 const start=now()
 let count=checking(read())
 const first=count
 while(count){
  if(now()-start>limit)throw Error('Host addresses are still being checked')
  await wait(25)
  count=checking(read())
 }
 if(first)console.log('Host finished checking',first,first===1?'new address after':'new addresses after',now()-start,'ms')
}
module.exports={hostNetworkReady,checking}
