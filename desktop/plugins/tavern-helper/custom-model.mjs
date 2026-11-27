import {vendorModel} from './vendor-model.mjs';
export function installCustomModel(api) {
  const endpoints=new Set(['openai','custom','openrouter','deepseek','mistralai']);
  function route(config,path){
    if(!config?.apiurl)throw Error('自选接口需要提供 apiurl');
    const u=new URL(config.apiurl);
    if(u.protocol!=='https:'||u.username||u.password)throw Error('自选模型接口需要 HTTPS 根地址');
    u.pathname=u.pathname.replace(/\/(?:chat\/completions|models)\/?$|\/$/,'')+'/'+path;
    return u;
  }
  function headers(c){return {'Content-Type':'application/json',...(c.key?{Authorization:'Bearer '+c.key}:{}),...(c.source==='custom'?c.custom_include_headers:{})}}
  api.getProxyPresetNames=()=>[];
  api.getModelList=async c=>{
    const vendor=vendorModel(c);if(vendor)return vendor.list();
    const res=await fetch(route(c,'models'),{headers:headers(c),credentials:'omit'});
    if(!res.ok)throw Error('获取模型列表失败 HTTP '+res.status);
    return (await res.json()).data.map(m=>m.id);
  };
  async function image(value){
    if(value instanceof Blob)return new Promise((resolve,reject)=>{const fr=new FileReader();fr.onerror=()=>reject(fr.error);fr.onload=()=>resolve(fr.result);fr.readAsDataURL(value)});
    if(typeof value!=='string'||!/^https:\/\/|^data:image\//i.test(value))throw Error('图片需要 File、HTTPS 或图片 data URL');
    return value;
  }
  return async(cfg,messages,signal,progress,settings={},nativeRequest)=>{
    const native=!cfg.custom_api,c=cfg.custom_api??{model:'native'};
    const vendor=vendorModel(c);
    if(c.source&&!vendor&&!endpoints.has(c.source))throw Error('此端点需要兼容 chat/completions');
    if(!c.model)throw Error('自选接口需要提供 model');
    if(cfg.tools?.length && cfg.json_schema)throw Error('tools 与 json_schema 不能同时使用');
    const body={messages:[],model:c.model,stream:!native&&!!cfg.should_stream};
    for(const m of messages){
      if(!m.image){body.messages.push({role:m.role,content:m.content});continue}
      const pics=Array.isArray(m.image)?m.image:[m.image];
      body.messages.push({role:m.role,content:[{type:'text',text:m.content},...await Promise.all(pics.map(async f=>({type:'image_url',image_url:{url:await image(f)}})))]});
    }
    for(const k of ['max_tokens','temperature','frequency_penalty','presence_penalty','top_p','top_k']){
      const value=c[k]==='unset'?undefined:typeof c[k]==='number'?c[k]:settings[k==='max_tokens'?'max_completion_tokens':k];
      if(Number.isFinite(value))body[k]=value;
    }
    if(cfg.tools?.length)body.tools=cfg.tools;
    if(cfg.tool_choice)body.tool_choice=cfg.tool_choice==='any'?'required':cfg.tool_choice;
    if(cfg.json_schema){const s=cfg.json_schema;body.response_format={type:'json_schema',json_schema:{name:s.name,description:s.description,schema:s.value,strict:s.strict??true}}}
    if(c.source==='custom'){Object.assign(body,c.custom_include_body);for(const k of c.custom_exclude_body??[])delete body[k]}
    if(vendor)return vendor.generate(body,cfg,signal,progress);
    const res=native?null:await fetch(route(c,'chat/completions'),{method:'POST',credentials:'omit',headers:headers(c),body:JSON.stringify(body),signal});
    if(res&&!res.ok)throw Error('自选模型请求失败 HTTP '+res.status);
    const result={content:''},calls=new Map();
    function apply(delta,stream=false){
      if(typeof delta?.content==='string'){result.content+=delta.content;if(stream)progress(delta.content)}
      if(cfg.should_return_reasoning&&typeof delta?.reasoning_content==='string')result.reasoning=(result.reasoning??'')+delta.reasoning_content;
      if(delta?.reasoning_signature)result.reasoning_signature=delta.reasoning_signature;
      for(const [i,part] of (delta?.tool_calls??[]).entries()){
        const index=part.index??i,p=calls.get(index)??{id:'',type:'function',function:{name:'',arguments:''}};
        if(part.id)p.id=part.id;
        p.function.name+=part.function?.name??'';p.function.arguments+=part.function?.arguments??'';
        if(part.thought_signature)p.thought_signature=part.thought_signature;
        calls.set(index,p);
      }
    }
    if(!body.stream){const json=native?await nativeRequest(body):await res.json();if(!json.choices?.[0]?.message)throw Error(json.error?.message??'模型缺少消息');apply(json.choices[0].message)}
    else{
      const reader=res.body.getReader(),decoder=new TextDecoder();let buf='',lines=[],ended=false,finish=false;
      function event(){if(!lines.length)return;const data=lines.join('\n');lines=[];
        if(data==='[DONE]'){ended=true;return}
        const packet=JSON.parse(data);if(packet.error)throw Error(packet.error.message??'流式请求失败');
        const choice=packet.choices?.[0];if(choice?.finish_reason)finish=true;if(choice)apply(choice.delta,true);
      }
      function line(raw){const s=raw.replace(/\r$/,'');if(!s)event();else if(s.startsWith('data:'))lines.push(s.slice(5).replace(/^ /,''))}
      try{while(!ended){
        const {done,value}=await reader.read();buf+=decoder.decode(value,{stream:!done});
        let n;while((n=buf.indexOf('\n'))>=0){line(buf.slice(0,n));buf=buf.slice(n+1)}
        if(done){line(buf);event();break}
      }}finally{await reader.cancel().catch(()=>{});reader.releaseLock()}
      if(!ended&&!finish)throw Error('流式模型回复中断');
    }
    if(calls.size)result.tool_calls=[...calls].sort((a,b)=>a[0]-b[0]).map(x=>x[1]);
    return cfg.should_return_reasoning||calls.size?result:result.content;
  };
}
