// The facade belongs to the installed script's opaque frame.
export function installFetchFacade(host,api){
  if(typeof window==='undefined'||!host.script?.content||host.script.originPackage)return;
  const original=window.fetch.bind(window), path='/api/backends/chat-completions/generate';
  const virtualOrigin=()=>typeof location!=='undefined'&&/^https?:/.test(location.origin)?location.origin:'https://kivotos.invalid';
  const isVirtualPath=s=>typeof s==='string'&&(s===path||s.startsWith(path+'?')||s.startsWith(path+'#'));
  const resolveInput=input=>isVirtualPath(input)?new URL(input,virtualOrigin()).href:input;
  const BaseRequest=typeof window.Request==='function'?window.Request:globalThis.Request;
  const CompatRequest=typeof BaseRequest==='function'?new Proxy(BaseRequest,{
    construct(target,args,newTarget){
      const next=args.length?[resolveInput(args[0]),...args.slice(1)]:args;
      return Reflect.construct(target,next,newTarget===CompatRequest?target:newTarget);
    }
  }):undefined;
  // Classic scripts sometimes rebuild a Request from the URL they were given.
  const waitMs=()=>{const v=Number(host.features?.fetchBridgeTimeout);return Number.isFinite(v)&&v>=1000&&v<=15000?v:4500};
  let wrapped, unregister, direct=false, invoking;
  const turns=new Map(), marker="x-kivotos-virtual-turn";
  const nativeRegister=api.registerRequestHook;
  api.registerRequestHook=h=>{direct=true;unregister?.();unregister=null;return nativeRegister(h)};
  function clear(item){
    if(turns.get(item.id)!==item)return;
    turns.delete(item.id);clearTimeout(item.timer);item.reject(Error('虚拟请求已结束'));
  }
  function pathOf(input){
    const raw=typeof input==='string'?input:input instanceof URL?input.href:input?.url;
    if(typeof raw!=='string'||!raw)return '';
    try{return new URL(raw,virtualOrigin()).pathname}catch{return raw}
  }
  function baseFetch(input,init){
    if(pathOf(input)!==path)return original(input,init);
    const headers=new Headers(init?.headers??input?.headers);
    let tag=headers.get(marker);
    if(!tag&&input?.headers)tag=new Headers(input.headers).get(marker);
    let item=tag?turns.get(tag):invoking;
    if(!item&&!tag){
      const unclaimed=[...turns.values()].filter(t=>!t.claimed);
      if(unclaimed.length===1)item=unclaimed[0];
    }
    if(!item)return tag?Promise.reject(Error('虚拟请求已结束')):original(input,init);
    if(item.claimed)return Promise.reject(Error('虚拟请求已转交'));
    item.claimed=true;headers.delete(marker);
    return (async()=>{
      const bodyInput=init&&'body' in init&&init.body!==undefined?init.body:undefined;
      const raw=typeof bodyInput==='string'?bodyInput
        :bodyInput!=null?await new Response(bodyInput).text()
        :input&&typeof input.clone==='function'?await input.clone().text():'';
      item.capture({body:JSON.parse(raw),headers});
      return item.response;
    })();
  }
  function note(text){
    try{if(typeof document==='undefined')return;const out=document.querySelector?.('output');if(out)out.textContent=String(text).slice(0,300)}catch(_){}
  }
  const encoder=new TextEncoder(), bytes=s=>encoder.encode(s).length;
  const FORBIDDEN_EXTRA=new Set(['model','messages','stream','tools','tool_choice','n','api_key','authorization','headers','cookie','url','extra_body','temperature','max_tokens','top_p','top_k','presence_penalty','frequency_penalty','reasoning_effort','stop','type','kivotos_native_turn']);
  // The host drops a whole patch when one field is out of range. Clamp instead of losing the turn.
  function sanitizePatch(changed, original, truncated){
    const differs=k=>changed[k]!==undefined&&JSON.stringify(changed[k])!==JSON.stringify(original[k]);
    const patch={}, dropped=[];
    const num=(key,min,max)=>{const v=changed[key];if(!differs(key))return;const n=Number(v);
      if(Number.isFinite(n))patch[key]=Math.min(max,Math.max(min,key==='max_tokens'||key==='top_k'?Math.round(n):n));else dropped.push(key)};
    num('max_tokens',1,32768);num('temperature',0,2);num('top_p',0,1);num('top_k',1,65536);
    num('presence_penalty',-2,2);num('frequency_penalty',-2,2);
    if(differs('reasoning_effort')){
      if(['low','medium','high'].includes(changed.reasoning_effort))patch.reasoning_effort=changed.reasoning_effort;
      else dropped.push('reasoning_effort');
    }
    if(differs('stop')){
      const stops=Array.isArray(changed.stop)?changed.stop.filter(s=>typeof s==='string'&&s.length>=1&&s.length<=64).slice(0,4):[];
      if(stops.length)patch.stop=stops;else dropped.push('stop');
    }
    if(differs('messages') && truncated)dropped.push('messages');
    else if(differs('messages')){
      const rows=(Array.isArray(changed.messages)?changed.messages:[]).map(row=>{
        const role=String(row?.role??'');
        const content=typeof row?.content==='string'?row.content
          :Array.isArray(row?.content)?row.content.filter(p=>p&&p.type==='text'&&typeof p.text==='string').map(p=>p.text).join('\n')
          :row?.content==null?'':JSON.stringify(row.content);
        return {role,content};
      }).filter(row=>['system','user','assistant'].includes(row.role));
      const total=rows.reduce((n,r)=>n+bytes(r.content),0);
      if(rows.length>=1&&rows.length<=100&&total<=240000)patch.messages=rows;else dropped.push('messages');
    }
    const validTools=tools=>Array.isArray(tools)&&tools.length>=1&&tools.length<=16&&bytes(JSON.stringify(tools))<=32768&&
      tools.every(t=>t?.type==='function'&&typeof t.function?.name==='string'&&/^[A-Za-z0-9_-]{1,64}$/.test(t.function.name)&&t.function.parameters?.type==='object')&&
      new Set(tools.map(t=>t.function.name)).size===tools.length;
    const validChoice=(choice,tools)=>['none','auto','required'].includes(choice)||
      (choice?.type==='function'&&tools.some(t=>t.function.name===choice.function?.name));
    if(differs('tools')){
      if(validTools(changed.tools))patch.tools=changed.tools;
      else dropped.push('tools');
    }
    if(differs('tool_choice')){
      const tools=patch.tools??original.tools;
      if(validTools(tools)&&validChoice(changed.tool_choice,tools))patch.tool_choice=changed.tool_choice;
      else dropped.push('tool_choice');
    }
    if(patch.tools && !patch.tool_choice && original.tool_choice!=null && !validChoice(original.tool_choice,patch.tools)){
      delete patch.tools;dropped.push('tools');
    }
    const extra=new Map();
    for(const [k,v] of Object.entries(changed)){
      if(!FORBIDDEN_EXTRA.has(k.toLowerCase())&&differs(k))extra.set(k,v);
    }
    if(changed.extra_body && typeof changed.extra_body==='object' && !Array.isArray(changed.extra_body)){
      for(const [k,v] of Object.entries(changed.extra_body)){
        if(!FORBIDDEN_EXTRA.has(k.toLowerCase())&&JSON.stringify(original.extra_body?.[k])!==JSON.stringify(v))extra.set(k,v);
      }
    }
    const packed=Object.fromEntries([...extra].slice(0,32));
    if(Object.keys(packed).length){
      if(bytes(JSON.stringify(packed))<=16384)patch.extra_body=packed;else dropped.push('extra_body');
    }
    return {patch,dropped};
  }
  function register(){
    if(!host.features?.requestHooks||direct||unregister||host.script.disabledComponents?.includes('fetchBridge'))return;
    unregister=host.registerRequestHook({
      async before(e){
        if(turns.has(e.turnId))clear(turns.get(e.turnId));
        const body={...e.options,model:e.model,messages:e.messages,stream:e.stream,type:'normal',kivotos_native_turn:true};
        let capture,resolve,reject;const captured=new Promise(r=>capture=r),response=new Promise((r,j)=>{resolve=r;reject=j});
        response.catch(()=>{});
        const item={stream:e.stream,id:e.turnId,capture,resolve,reject,response,claimed:false};
        turns.set(item.id,item);item.timer=setTimeout(()=>clear(item),190000);
        const work=Promise.resolve().then(()=>{
          invoking=item;
          try{return wrapped(path,{method:'POST',headers:{...e.headers,[marker]:item.id},body:JSON.stringify(body)})}
          finally{invoking=undefined}
        });
        item.work=work;work.catch(()=>{});
        let timer,changed;
        try{changed=await Promise.race([captured,work.then(()=>{throw Error('拦截器未转交请求')}),new Promise((_,j)=>{timer=setTimeout(()=>j(Error('等待转交请求超时')),waitMs())})])}
        catch(err){clear(item);throw err}finally{clearTimeout(timer)}
        item.stream=changed.body.stream===true;
        const {patch,dropped}=sanitizePatch(changed.body,body,e.truncatedContext===true);
        if(dropped.length)note('补丁已修正：'+dropped.join('、'));
        const headers=Object.fromEntries([...changed.headers].filter(([k,v])=>['x-request-id','x-session-salt','effort-level','effort_level','x-effort-level'].includes(k)&&/^[\x20-\x7e]{1,256}$/.test(v)&&new Headers(e.headers).get(k)!==v));
        if(Object.keys(headers).length)patch.headers=headers;
        return patch;
      },
      async after(e){
        const item=turns.get(e.turnId);if(!item)return;
        const json={id:e.responseId,model:e.responseModel,usage:e.usage,system_fingerprint:e.systemFingerprint,choices:[{index:0,finish_reason:e.finishReason,message:{role:'assistant',content:e.text,reasoning_content:e.reasoning,tool_calls:e.toolCalls}}]};
        try{
          const choice=json.choices[0];
          if(item.stream){
            const chunk={...json,choices:[{index:0,finish_reason:choice.finish_reason,delta:choice.message}]};
            item.resolve(new Response('data: '+JSON.stringify(chunk)+'\n\ndata: [DONE]\n\n',{headers:{'content-type':'text/event-stream'}}));
          }else item.resolve(Response.json(json));
          const reply=await item.work;
          if(reply.headers.get('content-type')?.includes('text/event-stream')){
            let text='',reasoning='';
            for(const line of (await reply.text()).split(/\r?\n/)){if(!line.startsWith('data:'))continue;
              const data=line.slice(5).trim();if(!data||data==='[DONE]')continue;
              const delta=JSON.parse(data).choices?.[0]?.delta;
              text+=delta?.content??'';reasoning+=delta?.reasoning_content??'';
            }
            return text.trim()?{text,reasoning}:null;
          }
          const result=await reply.json();
          const msg=result.choices?.[0]?.message;if(typeof msg?.content==='string'&&msg.content.trim()){const reasoning=msg.reasoning_content??e.reasoning;return typeof reasoning==='string'?{text:msg.content,reasoning}:{text:msg.content}}
        }finally{clear(item)}
      }
    });
  }
  const facade=Object.create(null), bound=new Map();
  const aliases=new Set(['top','parent','self','window','globalThis']);
  const methods=new Set(['addEventListener','removeEventListener','dispatchEvent','getComputedStyle','postMessage','matchMedia','requestAnimationFrame','cancelAnimationFrame','setTimeout','clearTimeout','setInterval','clearInterval','atob','btoa','queueMicrotask','focus','blur','scroll','scrollTo']);
  function assignFetch(fn){if(typeof fn!=='function')return false;wrapped=fn;register();return true}
  const view=new Proxy(facade,{
    get(target,k){
      if(Reflect.has(target,k))return Reflect.get(target,k,view);
      if(aliases.has(k))return view;
      if(k==='fetch')return wrapped??baseFetch;
      if(k==='Request'&&CompatRequest)return CompatRequest;
      const v=Reflect.get(window,k,window);
      if(!methods.has(k)||typeof v!=='function')return v;
      if(bound.get(k)?.fn!==v)bound.set(k,{fn:v,value:v.bind(window)});
      return bound.get(k).value;
    },
    has:(target,k)=>aliases.has(k)||k==='fetch'||(k==='Request'&&!!CompatRequest)||Reflect.has(target,k)||Reflect.has(window,k),
    ownKeys:target=>[...new Set([...Reflect.ownKeys(window),...Reflect.ownKeys(target),...aliases,'fetch',...(CompatRequest?['Request']:[])])],
    getOwnPropertyDescriptor(target,k){
      const own=Reflect.getOwnPropertyDescriptor(target,k);if(own)return own;
      if(k==='fetch'||(k==='Request'&&CompatRequest)||aliases.has(k))return {configurable:true,enumerable:true,writable:true,value:view[k]};
      const desc=Reflect.getOwnPropertyDescriptor(window,k);return desc&&{...desc,configurable:true};
    },
    defineProperty(target,k,d){
      if(k==='fetch'&&(!('value' in d)||typeof d.value!=='function'))return false;
      if(!Reflect.defineProperty(target,k,d))return false;
      if(k==='fetch')assignFetch(d.value);return true;
    },
    set(target,k,v){
      if(Reflect.has(target,k)){if(!Reflect.set(target,k,v,target))return false}
      else if(k==='Request')return Reflect.set(target,k,v,target);
      else if(k!=='fetch')return Reflect.set(window,k,v,window);
      return k!=='fetch'||assignFetch(v);
    },
    deleteProperty(target,k){
      const shadow=Reflect.has(target,k);
      if(shadow&&!Reflect.deleteProperty(target,k))return false;
      if(k==='fetch'){wrapped=undefined;unregister?.();unregister=undefined;return true}
      return shadow||Reflect.deleteProperty(window,k);
    }
  });
  Object.defineProperty(globalThis,Symbol.for('kivotos.script.window'),{value:view,configurable:true});
  host.script.content=wrapClassic(host.script.content);
}

export function wrapClassic(source){
  const syntax=globalThis.TavernSyntax;
  if(syntax){
    const tree=syntax.parse(source,{ecmaVersion:'latest',sourceType:'module',allowReturnOutsideFunction:true});
    if(tree.body.some(n=>n.type==='ImportDeclaration'||n.type.startsWith('Export')))return source;
  }
  return 'await (async function(window,top,parent,self,globalThis,fetch,Request){\n'+source+'\n}).call(...Array(6).fill(globalThis[Symbol.for("kivotos.script.window")]),globalThis[Symbol.for("kivotos.script.window")].fetch,globalThis[Symbol.for("kivotos.script.window")].Request);';
}
