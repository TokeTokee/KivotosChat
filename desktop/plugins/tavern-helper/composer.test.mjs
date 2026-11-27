import test from 'node:test';
import assert from 'node:assert/strict';
import {bindComposer} from './display.mjs';

test('mirror publishes script edits once, delivers native typing to listeners and submits the current text',()=>{
  const calls=[],input={value:'',dispatchEvent(event){this.oninput(event);this.listener?.()}},form={},send={};
  let receive;
  bindComposer({onDraft(fn){receive=fn;fn('初稿')},post:(...v)=>calls.push(v)},form,input,send);
  assert.equal(input.value,'初稿');
  let seen='';
  input.listener=()=>{seen=input.value};
  receive('新文本');
  assert.equal(seen,'新文本');
  assert.deepEqual(calls,[]);
  input.value+='。';input.oninput();input.onchange();
  assert.deepEqual(calls,[['draftEdit',{before:'新文本',text:'新文本。'}]]);
  send.onclick({preventDefault(){}});
  assert.deepEqual(calls[1],['draftSubmit','新文本。']);
  receive('');
  assert.equal(input.value,'');
  assert.equal(calls.length,2);
});
