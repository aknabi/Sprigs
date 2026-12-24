// Load before modules, fonts or network calls. An invitation arrives only in
// the fragment. Take it out of the address bar and this tab's history at once,
// hold it in memory and hand it over a single time. Opening a link never
// contacts the relay about the invitation. The reader decides that later.
(()=>{
  const raw=location.hash.slice(1)
  let value=''
  if(location.pathname.endsWith('/connect')||/^[A-HJ-NP-Z2-9]{12,20}$/.test(raw)){
    history.replaceState(null,'',location.pathname.replace(/connect$/,'')||'./')
    value=raw.length<=64?raw:'invalid'
  }
  window.takeInvitation=()=>{
    const once=value
    value=''
    return once
  }
})()
