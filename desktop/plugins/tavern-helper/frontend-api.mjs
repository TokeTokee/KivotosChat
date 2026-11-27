export function installFrontendApi(host,api,ctx,scope=globalThis){
  const request=scope.fetch.bind(scope);
  globalThis[Symbol.for('kivotos.extension-templates')]=(id,templates)=>{
    scope.jQuery?.ajaxTransport('+*',opts=>{
      const base='https://kivotos.invalid/',url=new URL(opts.url,base);
      if(url.origin!==new URL(base).origin && url.origin!==scope.location.origin)return;
      const path=url.pathname,prefix='/scripts/extensions/third-party/'+id+'/';
      if(!path.startsWith(prefix)||!Object.hasOwn(templates,path.slice(prefix.length)))return;
      return {send(_headers,finish){finish(200,'OK',{text:templates[path.slice(prefix.length)]},'Content-Type: text/html')},abort(){}};
    });
  };
  const macros=new Map();
  // Native generation accepts explicitly supplied tools; this context has no global tool registry.
  ctx.unregisterFunctionTool=()=>false;
  ctx.getRequestHeaders=()=>({'Content-Type':'application/json'});
  ctx.unregisterMacro=key=>{macros.get(key)?.unregister();macros.delete(key)};
  ctx.registerMacro=(key,value)=>{
    ctx.unregisterMacro(key);
    const token=String(key).replace(/[.*+?^$\x7b\x7d()|[\]\\]/g,'\\$&');
    const match=new RegExp('\\{\\{'+token+'\\}\\}','gi');
    macros.set(key,api.registerMacroLike(match,()=>String(typeof value==='function'?value(key):value)));
  };
  const positions=['before_character_definition','after_character_definition','before_author_note','after_author_note','at_depth','before_example_messages','after_example_messages','outlet'];
  const fileStore=api[Symbol.for('kivotos.book-file')];
  const secondaryLogic=['and_any','not_all','not_any','and_all'];
  const roles=['system','user','assistant'];
  function convert(row){
    if(!row||typeof row!=='object'||Array.isArray(row))throw Error('世界书条目无效');
    if(row.strategy)return row;
    const {uid,id,comment,content,key,constant,selectiveLogic,disable,enabled,position,depth,order,role,probability,useProbability,
      keysecondary,secondary_keys,excludeRecursion,preventRecursion,delayUntilRecursion,sticky,cooldown,delay,scanDepth,...extra}=row;
    if(useProbability===false){extra.useProbability=false;if(probability!==undefined)extra.probability=probability}
    const type=positions[position??1];
    if(!type||!roles[role??0]||!secondaryLogic[selectiveLogic??0])throw Error('未知的世界书位置、身份或关键词逻辑');
    return {uid:uid??id,name:comment??row.name??'',content:content??'',enabled:enabled??!disable,
      strategy:{type:constant?'constant':row.vectorized?'vectorized':'selective',keys:key??[],keys_secondary:{logic:secondaryLogic[selectiveLogic??0],keys:keysecondary??secondary_keys??[]},scan_depth:scanDepth??'same_as_global'},
      position:{type,depth:depth??4,order:order??100,role:roles[role??0]},probability:useProbability===false?100:probability??100,
      recursion:{prevent_incoming:!!excludeRecursion,prevent_outgoing:!!preventRecursion,delay_until:delayUntilRecursion||null},
      effect:{sticky:sticky??null,cooldown:cooldown??null,delay:delay??null},extra};
  }
  async function saveBook(name,file){
    if(!file||typeof file!=='object'||!file.entries||typeof file.entries!=='object')throw Error('缺少 entries');
    const {entries,...header}=file;
    const items=Object.entries(entries).map(([key,row])=>{
      const item=convert(row);
      return item.uid==null&&!Array.isArray(entries)&&/^\d+$/.test(key)?{...item,uid:Number(key)}:item;
    });
    await fileStore.write(name,items,header);
  }
  if(fileStore)api.importRawWorldbook=async(filename,text)=>{
    const raw=JSON.parse(text),name=filename.replace(/\.json$/i,'');
    await saveBook(name,raw.entries?raw:{entries:raw});
    return json({name});
  };
  ctx.loadWorldInfo=async name=>{
    const file=fileStore?await fileStore.read(name):api.getWorldbookNames().includes(name)?{entries:await api.getWorldbook(name),header:{}}:null;
    if(!file)return null;
    const {entries,header}=file;
    const records=entries.map((e,i)=>{
      const s=e.strategy??{},p=e.position??{},secondary=s.keys_secondary??{};
      return [e.uid,{...e.extra,uid:e.uid,displayIndex:e.extra?.displayIndex??i,comment:e.name,content:e.content,key:s.keys??[],keysecondary:secondary.keys??[],constant:s.type==='constant',...(s.type==='vectorized'?{vectorized:true}:{}),
        selective:e.extra?.selective??s.type!=='constant',selectiveLogic:['and_any','not_all','not_any','and_all'].indexOf(secondary.logic??'and_any'),disable:e.enabled===false,
        position:positions.indexOf(p.type),depth:p.depth??4,order:p.order??100,role:['system','user','assistant'].indexOf(p.role??'system'),
        probability:e.extra?.useProbability===false?e.extra.probability??100:e.probability??100,useProbability:e.extra?.useProbability??(e.probability??100)!==100,excludeRecursion:!!e.recursion?.prevent_incoming,
        preventRecursion:!!e.recursion?.prevent_outgoing,scanDepth:Number.isInteger(s.scan_depth)?s.scan_depth:null,delayUntilRecursion:e.recursion?.delay_until??false,sticky:e.effect?.sticky??null,cooldown:e.effect?.cooldown??null,delay:e.effect?.delay??null
      }];
    });
    return {...header,entries:Object.fromEntries(records)};
  };
  const json=(value,status=200)=>Response.json(value,{status});
  const version=String(host.features.hostVersion??'KivotosChat');
  const localPath=path=>path==='/version'||path.startsWith('/api/')||path.startsWith('/user/files/');
  const has=(path,method)=>method===(path==='/version'||path==='/api/extensions/discover'||path.startsWith('/user/files/')?'GET':'POST');
  const fileName=path=>{
    const match=/^\/?user\/files\/([^/?#]+)$/.exec(path);
    if(!match)return null;
    try{const name=decodeURIComponent(match[1]);return name&&!/[\\/]/.test(name)?name:null}catch{return null}
  };
  // A ported front-end can register its own JSON routes without a second process.
  // Registration belongs to the script realm, and disappears when the provider closes.
  const endpoints=new Map();
  function pluginRoute(path){
    return /^\/api\/plugins\/([a-z0-9_-]{1,64})(\/[^?#]*)?$/i.exec(path);
  }
  ctx.registerPluginRoute=async(method,path,handler)=>{
    const match=pluginRoute(path);
    method=String(method).toUpperCase();
    if(!match||!['GET','POST','PUT','PATCH','DELETE'].includes(method)||typeof handler!=='function')throw Error('无效的插件路由');
    const key=method+' '+path,name='KivotosRoutes_'+match[1];
    if(endpoints.has(key))throw Error('插件路由重复');
    const first=![...endpoints.keys()].some(k=>pluginRoute(k.split(' ')[1])?.[1]===match[1]);
    endpoints.set(key,handler);
    if(first)try{
      await api.initializeGlobal(name,{async dispatch(request){
        const fn=endpoints.get(request.method+' '+request.path);
        if(!fn)return {status:404,body:{error:'未注册的插件路由'}};
        return {status:200,body:(await fn(request))??null};
      }});
    }catch(e){endpoints.delete(key);throw e}
    return ()=>{endpoints.delete(key);if(![...endpoints.keys()].some(k=>pluginRoute(k.split(' ')[1])?.[1]===match[1]))api[Symbol.for('kivotos.services')].remove(name)};
  };
  function route(input){
    const url=input instanceof Request?input.url:String(input);
    if(url.startsWith('user/files/'))return new URL('/'+url,'https://tavern.invalid').pathname;
    if(/^\/(?!\/)/.test(url)){const path=new URL(url,'https://tavern.invalid').pathname;return localPath(path)?path:undefined}
    let u;try{u=new URL(url,scope.location.href)}catch{return}
    if(u.origin!==scope.location.origin||!localPath(u.pathname))return;
    return u.pathname;
  }
  async function history(q){
    const room=host.current.room,split=room.lastIndexOf(':'),owner=room.slice(0,split),mode=room.slice(split+1);
    const raw=q.file??q.file_name??room;
    const alias=String(raw).replace(/\.jsonl$/,'');
    const filename=alias===room?owner+'-'+mode+'.jsonl':alias+'.jsonl';
    const m=/^(.+)-(dialogue|story)\.jsonl$/.exec(filename);
    if(!m||q.avatar_url&&q.avatar_url!==m[1]+'.png')return null;
    const record=await api.getChatHistoryDetail([filename]);
    const rows=record[filename];if(!rows?.length)return null;
    const current=m[1]===owner&&m[2]===mode;
    const header={user_name:ctx.name1,character_name:current?ctx.name2:q.character_name??m[1],chat_metadata:current?ctx.chatMetadata:{}};
    return [header,...rows];
  }
  scope.fetch=async function(input,init){
    const path=route(input);if(!path)return request(input,init);
    const method=String(init?.method??(input instanceof Request?input.method:'GET')).toUpperCase();
    const signal=init?.signal??(input instanceof Request?input.signal:null);signal?.throwIfAborted();
    const plugin=pluginRoute(path);
    if(!plugin&&!has(path,method))return json({error:'该本机接口不支持此方法'},405);
    const component=path.startsWith('/user/files/')?'files':path.split('/')[2];
    if(host.script?.disabledComponents?.includes(component))return json({error:'此兼容组件已在会话扩展设置中关闭'},403);
    let q={};
    try{if(init?.body!=null)q=await new Response(init.body).json();else if(input instanceof Request&&input.body)q=await input.json()}catch{return json({error:'JSON 请求体无效'},400)}
    if(!q||typeof q!=='object'||Array.isArray(q))return json({error:'JSON 请求体无效'},400);
    try{
      let value;
      if(path.startsWith('/user/files/')){
        const name=fileName(path);
        return name?await api.getTavernFile(name):json({error:'无效的文件名'},400);
      }
      if(plugin){
        let service;try{service=await api.waitGlobalInitialized('KivotosRoutes_'+plugin[1],500)}catch{return json({error:'需要提供此接口的本机扩展'},501)}
        const url=new URL(input instanceof Request?input.url:String(input),'https://tavern.invalid');
        const packet=await service.dispatch({method,path,query:[...url.searchParams],body:q});signal?.throwIfAborted();
        return json(packet.body,packet.status);
      }
      switch(path){
        case '/api/backends/chat-completions/generate':{
          if(!Array.isArray(q.messages)||!q.messages.length)return json({error:'需要 messages 列表'},400);
          if(q.stream||q.tools||q.messages.some(m=>!m||!['system','assistant','user'].includes(m.role)||typeof m.content!=='string'))
            return json({error:'此原生兼容入口支持普通文本消息。流式和工具调用可使用 generateRaw。'},422);
          const id=crypto.randomUUID(),cancel=()=>api.stopGenerationById(id);
          signal?.addEventListener('abort',cancel,{once:true});
          try{
            const text=await api.generateRaw({ordered_prompts:q.messages,generation_id:id});
            signal?.throwIfAborted();
            value={object:'chat.completion',id,choices:[{index:0,message:{role:'assistant',content:text},finish_reason:'stop'}]};
          }finally{signal?.removeEventListener('abort',cancel)}
          break;
        }
        case '/api/extensions/discover':value=api[Symbol.for('kivotos.extension-info')]();break;
        case '/api/extensions/install':
          if(q.branch)return json({error:'本机安装使用仓库默认分支'},400);
          return await api.installExtension(q.url,q.global?'global':'local');
        case '/api/extensions/delete':case '/api/extensions/version':case '/api/extensions/update':{
          if(q.global)return json({error:'当前设备使用本机扩展目录'},403);
          if(typeof q.extensionName!=='string'||!q.extensionName)throw Error('缺少扩展名称');
          if(path.endsWith('/delete'))return await api.uninstallExtension(q.extensionName);
          const info=await api.getExtensionInstallationInfo(q.extensionName);
          if(!info)return json({error:'扩展未安装'},404);
          if(path.endsWith('/version'))value={currentBranchName:info.current_branch_name,currentCommitHash:info.current_commit_hash,isUpToDate:info.is_up_to_date,remoteUrl:info.remote_url};
          else{
            if(!info.is_up_to_date){const r=await api.updateExtension(q.extensionName);if(!r.ok)return r}
            const current=info.is_up_to_date?info:await api.getExtensionInstallationInfo(q.extensionName);
            value={shortCommitHash:current.current_commit_hash.slice(0,7),extensionPath:'scripts/extensions/third-party/'+q.extensionName.replace(/^third-party\//,''),isUpToDate:info.is_up_to_date,remoteUrl:info.remote_url};
          }
          break;
        }
        case '/api/quick-replies/save':case '/api/quick-replies/delete':{
          const quick=api[Symbol.for('kivotos.quick-replies')];
          if(!quick||!q.name)throw Error('需要快捷回复集');
          if(path.endsWith('/save'))await quick.save(q);else await quick.remove(q.name);
          value={ok:true};break;
        }
        case '/api/files/upload':{
          if(typeof q.name!=='string'||typeof q.data!=='string')throw Error('缺少文件名或数据');
          await api.uploadTavernFile(q.name,q.data);value={path:'user/files/'+encodeURIComponent(q.name)};break;
        }
        case '/api/files/verify':{
          if(!Array.isArray(q.urls))throw Error('缺少 urls');
          value=Object.create(null);
          for(const url of q.urls){
            const name=typeof url==='string'?fileName(url):null;
            if(name)value[url]=(await api.getTavernFile(name)).ok;
          }
          break;
        }
        case '/api/files/delete':{
          const name=typeof q.path==='string'?fileName(q.path):null;
          if(!name)throw Error('需要插件文件路径');
          if(!await api.deleteTavernFile(name))return json({error:'文件不存在'},404);
          value={ok:true};break;
        }
        case '/api/presets/save':case '/api/presets/delete':{
          if(q.apiId!=='openai')return json({error:'需要聊天补全预设'},400);
          if(typeof q.name!=='string'||!q.name.trim())throw Error('缺少预设名称');
          if(path.endsWith('/save')){await api.importRawPreset(q.name+'.json',JSON.stringify(q.preset));value={name:q.name}}
          else {if(!api.getPresetNames().includes(q.name))return json({error:'找不到预设'},404);if(!await api.deletePreset(q.name))return json({error:"内置预设受保护"},400);value={ok:true}}
          break;
        }
        case '/version':value={agent:version,pkgVersion:version.match(/\d+\.\d+\.\d+/)?.[0]??'0.0.0'};break;
        case '/api/worldinfo/list':value=[...api.getWorldbookNames()].sort((a,b)=>a.localeCompare(b)).map(name=>{const h=fileStore?.header(name);return {file_id:name,name:h?.name||name,extensions:h?.extensions??{}}});break;
        case '/api/worldinfo/get':if(!q.name)return json({error:'缺少世界书名称'},400);value=(await ctx.loadWorldInfo(q.name))??{entries:{}};break;
        case '/api/worldinfo/edit':
          await saveBook(q.name,q.data);value={ok:true};break;
        case '/api/worldinfo/delete':
          if(typeof q.name!=='string'||!q.name)return json({error:'缺少世界书名称'},400);
          if(!await api.deleteWorldbook(q.name))return json({error:'此世界书不存在或为角色自带书'},400);
          value={ok:true};break;
        case '/api/characters/get':{
          const id=q.avatar_url;if(!api.getCharacterIds().includes(id))return json({error:'找不到角色'},404);
          await api.getCharacter(id);value=api.getCharData(id);break;
        }
        case '/api/characters/all':{
          value=[];for(const id of api.getCharacterIds()){await api.getCharacter(id);value.push(api.getCharData(id))}break;
        }
        case '/api/characters/chats':value=await api.getChatHistoryBrief(q.avatar_url??'current',true);break;
        case '/api/chats/get':case '/api/chats/export':{
          const rows=await history(q);if(!rows)return path.endsWith('/get')?json([]):json({error:'找不到聊天'},404);
          value=path.endsWith('/get')?rows:{message:'已导出聊天',result:q.format==='jsonl'?rows.map(r=>JSON.stringify(r)).join('\n'):rows.slice(1).filter(r=>!r.is_system).map(r=>r.name+': '+r.mes+'\n\n').join('')};
          break;
        }
        default:return json({error:'当前原生宿主没有此酒馆服务端接口',path},501);
      }
      signal?.throwIfAborted();return json(value);
    }catch(e){if(signal?.aborted)throw e;return json({error:String(e?.message??e)},400)}
  };
}
