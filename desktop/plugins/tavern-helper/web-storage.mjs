// An opaque script iframe cannot use the application's origin storage. Commit only
// key operations to the extension vault so independent frames can edit different keys.
export function installWebStorage(host,observe,scope=globalThis){
  const signal='kivotos:tavern-helper:web-storage',address={bucket:'web-storage',name:'local'};
  const limit=5*1024*1024/2;
  let local=new Map(),revision=null,queue=[],draining=null;
  const session=new Map();
  const units=data=>{let n=0;for(const [k,v] of data)n+=k.length+v.length;return n};
  function apply(data,{key,value}){
    if(key===null)data.clear();else if(value===null)data.delete(key);else data.set(key,value);
  }
  function refresh(record){
    revision=record?.revision??null;local=new Map(record?.value??[]);
    for(const op of queue)apply(local,op);
  }
  const read=()=>host.request('storage',{...address,action:'read'});
  function flush(){
    if(draining)return draining;
    const work=async()=>{
      let collisions=0;
      while(queue.length){
        const count=queue.length,expected=revision,snapshot=[...local];
        try{
          const saved=await host.request('storage',{...address,action:'write',value:snapshot,revision:expected});
          revision=saved.revision;const batch=queue.splice(0,count);collisions=0;
          host.post('event',{name:signal,args:[batch.length===1?batch[0].key:null]});
        }catch(e){
          const record=await read();
          if((record?.revision??null)===expected||++collisions>12)throw e;
          refresh(record);
          if(units(local)>limit)throw new DOMException('脚本存储空间已满','QuotaExceededError');
        }
      }
    };
    draining=work().then(()=>{
      draining=null;
      if(queue.length)return flush();
    },e=>{draining=null;throw e});
    return draining;
  }
  function facade(persistent){
    const map=()=>persistent?local:session;
    const change=(key,value)=>{
      const data=map(),old=key===null?null:data.get(key)??null;
      if(key===null?!data.size:old===value)return;
      if(value!==null&&units(data)+(old===null?key.length:0)+value.length-(old?.length??0)>limit)throw new DOMException('脚本存储空间已满','QuotaExceededError');
      const op={key,value};apply(data,op);
      if(persistent){queue.push(op);flush().catch(e=>{const output=scope.document?.querySelector('output');if(output)output.textContent=String(e)})}
    };
    const api=Object.create(scope.Storage?.prototype??null);
    Object.defineProperties(api,{
      length:{get:()=>map().size},key:{value:i=>[...map().keys()][Number(i)>>>0]??null},
      getItem:{value:k=>map().get(String(k))??null},setItem:{value:(k,v)=>change(String(k),String(v))},
      removeItem:{value:k=>change(String(k),null)},clear:{value:()=>change(null,null)}
    });
    const instance=Object.create(api);
    return new Proxy(instance,{
      get:(t,k,r)=>typeof k==='string'&&!(k in api)?map().get(k):Reflect.get(t,k,r),
      has:(t,k)=>Reflect.has(t,k)||map().has(k),
      set(_t,k,v){if(typeof k!=='string')return false;change(k,String(v));return true},
      deleteProperty(_t,k){if(typeof k==='string')change(k,null);return true},
      ownKeys:()=>[...map().keys()].filter(k=>!(k in api)),
      getOwnPropertyDescriptor:(_t,k)=>map().has(k)&&!(k in api)?{configurable:true,enumerable:true,writable:true,value:map().get(k)}:undefined
    });
  }
  const storage=facade(true);
  Object.defineProperties(scope,{localStorage:{value:storage,configurable:true},sessionStorage:{value:facade(false),configurable:true}});
  let notified=Promise.resolve();
  observe(signal,key=>{
    notified=notified.catch(()=>{}).then(async()=>{
      if(draining)await draining;
      const stamp=revision,old=key===null?null:local.get(key)??null;
      const record=await read();
      if(stamp!==revision||record?.revision===revision)return;
      refresh(record);
      if(typeof scope.StorageEvent==='function'){
        const event=new scope.StorageEvent('storage',{key,oldValue:old,newValue:key===null?null:local.get(key)??null,url:scope.location.href});
        Object.defineProperty(event,'storageArea',{value:storage});scope.dispatchEvent(event);
      }
    });return notified;
  });
  return {ready:async()=>refresh(await read()),flush};
}
