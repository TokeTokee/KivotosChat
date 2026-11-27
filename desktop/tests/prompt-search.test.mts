import {test} from 'node:test';
import assert from 'node:assert/strict';
import {promptMatches,promptHitPage,promptExcerpt} from '../src/promptSearch.ts';
import {wireKeys} from '../src/deviceSync.ts';
import {pairingCheck} from '../src/syncExperience.ts';

test('context search navigates across page boundaries and preserves emoji and literal punctuation',()=>{
  const pages=['😀'.repeat(999)+'A','b[1] end AB[1]'], text=pages.join('');
  const hits=promptMatches(text,'aB[1]');
  assert.deepEqual(hits,[1998,2008]);
  assert.deepEqual(hits.map(i=>promptHitPage(pages,i)),[0,1]);
  assert.equal(promptExcerpt(text,hits[0]!,5).match,'Ab[1]');
  assert.ok(!promptExcerpt(text,hits[0]!,5).before.includes('�'));
  assert.deepEqual(promptMatches(text,' '),[]);
  for(const item of ['{}','.*','(a)','^$','+?|','[1]'])assert.deepEqual(promptMatches('xx'+item,item),[2]);
});
test('pairing diagnostic number matches Android for the same code',async()=>{
  assert.equal(pairingCheck((await wireKeys('a'.repeat(64))).pair),'4E5E-30DE');
  assert.equal(pairingCheck('123'),'');
});
