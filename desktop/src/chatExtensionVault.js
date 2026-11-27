// Runs in the host page. The sandbox only receives results for its installed extension.
export function storedBytes(value){
  let bytes=0;
  const visited=new Set(), pending=[value],encoder=new TextEncoder();
  while(pending.length){
    const item=pending.pop();bytes+=1;
    if(typeof item==='string')bytes+=encoder.encode(item).length;
    else if(typeof item==='bigint')bytes+=item.toString().length;
    else if(typeof item==='number')bytes+=8;
    else if(item&&typeof item==='object'&&!visited.has(item)){
      visited.add(item);
      if(item instanceof Blob)bytes+=item.size;
      else if(item instanceof ArrayBuffer)bytes+=item.byteLength;
      else if(ArrayBuffer.isView(item))pending.push(item.buffer);
      else if(item instanceof Date)bytes+=8;
      else if(item instanceof Map)for(const [k,v] of item){pending.push(k,v)}
      else if(item instanceof Set)for(const v of item)pending.push(v);
      else if(Array.isArray(item)||[Object.prototype,null].includes(Object.getPrototypeOf(item))){
        for(const k of Object.keys(item))pending.push(k,item[k]);
      }else throw Error('不支持保存这种数据类型');
    }
  }
  return bytes;
}
export function createExtensionVault(extensionId) {
  let opening;
  function database() {
    if (!opening) opening = new Promise((resolve,reject)=>{
      const request=indexedDB.open('kivotos-chat-extension-data',2);
      request.onupgradeneeded=()=>{
        request.result.createObjectStore('usage');
        if(!request.result.objectStoreNames.contains('records'))request.result.createObjectStore('records',{keyPath:['extension','bucket','name']});
      };
      request.onerror=()=>{opening=undefined;reject(request.error)};
      request.onsuccess=()=>{
        const db=request.result;
        db.onversionchange=()=>{db.close();opening=undefined};
        resolve(db);
      };
    });
    return opening;
  }
  async function execute(request) {
    const {action,bucket,name}=request;
    if (!['read','write','remove'].includes(action) || typeof bucket!=='string' || !/^[a-z0-9-]{1,40}$/.test(bucket)
        || typeof name!=='string' || !name || name.length>256) throw Error('扩展记录地址无效');
    const size=action==='write'?storedBytes(request.value):0;
    if (action==='write' && (request.value===undefined || size>1024*1024*1024)) throw Error('扩展记录过大或为空');
    const db=await database();
    return new Promise((resolve,reject)=>{
      let result=null, failure;
      const tx=db.transaction(['records','usage'],action==='read'?'readonly':'readwrite');
      tx.onabort=()=>reject(failure??tx.error??Error('扩展记录未保存'));
      tx.oncomplete=()=>{if(action!=='read'&&typeof localStorage!=='undefined')try{localStorage.setItem('chat-extension-vault-clock',crypto.randomUUID())}catch{}resolve(result)};
      const store=tx.objectStore('records');
      const key=[extensionId,bucket,name];
      const lookup=store.get(key);
      lookup.onsuccess=()=>{
        const previous=lookup.result;
        const revision=previous?.revision??null;
        if (action==='read'){result=previous?{value:previous.value,revision}:null;return}
        if ('revision' in request && request.revision!==revision) {
          failure=Error('扩展记录已被其他脚本修改，请重新读取');tx.abort();return;
        }
        const usage=tx.objectStore('usage');
        const commit=totals=>{
          try{
            const old=previous?(previous.size??storedBytes(previous.value)):0;
            const bytes=totals.bytes-old+size, count=totals.count+(action==='remove'?-(previous?1:0):previous?0:1);
            if(action==='write'&&((bytes>2*1024*1024*1024&&bytes>totals.bytes)||(count>4096&&count>totals.count)))throw Error('扩展存储配额已满');
            usage.put({bytes,count},extensionId);
            if(action==='remove'){store.delete(key);result=!!previous;return}
            const next=crypto.randomUUID();
            store.put({extension:extensionId,bucket,name,revision:next,size,value:request.value});result={revision:next};
          }catch(e){failure=e;tx.abort()}
        };
        const totals=usage.get(extensionId);
        totals.onsuccess=()=>{
          if(totals.result){commit(totals.result);return}
          let count=0,bytes=0;
          const scan=store.openCursor(IDBKeyRange.bound([extensionId],[extensionId,[]]));
          scan.onsuccess=()=>{try{const c=scan.result;if(!c){commit({bytes,count});return}
            bytes+=c.value.size??storedBytes(c.value.value);count++;c.continue()}catch(e){failure=e;tx.abort()}};
        };
      };
    });
  }
  async function portableKeys(buckets) {
    const db=await database(),values=[];
    return new Promise((resolve,reject)=>{
      const tx=db.transaction('records','readonly');
      tx.oncomplete=()=>resolve(values);
      tx.onabort=()=>reject(tx.error);
      const store=tx.objectStore('records');
      for(const bucket of buckets){
        const prefix=[extensionId,bucket];
        const query=store.openKeyCursor(IDBKeyRange.bound(prefix,[...prefix,[]],false,true));
        query.onsuccess=()=>{const cursor=query.result;if(cursor){values.push(cursor.primaryKey.slice(1));cursor.continue()}};
      }
    });
  }
  async function purge(scope,id,keepSource=false){
    let sourceId=id;
    if(typeof id==='string'&&id.startsWith('card:'))try{sourceId=JSON.parse(id.slice(5))[1]??id}catch{}
    if(!['extension','script','role'].includes(scope)||(!id&&scope!=='extension'))throw Error('清理范围无效');
    const db=await database();
    return new Promise((resolve,reject)=>{
      const tx=db.transaction(['records','usage'],'readwrite'),store=tx.objectStore('records');
      tx.oncomplete=()=>resolve(true);tx.onabort=()=>reject(tx.error);
      const c=store.openKeyCursor(IDBKeyRange.bound([extensionId],[extensionId,[]]));
      c.onsuccess=()=>{const row=c.result;if(!row)return;
        const [,bucket,name]=row.primaryKey;
        if(scope==='extension'||scope==='script'&&(['script-buttons','card-script-state'].includes(bucket)&&name===id||!keepSource&&['audio','script-info'].includes(bucket)&&[id,sourceId].includes(name))||
          scope==='role'&&['message-pages','st-chat','worldbook-timing'].includes(bucket)&&[id+':dialogue',id+':story'].includes(name))store.delete(row.primaryKey);
        row.continue()};
      tx.objectStore('usage').delete(extensionId);
    })
  }
  return {execute,portableKeys,purge,close(){opening?.then(db=>db.close()).catch(()=>{});opening=undefined}};
}
