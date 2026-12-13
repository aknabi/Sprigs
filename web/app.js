'use strict';
const app = new messaging.Session();
const root = document.querySelector('#root'), dialog = document.querySelector('#sheet');
let profile='personal', actor='you', roomId='', topicId='', language=navigator.language.startsWith('de')?'de':'en';
let state, room, topic, selectedEntry, query='', opened=true;
const iconPaths={
 plus:'M12 5v14M5 12h14', search:'M18 10a8 8 0 1 1-16 0 8 8 0 1 1 16 0m-2 6 6 6',
 back:'m15 5-7 7 7 7',close:'M6 6l12 12M6 18 18 6', send:'M3 11 21 3l-7 18-3-8-8-2Zm8 2L21 3',
 people:'M16 21v-2a6 6 0 0 0-6-6H8a6 6 0 0 0-6 6v2M13 7a4 4 0 1 1-8 0 4 4 0 1 1 8 0m4 6a5 5 0 0 1 5 5v3M17 3a4 4 0 0 1 0 8',
 bell:'M6 9a6 6 0 1 1 12 0c0 5 3 6 3 8H3c0-2 3-3 3-8M10 21h4',
 muted:'M2 2l20 20M6 9c0 5-3 6-3 8h14M9 4a6 6 0 0 1 9 5q0 3 1 5M10 21h4',
 more:'M5 12h.2M12 12h.2M19 12h.2',tick:'m4 12 5 5L20 6',down:'m6 9 6 6 6-6',switch:'M3 8h17l-4-4M21 16H4l4 4',globe:'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M2 12h20M12 2q-9 10 0 20 9-10 0-20'
};
const logo='<svg viewBox="0 0 40 40" aria-hidden="true"><path fill="#006954" d="M3 18A15 15 0 0 1 18 3h18v16a16 16 0 0 1-16 16h-4L4 39l2-11Q3 24 3 18"/><path fill="#aeefd2" d="M13 25C13 13 22 11 29 10c-1 12-6 15-16 15"/><path d="m11 29 11-11" fill="none" stroke="#fff" stroke-width="2.4" stroke-linecap="round"/></svg>';
const icon=k=>'<svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="'+(k==='more'?3.5:1.9)+'" stroke-linejoin="round" stroke-linecap="round"><path d="'+iconPaths[k]+'"/></svg>';
const esc=s=>String(s).replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;');
const t=k=>strings[language][k];
const button=(a,html,v='',cls='option',label='')=>`<button type="button" class="${cls}" data-action="${a}" data-id="${esc(v)}" ${label?'aria-label="'+esc(label)+'" title="'+esc(label)+'"':''}>${html}</button>`;
const count=n=>n?`<span class="count" aria-label="${n} ${t('unread')}">${n}</span>`:'';
const person=id=>state.people.find(p=>p.id===id).name;
const title=tp=>tp.id==='main'?t('main'):tp.title;
const avatar=name=>`<span class="avatar av${name.charCodeAt(0)%5}">${esc(name.split(' ').map(w=>w[0]).slice(0,2).join('').toLocaleUpperCase(language))}</span>`;
const time=()=>new Date().toLocaleTimeString(language,{hour:'2-digit',minute:'2-digit',hour12:false});
const act=(action,value='',other='')=>app.act(profile,actor,action,roomId,topicId,value,other,time(),
 ['send','start','accept','group'].includes(action) ? crypto.randomUUID() : null);
