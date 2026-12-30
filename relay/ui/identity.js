// How a profile looks to its owner: a label, a colour, a symbol or a photo. This
// lives in the device's encrypted profile list and never in the profile itself,
// so no message, name card, export or request can contain it.
import {drawCode} from './qr.js'

export const accents=['orange','rose','plum','blue','teal','olive']
const symbols={
  leaf:'M5 20C5 10 11 4 20 4c0 9-5 15-13 14M5 20c2-6 6-9 10-11',
  home:'M4 11l8-7 8 7v9H4zM10 20v-6h4v6',
  work:'M3 8h18v11H3zM9 8V5h6v3M3 13h18',
  study:'M3 6c4-1 7 0 9 2 2-2 5-3 9-2v12c-4-1-7 0-9 2-2-2-5-3-9-2zM12 8v12',
  heart:'M12 20C5 15 3 12 3 8.5a4.5 4.5 0 0 1 9-1 4.5 4.5 0 0 1 9 1c0 3.5-2 6.5-9 11.5z',
  star:'M12 3l2.7 5.8 6.3.8-4.6 4.3 1.2 6.3L12 17l-5.6 3.2 1.2-6.3L3 9.6l6.3-.8z',
  music:'M9 18V5l11-2v13M9 18a3 2.5 0 1 1-6 0 3 2.5 0 0 1 6 0zM20 16a3 2.5 0 1 1-6 0 3 2.5 0 0 1 6 0z',
  travel:'M3 13l18-9-6 17-4-7z'
}
// What a reader sees as one character. An emoji can be many code units.
const segmenter=globalThis.Intl?.Segmenter&&new Intl.Segmenter
const characters=text=>segmenter?Array.from(segmenter.segment(text),s=>s.segment):Array.from(text)
// The first letter, number or emoji of the first two words that have one. All
// clients read protocol/fixtures/initials.json.
export const initials=name=>name.trim().split(/\s+/).map(s=>characters(s).find(c=>/[\p{L}\p{N}\p{So}]/u.test(c))).filter(Boolean).slice(0,2).join('').toUpperCase()
// At most this many code units, and never half a character.
export function clip(text,limit){
  let out=''
  for(const c of characters(text)){
    if(out.length+c.length>limit)break
    out+=c
  }
  return out
}
export const labelLimit=24,photoLimit=48000
const photo=/^data:image\/jpeg;base64,[A-Za-z0-9+/]+=*$/
// Anything unknown falls back to the plain look. A damaged entry never blocks a profile.
export function cleanLook(raw){
  const label=typeof raw?.label==='string'?clip(raw.label.replace(/\p{Cc}/gu,'').trim(),labelLimit).trim():''
  return {label,accent:accents.includes(raw?.accent)?raw.accent:accents[0],
    symbol:Object.hasOwn(symbols,raw?.symbol||'')?raw.symbol:'',
    photo:typeof raw?.photo==='string'&&raw.photo.length<=photoLimit&&photo.test(raw.photo)?raw.photo:''}
}
// Decorative. The name beside it says the same in words.
export function portrait(name,look,size=''){
  const node=document.createElement('span')
  node.className='avatar portrait'+(size?' '+size:'')
  node.dataset.accent=look.accent
  node.setAttribute('aria-hidden','true')
  if(look.photo){
    const img=document.createElement('img')
    img.src=look.photo;img.alt=''
    node.append(img)
  }else if(look.symbol){
    const ns='http://www.w3.org/2000/svg',svg=document.createElementNS(ns,'svg'),path=document.createElementNS(ns,'path')
    svg.setAttribute('viewBox','0 0 24 24')
    path.setAttribute('d',symbols[look.symbol])
    svg.append(path)
    node.append(svg)
  }else node.textContent=initials(name)||'+'
  return node
}
// Draw the picture again, small and square. That drops its location and other metadata.
export async function shrink(file,{side:size=192,limit=photoLimit,qualities=[.85,.7,.5]}={}){
  const image=await createImageBitmap(file),side=Math.min(image.width,image.height)
  const canvas=document.createElement('canvas')
  canvas.width=canvas.height=size
  const pen=canvas.getContext('2d')
  pen.fillStyle='#fff'
  pen.fillRect(0,0,size,size)
  pen.drawImage(image,(image.width-side)/2,(image.height-side)/2,side,side,0,0,size,size)
  image.close()
  for(const quality of qualities){
    const data=canvas.toDataURL('image/jpeg',quality)
    if(data.length-data.indexOf(',')-1<=limit)return data
  }
  throw Error('size')
}
export function editLook({t,el,button,sheet,name,look,styled=0,save,back}){
  const draft={...look}
  const label=el('input')
  label.value=look.label;label.autocomplete='off'
  const labelRow=el('label',t('Private label','Private Bezeichnung'))
  labelRow.append(label)
  const preview=el('div','','lookPreview'),hint=el('p')
  hint.setAttribute('role','status')
  const names={orange:t('Orange','Orange'),rose:t('Rose','Rosa'),plum:t('Plum','Pflaume'),blue:t('Blue','Blau'),teal:t('Teal','Türkis'),olive:t('Olive','Oliv'),
    '':t('Initials','Initialen'),leaf:t('Leaf','Blatt'),home:t('Home','Haus'),work:t('Briefcase','Aktentasche'),study:t('Book','Buch'),heart:t('Heart','Herz'),star:t('Star','Stern'),music:t('Music','Musik'),travel:t('Paper plane','Papierflieger')}
  const show=()=>preview.replaceChildren(portrait(name,draft,'large'),el('strong',label.value.trim()||name))
  const options=(title,key,values)=>{
    const set=el('fieldset','','looks')
    set.append(el('legend',title))
    for(const value of values){
      const item=el('label'),input=el('input')
      input.type='radio';input.name='look-'+key;input.checked=draft[key]===value
      input.setAttribute('aria-label',names[value])
      input.onchange=()=>{draft[key]=value;show()}
      item.title=names[value]
      item.append(input,portrait(name,{...draft,photo:'',[key]:value}))
      set.append(item)
    }
    return set
  }
  const pick=el('input')
  pick.type='file';pick.accept='image/*';pick.hidden=true
  // Reading a picture takes a moment. Only the last choice counts, whether that
  // is another picture or none, and saving waits for it.
  let turn=0,reading=null
  const remove=button(t('Remove private photo','Privates Foto entfernen'),()=>{turn++;reading=null;hint.textContent='';draft.photo='';remove.hidden=true;show()})
  remove.hidden=!draft.photo
  pick.onchange=()=>{
    const file=pick.files[0],mine=++turn
    pick.value=''
    if(!file)return
    hint.textContent=''
    reading=shrink(file).then(photo=>{
      if(mine===turn){draft.photo=photo;remove.hidden=false;show()}
    },()=>{
      if(mine!==turn)return
      reading=null
      hint.textContent=t('This picture can’t be used. Try another one.','Dieses Bild lässt sich nicht nutzen. Versuche ein anderes.')
      return 'bad'
    })
  }
  const store=button(t('Save','Speichern'),async()=>{
    store.disabled=true
    // Later than what this editor started from, even if the clock went back.
    const at=Math.max(Date.now(),styled+1)
    while(reading){
      const mine=turn,bad=await reading
      if(mine!==turn)continue
      reading=null
      // Stay and say so. Saving the rest would look as if the picture was kept.
      if(bad){store.disabled=false;return}
    }
    await save(chosen(),at)
    // Its reader may have closed this or gone on to something else.
    if(store.isConnected&&store.closest('dialog').open)back()
  },'primary')
  const chosen=()=>cleanLook({...draft,label:label.value})
  label.oninput=e=>{
    if(!e.isComposing&&label.value.length>labelLimit)label.value=clip(label.value,labelLimit)
    show()
  }
  show()
  sheet(t('Edit look','Aussehen bearbeiten'),preview,
    el('p',t('Only on this device. Contacts still see “','Nur auf diesem Gerät. Kontakte sehen weiterhin „')+name+t('” and never this label, colour, symbol or photo.','“ und nie Bezeichnung, Farbe, Symbol oder Foto.')),
    labelRow,options(t('Colour','Farbe'),'accent',accents),options(t('Symbol','Symbol'),'symbol',['',...Object.keys(symbols)]),
    button(t('Choose a private photo','Privates Foto auswählen'),()=>pick.click()),remove,pick,hint,
    store,button(t('Back','Zurück'),back))
}

