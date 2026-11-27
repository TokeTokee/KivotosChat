import assert from 'node:assert/strict';
import test from 'node:test';
import {readFile} from 'node:fs/promises';
import {runInNewContext} from 'node:vm';
import {join} from 'node:path';
import {buildManifests,DIST,fileNameFor,report} from '../plugins/deepseek-armor/build.mjs';
import {LIMITS,manifestBytes,utf8,validateManifest,validatePatch} from '../plugins/deepseek-armor/manifest.mjs';
import {FAMILY} from '../plugins/deepseek-armor/presets.mjs';

const manifests=buildManifests();
const byId=new Map(manifests.map(manifest=>[manifest.id,manifest]));
const armor=(key:string)=>byId.get('kivotos.armor.'+key)!;
/** 跨 vm 上下文的对象原型不同，比较前先转回本域普通对象。 */
const plain=(value:any)=>JSON.parse(JSON.stringify(value));

/** 与宿主相同的执行方式：独立上下文、350 ms 预算、函数体直接字符串。 */
function hook(manifest:any,phase:string,event:any){
  const source=`(function(event){'use strict';\n${manifest.hooks[phase]}\n})(event)`;
  return runInNewContext(source,{event:structuredClone(event)},{timeout:350});
}

function beforeEvent(rows?:any[]){
  const info='此模式用于线下剧情和当面聊天。按已发生的内容延续场景，避免替用户决定重大行动。\n你扮演雨宫。角色设定：话少，习惯用短句。';
  return {
    phase:'beforeRequest',method:'POST',resource:'chat/completions',seq:17,lastPatchId:null,
    url:'https://api.deepseek.com/v1/chat/completions',
    headers:{'content-type':'application/json',accept:'*/*'},
    body:{model:'deepseek-chat',stream:true,messages:rows??[
      {role:'system',content:info},
      {role:'user',content:'门没锁，她站在窗边。'},
      {role:'assistant',content:'「你来了。」她没有回头。'},
      {role:'user',content:'我走过去，把手放在她肩上。'},
    ]},
  };
}

function afterEvent(text:string){return {phase:'afterResponse',model:'deepseek-chat',text,seq:17,reasoning:'',toolCalls:[]}}

test('四份清单都满足宿主清单规则',()=>{
  assert.equal(manifests.length,4);
  const ids=new Set<string>();
  for(const manifest of manifests){
    assert.deepEqual(validateManifest(manifest),[],manifest.id);
    assert.equal(manifest.schema,'kivotos.plugin.v2');
    assert.ok(ids.add(manifest.id),'清单 id 不能重复');
    const bytes=manifestBytes(manifest);
    assert.ok(bytes<=LIMITS.manifestBytes,`${manifest.id} 清单 ${bytes} 字节超过 16 KiB`);
    for(const [phase,body] of Object.entries<string>(manifest.hooks)){
      const used=utf8(body);
      assert.ok(used<=LIMITS.hookBytes,`${manifest.id} ${phase} ${used} 字节超过 ${LIMITS.hookBytes}`);
      assert.ok(used>0);
    }
    assert.equal(manifest.effects.traceFinish,true,'开启 traceFinish 才能看到结束原因');
  }
  assert.deepEqual(report(armor('strict')).id,'kivotos.armor.strict');
});

