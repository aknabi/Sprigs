'use strict';
const app = new messaging.Session();
const root = document.querySelector('#root'), dialog = document.querySelector('#sheet');
let profile='personal', actor='you', chatId='', branchId='', language=navigator.language.startsWith('de')?'de':'en';
let state, chat, branch, selectedEntry, query='', opened=true;
const compact=matchMedia('(max-width:740px)');
const expanded=new Set();
const iconPaths={
 pencil:'m15 5 4 4M4 20l4-1L21 6l-3-3L5 16z',
 menu:'M3 5h18M3 12h18M3 19h18',
 topic:'M4 4v9a4 4 0 0 0 4 4h11m-5-5 5 5-5 5',
 main:'M20 6a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v14l4-4h11a2 2 0 0 0 2-2z',
 group:'M3 19v-2a5 5 0 0 1 5-5h1a5 5 0 0 1 5 5v2M12 6a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0M16 12a5 5 0 0 1 5 5v2M15 3a3.5 3.5 0 0 1 0 7',
 plus:'M12 5v14M5 12h14', search:'M18 10a8 8 0 1 1-16 0 8 8 0 1 1 16 0m-2 6 6 6',
 close:'M6 6l12 12M6 18 18 6', send:'M12 20V4m-7 7 7-7 7 7',
 people:'M3 20v-1a6 6 0 0 1 6-6h1a6 6 0 0 1 6 6v1M13 6.5a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0M19 6v6m-3-3h6',
 bell:'M6 9a6 6 0 1 1 12 0c0 5 3 6 3 8H3c0-2 3-3 3-8M10 21h4',
 muted:'M2 2l20 20M6 9c0 5-3 6-3 8h14M9 4a6 6 0 0 1 9 5q0 3 1 5M10 21h4',
 more:'M5 12h.2M12 12h.2M19 12h.2',tick:'m4 12 5 5L20 6',down:'m6 9 6 6 6-6',switch:'M3 8h17l-4-4M21 16H4l4 4',globe:'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M2 12h20M12 2q-9 10 0 20 9-10 0-20'
};
const icon=k=>'<svg aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="'+(k==='more'?3.5:k==='send'?2:1.65)+'" stroke-linejoin="round" stroke-linecap="round"><path d="'+iconPaths[k]+'"/></svg>';
const esc=s=>String(s).replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;');
const t=k=>strings[language][k];
const button=(a,html,v='',cls='option',label='')=>`<button type="button" class="${cls}" data-action="${a}" data-id="${esc(v)}" ${label?'aria-label="'+esc(label)+'" title="'+esc(label)+'"':''}>${html}</button>`;
const count=n=>n?`<span class="count" aria-label="${n} ${t('unread')}">${n}</span>`:'';
const person=id=>state.people.find(p=>p.id===id).name;
const title=tp=>tp.id==='main'?t('main'):tp.title;
const draftMark=()=>`<span class="draft" title="${t('draft')}" role="img" aria-label="${t('draft')}">${icon('pencil')}</span>`;
const nameLabel=c=>{
 const target=c.branches.find(b=>b.id===c.preferredBranch);
 if(c.draftBranch)return c.name+' · '+t('resumeDraft')+' · '+title(target);
 if(c.unread)return c.name+' · '+t('latest')+' · '+title(target);
 return c.name+' · '+t('openMain');
};
const unreadShortcut=c=>c.unread?button('unread',count(c.unread),c.id,'unread-jump',
 c.name+' · '+c.unread+' '+t('unread')+' · '+t('latest')):'';
const avatar=(name,group=false)=>group?`<span class="avatar group" aria-hidden="true">${icon('group')}</span>`:`<span class="avatar" aria-hidden="true">${esc(name.split(' ').map(w=>w[0]).slice(0,2).join('').toLocaleUpperCase(language))}</span>`;
const time=()=>new Date().toLocaleTimeString(language,{hour:'2-digit',minute:'2-digit',hour12:false});
const act=(action,value='',other='')=>app.act(profile,actor,action,chatId,branchId,value,other,time(),
 ['send','accept','group'].includes(action) ? crypto.randomUUID() : null);
