'use strict'
const el=id=>document.getElementById(id)
let token=''
function make(tag,text){const node=document.createElement(tag);node.textContent=text;return node}
async function call(action,data={}){
 el('notice').textContent=''
 try{
 const response=await fetch('/v3/admin',{method:'POST',headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},body:JSON.stringify({action,...data}),redirect:'error',cache:'no-store'})
 if(!response.ok)throw Error(response.status===403?'Check your operator token.':'Request declined. Review these settings.')
 return await response.json()
 }catch(e){el('notice').textContent=e.message;return null}
}
function row(parent,label,id,actions){
 const item=make('div','');item.className='item'
 item.append(make('span',label))
 for(const action of actions){
 const button=make('button',action[0].toUpperCase()+action.slice(1));button.className='quiet'
 button.onclick=async()=>{if(confirm(button.textContent+' this entry?')&&await call(action,{id})){el('result').textContent='';load()}}
 item.append(button)}
 el(parent).append(item)
}
async function load(){
 const data=await call('status');if(!data)return
 const {devices,policy,invitations}=data.registry
 el('panel').hidden=false;el('signin').hidden=true
 el('title').textContent=policy.name
 for(const x of ['devices','methods','invites'])el(x).replaceChildren()
 for(const k of ['name','members','pairs','hours'])el(k).value=policy[k]
 el('review').checked=policy.review
 for(const m of data.options){
 const l=make('label',''),c=document.createElement('input')
 c.type='checkbox';c.checked=policy.methods?.includes(m)||false;c.value=m
 l.append(c,' '+m);el('methods').append(l)}
 el('usage').textContent=Object.values(devices).filter(m=>m.state==='active').length+' active · '+data.slots+' mailboxes'
 for(const [id,m] of Object.entries(devices)){
 row('devices',[m.name,m.state,m.via,m.subject,id].filter(Boolean).join(' · '),id,m.state==='pending'?['approve','revoke']:m.state==='active'?['revoke']:[])}
 for(const [id,i] of Object.entries(invitations))row('invites',(i.email||i.target||id.slice(0,10))+' · expires '+new Date(i.until*1000).toLocaleString(),id,['cancel'])
}
el('signin').onsubmit=e=>{e.preventDefault();token=el('secret').value;el('secret').value='';load()}
el('lock').onclick=()=>location.reload()
el('refresh').onclick=load
el('invite').onsubmit=async e=>{e.preventDefault();const data=await call('invite',{email:el('email').value});if(data){el('result').textContent=data.ticket;load()}}
el('settings').onsubmit=async e=>{e.preventDefault()
 const methods=Array.from(el('methods').querySelectorAll('input:checked'),v=>v.value)
 const policy={methods,name:el('name').value,review:el('review').checked}
 for(const k of ['members','pairs','hours'])policy[k]=Number(el(k).value)
 if(await call('policy',{policy})){await load();el('notice').textContent='Changes saved.'}
}