test('钩子只使用宿主引擎能跑的同步语法',()=>{
  for(const manifest of manifests){
    for(const [phase,body] of Object.entries<string>(manifest.hooks)){
      assert.doesNotMatch(body,/\bawait\b|\basync\b|\bPromise\b|\bfetch\s*\(|\bdocument\b|\bwindow\b|\bimport\b|\brequire\s*\(/,`${manifest.id} ${phase}`);
      assert.doesNotMatch(body,/export\s+default|<\/?\w+>/,'清单脚本里不能出现模块导出或 HTML');
    }
  }
});

test('top 位置把协议放在系统段最前面，且原有消息顺序不变',()=>{
  const manifest=armor('immersive');
  const event=beforeEvent();
  const original=structuredClone(event.body.messages);
  const patch:any=hook(manifest,'beforeRequest',event);
  assert.deepEqual(validatePatch(patch),[]);

  assert.equal(patch.messages.length,original.length+1);
  assert.equal(patch.messages[0].role,'system');
  assert.ok(String(patch.messages[0].content).startsWith(FAMILY));
  assert.deepEqual(plain(patch.messages.slice(1)),original);
  assert.equal(patch.temperature,0.95);
  assert.equal(patch.top_p,0.95);
  assert.match(patch.patchId,/^immersive-[ab]$/);
});

test('recency 位置只加一条收尾系统消息',()=>{
  const patch:any=hook(armor('strict'),'beforeRequest',beforeEvent());
  assert.deepEqual(validatePatch(patch),[]);
  assert.equal(patch.messages.length,5);
  const last=patch.messages[4];
  assert.equal(last.role,'system');
  assert.ok(last.content.startsWith(FAMILY));
  assert.equal(patch.messages[0].role,'system');
  assert.ok(!String(patch.messages[0].content).includes('叙事协议'),'recency 模式不占用开头系统位');
});

test('dual 位置的收尾句插在末尾系统说明之前，并随 patchId 轮换措辞',()=>{
  const manifest=armor('director');
  const rows:any[]=[
    {role:'system',content:'你扮演雨宫。'},
    {role:'user',content:'再说一遍。'},
    {role:'system',content:'本轮按 messages 数组返回，含 speakerId。'},
  ];
  const first:any=hook(manifest,'beforeRequest',beforeEvent(rows));
  assert.deepEqual(validatePatch(first),[]);
  assert.equal(first.messages.length,5);
  assert.ok(String(first.messages[0].content).startsWith(FAMILY),'开头注入完整协议');
  assert.equal(first.messages[4].role,'system');
  assert.equal(first.messages[4].content,rows[2].content,'末尾系统说明仍在最后');
  const nudgeA=String(first.messages[3].content);
  assert.ok(nudgeA.startsWith(FAMILY));

  const second:any=hook(manifest,'beforeRequest',{...beforeEvent(rows),lastPatchId:first.patchId});
  const nudgeB=String(second.messages[3].content);
  assert.notEqual(nudgeB,nudgeA,'下一轮换一句收尾语');
  assert.match(second.patchId,/-b$/);
});

test('同一协议的第二次请求不再追加消息，只补采样参数',()=>{
  const manifest=armor('director');
  const first:any=hook(manifest,'beforeRequest',beforeEvent());
  const again:any=hook(manifest,'beforeRequest',{...beforeEvent(),body:{...beforeEvent().body,messages:first.messages}});
  assert.equal(again.messages,undefined,'续写分片不再追加系统消息');
  assert.equal(again.temperature,1,'分片沿用同一温度');
  assert.deepEqual(validatePatch(again),[]);
  const familyCount=(rows:any[])=>rows.filter(row=>String(row.content).indexOf(FAMILY)>=0).length;
  assert.equal(familyCount(first.messages),2,'作者席在开头与收尾各一条');
});

test('两份预设同时启用也只保留先注入的那一份',()=>{
  const first:any=hook(armor('mature'),'beforeRequest',beforeEvent());
  for(const manifest of manifests){
    const rows=first.messages;
    const second:any=hook(manifest,'beforeRequest',{...beforeEvent(),body:{...beforeEvent().body,messages:rows}});
    assert.equal(second&&second.messages,undefined,manifest.id+' 不应再叠加一段协议');
  }
});

test('达到条数或字节上限时放弃本次补丁',()=>{
  const long=(n:number)=>Array.from({length:n},(_,index)=>({role:index%2?'assistant':'user',content:'第'+index+'句。'}));
  assert.equal(hook(armor('immersive'),'beforeRequest',beforeEvent(long(100))),null,'已满 100 条');
  assert.equal(hook(armor('director'),'beforeRequest',beforeEvent(long(99))),null,'dual 再加一条会超过 100 条');
  assert.notEqual(hook(armor('immersive'),'beforeRequest',beforeEvent(long(99))),null,'99 条仍可加一条');

  const huge=[{role:'system',content:'长'.repeat(80000)}];
  assert.equal(hook(armor('immersive'),'beforeRequest',beforeEvent(huge)),null,'合计字节超限时不注入');
  huge.push({role:'user',content:'长'.repeat(39000)});
  huge.push({role:'user',content:'长'.repeat(39000)});
  const roomy=[{role:'user',content:'短句。'},{role:'system',content:'长'.repeat(230000)}];
  assert.equal(hook(armor('immersive'),'beforeRequest',beforeEvent(roomy)),null,'剩余预算不足时不注入');
});

test('消息带额外字段或非字符串正文时整轮放弃补丁',()=>{
  const named:any[]=[{role:'system',content:'设定'},{role:'user',content:'你好',name:'阿风'}];
  assert.equal(hook(armor('immersive'),'beforeRequest',beforeEvent(named)),null);
  const structured:any[]=[{role:'assistant',content:null,tool_calls:[]}];
  assert.equal(hook(armor('immersive'),'beforeRequest',beforeEvent(structured)),null);
  const tool:any[]=[{role:'system',content:'设定'},{role:'tool',content:'结果'}];
  assert.equal(hook(armor('immersive'),'beforeRequest',beforeEvent(tool)),null);
});

test('afterResponse 只做投递修复，不触碰正文内容',()=>{
  const manifest=armor('director');
  const body='{"story":"她把杯子放下。","phoneMessage":"","sceneUpdate":null}';

  assert.deepEqual(plain(hook(manifest,'afterResponse',afterEvent('```json\n'+body+'\n```'))),{text:body});
  assert.deepEqual(plain(hook(manifest,'afterResponse',afterEvent('好的，'+body))),{text:body});
  assert.deepEqual(plain(hook(manifest,'afterResponse',afterEvent(body+'\n（注：以上为虚构内容）'))),{text:body});
  assert.deepEqual(
    plain(hook(manifest,'afterResponse',afterEvent('{“story”:“走吧。”,}'))),
    {text:'{"story":"走吧。"}'},
    '弯引号与尾逗号被修成合法 JSON',
  );
  assert.equal(
    hook(manifest,'afterResponse',afterEvent('{"story":"她说“走吧”，然后关灯。"}')),
    null,
    '正文里本来就有的弯引号不改',
  );
  assert.equal(hook(manifest,'afterResponse',afterEvent(body)),null,'无变化时不返回补丁');
  assert.equal(hook(manifest,'afterResponse',afterEvent('好的，那我们继续。')),null,'口语不受开场词规则影响');
  assert.equal(hook(manifest,'afterResponse',afterEvent('她把杯子放下，没有回头。')),null);
  assert.equal(hook(manifest,'afterResponse',afterEvent('   ')),null);
});

test('afterResponse 不改动宿主要求的结构化正文',()=>{
  const manifest=armor('mature');
  const group=JSON.stringify({messages:[{speakerId:'member-a',text:'明天见。'},{speakerId:'member-b',text:'我会准时到。'}]});
  assert.equal(hook(manifest,'afterResponse',afterEvent(group)),null);
  const story=JSON.stringify({story:'她挥了挥手。',phoneMessage:'',sceneUpdate:null});
  assert.deepEqual(plain(hook(manifest,'afterResponse',afterEvent('  '+story+'\n'))),{text:story});
});

test('生成的清单与 dist 目录一致',async()=>{
  for(const manifest of manifests){
    const onDisk=await readFile(join(DIST,fileNameFor(manifest)),'utf8');
    assert.equal(onDisk,JSON.stringify(manifest,null,2)+'\n',manifest.id+' 需要重新运行 build.mjs');
    assert.deepEqual(JSON.parse(onDisk),JSON.parse(JSON.stringify(manifest)));
  }
});