const brief=e=>e.recalled?t('recalled'):e.body;
function refresh(){
 state=app.view(profile,actor);
 chat=state.chats.find(r=>r.id===chatId)||state.chats[0];
 chatId=chat?.id||'';
 branch=chat?.branches.find(x=>x.id===branchId)||chat?.branches[0];
 branchId=branch?.id||'main';
}
function renderChats(){
 const list=document.querySelector('.chats');
 const filter=query.trim().toLocaleLowerCase(language);
 const matches=value=>value.toLocaleLowerCase(language).includes(filter);
 function chatRow(c){
   const current=chatId===c.id;
   const byName=matches(c.name);
   const branches=byName?c.branches:c.branches.filter(b=>matches(title(b)));
   if(!branches.length)return '';
   const open=expanded.has(c.id)||!!filter;
   const last=c.branches.flatMap(b=>b.entries).sort((a,b)=>b.order-a.order)[0];
   const subtitle=c.frozen?t('frozen'):last?brief(last):t('empty');
   const label=t(open?'collapse':'expand')+' '+c.name;
   const toggle=filter?'':`<button class="toggle" type="button" aria-expanded="${open}" aria-label="${esc(label)}" data-action="toggle" data-id="${esc(c.id)}">${icon('down')}</button>`;
   const row=avatar(c.name,c.owner)+`<span class="flex"><b class="clip">${esc(c.name)}</b>${open?'':'<span class="desc clip">'+esc(subtitle)+'</span>'}</span>`+(c.draftBranch&&!open?draftMark():'');
   const items=branches.map(b=>{
     const active=current&&branchId===b.id;
     return `<button type="button" class="branch${active?' active':''}" data-action="branch" data-chat="${esc(c.id)}" data-id="${esc(b.id)}" ${active?'aria-current="page"':''}>
       ${icon(b.id==='main'?'main':'topic')}<span class="flex clip">${esc(title(b))}</span>${b.draft.trim()?draftMark():''}${b.muted?'<span class="muted" aria-label="'+t('muted')+'">'+icon('muted')+'</span>':''}${count(b.unread)}</button>`;
   }).join('');
   const create=c.frozen||filter?'':button('create',icon('plus')+t('newTopic'),c.id,'branch add');
   return `<div class="tree${current?' selected':''}"><div class="contact">${button('chat',row,c.id,'chat',nameLabel(c))}${unreadShortcut(c)}${toggle}</div>
    ${open?`<div role="group" aria-label="${esc(c.name)} · ${t('branches')}" class="branches">${items}${create}</div>`:''}</div>`;
 }
 function section(group){
   const rows=state.chats.filter(c=>!!c.owner===group).map(chatRow).join('');
   if(filter&&!rows)return '';
   const action=group?'groupForm':'requests';
   const label=t(group?'createGroup':'newChat');
   return `<div class="category"><h2>${t(group?'groups':'contacts')}</h2>${button(action,icon('plus'),'','round',label)}</div>`+
     (rows||button(action,label,'','empty-link'));
 }
 list.innerHTML=section(false)+section(true)||`<p class="empty">${t('none')}</p>`;
}
function selectChat(id,branchKey='main'){
 chatId=id;
 branchId=branchKey;
 query='';
 expanded.clear();
 expanded.add(id);
 opened=true;
}
function render(scrollEnd=true) {
 const prev=document.querySelector('.thread')?.scrollTop||0;
 const sideScroll=document.querySelector('.chats')?.scrollTop||0;
 const previous=chatId;
 refresh();
 if(chatId!==previous){expanded.clear();if(chat)expanded.add(chatId)}
 if(!chat) opened=false;
 const drawer=compact.matches&&!opened;
 if(chat && !drawer && !document.hidden) {act('read');refresh()}
 document.documentElement.lang=language;
 document.title=app.brand+' · '+t('preview');
 root.className=drawer?'drawer':'';
 const incoming=state.invites.filter(r=>r.incoming).length+state.groups.length;
 root.innerHTML=`<aside aria-label="${t('chats')}">
 <div class="brand"><h1 class="clip">${esc(app.brand)}</h1>${button('settings',t('preview'),'','demo',t('options'))}${drawer&&chat?button('resume',icon('close'),'','round',t('close')):''}</div>
 <label class="row search">${icon('search')}<input type="search" value="${esc(query)}" placeholder="${t('search')}" aria-label="${t('search')}" aria-keyshortcuts="Control+k Meta+k"><kbd aria-hidden="true">${/Mac/.test(navigator.platform)?'⌘':'Ctrl '}K</kbd></label>
 ${button('requests',icon('people')+t('people')+'<span class="push">'+count(incoming)+'</span>','','requests',t('people'))}
 <nav aria-label="${t('chats')}" class="chats"></nav>
 <div class="footer">${button('settings',avatar(person(actor))+`<span class="flex"><b class="clip">${esc(person(actor))}</b><span class="desc">${t(profile)} ${icon('down')}</span></span>`,'','flex',t('options'))}
 ${button('actors',icon('switch'),'','round',t('change'))}${button('language',icon('globe'),'','round',t('changeLang'))}</div></aside>
 ${drawer&&chat?'<button type="button" tabindex="-1" aria-hidden="true" class="shade" data-action="resume"></button>':''}
 <section ${drawer?'inert':''}>${chat?threadHTML():`<div class="empty">${t('noChats')}${button('requests',t('people'),'','primary')}</div>`}</section>`;
 renderChats();
 const list=document.querySelector('.chats');
 list.scrollTop=sideScroll;
 if(scrollEnd)list.querySelector('.branch.active')?.scrollIntoView({block:'nearest'});
 const scroll=document.querySelector('.thread');
 if(scroll){
   scroll.scrollTop=scrollEnd?scroll.scrollHeight:prev;
   const field=document.querySelector('#text');
   if(field){field.value=branch.draft;resize(field)}
 }
}
function nameHTML(){
 const name=avatar(chat.name,chat.owner)+'<span class="clip">'+esc(chat.name)+'</span>'+(chat.draftBranch?draftMark():'');
 return button('chat',name,chat.id,'open-chat',nameLabel(chat))+unreadShortcut(chat);
}
function messageBubble(entry){
 const mine=entry.from===actor;
 const author=chat.owner&&!mine?'<strong>'+esc(person(entry.from))+'</strong>':'';
 const body=entry.recalled?'<i>'+t('recalled')+'</i>':esc(entry.body);
 return button('entry',author+body+'<time>'+esc(entry.stamp)+'</time>',entry.id,mine?'bubble mine':'bubble');
}
function composerHTML(){
 if(chat.frozen)return t('frozen');
 return `<form class="row compose" id="compose">
 <textarea id="text" rows="1" autocomplete="off" placeholder="${t('message')} · ${esc(title(branch))}" aria-label="${t('label')}"></textarea>
 <button type="submit" class="round filled" aria-label="${t('send')}">${icon('send')}</button></form>`;
}
function threadHTML(){
 const muteLabel=(branch.muted?'unmute':'mute')+(branchId==='main'?'Main':'');
 const messages=branch.entries.map(messageBubble).join('')||'<p class="empty">'+t('empty')+'</p>';
 return `<div class="head">${button('back',icon('menu'),'','round back',t('back'))}
 <div class="flex identity"><h2>${nameHTML()}</h2><p class="subject clip">${esc(title(branch))}</p></div>
 ${button('mute',icon(branch.muted?'muted':'bell'),'',branch.muted?'round on':'round',t(muteLabel))}
 ${button('options',icon('more'),'','round',t('more'))}</div>
 <div class="thread"><div class="conversation"><span class="date">${t('today')}</span>${messages}</div></div>
 <div class="composer">${composerHTML()}</div>`;
}
function show(heading,body){
 dialog.innerHTML=`<div class="row"><h2 class="flex">${esc(heading)}</h2>${button('dismiss',icon('close'),'','round',t('close'))}</div>${body}`;
 if(!dialog.open)dialog.showModal();
}
function requests(){
 const pending=state.invites.map(r=>`<div class="row"><span class="flex">${esc(person(r.peer))}<br><small>${t(r.incoming?'incoming':'pending')}</small></span>${r.incoming?button('accept',t('accept'),r.peer,'primary'):''}${button('close',t(r.incoming?'decline':'cancel'),r.peer,'secondary')}</div>`).join('');
 const available=state.people.filter(p=>p.canRequest).map(p=>button('request',esc(p.name)+'<span class="push">'+t('request')+'</span>',p.id)).join('');
 const groups=state.groups.map(g=>`<div class="row"><span class="flex"><b>${esc(g.name)}</b><br><small>${t('owner')} · ${esc(person(g.owner))}<br>${g.roster.map(id=>esc(person(id))).join(', ')}</small></span>${button('join',t('join'),g.groupId,'primary')}${button('decline',t('decline'),g.groupId,'secondary')}</div>`).join('');
 show(t('people'),button('groupForm',icon('plus')+t('createGroup'))+groups+pending+(available?'<p class="heading">'+t('sample')+'</p>'+available:'')+'<p class="desc">'+t('try')+'</p>'+button('actors',icon('switch')+t('change'),'','secondary'));
}
function settings(){
 show(app.brand,`<p class="desc">${t('notice')}</p><p class="heading">${t('inboxes')}</p>`+
 ['personal','work'].map(p=>button('profile',t(p)+(profile===p?icon('tick'):''),p)).join('')+
 button('actors',icon('switch')+t('as')+' '+esc(person(actor)))+button('language',icon('globe')+t('changeLang'))+
 '<p><a href="legal/credits.txt" target="_blank" rel="noopener noreferrer">'+(language==='de'?'Lizenzen und Mitwirkende':'Licenses and credits')+'</a></p>');
}
function resize(field){
 field.style.height='auto'; field.style.height=Math.min(100,field.scrollHeight)+'px';
 document.querySelector('#compose button').disabled=!field.value.trim();
}
function openChat(id,unreadOnly){
 refresh();
 const target=state.chats.find(c=>c.id===id);
 if(!target||unreadOnly&&!target.unread)return;
 // Save the destination before render marks the selected timeline read.
 const editing=!unreadOnly&&target.draftBranch;
 const entry=editing?null:target.unreadEntry;
 const alreadyMain=chatId===id&&branchId==='main'&&!root.classList.contains('drawer');
 selectChat(id,unreadOnly?target.unreadBranch:target.preferredBranch);
 render();
 if(entry){
  const bubble=[...document.querySelectorAll('.bubble')].find(el=>el.dataset.id===entry);
  if(bubble){
   bubble.scrollIntoView({block:'center'});
   bubble.focus({preventScroll:true});
   bubble.classList.add('arrival');
   setTimeout(()=>bubble.classList.remove('arrival'),2400);
  }
 }else if(editing||alreadyMain){
  const field=document.querySelector('#text');
  if(field){
   field.focus();
   field.setSelectionRange(field.value.length,field.value.length);
   field.scrollTop=field.scrollHeight;
  }
 }
}
function chatOptions(){
 const members=chat.members.map(p=>esc(person(p))+(chat.owner===p?' ('+t('owner')+')':''));
 const options=[button('settings',icon('switch')+t('options'))];
 if(!chat.frozen)options.push(button('create',icon('plus')+t('newTopic')));
 options.push(button('requests',icon('people')+t('people')),
   '<p class="heading">'+t('participants')+'</p>',members.join(', '));
 if(chat.owner)options.push('<p class="desc">'+t('groupOnly')+'</p>');
 if(!chat.frozen&&chat.owner===actor)options.push(button('choose',icon('plus')+t('invite')));
 if(!chat.frozen&&!chat.owner)options.push(button('askblock',t('block'),'','option warn'));
 show(chat.name,options.join(''));
}
function entryOptions(id){
 const entry=branch.entries.find(e=>e.id===id);
 if(!entry)return;
 selectedEntry=id;
 const editable=entry.from===actor&&!chat.frozen&&!entry.recalled;
 const options=['<p class="desc">'+esc(brief(entry).slice(0,120))+'</p>'];
 if(editable)options.push(button('recall',t('recall')));
 options.push(button('delete',t('delete'),'','option warn'));
 if(editable&&chat.branches.length>1){
   options.push('<p class="heading">'+t('move')+'</p>');
   for(const topic of chat.branches){
     if(topic.id!==branchId)options.push(button('move',esc(title(topic)),topic.id));
   }
 }
 show(t('actions'),options.join(''));
}
function dispatch(a,v,sourceChat){
 dialog.close();
 switch(a){
  case 'dismiss':return;
  case 'settings':return settings();
  case 'actors':return show(t('change'),state.people.map(p=>button('actor',avatar(p.name)+esc(p.name)+(p.id===actor?icon('tick'):''),p.id)).join('')+'<p class="desc">'+t('notice')+'</p>');
  case 'profile':profile=v;actor='you';chatId='';branchId='';query='';expanded.clear();opened=false;break;
  case 'actor':actor=v;query='';expanded.clear();expanded.add(chatId);opened=false;break;
  case 'language':language=language==='en'?'de':'en';break;
  case 'toggle':{
   if(!expanded.delete(v))expanded.add(v);
   renderChats();
   document.querySelectorAll('.toggle').forEach(b=>{if(b.dataset.id===v)b.focus({preventScroll:true})});
   return;
  }
  case 'chat':return openChat(v,false);
  case 'unread':return openChat(v,true);
  case 'branch':selectChat(sourceChat,v);break;
  case 'back':opened=false;expanded.add(chatId);render(false);document.querySelector('.branch.active')?.focus();return;
  case 'resume':opened=true;render(false);document.querySelector('.back')?.focus();return;
  case 'requests':return requests();
  case 'close':case 'request':act(a,v);render(false);return requests();
  case 'groupForm':return show(t('createGroup'),`<form id="group"><label>${t('groupName')}<input name="name" maxlength="64" required></label><p class="warn"></p><button class="primary">${t('createGroup')}</button></form>`);
  case 'choose':return show(t('invite'),'<p class="desc">'+t('groupOnly')+'</p>'+(chat.candidates.map(p=>button('invite',esc(person(p)),p)).join('')||t('noCandidates')));
  case 'invite':act('invite',v);render(false);return show(t('invited'),esc(person(v))+' · '+esc(chat.name));
  case 'join':act(a,v);selectChat(v);break;
  case 'decline':act(a,v);render(false);return requests();
  case 'accept':selectChat(act(a,v));break;
  case 'create':{
   const target=state.chats.find(c=>c.id===(v||chatId));
   if(!target||target.frozen)return;
   return show(t('newTopic'),`<form id="create" data-chat="${esc(target.id)}"><p class="desc">${esc(t(target.owner?'topicGroup':'topicDirect').replace('{name}',()=>target.name))}</p><label>${t('title')}<input name="name" required maxlength="64" autocomplete="off"></label><label>${t('first')}<textarea name="body" required></textarea></label><p class="warn"></p><button class="primary">${t('send')}</button></form>`);
  }
  case 'options':return chatOptions();
  case 'askblock':return show(t('block'),'<p>'+t('blocked')+'</p>'+button('block',t('confirm'),chat.members.find(p=>p!==actor),'primary'));
  case 'block':act(a,v);break;
  case 'mute':act('mute');return render(false);
  case 'entry':return entryOptions(v);
  case 'delete':case 'recall':return show(t(a),button('commit',t('confirm'),a,'primary')+' '+button('dismiss',t('cancel'),'','secondary'));
  case 'commit':act(v,selectedEntry);break;
  case 'move':act('move',selectedEntry,v);selectChat(chatId,v);break;
 }
 render();
}
document.addEventListener('click',e=>{
 const b=e.target.closest('button[data-action]');
 if(b)dispatch(b.dataset.action,b.dataset.id,b.dataset.chat);
});
root.addEventListener('input',e=>{
 const field=e.target;
 if(field.type==='search'){query=field.value;renderChats()}
 if(field.id==='text'){
  const changed=field.value.trim()?chat.draftBranch!==branchId:!!branch.draft.trim();
  act('draft',field.value);
  resize(field);
  // Update navigation only when the draft target changes. Preserve input and IME state.
  if(changed){
   refresh();
   renderChats();
   document.querySelector('.identity h2').innerHTML=nameHTML();
  }
 }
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
  selectChat(act('group',name));
  dialog.close();render();dispatch('choose');return;
 }
 if(f.id==='create'){
  const d=new FormData(f);
  if(d.get('name').trim().toLocaleLowerCase(language)===t('main').toLocaleLowerCase(language)){
   f.querySelector('.warn').textContent=t('alternative');return;
  }
  try{
   const target=f.dataset.chat;
   const id=app.act(profile,actor,'start',target,'main',d.get('name'),d.get('body'),time(),crypto.randomUUID());
   selectChat(target,id);
  }catch{f.querySelector('.warn').textContent=t('error');return}
  dialog.close();
 }else{
  try{act('send',f.querySelector('textarea').value)}catch{show(t('send'),'<p>'+t('error')+'</p>');return}
 }
 render();
 document.querySelector('#text')?.focus();
});
dialog.addEventListener('click',e=>{if(e.target===dialog)dialog.close()});
compact.addEventListener('change',()=>render(false));
document.addEventListener('keydown',e=>{
 if(!dialog.open&&e.key.toLowerCase()==='k'&&(e.ctrlKey||e.metaKey)){
  e.preventDefault();
  if(compact.matches&&opened)dispatch('back');
  document.querySelector('.search input').select();
 }
 if(e.key==='Escape'&&!dialog.open&&root.classList.contains('drawer')&&chat)dispatch('resume');
});
refresh();
selectChat(chat.id,chat.branches[1].id);
render();
