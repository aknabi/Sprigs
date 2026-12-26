export function attachmentMenu({t,el,sheet,button,choose}){
  sheet(t('Attach','Anhängen'),
    button(t('Photo or file','Foto oder Datei'),()=>choose(false)),
    button(t('Take photo','Foto aufnehmen'),()=>choose(true)),
    el('small',t('Up to 8 MiB','Bis zu 8 MiB')))
}
