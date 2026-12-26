// Voice messages: recording for review, one player for the whole inbox, and what
// is kept of them on this device. Nothing here is sent or fetched by itself.
import {limit,speeds,bars,peaks,validWave,clock} from './voice-rules.js'

async function decode(blob){
  // A small rate is enough to see and to recognize speech, and keeps memory low.
  const context=new OfflineAudioContext(1,1,16000)
  const sound=await context.decodeAudioData(await blob.arrayBuffer())
  return {sound,seconds:sound.duration,wave:peaks(sound.getChannelData(0))}
}

// Speech to text by the browser itself, on this device or not at all. There is no
// other way out of here: without `processLocally` a browser may send the audio to
// its maker. A missing language is not downloaded either, because that asks someone.
const Recognizer=()=>globalThis.SpeechRecognition||globalThis.webkitSpeechRecognition
// A browser that doesn't know `start(track)` ignores the track and opens the microphone.
// One that does refuses anything else first. Asked in a page that is gone, where
// nothing can be recorded either way.
let handsOver
function takesTrack(){
  if(handsOver===undefined){
    handsOver=false
    const gone=document.createElement('iframe')
    gone.hidden=true
    document.body.append(gone)
    try{
      const S=gone.contentWindow.SpeechRecognition||gone.contentWindow.webkitSpeechRecognition,probe=S&&new S
      gone.remove()
      try{probe?.start({})}catch(e){handsOver=e.name==='TypeError'}
    }catch{ /* Nothing to ask. */ }finally{gone.remove()}
  }
  return handsOver
}
const local=async lang=>{
  const S=Recognizer()
  try{return !!S?.available&&'processLocally' in S.prototype&&takesTrack()&&await S.available({langs:[lang],processLocally:true})==='available'}catch{return false}
}
// The reader's own languages that are installed here.
async function canWriteOut(){
  const out=[]
  for(const lang of [...new Set(navigator.languages||[navigator.language])].slice(0,6))if(out.length<3&&await local(lang))out.push(lang)
  return out
}
// Ends with the signal, however long the work itself takes.
const orAbort=(signal,work)=>new Promise((resolve,reject)=>{
  const stop=()=>reject(signal.reason)
  if(signal.aborted)return stop()
  signal.addEventListener('abort',stop,{once:true})
  Promise.resolve(work).then(resolve,reject).finally(()=>signal.removeEventListener('abort',stop))
})
async function writeOut(load,lang,signal){
  const step=work=>orAbort(signal,work)
  const blob=await step(load())
  if(!await step(local(lang)))throw Error('local')
  const data=await step(blob.arrayBuffer()),context=new AudioContext
  let listener,source,out,late
  try{
    const sound=await step(context.decodeAudioData(data))
    source=context.createBufferSource()
    out=context.createMediaStreamDestination()
    source.buffer=sound
    // Not connected to the speakers. It takes as long as the message lasts.
    source.connect(out)
    await step(context.resume())
    signal.throwIfAborted()
    listener=new (Recognizer())
    listener.processLocally=true
    if(listener.processLocally!==true)throw Error('local')
    listener.lang=lang
    listener.continuous=true
    listener.interimResults=false
    return await step(new Promise((resolve,reject)=>{
      const words=[]
      let over=false
      listener.onresult=e=>{for(let i=e.resultIndex;i<e.results.length;i++)if(e.results[i].isFinal)words.push(e.results[i][0].transcript.trim())}
      listener.onerror=e=>{if(e.error!=='no-speech')reject(Error(e.error))}
      listener.onend=()=>{
        if(over)return resolve(words.filter(Boolean).join(' '))
        // It ended by itself in a pause. Half a text would look like a whole one.
        reject(Error('ended'))
      }
      source.onended=()=>{over=true;late=setTimeout(()=>{listener.stop();late=setTimeout(()=>reject(Error('silent')),15000)},400)}
      listener.start(out.stream.getAudioTracks()[0])
      source.start()
    }))
  }finally{
    clearTimeout(late)
    // Whatever ended it, nothing goes on listening or playing.
    if(listener){
      listener.onresult=listener.onerror=listener.onend=null
      try{listener.abort()}catch{ /* It had ended. */ }
    }
    if(source){source.onended=null;try{source.stop()}catch{ /* It never began. */ }}
    out?.stream.getTracks().forEach(track=>track.stop())
    void context.close().catch(()=>{})
  }
}

