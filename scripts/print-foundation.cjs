// Print the Markdown quick start, retaining selectable text and offline commands.
const {execFileSync}=require('node:child_process')
const fs=require('node:fs')
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const md=fs.readFileSync('docs/FOUNDATION.md','utf8')
const parts=md.split(/^## /m)
const blocks=[parts[0]+ '## '+parts[1],...parts.slice(2).map(t=>'## '+t)]
const labels=['Conversations','Availability','Developer setup','Verification']
const body=blocks.map((source,i)=>{
  const html=execFileSync('pandoc',['-f','gfm','-t','html5','--no-highlight'],{input:source,encoding:'utf8'})
    .replace(/<a [^>]+>(.*?)<\/a>/gs,'$1').replace(/<colgroup>.*?<\/colgroup>/s,'')
  return '<article><header>'+fs.readFileSync('web/mark.svg')+' Sprigs <span>'+labels[i]+' &nbsp; / &nbsp; 0'+(i+1)+'</span></header>'+html+
    '<footer>Sprigs 0.4.0-alpha.1 &nbsp; · &nbsp; © 2026 Sprigs contributors &nbsp; · &nbsp; CC BY 4.0</footer></article>'
}).join('')
const font=(name,file)=>'@font-face{font-family:'+name+';font-weight:100 900;src:url(data:font/woff2;base64,'+fs.readFileSync('web/fonts/'+file+'-latin.woff2').toString('base64')+')}'
const css=font('Sans','dm-sans')+font('News','newsreader')+`
@page{size:A4;margin:0}
*{box-sizing:border-box}body{margin:0;color:#28231f;font:11.2pt/1.49 Sans;print-color-adjust:exact}
article{break-after:page;padding:15mm 17mm;min-height:296mm;position:relative}
article:last-child{break-after:auto}
header{display:flex;align-items:center;font-size:16pt;font-weight:650;gap:9px;border-bottom:1px solid #d5c9b8;padding-bottom:13px;margin-bottom:26px}
header span,footer{margin-left:auto;color:#6b5b4c;font:9pt Sans;letter-spacing:.03em}
footer{position:absolute;bottom:11mm;left:17mm}
h1,h2{font:500 28pt News;color:#322821;margin:18px 0 10px}
h1{font-size:23pt;color:#af410e}h1+p{font-size:10.4pt}
p{margin:0 0 .9em}ol{padding-left:22px}
li{padding-left:7px;margin-bottom:.68em}li::marker{font-weight:bold;color:#b7450c}
th,td{text-align:left;vertical-align:top;padding:13px 10px;border-bottom:1px solid #d6cebf}
th{background:#324e42;color:white}td:first-child{width:21%;font-weight:650}
table{width:100%;border-collapse:collapse;font:11pt/1.5 Sans}
pre{background:#f8f2e9;border-left:3px solid #d64e0e;padding:11px 15px;white-space:pre-wrap;overflow-wrap:anywhere}
code{font:9.1pt/1.45 monospace}article:nth-child(3){font-size:10.4pt}
article:last-child li{margin:1.55em 0}
`
;(async()=>{
 const b=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',args:['--no-sandbox']})
 try{
  const p=await b.newPage({viewport:{width:794,height:1123}})
  await p.setContent('<!doctype html><meta charset="utf-8"><title>Sprigs · 0.4 Private test guide</title><style>'+css+'</style>'+body)
  await p.evaluate(()=>document.fonts.ready)
  const gaps=await p.locator('footer').evaluateAll(nodes=>nodes.map(el=>el.getBoundingClientRect().top-el.previousElementSibling.getBoundingClientRect().bottom))
  console.log('Clearance above footers',gaps)
  assert(gaps.length===4&&gaps.every(n=>n>6))
  const pdf=await p.pdf({path:'docs/Foundation.pdf',preferCSSPageSize:true,printBackground:true,tagged:true,outline:true})
  assert.equal((pdf.toString('latin1').match(/(?:^|<<)\/Type \/Page\b/gm)||[]).length,4)
 }finally{await b.close()}
})().catch(error=>{console.error(error);process.exitCode=1})
