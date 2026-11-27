import {test} from 'node:test';
import assert from 'node:assert/strict';
import {zipSync,strToU8} from 'fflate';
import {unpackBounded} from '../src/boundedZip.ts';

test('package import enforces individual and aggregate decompression budgets',()=>{
  const archive=zipSync({'manifest.json':strToU8('manifest'),'frames/base':new Uint8Array(4096).fill(93)});
  const unpack=(single:number,total:number)=>unpackBounded(archive,single,total,2,()=>true);
  assert.equal(unpack(4096,4104)['frames/base']!.length,4096);
  assert.throws(()=>unpack(4096,4103));
  assert.throws(()=>unpack(4095,5000));
  assert.throws(()=>unpackBounded(archive.subarray(0,archive.length-10),4096,4104,2,()=>true));
});