export function voice(ui){
  const {t,el,button,glyph,notice}=ui
  const supported=!!globalThis.MediaRecorder&&!!navigator.mediaDevices?.getUserMedia
  // One recording at a time. Finished ones wait in memory, each at its own chat and topic.
  // One that has just ended is still being read, and nothing else is recorded there meanwhile.
  const drafts=new Map,ending=new Map,place=(c,k)=>(c.group?'g/':'p/')+c.id+'/'+k
  let take=null,speed=1
  // A sender chooses the ID of a message, so it says nothing outside its own chat.
  const key=(c,l)=>(c.group?'g/':'p/')+c.id+'/'+l.id
  const icon=(name,label)=>{const b=el('button','','icon round');b.type='button';b.append(glyph(name));b.setAttribute('aria-label',label);return b}

  // Drawn anew with every message, so it only shows what `sound` knows.
  function wave(label,seek){
    const box=el('span','','wave'),strip=el('span','','bars'),range=el('input'),time=el('small','','time')
    strip.setAttribute('aria-hidden','true')
    for(let i=0;i<bars;i++)strip.append(el('i'))
    range.type='range';range.min=0;range.step=.1;range.setAttribute('aria-label',label)
    range.oninput=()=>seek(Number(range.value))
    box.append(strip,range)
    return {box,time,draw(digits){
      const known=validWave(digits)?digits:'2'.repeat(bars)
      ;[...strip.children].forEach((bar,i)=>{bar.style.height=12+parseInt(known[i],16)*88/15+'%'})
    },paint(at,length,loaded){
      // Without its sound there is nothing to move in, and a position set here would be lost.
      range.max=length||1;range.value=at;range.disabled=!loaded
      const text=length?clock(at)+' / '+clock(length):''
      range.setAttribute('aria-valuetext',text)
      time.textContent=text
      const done=length?at/length*bars:0
      ;[...strip.children].forEach((bar,i)=>bar.classList.toggle('played',i<done))
    }}
  }

  // Playing. One sound for the inbox, whatever is drawn again meanwhile.
  let sound=null
  const audio=new Audio
  const paint=()=>{
    if(!sound)return
    for(const view of views)if(view.id===sound.id)view.paint()
  }
  // What a chat drew before is let go after each redraw, also while nothing plays.
  const views=new Set
  let tidying=false
  function tidy(){
    if(tidying)return
    tidying=true
    // By then everything that was just drawn is in its place.
    queueMicrotask(()=>{
      tidying=false
      for(const view of views)if(!view.node.isConnected)views.delete(view)
    })
  }
  audio.addEventListener('timeupdate',paint)
  for(const kind of ['play','pause','ended'])audio.addEventListener(kind,()=>{if(kind==='ended')audio.currentTime=0;paint()})
  function stop(id){
    if(!sound||id&&sound.id!==id)return
    const old=sound
    audio.pause()
    audio.removeAttribute('src')
    sound=null
    if(old.url)URL.revokeObjectURL(old.url)
    for(const view of views)if(view.id===old.id&&view.node.isConnected)view.paint()
  }
  // `load` answers a blob. Only the newest press counts when it arrives.
  async function play(id,load,about){
    if(sound?.id===id&&sound.url){
      if(audio.paused)await audio.play().catch(()=>{});else audio.pause()
      return
    }
    stop()
    const mine=sound={id,url:'',loading:true,seconds:about.seconds||0}
    paint()
    try{
      const blob=await load()
      const known=about.seconds&&validWave(about.wave)?null:await decode(blob)
      if(sound!==mine)return
      mine.known=known||{wave:about.wave,seconds:about.seconds}
      if(known){
        // Everything that shows this message learns it now, whatever is stored later.
        mine.seconds=known.seconds
        for(const view of views)if(view.id===id)view.learn(known)
        about.learned?.(known)
      }
      mine.loading=false
      mine.url=URL.createObjectURL(blob)
      audio.src=mine.url
      audio.playbackRate=speed
      audio.preservesPitch=true
      await audio.play().catch(()=>{})
      paint()
    }catch(e){
      if(sound!==mine)return
      stop()
      notice(e?.message==='404'||e?.message==='410'?t('The service no longer has this voice message.','Der Dienst hat diese Sprachnachricht nicht mehr.'):e?.message==='429'?ui.limited:t('This voice message can’t be played.','Diese Sprachnachricht lässt sich nicht abspielen.'))
    }
  }
  function controls(id,about,load){
    const node=el('span','','voice'),toggle=icon('play',''),pace=el('button','','pace')
    pace.type='button'
    // Drawn again before it was stored.
    if(sound?.id===id&&sound.known)Object.assign(about,sound.known)
    const line=wave(t('Position in the voice message','Stelle in der Sprachnachricht'),at=>{if(sound?.id===id&&sound.url)audio.currentTime=at})
    toggle.onclick=()=>void play(id,load,about)
    pace.onclick=()=>{
      speed=speeds[(speeds.indexOf(speed)+1)%speeds.length]
      audio.playbackRate=speed
      for(const view of views)if(view.node.isConnected)view.paint()
    }
    const view={id,node,learn({wave,seconds}){
      Object.assign(about,{wave,seconds})
      line.draw(wave)
    },paint(){
      const here=sound?.id===id,playing=here&&!!sound.url&&!audio.paused
      toggle.replaceChildren(glyph(playing?'pause':'play'))
      toggle.setAttribute('aria-label',playing?t('Pause','Pause'):t('Play voice message','Sprachnachricht abspielen'))
      toggle.toggleAttribute('aria-busy',!!(here&&sound.loading))
      pace.textContent=String(speed).replace('.',t('.',','))+'×'
      pace.setAttribute('aria-label',t('Speed ','Tempo ')+pace.textContent)
      line.paint(here&&sound.url?audio.currentTime:0,here?sound.seconds:about.seconds||0,here&&!!sound.url)
    }}
    node.append(toggle,line.box,line.time,pace)
    views.add(view)
    line.draw(about.wave)
    view.paint()
    tidy()
    return node
  }

  // Recording. The microphone stops as soon as its reader leaves this place.
  function finish(keep){
    const now=take
    if(!now)return
    take=null
    clearInterval(now.timer)
    if(now.recorder){
      if(keep)ending.set(now.place,now)
      if(now.recorder.state!=='inactive')now.recorder.stop()
    }else now.close?.()
    ui.redraw()
  }
  async function record(c,k){
    const here=place(c,k)
    // Nothing replaces a recording that waits here.
    if(take?.place===here||ending.has(here)||drafts.has(here))return
    finish(true)
    stop()
    const mine=take={place:here,state:'waiting',level:0,chunks:[]},live=()=>take===mine
    ui.redraw()
    let stream
    try{
      stream=await navigator.mediaDevices.getUserMedia({audio:{echoCancellation:true,noiseSuppression:true}})
      const tracks=stream.getTracks(),context=new AudioContext
      mine.close=()=>{tracks.forEach(track=>track.stop());void context.close().catch(()=>{})}
      // Permission can come long after its question was left.
      if(!live()||document.hidden){mine.close();if(live())take=null;ui.redraw();return}
      const type=['audio/mp4','audio/webm;codecs=opus','audio/ogg;codecs=opus'].find(s=>MediaRecorder.isTypeSupported(s))
      if(!type)throw Error('type')
      const recorder=mine.recorder=new MediaRecorder(stream,{mimeType:type,audioBitsPerSecond:64000})
      const meter=context.createAnalyser(),samples=new Float32Array(meter.fftSize)
      context.createMediaStreamSource(stream).connect(meter)
      recorder.ondataavailable=e=>{if(e.data.size)mine.chunks.push(e.data)}
      recorder.onerror=()=>{if(live())finish(true)}
      recorder.onstop=async()=>{
        mine.close()
        // The browser ended it by itself.
        if(live())finish(true)
        if(ending.get(mine.place)!==mine)return ui.redraw()
        const mime=type.split(';')[0],file=new File(mine.chunks,'Voice.'+(mime==='audio/mp4'?'m4a':mime.split('/')[1]),{type:mime})
        let known
        try{known=file.size&&file.size<=8388608&&await decode(file)}catch{}
        // Discarded while it was read.
        if(ending.get(mine.place)!==mine)return
        ending.delete(mine.place)
        if(!known||known.seconds<.3)notice(t('Nothing was recorded.','Es wurde nichts aufgenommen.'))
        else drafts.set(mine.place,{file,id:crypto.randomUUID(),wave:known.wave,seconds:known.seconds})
        ui.redraw()
        ui.focus()
      }
      // Another app or the system can take the microphone away.
      for(const track of tracks)track.onended=()=>{if(live())finish(true)}
      recorder.start(1000)
      mine.state='recording'
      mine.started=performance.now()
      mine.timer=setInterval(()=>{
        meter.getFloatTimeDomainData(samples)
        mine.level=Math.min(1,Math.sqrt(samples.reduce((n,v)=>n+v*v,0)/samples.length)*4)
        mine.show?.()
        if(performance.now()-mine.started>=limit)finish(true)
      },100)
      ui.redraw()
      ui.focus()
    }catch{
      stream?.getTracks().forEach(track=>track.stop())
      mine.close?.()
      if(!live())return
      clearInterval(mine.timer)
      take=null
      ui.redraw()
      notice(t('Recording unavailable. Check your microphone permission.','Aufnahme nicht möglich. Prüfe den Mikrofonzugriff.'))
    }
  }
  // Takes the place of the composer while there is something to say. Null otherwise.
  function panel(c,k){
    const here=c?place(c,k):''
    if(take&&take.place!==here)finish(true)
    if(!c)return null
    const row=el('div','','recording')
    if(take){
      const mine=take
      const drop=button(t('Discard','Verwerfen'),()=>finish(false))
      if(mine.state==='waiting'){
        const p=el('p',t('Waiting for microphone…','Warte auf Mikrofon …'));p.setAttribute('role','status')
        row.append(drop,p)
        return row
      }
      const dot=el('span','','dot'),time=el('span','','time'),trail=el('span','','bars live'),status=el('span',t('Recording','Aufnahme läuft'),'sr')
      status.setAttribute('role','status');trail.setAttribute('aria-hidden','true');dot.setAttribute('aria-hidden','true')
      mine.trail??=Array(bars).fill(0)
      for(let i=0;i<bars;i++)trail.append(el('i'))
      mine.show=()=>{
        mine.trail.push(mine.level);mine.trail.shift()
        ;[...trail.children].forEach((bar,i)=>{bar.style.height=8+mine.trail[i]*92+'%'})
        time.textContent=clock((performance.now()-mine.started)/1000)+' / '+clock(limit/1000)
      }
      mine.show()
      const end=button(t('Stop','Stopp'),()=>finish(true),'primary')
      row.append(drop,dot,status,trail,time,end)
      return row
    }
    if(ending.has(here)){
      const p=el('p',t('Preparing the recording…','Aufnahme wird vorbereitet …'));p.setAttribute('role','status')
      row.append(button(t('Discard','Verwerfen'),()=>{ending.delete(here);ui.redraw();ui.focus()}),p)
      return row
    }
    const draft=drafts.get(here)
    if(!draft)return null
    const drop=button(t('Discard','Verwerfen'),()=>{stop(draft.id);drafts.delete(here);ui.redraw();ui.focus()})
    const send=button(t('Send','Senden'),async()=>{
      // This row is drawn anew meanwhile, so the recording itself remembers it.
      if(draft.sending)return
      draft.sending=true
      send.disabled=drop.disabled=true
      stop(draft.id)
      // True only if it is stored for sending. Otherwise nothing of it is, and it stays here.
      const sent=await ui.send(c,k,draft)
      draft.sending=false
      if(sent&&drafts.get(here)===draft)drafts.delete(here)
      ui.redraw()
    },'primary')
    send.disabled=drop.disabled=!!draft.sending
    row.append(drop,controls(draft.id,draft,async()=>draft.file),send)
    return row
  }
  document.addEventListener('visibilitychange',()=>{if(document.hidden&&take)finish(true)})
  window.addEventListener('pagehide',()=>{
    finish(false)
    ending.clear()
    stop()
    for(const job of writing.values())job.abort()
  })

  // A voice message in the history.
  let languages=[]
  const writing=new Map
  void canWriteOut().then(list=>{languages=list;if(list.length)ui.redraw()})
  const languageName=code=>{try{return new Intl.DisplayNames([navigator.language],{type:'language'}).of(code)}catch{return code}}
  function block(c,l){
    const node=el('div','','voiceLine'),fetch=()=>ui.load(l)
    const about={wave:l.wave,seconds:l.seconds,learned:known=>void ui.keep(()=>{
      const old={wave:l.wave,seconds:l.seconds}
      if(!l.file)return false
      Object.assign(l,{wave:known.wave,seconds:known.seconds})
      return ()=>Object.assign(l,old)
    }).catch(()=>{})}
    node.append(controls(key(c,l),about,fetch))
    if(l.words){const p=el('p',l.words,'words');p.setAttribute('aria-label',t('Written out on this device: ','Auf diesem Gerät verschriftlicht: ')+l.words);node.append(p)}
    const job=writing.get(key(c,l))
    if(job){
      const p=el('p',t('Writing out on this device…','Wird auf diesem Gerät verschriftlicht …'));p.setAttribute('role','status')
      node.append(p,button(t('Cancel','Abbrechen'),()=>job.abort()))
    }else if(!l.words&&languages.length)for(const lang of languages)
      node.append(button(t('Write out on this device','Auf diesem Gerät verschriftlichen')+(languages.length>1?' · '+languageName(lang):''),()=>void transcribe(c,l,lang),'quietButton'))
    return node
  }
  async function transcribe(c,l,lang){
    if(writing.size)return notice(t('Another voice message is being written out.','Eine andere Sprachnachricht wird gerade verschriftlicht.'))
    const job=new AbortController,mine=l.file,id=key(c,l)
    writing.set(id,job)
    stop()
    ui.redraw()
    try{
      const words=await writeOut(()=>ui.load(l),lang,job.signal)
      // It may have been recalled, deleted or cleaned while someone listened.
      if(job.signal.aborted)return
      if(!words)return notice(t('No words were recognized.','Es wurden keine Wörter erkannt.'))
      await ui.keep(()=>{
        if(l.recalled||l.file!==mine||!ui.has(l))return false
        l.words=words.slice(0,12000)
        return ()=>{delete l.words}
      })
    }catch{
      if(!job.signal.aborted)notice(t('This voice message couldn’t be written out on this device.','Diese Sprachnachricht ließ sich auf diesem Gerät nicht verschriftlichen.'))
    }finally{if(writing.get(id)===job)writing.delete(id);ui.redraw()}
  }
  // Something was recalled, deleted or left. Its sound goes with it.
  const only=ids=>{
    tidy()
    if(sound&&!ids.has(sound.id)&&![...drafts.values()].some(d=>d.id===sound.id))stop()
    for(const [id,job] of writing)if(!ids.has(id))job.abort()
  }
  return {supported,record,panel,block,stop,only,key,get canWrite(){return languages.length>0}}
}
