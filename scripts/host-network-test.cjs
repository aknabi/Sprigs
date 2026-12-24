const {test}=require('node:test')
const assert=require('node:assert/strict')
const {hostNetworkReady,checking}=require('./host-network.cjs')
// Invented interfaces with addresses from the documentation range.
const row=(flags,name)=>'20010db8000000000000000000000001 02 40 20 '+flags+'     '+name+'\n'
const ready=row('80','lo')+row('80','br-1'),pending=ready+row('c0','veth1')

test('only addresses under a running check count',()=>{
 assert.equal(checking(''),0)
 assert.equal(checking(ready),0)
 assert.equal(checking(pending),1)
 assert.equal(checking(pending+row('40','veth2')),2)
 // A finished check that found a duplicate never changes again.
 assert.equal(checking(ready+row('c8','veth1')),0)
})
test('a browser starts right after the last check, and never during one',async()=>{
 const states=[pending,pending+row('40','veth2'),pending,ready,pending]
 let reads=0,time=0
 await hostNetworkReady({read:()=>states[reads++],now:()=>time,wait:async ms=>{time+=ms}})
 assert.equal(reads,4)
 reads=0
 await hostNetworkReady({read:()=>{reads++;return ready},wait:()=>assert.fail('waited without a reason')})
 assert.equal(reads,1)
})
test('a check that never ends fails the run instead of being ignored',async()=>{
 let time=0
 await assert.rejects(hostNetworkReady({read:()=>pending,now:()=>time,wait:async ms=>{time+=ms},limit:100}),/still being checked/)
})
test('a system without this table has nothing to wait for',()=>hostNetworkReady())
