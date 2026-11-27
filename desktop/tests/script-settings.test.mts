import test from 'node:test';
import assert from 'node:assert/strict';
import {addons,acknowledgeGrant,acknowledgeGrants,grantNotice,save,exportScriptTree,restoreScriptTree,panelHeightLimit} from '../src/chatExtensions.ts';

test('tree backup round trip preserves groups and revocations track each right independently',()=>{
  const map=new Map<string,string>();const old=addons.value;
  const original=Object.getOwnPropertyDescriptor(globalThis,'localStorage');
  Object.defineProperty(globalThis,'localStorage',{configurable:true,value:{
    getItem:(k:string)=>map.get(k)??null,setItem:(k:string,v:string)=>map.set(k,v),removeItem:(k:string)=>map.delete(k)
  }});
  try{
    const extension={id:'native',schema:'kivotos.chat-extension.v1',name:'Example',runtime:'initial runtime'};
    const row={id:'a',name:'a',content:'old',enabled:true};
    save({extension,scripts:[row],registry:{folders:{global:['a']}}});
    const before=JSON.parse(JSON.stringify(exportScriptTree()));
    map.set('kivotos.extension.grant.a',JSON.stringify({request:true,switch:true}));
    save({...addons.value,scripts:[{...row,content:'revised'}]});
    assert.equal(grantNotice.value,true);
    acknowledgeGrant('b','request');assert.equal(grantNotice.value,true);
    acknowledgeGrant('a','request');assert.equal(grantNotice.value,true);
    acknowledgeGrant('a','switch');assert.equal(grantNotice.value,false);
    assert.equal(map.has('chat-extension-grant-notice'),false);
    assert.throws(()=>restoreScriptTree({...before,scripts:[row,row]}));
    assert.equal(addons.value.scripts[0]?.content,'revised');
    restoreScriptTree(before);assert.deepEqual(JSON.parse(JSON.stringify(exportScriptTree())),before);
    map.set('chat-extension-grant-notice','1');acknowledgeGrants();assert.equal(map.has('chat-extension-grant-notice'),false);
    assert.deepEqual([NaN,0,400,900].map(panelHeightLimit),[260,260,400,720]);
  }finally{
    addons.value=old;
    if(original)Object.defineProperty(globalThis,'localStorage',original);else Reflect.deleteProperty(globalThis,'localStorage');
  }
});
