export function installDisplay(host,api,observe){
  const floors=new Map(),selectors=new WeakMap();
  const chat=document.createElement('div');chat.id='chat';chat.hidden=true;document.body.append(chat);
  for(const id of ['extensions_settings','extensions_settings2','extensionsMenu']){const node=document.createElement('div');node.id=id;document.body.append(node)}
  const composer=document.createElement('form');composer.id='send_form';
  const left=document.createElement('div'),right=document.createElement('div');
  left.id='leftSendForm';right.id='rightSendForm';
  const input=document.createElement('textarea');input.id='send_textarea';input.name='text';input.hidden=true;
  const send=document.createElement('button');send.type='submit';send.id='send_but';send.hidden=true;
  right.append(send);composer.append(left,input,right);document.body.append(composer);
  bindComposer(host,composer,input,send);
  exposeParentView(api);
  const sync=(row,value)=>host.request('records',{kind:'display',row:row.id,before:row.text,text:value});
  // Observe the mirror once per panel. Moving wrappers to reflect new floor numbers is not a text edit.
  const actions='button,input[type=button],[role=button],.interactable';
  const tokens=new WeakMap();
  let sequence=0;
  const status=e=>{document.querySelector('output').textContent=String(e)};
  function collectActions(floor){
    const nodes=Array.from(floor.wrapper.querySelectorAll(actions)).filter(el=>!el.parentElement?.closest(actions)).slice(0,32);
    const visible=nodes.filter(el=>!el.closest('[hidden]:not(#chat),[aria-hidden="true"]') &&
      el.style.display!=='none' && el.style.visibility!=='hidden');
    floor.buttons=new Map();
    const buttons=visible.flatMap(el=>{
      const label=(el.getAttribute('aria-label')||el.title||el.textContent||el.value||'').trim().slice(0,120);
      if(!label)return [];
      const id=tokens.get(el)??String(++sequence);
      tokens.set(el,id);floor.buttons.set(id,el);
      return [{id,label,disabled:el.disabled===true||el.getAttribute('aria-disabled')==='true'}];
    });
    const fingerprint=JSON.stringify(buttons);
    if(floor.actions!==fingerprint){
      floor.actions=fingerprint;
      host.request('records',{kind:'display.actions',row:floor.row.id,before:floor.before,buttons}).catch(status);
    }
  }
  if(host.features?.bubbleActions)observe('kivotos:tavern-helper:bubble-action',(row,id)=>{
    const el=floors.get(row)?.buttons?.get(id);
    if(el?.isConnected && !el.disabled && el.getAttribute('aria-disabled')!=='true')el.click();
  });
  let projection=null,expected=[],lastIds=new Set();
  const attached=()=>Array.from(chat.children).map(node=>selectors.get(node)).filter(Boolean);
  const same=(a,b)=>a.length===b.length&&a.every((v,i)=>v===b[i]);
  function publishProjection(ids){
    if(!host.features?.bubbleActions)return;
    const all=host.current.rows;
    projection=ids.length===all.length&&ids.every((id,i)=>all[i]?.id===id)?null:new Set(ids);
    expected=ids;
    host.request('records',{kind:'display.range',ids:projection?[...projection]:null}).catch(status);
  }
  const observer=new MutationObserver(records=>{
    if(records.some(r=>r.target===chat && r.type==='childList')){
      const actual=attached();
      if(!same(actual,expected))publishProjection(actual);
    }
    const edited=new Set();
    for(const {target} of records){
      const el=target.nodeType===1?target:target.parentElement;
      const wrapper=el?.closest('.mes'),floor=floors.get(selectors.get(wrapper));
      if(floor && floor.wrapper===wrapper)edited.add(floor);
    }
    for(const floor of edited){
      let body=floor.node;
      if(host.features?.bubbleActions){
        collectActions(floor);
        if(body.querySelector(actions)){
          body=body.cloneNode(true);
          for(const el of body.querySelectorAll(actions))el.remove();
        }
      }
      const text=body.textContent;
      if(floor.lastText===text)continue;
      floor.lastText=text;
      sync(floor.row,text===floor.before?null:text).catch(status);
    }
  });
  observer.observe(chat,{subtree:true,childList:true,characterData:true,attributes:true,
    attributeFilter:['disabled','hidden','title','aria-label','aria-disabled','aria-hidden','role','style','value','class']});
  function ensureFloor(id){
    const row=host.current.rows[id];if(!row)return;
    const old=floors.get(row.id);if(old?.before===row.text)return old;
    if(old?.buttons?.size)host.request('records',{kind:'display.actions',row:old.row.id,before:old.before,buttons:[]}).catch(()=>{});
    old?.wrapper.remove();
    const wrapper=document.createElement('div'),node=document.createElement('div');
    node.className='mes_text';node.textContent=row.text;
    wrapper.className='mes';wrapper.setAttribute('mesid',String(id));wrapper.setAttribute('ch_name',row.name);wrapper.setAttribute('is_user',String(row.mine));
    const block=document.createElement('div'),name=document.createElement('span'),controls=document.createElement('div');
    block.className='mes_block';name.className='ch_name';name.textContent=row.name;controls.className='mes_buttons';
    block.append(name,controls,node);wrapper.append(block);chat.append(wrapper);
    floors.set(row.id,{node,wrapper,row,before:row.text,lastText:row.text,actions:'[]'});
    selectors.set(node,row.id);selectors.set(wrapper,row.id);return floors.get(row.id);
  }
  api.retrieveDisplayedMessage=id=>jQuery(ensureFloor(id)?.node??[]);
  api.refreshOneMessage=async(id,element)=>{
    const row=host.current.rows[id];if(!row)return;
    const key=element?selectors.get(element[0]):row.id,target=host.current.rows.find(r=>r.id===key);if(!target)return;
    await sync(target,row===target?null:row.text);
    const f=floors.get(target.id);if(f){f.lastText=row.text;f.node.textContent=row.text}
  };
  function reflect(){
    const rows=host.current.rows,from=Math.max(0,rows.length-200);
    if(projection)for(const row of rows)if(!lastIds.has(row.id))projection.add(row.id);
    lastIds=new Set(rows.map(row=>row.id));
    const listed=rows.map((row,index)=>({row,index})).filter(({row,index})=>projection?projection.has(row.id):index>=from);
    const visible=new Set(listed.map(({row})=>row.id));
    for(const [id,f] of floors)if(!visible.has(id)){if(f.buttons?.size)host.request('records',{kind:'display.actions',row:id,before:f.before,buttons:[]}).catch(()=>{});f.wrapper.remove();floors.delete(id)}
    for(const [order,{index:i}] of listed.entries()){
      const f=ensureFloor(i);f.wrapper.setAttribute('mesid',String(i));f.wrapper.classList.toggle('last_mes',i===rows.length-1);f.wrapper.setAttribute('is_system',String(rows[i].hidden===true));f.wrapper.setAttribute('is_user',String(rows[i].mine));
      if(chat.children[order]!==f.wrapper)chat.insertBefore(f.wrapper,chat.children[order]??null);
    }
    const ids=listed.map(({row})=>row.id);
    if(projection&&!same(expected,ids))publishProjection(ids);else expected=ids;
  }
  api[Symbol.for('kivotos.render-one')]=(message,options={})=>{
    const id=options.forceId??host.current.rows.findLastIndex(r=>r.text===message.mes && r.mine===!!message.is_user);
    if(!Number.isSafeInteger(id)||!host.current.rows[id])throw Error('找不到要显示的楼层');
    const floor=ensureFloor(id);
    const before=options.insertBefore!=null?floors.get(host.current.rows[options.insertBefore]?.id)?.wrapper:
      options.insertAfter!=null?floors.get(host.current.rows[options.insertAfter]?.id)?.wrapper?.nextElementSibling:null;
    floor.wrapper.setAttribute('mesid',String(id));
    if(before?.parentElement===chat)chat.insertBefore(floor.wrapper,before);else chat.append(floor.wrapper);
    return jQuery(floor.wrapper);
  };
  reflect();api.reloadIframe=()=>host.post('reload',true);
  api.rotateChatMessages=async(begin,middle,end)=>{
    if(![begin,middle,end].every(Number.isSafeInteger)||begin<0||middle<begin||end<middle||end>host.current.rows.length)throw Error('楼层区间无效');
    if(begin===middle||middle===end)return;
    const ids=host.current.rows.slice(begin,end).map(r=>r.id);
    const data=await host.request('records',{kind:'messages',op:'rotate',begin,middle,end,ids});host.acceptRows(data.rows);
    reflect();await api.eventEmit('message_updated',begin);
  };
  return reflect;
}

