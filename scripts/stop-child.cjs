const {once}=require('node:events')

// Managed relays persist traffic totals on SIGTERM. Wait before restarting
// on the same port, reading that checkpoint or deleting the test directory.
module.exports=async function stopChild(child){
  if(!child?.pid||child.exitCode!==null||child.signalCode!==null)return
  const stopped=once(child,'exit')
  child.kill()
  await stopped
}