const brief=e=>e.recalled?t('recalled'):e.body;
function refresh(){
 state=app.view(profile,actor);
 room=state.rooms.find(r=>r.id===roomId)||state.rooms[0];
 roomId=room?.id||'';
 topic=room?.topics.find(x=>x.id===topicId)||room?.topics[0];
 topicId=topic?.id||'main';
}
function renderRooms(){
 const rows=state.rooms.filter(r=>r.name.toLocaleLowerCase(language).includes(query.toLocaleLowerCase(language)));
 document.querySelector('.rooms').innerHTML=rows.map(r=>{
   const last=r.topics.flatMap(x=>x.entries).sort((a,b)=>b.order-a.order)[0];
   return button('room',avatar(r.name)+`<span class="flex"><span class="row"><b class="clip">${esc(r.name)}</b><span class="push fine">${esc(last?.stamp||'')}</span></span><span class="row"><span class="desc clip">${r.frozen?t('frozen'):last?esc(brief(last)):t('empty')}</span><span class="push">${count(r.unread)}</span></span></span>`,r.id,'room '+(roomId===r.id?'selected':''));
 }).join('')||`<p class="empty">${query?t('none'):t('noChats')}</p>`;
}
function render(scrollEnd=true) {
 const prev=document.querySelector('.thread')?.scrollTop||0;
 refresh();
 if(!room) opened=false;
 if(room && (opened||innerWidth>740) && !document.hidden) {act('read');refresh()}
 document.documentElement.lang=language;
 document.title=app.brand+' · '+t('preview');
 root.className=opened?'opened':'';
 const incoming=state.invites.filter(r=>r.incoming).length+state.groups.length;
 root.innerHTML=`<aside>
 <div class="brand">${logo}${esc(app.brand)}${button('settings',t('preview'),'','',t('options'))}</div>
 <div class="title"><h1>${t('chats')}</h1>${button('requests',icon('plus'),'','round filled',t('newChat'))}</div>
 <label class="row search">${icon('search')}<input type="search" value="${esc(query)}" placeholder="${t('search')}" aria-label="${t('search')}"></label>
 ${button('requests',icon('people')+t('people')+'<span class="push">'+count(incoming)+'</span>','','requests')}
 <div class="rooms"></div>
 <div class="footer">${button('settings',avatar(person(actor))+`<span class="flex"><b class="clip">${esc(person(actor))}</b><span class="desc">${t(profile)} ${icon('down')}</span></span>`,'','flex',t('options'))}
 ${button('actors',icon('switch'),'','round',t('change'))}${button('language',icon('globe'),'','round',t('changeLang'))}</div></aside>
 <section>${room?threadHTML():`<div class="empty">${t('noChats')}${button('requests',t('people'),'','primary')}</div>`}</section>`;
 renderRooms();
 const scroll=document.querySelector('.thread');
 if(scroll){
   scroll.scrollTop=scrollEnd?scroll.scrollHeight:prev;
   document.querySelector('.tab.active')?.scrollIntoView({block:'nearest',inline:'nearest'});
   const field=document.querySelector('#text');
   if(field){field.value=topic.draft;resize(field)}
 }
}
function threadHTML(){
 return `<div class="head">${button('back',icon('back'),'','round back',t('back'))}${avatar(room.name)}
 <div class="flex"><h2 class="clip">${esc(room.name)}</h2><p class="desc clip">${t(profile)} · ${t('preview')}</p></div>
 ${button('mute',icon(topic.muted?'muted':'bell'),'',topic.muted?'round on':'round',t(topic.muted?'unmute':'mute'))}
 ${button('options',icon('more'),'','round',t('more'))}</div>
 <nav class="tabs" aria-label="${t('topics')}">${room.topics.map(x=>button('topic',`<span class="clip">${esc(title(x))}</span>`+(x.muted?icon('muted'):'')+count(x.unread),x.id,x.id===topicId?'tab active':'tab')).join('')}${room.frozen?'':button('create',icon('plus')+t('newTopic'),'','tab add')}</nav>
 <div class="thread"><div class="conversation"><span class="date">${t('today')}</span>${topic.entries.map(e=>button('entry',(room.members.length>2 && e.from!==actor?'<strong>'+esc(person(e.from))+'</strong>':'')+(e.recalled?'<i>'+t('recalled')+'</i>':esc(e.body))+'<time>'+esc(e.stamp)+'</time>',e.id,'bubble '+(actor===e.from?'mine':''))).join('')||'<p class="empty">'+t('empty')+'</p>'}</div></div>
 <div class="composer">${room.frozen?t('frozen'):`<form class="row compose" id="compose"><textarea id="text" rows="1" autocomplete="off" placeholder="${t('message')} · ${esc(title(topic))}" aria-label="${t('label')}"></textarea><button type="submit" class="round filled" aria-label="${t('send')}">${icon('send')}</button></form>`}</div>`;
}
function show(heading,body){
 dialog.innerHTML=`<div class="row"><h2 class="flex">${esc(heading)}</h2>${button('dismiss',icon('close'),'','round',t('close'))}</div>${body}`;
 if(!dialog.open)dialog.showModal();
}
function requests(){
 const pending=state.invites.map(r=>`<div class="row"><span class="flex">${esc(person(r.peer))}<br><small>${t(r.incoming?'incoming':'pending')}</small></span>${r.incoming?button('accept',t('accept'),r.peer,'primary'):''}${button('close',t(r.incoming?'decline':'cancel'),r.peer,'secondary')}</div>`).join('');
 const available=state.people.filter(p=>p.canRequest).map(p=>button('request',esc(p.name)+'<span class="push">'+t('request')+'</span>',p.id)).join('');
 const groups=state.groups.map(g=>`<div class="row"><span class="flex"><b>${esc(g.name)}</b><br><small>${t('owner')} · ${esc(person(g.owner))}<br>${g.roster.map(id=>esc(person(id))).join(', ')}</small></span>${button('join',t('join'),g.room,'primary')}${button('decline',t('decline'),g.room,'secondary')}</div>`).join('');
 show(t('people'),button('groupForm',icon('plus')+t('createGroup'))+groups+pending+(available?'<p class="heading">'+t('sample')+'</p>'+available:'')+'<p class="desc">'+t('try')+'</p>'+button('actors',icon('switch')+t('change'),'','secondary'));
}
function settings(){
 show(app.brand,`<p class="desc">${t('notice')}</p><p class="heading">${t('inboxes')}</p>`+
 ['personal','work'].map(p=>button('profile',t(p)+(profile===p?icon('tick'):''),p)).join('')+
 button('actors',icon('switch')+t('as')+' '+esc(person(actor)))+button('language',icon('globe')+t('changeLang')));
}
function resize(field){
 field.style.height='auto'; field.style.height=Math.min(100,field.scrollHeight)+'px';
 document.querySelector('#compose button').disabled=!field.value.trim();
}
function dispatch(a,v){
 dialog.close();
 switch(a){
  case 'dismiss':return;
  case 'settings':return settings();
  case 'actors':return show(t('change'),state.people.map(p=>button('actor',avatar(p.name)+esc(p.name)+(p.id===actor?icon('tick'):''),p.id)).join('')+'<p class="desc">'+t('notice')+'</p>');
  case 'profile':profile=v;actor='you';roomId='';topicId='';query='';opened=false;break;
  case 'actor':actor=v;query='';opened=false;break;
  case 'language':language=language==='en'?'de':'en';break;
  case 'room':roomId=v;topicId='main';opened=true;break;
  case 'topic':topicId=v;opened=true;break;
  case 'back':opened=false;break;
  case 'requests':return requests();
  case 'close':case 'request':act(a,v);render(false);return requests();
  case 'groupForm':return show(t('createGroup'),`<form id="group"><label>${t('groupName')}<input name="name" maxlength="64" required></label><p class="warn"></p><button class="primary">${t('createGroup')}</button></form>`);
  case 'choose':return show(t('invite'),'<p class="desc">'+t('groupOnly')+'</p>'+(room.candidates.map(p=>button('invite',esc(person(p)),p)).join('')||t('noCandidates')));
  case 'invite':act('invite',v);render(false);return show(t('invited'),esc(person(v))+' · '+esc(room.name));
  case 'join':act(a,v);roomId=v;topicId='main';opened=true;query='';break;
  case 'decline':act(a,v);render(false);return requests();
  case 'accept':roomId=act(a,v);topicId='main';opened=true;query='';break;
  case 'create':return show(t('newTopic'),`<form id="create"><label>${t('title')}<input name="name" required maxlength="64" autocomplete="off"></label><label>${t('first')}<textarea name="body" required></textarea></label><p class="warn"></p><button class="primary">${t('send')}</button></form>`);
  case 'options':return show(room.name,button('settings',icon('switch')+t('options'))+(room.frozen?'':button('create',icon('plus')+t('newTopic')))+button('requests',icon('people')+t('people'))+ '<p class="heading">'+t('participants')+'</p>'+room.members.map(p=>esc(person(p))+(room.owner===p?' ('+t('owner')+')':'')).join(', ')+(room.owner?'<p class="desc">'+t('groupOnly')+'</p>':'')+(room.owner===actor&&!room.frozen?button('choose',icon('plus')+t('invite')):'')+(!room.frozen&&!room.owner?button('askblock',t('block'),'','option warn'):''));
  case 'askblock':return show(t('block'),'<p>'+t('blocked')+'</p>'+button('block',t('confirm'),room.members.find(p=>p!==actor),'primary'));
  case 'block':act(a,v);break;
  case 'mute':act('mute');return render(false);
  case 'entry':{
   selectedEntry=v;
   const e=topic.entries.find(x=>x.id===v);
   const mine=e.from===actor&&!room.frozen&&!e.recalled;
   return show(t('actions'),'<p class="desc">'+esc(brief(e).slice(0,120))+'</p>'+(mine?button('recall',t('recall')):'')+button('delete',t('delete'),'','option warn')+(mine&&room.topics.length>1?'<p class="heading">'+t('move')+'</p>'+room.topics.filter(x=>x.id!==topicId).map(x=>button('move',esc(title(x)),x.id)).join(''):''));
  }
  case 'delete':case 'recall':return show(t(a),button('commit',t('confirm'),a,'primary')+' '+button('dismiss',t('cancel'),'','secondary'));
  case 'commit':act(v,selectedEntry);break;
  case 'move':act('move',selectedEntry,v);topicId=v;break;
 }
 render();
}
document.addEventListener('click',e=>{
 const b=e.target.closest('button[data-action]');
 if(b)dispatch(b.dataset.action,b.dataset.id);
});
root.addEventListener('input',e=>{
 const field=e.target;
 if(field.type==='search'){query=field.value;renderRooms()}
 if(field.id==='text'){act('draft',field.value);resize(field)}
});
root.addEventListener('keydown',e=>{
 if(e.target.id==='text'&&e.key==='Enter'&&!e.shiftKey&&!e.isComposing){
  e.preventDefault();if(e.target.value.trim())e.target.form.requestSubmit();
 }
});
document.addEventListener('submit',e=>{
 e.preventDefault();
 const f=e.target;
 if(f.id==='group'){
  const name=new FormData(f).get('name').trim();
  if(!name){f.querySelector('.warn').textContent=t('error');return}
  roomId=act('group',name);topicId='main';opened=true;query='';
  dialog.close();render();dispatch('choose');return;
 }
 if(f.id==='create'){
  const d=new FormData(f);
  try{topicId=act('start',d.get('name'),d.get('body'))}catch{f.querySelector('.warn').textContent=t('error');return}
  dialog.close();opened=true;
 }else{
  try{act('send',f.querySelector('textarea').value)}catch{show(t('send'),'<p>'+t('error')+'</p>');return}
 }
 render();
 document.querySelector('#text')?.focus();
});
dialog.addEventListener('click',e=>{if(e.target===dialog)dialog.close()});
refresh();
topicId=room.topics[1].id;
render();
