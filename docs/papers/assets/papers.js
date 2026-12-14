for(const panel of document.querySelectorAll('.visual')){
  const toggle=document.createElement('button')
  toggle.className='zoom'
  toggle.textContent='Enlarge diagram'
  toggle.setAttribute('aria-pressed','false')
  toggle.onclick=()=>{
    const enlarged=panel.classList.toggle('zoomed')
    toggle.setAttribute('aria-pressed',String(enlarged))
    toggle.textContent=enlarged?'Fit diagram to screen':'Enlarge diagram'
    if(!enlarged)panel.scrollLeft=0
  }
  panel.after(toggle)
}
// Standalone estimates, no analytics or network requests.
for(const form of document.querySelectorAll('.calc')){
  form.hidden=false
  const get=id=>document.getElementById(id)
  const output=form.querySelector('output')
  const format=n=>n.toLocaleString('en-US',{maximumFractionDigits:2})
  function refresh(){
    if(!form.checkValidity()||[...form.querySelectorAll('input')].some(i=>!i.value)){
      output.textContent='Enter whole numbers in the permitted range.'
      return
    }
    if(get('users')){
      const reads=get('users').value*get('minutes').value*60*10*30/10
      output.textContent=format(Math.round(reads))+' idle mailbox reads per month with 10 mailboxes and 10-second waits. Wake requests and active use add traffic.'
    }else{
      const bytes=Number(get('bytes').value), sf=Number(get('sf').value)
      const symbol=2**sf/125000
      const time=n=>symbol*(20.25+5*Math.ceil((8*n-4*sf+44)/(4*(sf-(symbol>=.016?2:0)))))
      const count=Math.ceil(bytes/152), last=bytes-(count-1)*152
      output.textContent=format(count)+' frame'+(count===1?'':'s')+' · '+format((count-1)*time(192)+time(last+40))+' s of data airtime per hop, before retries and acknowledgments.'
    }
  }
  form.addEventListener('input',refresh)
  form.addEventListener('submit',e=>e.preventDefault())
  refresh()
}
