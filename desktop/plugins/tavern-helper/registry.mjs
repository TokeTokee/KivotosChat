import {packageModules} from './module-linker.mjs';
export function installRegistry(host,api,observe){
  const changed='kivotos:tavern-helper:registry',owner=host.current.name;
  let state={scripts:[],registry:{},revision:null},queue=Promise.resolve();
  const request=(op,body={})=>host.request('records',{kind:'registry.'+op,...body});
  function serial(fn){const result=queue.then(fn);queue=result.catch(()=>{});return result}
  const ready=()=>serial(async()=>{state=await request('read')});
  observe(changed,ready);
  const report=e=>{document.querySelector('output').textContent=String(e?.message??e)};
  function commit(edit){
    return serial(async()=>{
      const current=await request('read'),draft=structuredClone(current);
      const value=await edit(draft);
      state=await request('write',draft);
      host.post('event',{name:changed,args:[]});return value;
    });
  }
  function scope(options){
    switch(options?.type){
      case 'global':return ['global',''];
      case 'character':return ['character',owner];
      case 'preset':return ['preset',api.getLoadedPresetName()];
      default:throw Error('脚本范围无效');
    }
  }
  function belongs(row,[type,name]){
    if(row.originPackage)return false;
    if(type==='character' && host.script?.cardGroup && row.cardGroup && row.cardGroup!==host.script?.cardGroup)return false;
    return type==='global'?!row.presetOwner&&!row.cardOwner:type==='character'?row.cardOwner===name:row.presetOwner===name;
  }
  function trees(data,where){
    const rows=data.scripts.filter(r=>belongs(r,where)).map(row=>{
      const {id,sourceId,cardOwner,presetOwner,folderOff,treeFolder,originPackage,...script}=row;
      return {...script,type:'script',id:sourceId??id,folder:treeFolder};
    });
    const folders=new Map(),result=[];
    const addFolder=folder=>{
      if(!folders.has(folder.id)){const entry={...folder,type:'folder',scripts:[]};folders.set(folder.id,entry);result.push(entry)}
      return folders.get(folder.id);
    };
    for(const row of rows){const {folder,...s}=row;if(folder)addFolder(folder).scripts.push(s);else result.push(s)}
    for(const f of data.registry.folders?.[JSON.stringify(where)]??[])if(!folders.has(f.id))addFolder(f);
    const layout=data.registry.order?.[JSON.stringify(where)]??[],order=new Map(layout.map((id,i)=>[id,i]));
    return result.sort((a,b)=>(order.get(a.id)??Infinity)-(order.get(b.id)??Infinity));
  }
  function materialize(value,where){
    if(!Array.isArray(value))throw Error('脚本列表必须是数组');
    const rows=[],folders=[],ids=new Set();
    const idOf=node=>{const id=node.id??crypto.randomUUID();if(typeof id!=='string'||!id||ids.has(id))throw Error('脚本或文件夹 ID 重复');ids.add(id);return id};
    const publicRows=[];
    function add(node,folder){
      if(!node||typeof node!=='object')throw Error('脚本节点无效');
      const id=idOf(node),name=String(node.name??'新脚本').trim();if(!name)throw Error('脚本需要名称');
      if(node.type==='folder'){
        if(folder||!Array.isArray(node.scripts))throw Error('脚本文件夹格式无效');
        const info={type:'folder',id,name,icon:node.icon??'',color:node.color??'',enabled:node.enabled!==false};
        folders.push(info);publicRows.push(id);for(const s of node.scripts)add(s,info);return;
      }
      if(typeof (node.content??'')!=='string')throw Error('脚本正文无效');
      const [type,key]=where;
      const inner={type:'script',id,name,enabled:node.enabled!==false,content:node.content??'',info:node.info??'',
        button:node.button??{enabled:true,buttons:[]},data:node.data??{},export_with:node.export_with??{data:true,button:true}};
      if(!folder)publicRows.push(id);
      const existing=state.scripts.find(row=>belongs(row,where)&&(row.sourceId??row.id)===id);
      const group=type==='character'?(existing?.cardGroup??host.script?.cardGroup):undefined;
      rows.push({...inner,...(group?{cardGroup:group}:{}),id:existing?.id??(type==='global'?id:(type==='preset'?'preset:':'card:')+JSON.stringify([group??key,id])),
        sourceId:id,...(type==='preset'?{presetOwner:key}:type==='character'?{cardOwner:key}:{}),
        ...(folder?{folderOff:!folder.enabled,treeFolder:folder}:{})});
    }
    for(const node of value)add(node);
    return {rows,folders,order:publicRows};
  }
  api.getScriptTrees=options=>structuredClone(trees(state,scope(options)));
  function replace(value,where,previous){
    const {rows,folders,order}=materialize(value,where);
    const apply=d=>{
      if(JSON.stringify(trees(d,where))!==previous)throw Error('此范围的脚本已被修改，请重新读取');
      d.scripts=d.scripts.filter(s=>!belongs(s,where)).concat(rows);
      (d.registry.folders??={})[JSON.stringify(where)]=folders;
      (d.registry.order??={})[JSON.stringify(where)]=order;
    };
    const before=structuredClone(state);apply(state);
    const task=commit(apply);
    task.catch(async e=>{state=before;await ready();report(e)});return task;
  }
  api.replaceScriptTrees=(value,options)=>{const where=scope(options);return replace(value,where,JSON.stringify(trees(state,where)))};
  api.updateScriptTreesWith=(fn,options)=>{
    const where=scope(options),tree=trees(state,where),before=JSON.stringify(tree);
    const persist=v=>replace(v,where,before).then(()=>trees(state,where));
    const result=fn(structuredClone(tree));
    if(result?.then)return result.then(persist);
    const saved=replace(result,where,before);saved.catch(()=>{});
    return trees(state,where);
  };
  const load=api.loadPreset;
  api.loadPreset=name=>{const ok=load(name);if(ok)commit(d=>{d.registry.preset=name}).catch(report);return ok};

  const builtin=new Set(['tavern-helper','JS-Slash-Runner','third-party/JS-Slash-Runner']);
  const short=id=>String(id).replace(/^third-party\//,'');
  const pkg=id=>state.registry.packages?.find(p=>p.id===short(id));
  api[Symbol.for('kivotos.extension-info')]=()=>[{type:'local',name:'third-party/JS-Slash-Runner'},...(state.registry.packages??[]).map(p=>({type:'local',name:'third-party/'+p.id}))];
  api.isAdmin=()=>false;
  api.getTavernVersion=()=>host.features.hostVersion;
  api.getExtensionType=id=>builtin.has(id)||pkg(id)?'local':null;
  api.isInstalledExtension=id=>api.getExtensionType(id)!==null;
  const https=url=>{const u=new URL(url);if(u.protocol!=='https:'||u.username||u.password)throw Error('扩展地址需要 HTTPS');return u};
  async function fetchText(url,limit){
    const r=await fetch(https(url),{credentials:'omit'});if(!r.ok)throw Error('读取扩展失败 HTTP '+r.status);
    const reader=r.body?.getReader();if(!reader)return '';
    const decoder=new TextDecoder(),chunks=[];let length=0;
    try{
      if(Number(r.headers.get('content-length'))>4*limit)throw Error('扩展文件过大');
      for(;;){
        const {done,value}=await reader.read(),part=done?decoder.decode():decoder.decode(value,{stream:true});
        length+=part.length;if(length>limit)throw Error('扩展文件过大');
        if(part)chunks.push(part);if(done)return chunks.join('');
      }
    }catch(e){await reader.cancel().catch(()=>{});throw e}finally{reader.releaseLock()}
  }
  async function snapshotStyle(href){
    if(!href)return '';
    let text;
    try{text=await fetchText(href,250000)}
    catch(e){if(e instanceof TypeError)return href;throw e}
    // Inline sheets use the panel URL as their base. Preserve the stylesheet's own
    // base for images, fonts and nested styles; leave strings, fragments and comments intact.
    const quoted=String.raw`(?:"(?:\\[\s\S]|[^"\\])*"|'(?:\\[\s\S]|[^'\\])*')`;
    const tokens=new RegExp(String.raw`\/\*[\s\S]*?\*\/|@import(\s+)(`+quoted+String.raw`)|\burl\(\s*(`+quoted+String.raw`|(?:\\[\s\S]|[^()\\])*?)\s*\)|`+quoted,'gi');
    text=text.replace(tokens,(token,space,imported,url)=>{
      const raw=imported??url;if(raw===undefined)return token;
      const path=(/^["']/.test(raw)?raw.slice(1,-1):raw).replace(/\\([0-9a-f]{1,6})\s?|\\([\s\S])/gi,(_m,hex,char)=>{
        if(!hex)return char==='\n'?'':char;
        const n=parseInt(hex,16);return String.fromCodePoint(n>0&&n<=0x10ffff?n:0xfffd);
      });
      if(!path||path.startsWith('#')||/^[a-z][\w+.-]*:/i.test(path))return token;
      let absolute;try{absolute=JSON.stringify(new URL(path,href).href)}catch{return token}
      return imported!==undefined?'@import'+space+absolute:'url('+absolute+')';
    });
    const chrome=/#(?:sheld|top-bar|left-nav-panel|right-nav-panel|floatingPrompt|form_sheld)(?![\w-])/i;
    let ignored=false;
    if(chrome.test(text)&&typeof CSSStyleSheet!=='undefined'){
      const sheet=new CSSStyleSheet();sheet.replaceSync(text);
      const walk=group=>{for(let i=group.cssRules.length-1;i>=0;i--){
        const r=group.cssRules[i];
        if(r.selectorText&&chrome.test(r.selectorText)){group.deleteRule(i);ignored=true}
        else if(r.cssRules&&r.deleteRule)walk(r);
      }};
      walk(sheet);if(ignored)text=[...sheet.cssRules].map(r=>r.cssText).join('\n');
    }
    return ignored?{text,warning:'已忽略酒馆整站皮肤，仅保留角色卡内样式'}:{text};
  }
  async function descriptor(url){
    const remote=https(url);let manifestUrl,id,branch='',hash='',license='';
    if(remote.hostname==='github.com'){
      const match=/^\/([\w.-]+)\/([\w.-]+?)\/?$/.exec(remote.pathname.replace(/\.git$/,''));if(!match)throw Error('请使用 GitHub 仓库根地址');
      const repo=match[1]+'/'+match[2],apiUrl='https://api.github.com/repos/'+repo;
      const repoMeta=JSON.parse(await fetchText(apiUrl,150000));branch=repoMeta.default_branch;license=repoMeta.license?.spdx_id??'';
      hash=JSON.parse(await fetchText(apiUrl+'/commits/'+encodeURIComponent(branch),400000)).sha;
      if(!/^[a-f0-9]{40}$/i.test(hash))throw Error('未找到仓库版本');
      manifestUrl='https://cdn.jsdelivr.net/gh/'+repo+'@'+hash+'/manifest.json';id=match[2];
    }else{
      manifestUrl=remote.pathname.endsWith('.json')?remote.href:new URL('manifest.json',remote.href.replace(/\/?$/,'/')).href;
      id=new URL('.',manifestUrl).pathname.split('/').filter(Boolean).at(-1)??remote.hostname;
    }
    const manifest=JSON.parse(await fetchText(manifestUrl,64000));
    if(!manifest.js||typeof manifest.display_name!=='string')throw Error('缺少浏览器扩展 manifest.json 或 JS 入口');
    const relative=file=>{const u=new URL(file,manifestUrl);if(u.origin!==new URL(manifestUrl).origin)throw Error('扩展入口须与清单同源');return https(u).href};
    const entry=relative(manifest.js),script=await fetchText(entry,1200000),css=manifest.css?relative(manifest.css):'';
    const graph=await packageModules(entry,script,fetchText,new URL('.',manifestUrl).href);
    const sheet=await snapshotStyle(css);
    if(!hash){const bytes=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(JSON.stringify([manifest,graph,sheet])));
      hash=Array.from(new Uint8Array(bytes),n=>n.toString(16).padStart(2,'0')).join('')}
    const templates={};
    const files=[...script.matchAll(/\$\{extensionFolderPath\}\/([\w./-]+\.html)\b/g)].map(m=>m[1]);
    for(const file of new Set(files.slice(0,12))){
      if(file.includes('..'))continue;
      templates[file]=await fetchText(relative(file),100000);
    }
    const setup=Object.keys(templates).length?'globalThis[Symbol.for("kivotos.extension-templates")]('+JSON.stringify(id)+','+JSON.stringify(templates)+');':'';
    const code=setup+'await globalThis[Symbol.for("kivotos.tavern.modules")].run('+JSON.stringify(graph)+','+JSON.stringify(sheet)+');';
    return {meta:{id,url,branch,hash,version:manifest.version??'',warnings:sheet?.warning?[sheet.warning]:[],license:manifest.license??(license||'上游未声明'),author:manifest.author??''},manifest,code};
  }
  async function install(url,type,expected){
    if(type!=='local')return new Response('当前设备仅有本机用户扩展目录',{status:403});
    try{
      const {meta,manifest,code}=await descriptor(url);
      if(expected&&meta.id!==expected||builtin.has(meta.id))throw Error('扩展 ID 不符或已由宿主管理');
      await commit(d=>{
        const list=d.registry.packages??=[],old=list.find(p=>p.id===meta.id);
        if(expected?!old:!!old)throw Error(expected?'扩展已移除':'扩展已安装');
        for(const dep of manifest.dependencies??[])if(!builtin.has(dep)&&!list.some(p=>p.id===short(dep)))throw Error('缺少依赖 '+dep);
        if(manifest.requires?.length)throw Error('缺少外部服务：'+manifest.requires.join('、')+'。当前聊天仍可使用已配置的模型。');
        const previous=d.scripts.find(s=>s.originPackage===meta.id);
        const entry={type:'script',id:'addon:'+meta.id,name:manifest.display_name,content:code,originPackage:meta.id,enabled:previous?.enabled??false};
        d.registry.packages=list.filter(p=>p.id!==meta.id).concat(meta);
        d.scripts=d.scripts.filter(s=>s.originPackage!==meta.id).concat(entry);
      });
      return Response.json({ok:true,warnings:meta.warnings,id:meta.id,folderName:meta.id,version:manifest.version,author:manifest.author,display_name:manifest.display_name,extensionPath:"scripts/extensions/third-party/"+meta.id});
    }catch(e){return new Response(String(e.message??e),{status:400})}
  }
  api.installExtension=install;
  api.getExtensionInstallationInfo=async id=>{
    const meta=pkg(id);if(!meta)return null;const latest=await descriptor(meta.url);
    return {current_branch_name:meta.branch,current_commit_hash:meta.hash,remote_url:meta.url,is_up_to_date:meta.hash===latest.meta.hash};
  };
  api.reinstallExtension=api.updateExtension=async id=>{const p=pkg(id);return p?install(p.url,'local',p.id):new Response('未安装该扩展',{status:404})};
  api.uninstallExtension=async id=>{const p=pkg(id);if(!p)return new Response('未安装该扩展',{status:404});
    await commit(d=>{d.registry.packages=(d.registry.packages??[]).filter(x=>x.id!==p.id);d.scripts=d.scripts.filter(x=>x.originPackage!==p.id)});
    return Response.json({ok:true});
  };
  return ready;
}
