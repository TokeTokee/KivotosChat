import test from 'node:test';
import assert from 'node:assert/strict';
import {addons, changesScriptTree} from '../src/chatExtensions.ts';

test('empty folder, order and package changes require the tree grant, preset selection does not', () => {
  const old=addons.value;
  try {
    addons.value={scripts:[], registry:{order:{global:[]}}};
    assert.equal(changesScriptTree([], {order:{global:[]},preset:'day'}),false);
    for(const delta of [{folders:{global:[]}}, {order:{}}, {packages:[]},{disabledComponents:[]},{futureField:1}]){
      assert.equal(changesScriptTree([], {order:{global:[]},...delta}),true);
    }
    assert.equal(changesScriptTree([{id:'extra'}],addons.value.registry),true);
  } finally { addons.value=old; }
});
