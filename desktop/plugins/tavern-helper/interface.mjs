export function installInterface(host,api) {
  const frameIndex = () => host.current.rows.findIndex(r=>r.id===host.script.messageId);
  api.getIframeName=()=>host.script.messageId?'TH-message--'+api.getCurrentMessageId()+'--0':'TH-script--'+host.script.name+'--'+api.getScriptId();
  api.getMessageId=name=>{
    const match=/^TH-message--(\d+)--\d+$/.exec(name);
    if(!match) throw Error('需要楼层界面名称');
    return Number(match[1]);
  };
  api.getCurrentCharacterName=()=>host.current.name;
  api.getCurrentCharacterId=()=>host.current.room.slice(0,host.current.room.lastIndexOf(':'));
  api.getCharData=name=>['current',host.current.name].includes(name)?{
    name:host.current.name,description:host.current.persona??'',data:{name:host.current.name,description:host.current.persona??''}
  }:null;
  api.updateScriptButtonsWith=fn=>{
    const commit=b=>{api.replaceScriptButtons(b);return b};
    const result=fn(api.getScriptButtons());
    return result?.then?result.then(commit):commit(result);
  };
  api.getCurrentMessageId=()=>{
    const index=frameIndex();
    if(index<0)throw Error('此接口需要在消息楼层界面中使用');
    return index;
  };
  let markdown;
  api.formatAsDisplayedMessage=(text,{message_id='last'}={})=>{
    const rows=host.current.rows;
    const index=message_id==='last'?rows.length-1:message_id==='last_char'?rows.findLastIndex(r=>!r.mine):
      message_id==='last_user'?rows.findLastIndex(r=>r.mine):message_id;
    if(!Number.isInteger(index)||!rows[index])throw Error('指定的楼层不存在');
    const source=rows[index].mine?'user_input':'ai_output',depth=rows.length-1-index;
    const expanded=api.substituteMacros(text),body=api.formatAsTavernRegexedString?.(expanded,source,'display',{depth})??expanded;
    markdown??=new showdown.Converter({simpleLineBreaks:true,tables:true,strikethrough:true,ghCodeBlocks:true,noHeaderId:true});
    const template=document.createElement('template');
    template.innerHTML=markdown.makeHtml(body);
    // Only return formatting and ordinary links. Interactive HTML has its own script panel.
    const tags=new Set('p br strong b em i u del s blockquote code pre ol ul li table thead tbody tr th td hr h1 h2 h3 h4 h5 h6 a img'.split(' '));
    for(const el of template.content.querySelectorAll('*')){
      const tag=el.localName;
      if(!tags.has(tag)){
        if(['script','style','iframe','object','template','svg','math'].includes(tag))el.remove();
        else el.replaceWith(...el.childNodes);
        continue;
      }
      const url=tag==='a'?'href':tag==='img'?'src':null;
      for(const attr of [...el.attributes]){
        if(tag==='img'&&attr.name==='alt')continue;
        if(attr.name===url&&/^(?:https?:\/\/|#)/i.test(attr.value))continue;
        el.removeAttribute(attr.name);
      }
    }
    return template.innerHTML;
  };
  api.openMessageView=async()=>{
    const row=host.current.rows[api.getCurrentMessageId()];
    const display=api.formatAsTavernRegexedString?.(row.text,row.mine?'user_input':'ai_output','display',{depth:host.current.rows.length-1-api.getCurrentMessageId()})??row.text;
    const blocks=[...display.matchAll(/^\s*```(?:html|htm)[ \t]*\r?\n([\s\S]*?)^\s*```[ \t]*$/gim)];
    const source=blocks.length?blocks.map(m=>m[1]).join('\n'):display;
    await api.eventEmit('message_iframe_render_started',api.getIframeName());
    const doc=new DOMParser().parseFromString(source,'text/html');
    const scripts=[...doc.querySelectorAll('script')];
    scripts.forEach(node=>node.remove());
    for(const style of doc.head.querySelectorAll('style,link[rel="stylesheet"]'))document.head.append(document.importNode(style,true));
    const main=document.querySelector('main');
    main.replaceChildren(...[...doc.body.childNodes].map(node=>document.importNode(node,true)));
    for(const key of ['style','class','dir','lang'])if(doc.body.hasAttribute(key))document.body.setAttribute(key,doc.body.getAttribute(key));
    for(const source of scripts){
      const type=source.type.trim().toLowerCase();
      if(type&&!['module','text/javascript','application/javascript','importmap'].includes(type))continue;
      const el=document.createElement('script');
      for(const attr of source.attributes)el.setAttribute(attr.name,attr.value);
      if(source.hasAttribute('src')&&!/^https:\/\//i.test(source.getAttribute('src')))throw Error('外部脚本需要完整的 HTTPS 地址');
      el.async=false;
      if(type==='module'&&!source.hasAttribute('src')){
        const code=globalThis[Symbol.for('kivotos.tavern.modules')].link(source.textContent);
        const url=URL.createObjectURL(new Blob([code],{type:'text/javascript'}));
        try{await import(url)}finally{URL.revokeObjectURL(url)}
        continue;
      }
      const done=source.src?new Promise((resolve,reject)=>{
        el.onload=resolve;el.onerror=()=>reject(Error('楼层脚本加载失败 '+(source.getAttribute('src')??'')));
      }):null;
      el.text=source.textContent;
      document.head.append(el);
      if(done)await done;
    }
    document.dispatchEvent(new Event('DOMContentLoaded',{bubbles:true}));
    window.dispatchEvent(new Event('load'));
    await api.eventEmit('message_iframe_render_ended',api.getIframeName());
  };

  api.eventOnButton=(name,listener)=>api.eventOn(name.startsWith('button:')?name:api.getButtonEvent(name),listener);
}