export function bindComposer(host,composer,input,send){
  // Sandbox frames have no browser form navigation. Forward the actual button click ourselves.
  if(send)send.onclick=e=>{e.preventDefault();composer.onsubmit(e)};
  if(!host.onDraft){
    input.oninput=input.onchange=()=>host.post('draft',input.value);
    composer.onsubmit=e=>{e.preventDefault();if(input.value.trim()){host.post('send',input.value);input.value=''}};
    return;
  }
  let mirrored='';
  function publish(){
    if(input.value===mirrored)return;
    const before=mirrored;
    mirrored=input.value;
    host.post('draftEdit',{before,text:mirrored});
  }
  input.oninput=input.onchange=publish;
  host.onDraft(value=>{
    mirrored=value;
    if(input.value===value)return;
    input.value=value;
    input.dispatchEvent(new Event('input',{bubbles:true}));
    // A third-party input filter may normalize the text without dispatching a new event.
    publish();
  });
  composer.onsubmit=e=>{
    e.preventDefault();
    // Toolbar buttons added by third-party scripts often omit type="button".
    if(e.submitter && e.submitter.id!=='send_but')return;
    publish();
    host.post('draftSubmit',input.value);
  };
}

// The host bootstrap has already negotiated its channel. Legacy parent.document selectors can
// now address the same isolated message mirror and controls as scripts using local document.
function exposeParentView(api){
  const real=window.parent;
  if(real===window||Object.getOwnPropertyDescriptor(window,'parent')?.configurable===false)return;
  const view=new Proxy(Object.create(null),{
    get(target,key){return Reflect.has(target,key)?Reflect.get(target,key):typeof key==='string'?api[Symbol.for('kivotos.services')]?.lookup(key):undefined},
    has(target,key){return Reflect.has(target,key)||typeof key==='string'&&api[Symbol.for('kivotos.services')]?.has(key)===true},
    set(target,key,value){
      if(typeof key!=='string'||Reflect.has(target,key))return Reflect.set(target,key,value);
      const service=api[Symbol.for('kivotos.services')];
      if(service){service.publish(key,value);return true}
      return Reflect.set(target,key,value);
    },
    deleteProperty(target,key){api[Symbol.for('kivotos.services')]?.remove(key);return Reflect.deleteProperty(target,key)}
  });
  for(const key of ['document','SillyTavern','TavernHelper','tavern_events','iframe_events','jQuery','$','_','toastr','YAML','z','Vue','VueRouter','Pinia','showdown','localStorage','sessionStorage','navigator','console','location']){
    Object.defineProperty(view,key,{get:()=>window[key],enumerable:true});
  }
  for(const key of ['addEventListener','removeEventListener','dispatchEvent','getComputedStyle','setTimeout','clearTimeout','requestAnimationFrame','cancelAnimationFrame'])view[key]=window[key].bind(window);
  Object.defineProperties(view,{window:{value:view},self:{value:view},parent:{value:view},top:{value:view}});
  view.postMessage=real.postMessage.bind(real);
  Object.defineProperty(window,'parent',{value:view,configurable:true});
}
