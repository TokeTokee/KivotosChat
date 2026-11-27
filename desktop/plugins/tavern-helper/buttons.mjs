export function installButtons(host,api,observe) {
  const peers=new Map(),key={bucket:'script-buttons',name:host.script.id},signal='kivotos:tavern-helper:buttons';
  const own=api.getScriptId(),nativeReplace=api.replaceScriptButtons;
  const output=e=>{document.querySelector('output').textContent=String(e)};
  const post=(op)=>host.post('event',{name:signal,args:[op,own,api.getScriptButtons().filter(b=>b.visible!==false).map(b=>({button_id:api.getButtonEvent(b.name),button_name:b.name}))]});
  observe(signal,(op,id,items)=>{
    if(typeof id!=='string'||!Array.isArray(items))return;
    peers.set(id,items);
    if(op==='request')post('state');
  });
  let queue=Promise.resolve();
  api.replaceScriptButtons=(items,legacyItems)=>{
    if(items===own&&Array.isArray(legacyItems))items=legacyItems;
    if(!Array.isArray(items)||items.some(b=>typeof b?.name!=='string'||!b.name))throw Error('脚本按钮缺少名称');
    nativeReplace(items);post('state');
    const value=structuredClone(items);
    queue=queue.then(()=>host.request('storage',{...key,action:'write',value})).catch(output);
  };
  api.appendInexistentScriptButtons=(items,legacyItems)=>{
    if(items===own&&Array.isArray(legacyItems))items=legacyItems;
    if(!Array.isArray(items))throw Error('脚本按钮需要数组');
    const next=api.getScriptButtons();
    for(const item of items)if(!next.some(b=>b.name===item.name))next.push(item);
    api.replaceScriptButtons(next);
  };
  api.getAllEnabledScriptButtons=()=>Object.fromEntries([...peers,[own,api.getScriptButtons().filter(b=>b.visible!==false).map(b=>({button_id:api.getButtonEvent(b.name),button_name:b.name}))]].map(([k,v])=>[k,structuredClone(v)]));
  return async()=>{const saved=await host.request('storage',{...key,action:'read'});if(saved)nativeReplace(saved.value);post('request')};
}
