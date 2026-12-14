// Permission and recorder lifetime belong to the attachment dialog.
export function attachmentMenu({t,el,sheet,button,close,dialog,choose,send}){
  let active=true,stream,recorder,timer,url
  const stopTracks=()=>stream?.getTracks().forEach(track=>track.stop())
  const cancel=()=>{
    active=false
    clearTimeout(timer)
    if(recorder?.state==='recording')recorder.stop()
    stopTracks()
    if(url)URL.revokeObjectURL(url)
    document.removeEventListener('visibilitychange',hide)
    window.removeEventListener('pagehide',cancel)
  }
  function hide(){if(document.hidden&&recorder?.state==='recording'){cancel();close()}}
  dialog.addEventListener('close',cancel,{once:true})
  window.addEventListener('pagehide',cancel,{once:true})
  document.addEventListener('visibilitychange',hide)
  const voice=t('Voice message','Sprachnachricht')
  const discard=button(t('Discard','Verwerfen'),close)
  const fail=()=>{
    cancel()
    sheet(voice,el('p',t('Recording unavailable. Check your microphone permission.','Aufnahme nicht möglich. Prüfe den Mikrofonzugriff.')))
  }
  async function record(){
    sheet(voice,el('p',t('Waiting for microphone…','Warte auf Mikrofon …')),discard)
    try{
      stream=await navigator.mediaDevices.getUserMedia({audio:true})
      if(!active||!dialog.open||document.hidden){stopTracks();close();return}
      const type=['audio/mp4','audio/webm;codecs=opus','audio/ogg;codecs=opus'].find(s=>MediaRecorder.isTypeSupported(s))
      if(!type)return fail()
      const chunks=[]
      recorder=new MediaRecorder(stream,{mimeType:type,audioBitsPerSecond:64000})
      recorder.ondataavailable=event=>{if(active&&event.data.size)chunks.push(event.data)}
      recorder.onerror=fail
      recorder.onstop=()=>{
        clearTimeout(timer)
        stopTracks()
        if(!active||!dialog.open||document.hidden)return
        const mime=type.split(';')[0]
        const file=new File(chunks,'Voice.'+(mime==='audio/mp4'?'m4a':mime.split('/')[1]),{type:mime})
        if(!file.size||file.size>8388608)return fail()
        const player=el('audio')
        player.controls=true
        player.src=url=URL.createObjectURL(file)
        const deliver=button(t('Send voice message','Sprachnachricht senden'),()=>{
          deliver.disabled=true
          close()
          send(file)
        },'primary')
        sheet(voice,player,deliver,discard)
      }
      const stop=()=>{if(recorder.state==='recording')recorder.stop()}
      recorder.start()
      timer=setTimeout(stop,120000)
      sheet(t('Recording · 2 min max','Aufnahme · max. 2 Min.'),button(t('Stop','Stopp'),stop,'primary'),discard)
    }catch{if(active)fail()}
  }
  sheet(t('Attach','Anhängen'),
    button(t('Photo or file','Foto oder Datei'),()=>choose(false)),
    button(t('Take photo','Foto aufnehmen'),()=>choose(true)),
    button(voice,record),
    el('small',t('Up to 8 MiB','Bis zu 8 MiB')))
}
