// Test-only inspection includes uncheckpointed pages.
const fs=require('node:fs')
module.exports=dir=>Buffer.concat(['','-wal'].map(ext=>{
  const file=dir+'/mail.sqlite'+ext
  return ext&&!fs.existsSync(file)?Buffer.alloc(0):fs.readFileSync(file)
}))
