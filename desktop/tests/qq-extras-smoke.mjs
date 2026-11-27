import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {createServer} from 'node:http';
import {createInterface} from 'node:readline';
import {fileURLToPath} from 'node:url';
import {build} from 'vite';
import vue from '@vitejs/plugin-vue';

export async function runQqSmoke(cdp, serverDir) {
  const component=fileURLToPath(new URL('../src/QqExtras.vue',import.meta.url)).replaceAll('\\','/');
  const mount=[
    "import {createApp} from 'vue';",
    'import Extras from '+JSON.stringify(component)+';',
    "window.localRpc=async body=>(await fetch('/rpc',{method:'POST',body:JSON.stringify(body)})).json();",
    "createApp(Extras,{route:{id:'route',peer:'20000',revision:2,allowedUsers:['20000']},server:'fixture'}).mount('#app');",
  ].join('\n');
  const entry=fileURLToPath(import.meta.url).replaceAll('\\','/');
  const built=await build({configFile:false,logLevel:'silent',define:{'process.env.NODE_ENV':'"production"'},plugins:[vue(),{
    name:'qq-ui-fixture', enforce:'pre',
    load(id){
      if(id.replaceAll('\\','/')===entry)return mount;
      if(id.replaceAll('\\','/').endsWith('/src/remoteBackend.ts'))return "export const remoteRpc=(service,body)=>{if(service!=='qq')throw Error(service);return window.localRpc(body)}";
    }
  }],build:{write:false,lib:{entry,formats:['es'],fileName:'fixture'}}});
  const bundle=(Array.isArray(built)?built[0]:built).output.find(f=>f.type==='chunk').code;
  const child=spawn('python',['-B','-u','-X','utf8',fileURLToPath(new URL('./qq-fixture.py',import.meta.url)),serverDir],{stdio:['pipe','pipe','inherit']});
  const waiting=[];
  createInterface({input:child.stdout}).on('line',line=>waiting.shift()?.(line));
  const stub=createServer(async(req,res)=>{
    if(req.url==='/bundle.js'){res.setHeader('Content-Type','application/javascript');res.end(bundle);return;}
    if(req.url==='/rpc'&&req.method==='POST'){
      const chunks=[];for await(const chunk of req)chunks.push(chunk);
      const result=new Promise(resolve=>waiting.push(resolve));
      child.stdin.write(Buffer.concat(chunks).toString()+'\n');
      res.setHeader('Content-Type','application/json');res.end(await result);return;
    }
    res.setHeader('Content-Type','text/html');res.end('<meta charset="utf-8"><div id="app"></div><script>window.onerror=(err)=>document.body.append(String(err));window.onunhandledrejection=e=>document.body.append(String(e.reason))</script><script type="module" src="/bundle.js"></script>');
  });
  try{
    await new Promise(resolve=>stub.listen(0,'127.0.0.1',resolve));
    await cdp('Page.navigate',{url:'http://127.0.0.1:'+stub.address().port+'/'});
    let ready=false;
    for(let i=0;i<80&&!ready;i++){
      await new Promise(r=>setTimeout(r,125));
      ready=(await cdp('Runtime.evaluate',{expression:"!!document.querySelector('.qq-resources fieldset')"})).result?.result.value;
    }
    if(!ready)throw Error(JSON.stringify(await cdp('Runtime.evaluate',{expression:"location.origin+' / '+document.body.innerText.slice(0,1000)"})));
    const verify=async()=>{
      const wait=async(fn,label)=>{
        for(let i=0;i<100;i++){if(fn())return;await new Promise(r=>setTimeout(r,30));}
        throw Error(label+' / '+document.body.innerText);
      };
      const buttons=()=>[...document.querySelectorAll('button')];
      const click=async(label)=>{
        const node=()=>buttons().find(b=>b.innerText===label&&!b.matches(':disabled'));
        await wait(node,label);node().click();await new Promise(r=>setTimeout(r,60));
      };
      const has=t=>document.body.innerText.includes(t);
      const body=document.querySelector('[placeholder="提醒内容"]');
      const input=text=>{body.value=text;body.dispatchEvent(new Event('input',{bubbles:true}));};
      const rpc=(action,fields={})=>window.localRpc({routeId:'route',action,...fields});
      input('检查一份报告');await click('核对时间');
      await wait(()=>has('确认并安排'),'preview');if((await rpc('reminder-list')).items.length)throw Error('Preview wrote a reminder');
      await click('确认并安排');await wait(()=>has('修改或改期'),'receipt');
      const first=(await rpc('reminder-list')).items[0];if(first.state!=='scheduled')throw Error('Missing scheduled receipt');
      await click('修改或改期');input('修改后的事项');await click('核对时间');await click('确认并安排');
      const edited=(await rpc('reminder-list')).items[0];
      if(edited.body!=='修改后的事项'||edited.id!==first.id||edited.revision<=first.revision)throw Error('Edit receipt did not match');
      await click('修改或改期');await rpc('fixture-expire');await click('刷新');await wait(()=>has('过期')&&!has('退出编辑'),'expired edit discarded');
      await click('表情审核');await click('生成一批 AI 建议');
      await wait(()=>!!document.querySelector('dialog[open]'),'consent');
      if((await rpc('sticker-review-list')).batchId)throw Error('Started before confirmation');
      await click('确认');await rpc('fixture-analyze');await click('刷新');
      await wait(()=>has('你好')&&has('挥手问候'),'visible proposal');await click('查看原图');
      await wait(()=>document.querySelector('.qq-sticker-preview')?.naturalWidth===1,'original image');
      await click('下一张');await click('上一张');
      const label=[...document.querySelectorAll('label')].find(el=>el.innerText.includes('同时启用这张素材'));
      label.querySelector('input').click();await click('应用建议');await click('确认');
      await wait(()=>has('1 / 1'),'single remaining item');
      if([...document.querySelectorAll('label')].find(el=>el.innerText.includes('同时启用这张素材')).querySelector('input').checked)throw Error('Enable leaked to next item');
      await click('保留原样');await click('确认');
      const reviews=(await rpc('sticker-review-list')).items, images=(await rpc('sticker-list')).items;
      if(reviews.map(r=>r.state).sort().join()!=='accepted,rejected')throw Error('Individual responses were lost');
      const accepted=reviews.find(r=>r.state==='accepted').id,rejected=reviews.find(r=>r.state==='rejected').id;
      if(!images.find(r=>r.id===accepted).enabled||images.find(r=>r.id===rejected).enabled)throw Error('Wrong image enabled');
      return true;
    };
    const outcome=await cdp('Runtime.evaluate',{expression:'('+verify+')()',awaitPromise:true,returnByValue:true});
    assert.equal(outcome.result?.result.value,true,JSON.stringify(outcome));
    console.log('QQ WebView reminder preview, exact edit receipt, expiry, original image and two independent sticker decisions passed.');
  } finally {
    child.stdin.end();stub.closeAllConnections();stub.close();
  }
}
