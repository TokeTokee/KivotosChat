// Native browser transports for explicitly configured Messages and Gemini REST endpoints.
export function vendorModel(config) {
  const claude=['claude','anthropic'].includes(config.source);
  if(!claude&&!['makersuite','google','gemini'].includes(config.source))return null;
  const base=new URL(config.apiurl || (claude?'https://api.anthropic.com/v1/':'https://generativelanguage.googleapis.com/v1beta/'));
  if(base.protocol!=='https:'||base.username||base.password)throw Error('模型接口需要 HTTPS');
  base.search='';base.hash='';
  base.pathname=base.pathname.replace(/\/(?:messages|models)\/?$|\/$/,'')+'/';
  if(base.pathname==='/')base.pathname=claude?'/v1/':'/v1beta/';
  const headers={'Content-Type':'application/json',...(claude?{'anthropic-version':'2023-06-01','anthropic-dangerous-direct-browser-access':'true','x-api-key':config.key??''}:{'x-goog-api-key':config.key??''})};
  const uri=path=>new URL(path,base);
  async function list(){
    const ids=[],seen=new Set(),url=uri('models');
    do {
      const r=await fetch(url,{headers,credentials:'omit'});if(!r.ok)throw Error('模型列表 HTTP '+r.status);
      const body=await r.json();
      if(claude)ids.push(...(body.data??[]).map(x=>x.id));
      else ids.push(...(body.models??[]).filter(x=>!x.supportedGenerationMethods||x.supportedGenerationMethods.includes('generateContent')).map(x=>x.name.replace(/^models\//,'')));
      const next=claude?(body.has_more&&body.last_id):body.nextPageToken;
      if(!next)break;
      if(seen.has(next))throw Error('模型列表分页重复');seen.add(next);
      url.searchParams.set(claude?'after_id':'pageToken',next);
    }while(true);
    return ids;
  }
  function parts(content){
    return (Array.isArray(content)?content:[{type:'text',text:content}]).map(item=>{
      if(item.type==='text')return claude?{type:'text',text:item.text}:{text:item.text};
      const url=item.image_url.url, inline=/^data:([^;,]+);base64,([\s\S]+)$/.exec(url);
      if(claude)return {type:'image',source:inline?{type:'base64',media_type:inline[1],data:inline[2]}:{type:'url',url}};
      if(!inline)throw Error('Gemini 图片需要上传的 File 或图片 data URL');
      return {inlineData:{mimeType:inline[1],data:inline[2]}};
    });
  }
  async function generate(body,cfg,signal,progress){
    const system=body.messages.filter(m=>m.role==='system').map(m=>m.content);
    if(system.some(s=>typeof s!=='string'))throw Error('系统提示词需要纯文本');
    const history=body.messages.filter(m=>m.role!=='system'),tools=body.tools?.map(t=>t.function);
    const payload={},opts={};let url;
    if(claude){
      url=uri('messages');Object.assign(payload,{model:config.model,max_tokens:body.max_tokens??4096,stream:body.stream,messages:history.map(m=>({role:m.role,content:parts(m.content)}))});
      if(system.length)payload.system=system.join('\n\n');
      for(const key of ['temperature','top_p','top_k'])if(body[key]!=null)payload[key]=body[key];
      if(tools){payload.tools=tools.map(t=>({name:t.name,description:t.description,input_schema:t.parameters??{type:'object',properties:{}}}));if(body.tool_choice)payload.tool_choice=typeof body.tool_choice==='object'?{type:'tool',name:body.tool_choice.function.name}:{type:body.tool_choice==='required'?'any':body.tool_choice}}
      if(cfg.json_schema)payload.output_config={format:{type:'json_schema',schema:cfg.json_schema.value}};
    }else{
      const model=String(config.model).replace(/^models\//,'');
      if(!/^[\w.-]+$/.test(model))throw Error('Gemini 模型名无效');
      url=uri('models/'+model+':'+(body.stream?'streamGenerateContent':'generateContent'));
      if(body.stream)url.searchParams.set('alt','sse');
      if(system.length)payload.systemInstruction={parts:system.map(text=>({text}))};
      payload.contents=history.map(m=>({role:m.role==='assistant'?'model':'user',parts:parts(m.content)}));
      for(const [k,v] of Object.entries({maxOutputTokens:body.max_tokens,temperature:body.temperature,topP:body.top_p,topK:body.top_k}))if(v!=null)opts[k]=v;
      if(cfg.json_schema)Object.assign(opts,{responseMimeType:'application/json',responseJsonSchema:cfg.json_schema.value});
      if(Object.keys(opts).length)payload.generationConfig=opts;
      if(tools){payload.tools=[{functionDeclarations:tools.map(t=>({name:t.name,description:t.description,parametersJsonSchema:t.parameters}))}];if(body.tool_choice)payload.toolConfig={functionCallingConfig:typeof body.tool_choice==='object'?{mode:'ANY',allowedFunctionNames:[body.tool_choice.function.name]}:{mode:{required:'ANY',auto:'AUTO',none:'NONE'}[body.tool_choice]}}}
    }
    const r=await fetch(url,{method:'POST',headers,signal,body:JSON.stringify(payload),credentials:'omit'});
    if(!r.ok)throw Error('自选模型请求失败 HTTP '+r.status);
    const result={content:''},calls=new Map();let ended=false;
    function append(text,thought){
      if(!text)return;
      if(thought){if(cfg.should_return_reasoning)result.reasoning=(result.reasoning??'')+text}
      else{result.content+=text;if(body.stream)progress(text)}
    }
    function process(data){
      if(data.error)throw Error(data.error.message??'模型请求失败');
      if(claude){
        const blocks=body.stream?(data.type==='content_block_start'?[data.content_block]:[data.delta??{}]):(data.content??[]);
        for(const b of blocks){
          append(b.text,false);append(b.thinking,true);
          if(b.type==='tool_use')calls.set(data.index??calls.size,{id:b.id,type:'function',function:{name:b.name,arguments:body.stream?'':JSON.stringify(b.input)}});
          if(b.type==='input_json_delta'&&calls.has(data.index))calls.get(data.index).function.arguments+=b.partial_json;
        }
        if(data.stop_reason==='max_tokens'||data.delta?.stop_reason==='max_tokens')throw Error('模型输出达到长度上限');
        if(data.type==='message_stop'||(!body.stream&&data.type==='message'))ended=true;
      }else{
        const cand=data.candidates?.[0];
        for(const part of cand?.content?.parts??[]){
          append(part.text,part.thought);
          if(part.functionCall){const c=part.functionCall;calls.set(calls.size,{id:c.id??crypto.randomUUID(),type:'function',function:{name:c.name,arguments:JSON.stringify(c.args??{})},...(part.thoughtSignature?{thought_signature:part.thoughtSignature}:{})})}
        }
        if(cand?.finishReason==='MAX_TOKENS')throw Error('模型输出达到长度上限');
        if(cand?.finishReason==='STOP')ended=true;
        else if(cand?.finishReason||data.promptFeedback?.blockReason)throw Error('模型未完成回复 '+(cand?.finishReason??data.promptFeedback.blockReason));
      }
    }
    if(!body.stream)process(await r.json());else{
      const reader=r.body.getReader(),dec=new TextDecoder();let buf='',fields=[];
      function line(s){s=s.replace(/\r$/,'');if(s.startsWith('data:'))fields.push(s.slice(5).trimStart());else if(!s&&fields.length){const value=fields.join('\n');fields=[];process(JSON.parse(value))}}
      try{for(;;){const {done,value}=await reader.read();buf+=dec.decode(value,{stream:!done});let i;while((i=buf.indexOf('\n'))>=0){line(buf.slice(0,i));buf=buf.slice(i+1)}if(done){line(buf);line('');break}}}finally{await reader.cancel().catch(()=>{});reader.releaseLock()}
    }
    if(!ended)throw Error('模型回复中断');
    if(calls.size){result.tool_calls=[...calls.values()];for(const t of result.tool_calls)if(!t.function.arguments)t.function.arguments='{}'}
    return cfg.should_return_reasoning||calls.size?result:result.content;
  }
  return {list,generate};
}
