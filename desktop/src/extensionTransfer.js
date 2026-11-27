// Shared by the two native hosts. A record is installed only after every part matches
// the content hash. Incomplete generations live in the device sync journal across restarts.
const buckets=new Set(['files','message-pages','script-buttons','script-configuration','script-info','personas','worldbooks','worldbook-timing','audio','variables','st-context','st-chat','card-script-state','quick-replies']);
const packSize=32000;
const secretKey=/^(api[_-]?key|access[_-]?token|refresh[_-]?token|authorization|bearer|password|client[_-]?secret)$/i;
function containsCredential(value){
  if(typeof value==='string'&&value.length<500000&&/^[{[]/.test(value.trimStart())){
    try{return containsCredential(JSON.parse(value))}catch{}
  }
  if(!value||typeof value!=='object')return false;
  return Object.entries(value).some(([k,v])=>secretKey.test(k)&&!!v || containsCredential(v));
}
function addressAllowed(a){
  if(!Array.isArray(a)||a.some(s=>typeof s!=='string'||s.length>1024))return false;
  if(a[0]==='layer')return a.length===2&&a[1]==='manifest';
  if(a[0]==='vault')return a.length===3&&buckets.has(a[1])&&a[2].length>0&&a[2].length<=256;
  if(a[0]==='script'||a[0]==='vars')return a.length===2&&a[1].length>0;
  if(a[0]==='web')return a.length===2&&a[1].length>0&&!/(password|secret|token|api[-_]?key|auth|cookie|credential)/i.test(a[1]);
  if(a[0]==='registry')return a.length===1;
  return a[0]==='shared'&&a.length===3&&['chat','global','message','character'].includes(a[1]);
}
function jsonStable(x){return JSON.stringify(x,(_key,v)=>v&&typeof v==='object'&&!Array.isArray(v)?Object.fromEntries(Object.keys(v).sort().map(k=>[k,v[k]])):v)}
async function digest(text){return Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(text))),n=>n.toString(16).padStart(2,'0')).join('')}
export async function reconcileExtensionRows(records, previous, wire, canPublish=true, onlyKeys){
  const outgoing={},apply=[],baseline={...previous};
  const addresses=new Set([...Object.keys(records),...Object.keys(previous)]);
  if(!onlyKeys)for(const [k,r] of Object.entries(wire))if(k.endsWith('/0')&&addressAllowed(r?.address))addresses.add(JSON.stringify(r.address));
  for(const key of onlyKeys??addresses){
    const a=JSON.parse(key);
    if(!addressAllowed(a))continue;
    const local=Object.hasOwn(records,key)?records[key]:null;
    if(containsCredential(local))continue;
    const text=jsonStable(local), revision=await digest(text);
    const prefix='addon/'+await digest(key)+'/';
    const head=wire[prefix+'0'];
    if(canPublish && head?.revision!==revision && (previous[key]!==undefined ? previous[key]!==revision : local!==null&&!head)){
      // Avoid splitting UTF-16 surrogate pairs across separate JSON packets.
      let at=0;const pieces=[];
      while(at<text.length){
        let end=Math.min(text.length,at+packSize);
        if(end<text.length&&text.charCodeAt(end-1)>=0xd800&&text.charCodeAt(end-1)<=0xdbff)end--;
        pieces.push(text.slice(at,end));at=end;
      }
      pieces.forEach((body,i)=>{
        const id=i===0?'0':revision+'-'+i;
        outgoing[prefix+id]={id,revision,count:pieces.length,body,...(i===0?{address:a}:{})};
      });
      if(head&&head.revision!==revision)for(let i=1;i<=Math.min(head.count-1,1023);i++)outgoing[prefix+head.revision+'-'+i]=null;
      baseline[key]=revision;
      continue;
    }
    if(!head||JSON.stringify(head.address)!==key||!Number.isInteger(head.count)||head.count<1||head.count>1024||typeof head.revision!=='string')continue;
    if(head.revision===revision){baseline[key]=revision;continue}
    const parts=[];
    for(let i=0;i<head.count;i++){
      const id=i===0?'0':head.revision+'-'+i;
      const r=wire[prefix+id];
      if(!r||r.id!==id||r.revision!==head.revision||r.count!==head.count||typeof r.body!=='string'||r.body.length>packSize)break;
      parts.push(r.body);
    }
    if(parts.length!==head.count)continue;
    const contents=parts.join('');
    if(await digest(contents)!==head.revision)continue;
    const value=JSON.parse(contents);
    if(containsCredential(value))continue;
    apply.push({address:a,value,before:revision});baseline[key]=head.revision;
  }
  return {outgoing,apply,baseline};
}
export function listExtensionValues(library,prefs){
  const entries=Object.create(null),put=(a,v)=>{entries[JSON.stringify(a)]=v};
  if(library?.extension?.id!=='tavern-helper')return entries;
  for(const row of library.scripts??[]){
    if(!row.id||typeof row.content!=='string')continue;
    const {enabled,...data}=row;put(['script',row.id],data);
  }
  if(library.registry&&Object.keys(library.registry).length)put(['registry'],library.registry);
  for(const [key,raw] of Object.entries(prefs)){
    let a;try{a=JSON.parse(key)}catch{continue}
    if(!Array.isArray(a)||a[1]!=='tavern-helper')continue;
    const address=a[0]==='chat-extension-vars'?['vars',a[2]]:a[0]==='chat-extension-shared'?['shared',a[2],a[3]]:null;
    if(addressAllowed(address))put(address,JSON.parse(raw));
  }
  return entries;
}
export function applyExtensionPreference(library,prefs,address,value){
  const [kind,id,room]=address;
  if(kind==='script'){
    if(value!==null&&(value.id!==id||typeof value.name!=='string'||typeof value.content!=='string'||value.messageId!==undefined))throw Error('同步脚本格式无效');
    const rows=library.scripts??=[],i=rows.findIndex(s=>s.id===id);
    if(value===null){if(i>=0)rows.splice(i,1)}
    else if(i>=0)rows[i]={...value,enabled:false};else rows.push({...value,enabled:false});
    library.scripts=rows;return;
  }
  if(kind==='registry'){
    library.registry=value??{};
    for(const s of library.scripts??[])if(s.originPackage)s.enabled=false;
    return;
  }
  const k=JSON.stringify(kind==='vars'?['chat-extension-vars','tavern-helper',id]:['chat-extension-shared','tavern-helper',id,room]);
  if(value===null)delete prefs[k];else prefs[k]=JSON.stringify(value);
}
export async function runExtensionTransfer(library,prefs,previous,wire,publish,openVault){
  if(library?.extension?.id!=='tavern-helper')return null;
  const entries=listExtensionValues(library,prefs);
  const vault=openVault('tavern-helper');
  try{
    const keys=new Set([...Object.keys(entries),...Object.keys(previous)]);
    for(const [key,row] of Object.entries(wire))if(key.endsWith('/0')&&addressAllowed(row?.address))keys.add(JSON.stringify(row.address));
    for(const [bucket,name] of await vault.portableKeys([...buckets]))keys.add(JSON.stringify(['vault',bucket,name]));
    const webKey={bucket:'web-storage',name:'local'};
    const web=await vault.execute({...webKey,action:'read'});
    const webValues=new Map(web?.value??[]);let webChanged=false;
    for(const [name,value] of webValues){
      const a=['web',name];if(!addressAllowed(a))continue;
      const k=JSON.stringify(a);entries[k]=value;keys.add(k);
    }
    const plan={outgoing:{},apply:[],baseline:{...previous}};
    // Only one vault value is materialised at a time, including multi-megabyte binaries.
    for(const k of keys){
      const address=JSON.parse(k);
      if(!addressAllowed(address)||address[0]==='layer')continue;
      const [kind,bucket,name]=address,isVault=kind==='vault';
      const record=isVault?await vault.execute({bucket,name,action:'read'}):null;
      const local=isVault?(record?{[k]:record.value}:{}):entries;
      const row=await reconcileExtensionRows(local,{[k]:previous[k]},wire,publish,[k]);
      Object.assign(plan.outgoing,row.outgoing);
      if(row.baseline[k]!==undefined)plan.baseline[k]=row.baseline[k];
      for(const edit of row.apply){
        if(isVault)await vault.execute({action:edit.value===null?'remove':'write',bucket,name,value:edit.value,revision:record?.revision??null});
        else if(kind==='web'){
          if(edit.value===null)webValues.delete(bucket);else if(typeof edit.value==='string')webValues.set(bucket,edit.value);else throw Error('脚本偏好格式无效');
          webChanged=true;
        }else plan.apply.push(edit);
      }
    }
    if(webChanged)await vault.execute({...webKey,action:'write',value:[...webValues],revision:web?.revision??null});
    const next={...library,scripts:(library.scripts??[]).map(r=>({...r}))},nextPrefs={...prefs};
    let libraryChanged=false;const changedPrefs=[];
    for(const {address,value} of plan.apply){
      const [kind,bucket,name]=address;
      applyExtensionPreference(next,nextPrefs,address,value);
      if(kind==='script'||kind==='registry')libraryChanged=true;
      else changedPrefs.push(JSON.stringify(kind==='vars'?['chat-extension-vars','tavern-helper',bucket]:['chat-extension-shared','tavern-helper',bucket,name]));
    }
    return {outgoing:plan.outgoing,baseline:plan.baseline,library:libraryChanged?{scripts:next.scripts,registry:next.registry??{}}:null,
      prefs:Object.fromEntries(changedPrefs.map(k=>[k,nextPrefs[k]??null]))};
  }finally{vault.close()}
}


