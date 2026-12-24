import {qrcode} from './vendor/qrcode.mjs'

// Draw and read QR codes on this device only. Camera frames stay in memory.
export function drawCode(text,label){
  const code=qrcode(0,'M')
  code.addData(text,'Byte')
  code.make()
  const size=code.getModuleCount(),quiet=4,ns='http://www.w3.org/2000/svg'
  const svg=document.createElementNS(ns,'svg'),path=document.createElementNS(ns,'path')
  let d=''
  for(let y=0;y<size;y++)for(let x=0;x<size;x++)if(code.isDark(y,x))d+=`M${x+quiet} ${y+quiet}h1v1h-1z`
  svg.setAttribute('viewBox',`0 0 ${size+quiet*2} ${size+quiet*2}`)
  svg.setAttribute('class','qr')
  svg.setAttribute('role','img')
  svg.setAttribute('aria-label',label)
  svg.setAttribute('shape-rendering','crispEdges')
  path.setAttribute('d',d)
  svg.append(path)
  return svg
}
let fallback
function decoder(){
  fallback??=new Promise((resolve,reject)=>{
    const script=document.createElement('script')
    script.src=new URL('./vendor/jsQR.js',import.meta.url).href
    script.onload=()=>resolve(window.jsQR)
    script.onerror=()=>{fallback=null;reject(Error('unavailable'))}
    document.head.append(script)
  })
  return fallback
}
async function reader(){
  if(window.BarcodeDetector){
    const formats=await BarcodeDetector.getSupportedFormats().catch(()=>[])
    if(formats.includes('qr_code')){
      const native=new BarcodeDetector({formats:['qr_code']})
      return async canvas=>(await native.detect(canvas))[0]?.rawValue
    }
  }
  const jsQR=await decoder()
  return async canvas=>{
    const {width,height}=canvas
    return jsQR(canvas.getContext('2d',{willReadFrequently:true}).getImageData(0,0,width,height).data,width,height)?.data
  }
}
function paint(canvas,source,width,height,longest){
  const scale=Math.min(1,longest/Math.max(width,height))
  canvas.width=Math.max(1,Math.round(width*scale))
  canvas.height=Math.max(1,Math.round(height*scale))
  canvas.getContext('2d',{willReadFrequently:true}).drawImage(source,0,0,canvas.width,canvas.height)
}
// This one sheet owns the camera. Closing it, showing any other sheet, hiding
// the page, an error or a usable code stops every track and the decoder. A
// camera granted after that point stops at once. Codes that are no invitation
// keep the camera open with an explanation.
export function scanCode({t,el,sheet,button,dialog,manual,found}){
  let active=true,gone=false,stream
  const status=el('p',t('Waiting for the camera…','Warte auf die Kamera …'))
  status.setAttribute('role','status')
  const canvas=document.createElement('canvas')
  const video=el('video')
  const title=t('Scan QR code','QR-Code scannen')
  const cancel=()=>{
    active=false
    stream?.getTracks().forEach(track=>track.stop())
    stream=null
    video.srcObject=null
    video.hidden=true
    document.removeEventListener('visibilitychange',hide)
    window.removeEventListener('pagehide',leave)
  }
  const leave=()=>{
    gone=true
    cancel()
    dialog.removeEventListener('close',leave)
    dialog.removeEventListener('replaced',leave)
  }
  function hide(){
    if(!document.hidden)return
    cancel()
    status.textContent=t('Camera stopped. Choose a picture or enter the code.','Kamera beendet. Wähle ein Bild oder gib den Code ein.')
  }
  video.muted=true;video.playsInline=true;video.hidden=true
  video.setAttribute('aria-label',t('Camera view','Kamerabild'))
  const picture=el('input')
  picture.type='file';picture.accept='image/*';picture.hidden=true
  const accept=text=>{
    if(!text||gone)return false
    const problem=found.check(text)
    if(problem){status.textContent=problem;return false}
    leave()
    found.use(text)
    return true
  }
  picture.onchange=async()=>{
    const file=picture.files[0]
    picture.value=''
    if(!file)return
    try{
      const image=await createImageBitmap(file)
      const read=await reader()
      for(const longest of [1000,1800,500]){
        paint(canvas,image,image.width,image.height,longest)
        const text=await read(canvas)
        if(text){accept(text);return}
      }
      throw Error('empty')
    }catch{if(!gone)status.textContent=t('No QR code found in this picture. Try another one or enter the code.','Kein QR-Code im Bild gefunden. Versuche ein anderes Bild oder gib den Code ein.')}
  }
  sheet(title,video,status,button(t('Choose a picture','Bild auswählen'),()=>picture.click()),picture,
    button(t('Enter the code instead','Code stattdessen eingeben'),manual))
  dialog.addEventListener('close',leave)
  dialog.addEventListener('replaced',leave)
  window.addEventListener('pagehide',leave)
  document.addEventListener('visibilitychange',hide)
  void (async()=>{
    try{
      const granted=await navigator.mediaDevices.getUserMedia({video:{facingMode:'environment'},audio:false})
      if(!active||!dialog.open){granted.getTracks().forEach(track=>track.stop());return}
      stream=granted
      video.srcObject=stream
      await video.play()
      if(!active)return
      video.hidden=false
      status.textContent=t('Point the camera at the invitation.','Richte die Kamera auf die Einladung.')
      const read=await reader()
      while(active&&dialog.open){
        if(video.videoWidth){
          paint(canvas,video,video.videoWidth,video.videoHeight,800)
          const text=await read(canvas).catch(()=>'')
          if(!active||accept(text))return
        }
        await new Promise(resolve=>setTimeout(resolve,150))
      }
    }catch{
      if(!active)return
      cancel()
      status.textContent=t('Camera unavailable. Check its permission, choose a picture or enter the code.','Kamera nicht verfügbar. Prüfe die Berechtigung, wähle ein Bild oder gib den Code ein.')
    }
  })()
}
