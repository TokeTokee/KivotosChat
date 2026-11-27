import test from 'node:test';
import assert from 'node:assert/strict';
import {addons,importDiagnostics,install} from '../src/chatExtensions.ts';
import {nativePromptSlots} from '../src/nativePromptSlots.ts';
import {listenChatPrompts,withChatPrompts} from '../src/chatExtensionPrompts.ts';

test('skin-only import is skipped and dependent scripts report their requirements',()=>{
  const skin={custom_css:'body{background:#111}'};
  const before=addons.value;
  install(skin);
  assert.equal(addons.value,before);
  assert.deepEqual(importDiagnostics(skin),['已忽略酒馆整站皮肤，仅保留角色卡内样式']);
  const script={data:{extensions:{tavern_helper:{scripts:[{content:"fetch('https://example.invalid/'); const exe='renderer.exe'"}]}}}};
  const issues=importDiagnostics(script);
  assert.ok(issues.some(s=>s.includes('桌面程序')));
  assert.ok(issues.some(s=>s.includes('外部网络')));
  assert.deepEqual(importDiagnostics({content:'<style>.status{color:red}</style>'}),[]);
});

test('long card material cannot evict strict rules and repeated outlets obey the shared budget',async()=>{
  const slots=nativePromptSlots('system + strict','system',{rules:'core',character:'X'.repeat(35000),memory:'later'})!;
  assert.equal(slots.messages[0]?.content,'core + strict');
  assert.equal(slots.messages.reduce((n,m)=>n+m.content.length,0),30000);
  const base=[{role:'system',content:'strict {{outlet::one}} + {{outlet::one}}'},{role:'user',content:'test'}];
  const off=listenChatPrompts('budget',async()=>[{role:'system',key:'a',depth:0,content:'A'.repeat(11500),position:'outlet',outlet:'one'}]);
  try {
    const actual=await withChatPrompts('budget',base);
    assert.equal(actual[0]?.content,'strict '+'A'.repeat(11500)+' + {{outlet::one}}');
  }finally{off()}
  assert.equal(await withChatPrompts('budget',base),base);
});
