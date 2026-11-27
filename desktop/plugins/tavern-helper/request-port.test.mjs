import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import vm from 'node:vm';

const desktop=new URL('../../src-tauri/src/chat-panel.html',import.meta.url);
const android=new URL('../../../../ArduinoProject/app/src/main/assets/chat-panel.html',import.meta.url);
// The Android repository is a sibling of the desktop application on the development host.
function exercise(html,rights,script) {
  let start;const sent=[],parent={};
  const globals={parent,window:{addEventListener(){}},document:{body:{},querySelector(){return {}}},ResizeObserver:class{observe(){}},
    addEventListener(event,fn){if(event==='message')start=fn},setTimeout,clearTimeout};
  const code=html.split('<script>').at(-1).split('</script>')[0];
  // Capture the exact public host object before bootstrapping the separately tested ES module.
  vm.runInNewContext(code.slice(0,code.indexOf(' const run=async(source)'))+'globalThis.testHost=ctx;});',globals);
  const port={postMessage(v){sent.push(v)}};
  start({source:parent,ports:[port],data:{rights,script,context:{}}});
  return {host:globals.testHost,sent,port};
}
for(const [platform,path] of [['windows',desktop],['android',android]]){
  let html;
  try{html=readFileSync(path,'utf8')}catch(e){if(platform==='windows')throw e}
  test(platform+' opaque port denies ungranted scripts and every message floor',{skip:!html},()=>{
    for(const [rights,script] of [[{request:false},{}],[{request:true},{messageId:'m1'}]]){
      const {host,sent}=exercise(html,rights,script);
      assert.throws(()=>host.registerRequestHook({before(){return {tools:[]}}}),/授权/);assert.equal(sent.length,0);
    }
  });
  test(platform+' independent request protocol deregisters callbacks and preserves null',{skip:!html},async()=>{
    const {host,port,sent}=exercise(html,{request:true},{});
    const stop=host.registerRequestHook({before:()=>null,after:r=>({text:r.text+'!'})});
    assert.deepEqual(Array.from(sent[0].value.slots,s=>s.phase),['before','after']);
    port.onmessage({data:{kind:'request',id:1,index:1,value:{}}});
    port.onmessage({data:{kind:'response',id:2,index:2,value:{text:'A'}}});
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(sent.find(r=>r.id===1).value,null);assert.equal(sent.find(r=>r.id===2).value.text,'A!');
    assert.equal(host.features.fetchBridgeTimeout,4500);
    port.onmessage({data:{kind:'hookWait',value:8000}});
    assert.equal(host.features.fetchBridgeTimeout,8000);
    stop();assert.equal(sent.at(-1).value.slots.length,0);
  });
}
