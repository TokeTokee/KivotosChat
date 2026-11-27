// Optional user-configured retrieval; the session token and index stay in this script realm.
function retrievalSession(config, snapshot, status, fetcher=fetch){
  const controller=new AbortController(), cache=new Map(), pending=new Map(), queries=new Map();
  let prepared=null,bytes=0;
  function remember(key,value,weight){
    if(cache.has(key))return;
    while(bytes+weight>12*1024*1024&&cache.size){
      const oldest=cache.keys().next().value;bytes-=cache.get(oldest).weight;cache.delete(oldest);
    }
    if(weight<=12*1024*1024){cache.set(key,{value,weight});bytes+=weight}
  }
  async function post(url,body){
    const abort=new AbortController(),stop=()=>abort.abort();
    if(controller.signal.aborted)stop();else controller.signal.addEventListener('abort',stop,{once:true});
    const timeout=setTimeout(stop,15000);
    try{
      const response=await fetcher(url,{method:'POST',credentials:'omit',redirect:'error',signal:abort.signal,
        headers:{'Content-Type':'application/json',...(config.key&&url===config.embeddings?{Authorization:'Bearer '+config.key}:{})},body:JSON.stringify(body)});
      if(!response.ok)throw Error('HTTP '+response.status);
      return await response.json();
    }finally{clearTimeout(timeout);controller.signal.removeEventListener('abort',stop)}
  }
  async function embed(inputs){
    const response=await post(config.embeddings,{model:config.model,input:inputs,encoding_format:'float'});
    if(!Array.isArray(response.data)||response.data.length!==inputs.length)throw Error('向量数目不符');
    const ordered=[...response.data].sort((a,b)=>a.index-b.index);
    return ordered.map((r,i)=>{
      if(r.index!==i||!Array.isArray(r.embedding)||!r.embedding.length||r.embedding.length>16384||!r.embedding.every(Number.isFinite))throw Error('向量响应无效');
      return Float32Array.from(r.embedding);
    });
  }
  const key=(kind,row)=>JSON.stringify([kind,row.id,row.stamp]);
  async function index(rows){
    if(config.embeddings){
      const missing=rows.filter(r=>r.vector&&r.text&&!cache.has(key('v',r)));
      for(let i=0;i<missing.length;i+=12){
        const batch=missing.slice(i,i+12),vectors=await embed(batch.map(r=>r.text));
        batch.forEach((r,n)=>remember(key('v',r),vectors[n],vectors[n].byteLength+128));
      }
    }
    if(config.tokenizer){
      for(const r of rows){
        const k=key('t',r);if(cache.has(k))continue;
        const value=await post(config.tokenizer,{content:r.text,add_special:false});
        if(!Array.isArray(value.tokens))throw Error('分词响应缺少 tokens');
        remember(k,value.tokens.length,128);
      }
    }
  }
  async function prepare(){
    if(prepared)return prepared;
    const rows=snapshot();
    prepared=index(rows).then(()=>rows).finally(()=>{prepared=null});
    return prepared;
  }
  async function analyze(query){
    query=String(query).slice(-3000);if(pending.has(query))return pending.get(query);
    async function run(){
      const rows=await prepare(),counts=[];
      for(const r of rows){const count=cache.get(key('t',r))?.value;if(count!==undefined)counts.push([r.id,[r.stamp,count]])}
      let hits=null;
      if(config.embeddings&&query&&rows.some(r=>r.vector)){
        let q=queries.get(query);
        if(!q){
          [q]=await embed([query]);
          if(queries.size>=8)queries.delete(queries.keys().next().value);
          queries.set(query,q);
        }
        const ranked=[];
        for(const r of rows){
          const v=cache.get(key('v',r))?.value;if(!v||v.length!==q.length)continue;
          let dot=0,a=0,b=0;
          for(let i=0;i<v.length;i++){dot+=v[i]*q[i];a+=v[i]*v[i];b+=q[i]*q[i]}
          if(a&&b){const score=dot/Math.sqrt(a*b);if(score>=config.threshold)ranked.push([r.id,score])}
        }
        hits=ranked.sort((a,b)=>b[1]-a[1]).slice(0,config.top).map(pair=>pair[0]);
      }
      // The room RPC has a 48k message limit. Unreported counts use the local estimate.
      let size=0;const compact=[];
      for(const entry of counts){size+=JSON.stringify(entry).length+1;if(size>40000)break;compact.push(entry)}
      status('索引已就绪 · '+rows.filter(r=>r.vector).length+' 条向量条目 · '+counts.length+' 条已分词');
      return {hits,counts:compact};
    }
    const task=run().catch(error=>{if(!controller.signal.aborted)status('本次使用本地检索 · '+error.message);return null}).finally(()=>pending.delete(query));
    pending.set(query,task);return task;
  }
  return {analyze,close(){controller.abort();cache.clear();queries.clear();pending.clear();bytes=0}};
}
function renderRetrievalSettings(){
  const box=document.createElement('details'),title=document.createElement('summary');
  title.textContent='世界书检索与分词';box.append(title);
  const note=document.createElement('p');
  note.textContent='启用后，会将当前绑定书库的向量条目和最近聊天查询发送到填写的向量端点。分词端点会接收所有已启用条目的正文。密钥仅在本次打开会话时使用。';box.append(note);
  const fields={};
  for(const [name,caption,type] of [
    ['embeddings','向量 HTTPS 地址（含 /embeddings）','url'],['model','向量模型名','text'],['key','向量 API 密钥（可选）','password'],
    ['tokenizer','分词 HTTPS 地址（可选，llama.cpp /tokenize）','url']
  ]){
    const label=document.createElement('label'),input=document.createElement('input');
    label.textContent=caption;input.type=type;input.autocomplete='off';label.append(input);box.append(label);fields[name]=input;
  }
  const start=document.createElement('button'),stop=document.createElement('button'),result=document.createElement('output');
  start.textContent='启用并建立索引';stop.textContent='停用';box.append(start,stop,result);document.body.append(box);
  let session=null;
  const disable=()=>{
    session?.close();session=null;TavernHelper[Symbol.for('kivotos.services')].remove('KivotosLoreRetrieval');result.textContent='使用本地检索';
  };
  stop.onclick=disable;window.addEventListener('pagehide',disable,{once:true});
  start.onclick=async()=>{
    try{
      const cfg=Object.fromEntries(Object.entries(fields).map(([k,v])=>[k,v.value.trim()]));
      for(const key of ['embeddings','tokenizer']){
        if(!cfg[key])continue;
        const url=new URL(cfg[key]);
        if(url.protocol!=='https:'||url.username||url.password||url.search||url.hash)throw Error('请填写完整 HTTPS 端点');
      }
      if(!cfg.embeddings&&!cfg.tokenizer||cfg.embeddings&&!cfg.model)throw Error('请填写端点以及对应的向量模型名');
      disable();const current=retrievalSession({...cfg,threshold:0.25,top:3},TavernHelper[Symbol.for('kivotos.worldbook-index')],s=>{if(session===current)result.textContent=s});
      session=current;result.textContent='正在建立索引…';fields.key.value='';
      await initializeGlobal('KivotosLoreRetrieval',{analyze:query=>current.analyze(query)});
      await current.analyze('');
    }catch(e){result.textContent=String(e.message??e)}
  };
}
renderRetrievalSettings();