// One invitation for another person to scan. A modal dialog makes everything
// else inert, and it covers the whole page, so neither the screen nor assistive
// technology shows another profile, a label, a note, a count or a message.
// `valid` is asked again before each change. A late answer cannot revive it.
let presentation=null
export const presenting=()=>!!presentation
export const recheck=()=>presentation?.check()
export function present({t,el,button,name,link,limits,until,valid,closed}){
  stopPresenting()
  const dialog=document.getElementById('present')
  const code=drawCode(link,t('QR code of an invitation from ','QR-Code einer Einladung von ')+name)
  const note=el('p',limits),status=el('p','','ended')
  status.setAttribute('role','status')
  const current={}
  let timer
  const finish=()=>{
    if(presentation!==current)return
    presentation=null
    clearTimeout(timer)
    document.removeEventListener('visibilitychange',current.check)
    dialog.replaceChildren()
    if(dialog.open)dialog.close()
    closed()
  }
  current.check=()=>{
    if(presentation!==current)return
    if(Date.now()<until&&valid())return
    clearTimeout(timer)
    code.remove();note.remove()
    status.textContent=t('This invitation can’t be used anymore.','Diese Einladung ist nicht mehr nutzbar.')
  }
  current.finish=finish
  presentation=current
  const wait=()=>{timer=setTimeout(()=>{current.check();if(presentation===current&&code.isConnected)wait()},Math.min(Math.max(until-Date.now(),0)+50,60000))}
  const heading=el('h2',name)
  heading.id='presentName'
  dialog.setAttribute('aria-labelledby','presentName')
  dialog.replaceChildren(code,heading,note,status,button(t('Done','Fertig'),finish,'primary'))
  dialog.onclose=finish
  dialog.showModal()
  document.addEventListener('visibilitychange',current.check)
  current.check()
  if(code.isConnected)wait()
}
export const stopPresenting=()=>presentation?.finish()
