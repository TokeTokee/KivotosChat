import test from 'node:test';
import assert from 'node:assert/strict';
import {installBuiltins} from './host-builtins.mjs';

function init(api = {}, ctx = {}) {
  installBuiltins(api, ctx);
  return api.builtin;
}

test('TavernHelper media estimates and world-info regex delimiters', async t => {
  const old = globalThis.Image;
  globalThis.Image = class {
    set src(value) {
      [this.naturalWidth, this.naturalHeight] = value.split(',')[1].split('x').map(Number);
      queueMicrotask(() => this.naturalWidth ? this.onload() : this.onerror());
    }
  };
  t.after(() => old ? globalThis.Image = old : delete globalThis.Image);
  const builtin = init();
  assert.equal(await builtin.getImageTokenCost('', 'low'), 85);
  assert.equal(await builtin.getImageTokenCost('data:image/png,32x32', 'auto'), 85);
  assert.equal(await builtin.getImageTokenCost('data:image/png,1024x1024', 'auto'), 765);
  assert.equal(await builtin.getImageTokenCost('data:image/png,768x2048', 'high'), 1445);
  await assert.rejects(builtin.getImageTokenCost('data:image/png,error', 'high'), /解码/);
  assert.equal(await builtin.getVideoTokenCost(''), 1000);
  assert.equal(builtin.parseRegexFromString('/a/b/'), null);
  assert.equal(builtin.parseRegexFromString('/a\\/b/i').test('A/b'), true);
});

test('chat reset refreshes edited floors, dispatches render events optionally, and checks room after save', async t => {
  const old = globalThis.document, calls = [];
  let room = 'a';
  globalThis.document = {querySelectorAll: () => ['1', '2'].map((text, i) => ({
    getAttribute: key => key === 'mesid' ? String(i) : String(i === 0),
    querySelector: () => ({childElementCount: i, textContent: text})
  }))};
  t.after(() => old ? globalThis.document = old : delete globalThis.document);
  const context = {chat: [{mes:'1'}, {mes:'2'}], saveChatConditional: async () => calls.push('save')};
  const builtin = init({getCurrentChatId: () => room, refreshOneMessage: async i => calls.push(i),
    eventEmit: async (...args) => calls.push(args)}, context);
  assert.equal(await builtin.reloadChatWithoutEvents(), true);
  assert.deepEqual(calls, ['save', 1]);
  calls.length = 0;
  await builtin.reloadAndRenderChatWithoutEvents();
  assert.deepEqual(calls, ['save', 1, ['user_message_rendered', 0], ['character_message_rendered', 1, 'normal']]);
  calls.length = 0;
  context.saveChatConditional = async () => {room = 'b'};
  assert.equal(await builtin.reloadChatWithoutEvents(), false);
  assert.deepEqual(calls, []);
});

test('editor uses current catalog and selection; prompt manager reflects preset and latest inference', async t => {
  const old = globalThis.document;
  const registry = new Map();
  class Node extends EventTarget {
    constructor() { super(); this.children=[]; this.dataset={}; }
    set id(value) { registry.set(value,this); }
    append(node) { this.children.push(node); node.parentNode=this; }
    replaceChildren(...nodes) { this.children=[]; nodes.forEach(n=>this.append(n)); this.value = nodes[0]?.value ?? ''; }
    get selectedOptions() {return this.children.filter(n=>n.value===this.value)}
    setAttribute(k,v) {this[k]=v}
  }
  globalThis.document={body:new Node(),createElement:()=>new Node(),getElementById:id=>registry.get(id)};
  t.after(()=>old ? globalThis.document=old : delete globalThis.document);
  let presets=[{id:'main',name:'Main',role:'system'}], read=[];
  const api={getWorldbookNames:()=>['A','B'],getWorldbook:async name=>{
    read.push(name);return [{uid:34,name:'Gate',content:'open'}];
  },getPreset:()=>({prompts:presets}),isPresetPlaceholderPrompt:()=>false,isPresetSystemPrompt:p=>p.id==='main'};
  api[Symbol.for('kivotos.last-script-prompts')]=[{role:'user',content:'read中文'}];
  const builtin=init(api);
  await builtin.reloadEditor('B');
  assert.deepEqual(read, []);
  await builtin.reloadEditor('B',true);
  assert.deepEqual(read,['B']);
  assert.equal(registry.get('world_popup_entries_list').children[0].uid,'34');
  builtin.renderPromptManager(true);
  const list=registry.get('completion_prompt_manager_list');
  assert.equal(list.dataset.estimatedTokens,'3');
  assert.equal(list.children[0].dataset.pmIdentifier,'main');
  presets=[]; builtin.promptManager.render();
  assert.deepEqual(list.children,[]);
  assert.equal(list.dataset.estimatedTokens,undefined);
});

