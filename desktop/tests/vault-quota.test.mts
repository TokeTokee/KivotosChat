import test from 'node:test';
import assert from 'node:assert/strict';
import {storedBytes} from '../src/chatExtensionVault.js';

test('structured records account for backing buffers, nested blobs and shared cycles',()=>{
  const backing=new ArrayBuffer(4096);
  const record=new Map([['view',new Uint8Array(backing,128,1)],['alias',new DataView(backing)]]);
  const nested=new Set([new Blob([new Uint8Array(2048)]),record]);
  record.set('cycle',nested);
  const size=storedBytes(record);
  assert.ok(size>=6144 && size<6300);
});