/** Only the explicit LAN exchange can offer an installable manifest. Peer code stays inert until reviewed. */
export async function runManualExtensionTransfer(library,prefs,previous,wire,publish,openVault){
  const address=['layer','manifest'], k=JSON.stringify(address);
  const valid=m=>m?.schema==='kivotos.chat-extension.v1'&&[m.id,m.name,m.runtime].every(v=>typeof v==='string'&&v.trim())&&new TextEncoder().encode(JSON.stringify(m)).length<=1024*1024*1024;
  const local=library?.extension, available=valid(local);
  const layer=await reconcileExtensionRows(available?{[k]:local}:{},previous,wire,available&&publish,[k]);
  const offer=layer.apply[0]?.value;
  const pending=valid(offer)?offer:null;
  const stageScripts=!local&&pending?.id==='tavern-helper';
  const host=stageScripts?{...library,extension:{id:'tavern-helper'}}:library;
  const rest=await runExtensionTransfer(host,prefs,previous,wire,publish&&!stageScripts,openVault);
  const baseline={...previous,...rest?.baseline};
  // An offered update has not replaced the local executable. Remember the local
  // revision so a waiting-for-review offer does not get overwritten on the next poll.
  if(available)baseline[k]=await digest(jsonStable(local));else delete baseline[k];
  return {outgoing:{...rest?.outgoing,...layer.outgoing},baseline,library:rest?.library??null,prefs:rest?.prefs??{},offer:pending};
}
