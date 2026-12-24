// Load before modules, fonts or network calls. An invitation arrives only in
// the fragment. Take it out of the address bar and this tab's history at once,
// hold it in memory and hand it over a single time. Opening a link never
// contacts the relay about the invitation. The reader decides that later.
(()=>{
  const raw=location.hash.slice(1)
  let value='',path=location.pathname
  try{path=decodeURIComponent(path)}catch{}
  const page=path.endsWith('/connect')
  if(page||/^[A-HJ-NP-Z2-9]{12,20}$/.test(raw)){
    // Always scrub. Only the exact link counts, as in every other client. An
    // empty query leaves no trace in location.search.
    const exact=path===location.pathname&&!location.href.split('#')[0].includes('?')
    history.replaceState(null,'',page?'./':location.pathname)
    value=!raw||exact&&raw.length<=64?raw:'invalid'
  }
  window.takeInvitation=()=>{
    const once=value
    value=''
    return once
  }
})()
