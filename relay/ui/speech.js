// Speech to text by the browser itself, on this device or not at all. There is no
// other way out of here: without `processLocally` a browser may send the audio to
// its maker. A missing language is not downloaded either, because that asks someone.
const Recognizer=()=>globalThis.SpeechRecognition||globalThis.webkitSpeechRecognition
const local=async lang=>{
  const S=Recognizer()
  try{return !!S?.available&&'processLocally' in S.prototype&&await S.available({langs:[lang],processLocally:true})==='available'}catch{return false}
}
// The reader's own languages that are installed here.
export async function canWriteOut(){
  const out=[]
  for(const lang of [...new Set(navigator.languages||[navigator.language])].slice(0,6))if(out.length<3&&await local(lang))out.push(lang)
  return out
}
export async function writeOut(blob,lang,signal){
  if(!await local(lang))throw Error('local')
  const S=Recognizer(),listener=new S,context=new AudioContext
  listener.processLocally=true
  if(listener.processLocally!==true)throw Error('local')
  listener.lang=lang
  listener.continuous=true
  listener.interimResults=false
  try{
    const sound=await context.decodeAudioData(await blob.arrayBuffer())
    if(signal.aborted)return ''
    const source=context.createBufferSource(),out=context.createMediaStreamDestination()
    source.buffer=sound
    // Not connected to the speakers. It takes as long as the message lasts.
    source.connect(out)
    await context.resume()
    return await new Promise((resolve,reject)=>{
      const words=[]
      let over=false
      signal.addEventListener('abort',()=>{listener.abort();resolve('')},{once:true})
      listener.onresult=e=>{for(let i=e.resultIndex;i<e.results.length;i++)if(e.results[i].isFinal)words.push(e.results[i][0].transcript.trim())}
      listener.onerror=e=>{if(e.error!=='no-speech')reject(Error(e.error))}
      listener.onend=()=>{
        if(over)return resolve(words.filter(Boolean).join(' '))
        // It ended by itself in a pause. Half a text would look like a whole one.
        reject(Error('ended'))
      }
      source.onended=()=>{over=true;setTimeout(()=>listener.stop(),400)}
      listener.start(out.stream.getAudioTracks()[0])
      source.start()
    })
  }finally{void context.close().catch(()=>{})}
}
