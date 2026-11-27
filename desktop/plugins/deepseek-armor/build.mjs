#!/usr/bin/env node
// 生成可直接导入「设置 → 插件」的 kivotos.plugin.v2 清单。
// 用法：
//   node plugins/deepseek-armor/build.mjs             生成 dist/*.json
//   node plugins/deepseek-armor/build.mjs --check     只校验 dist 是否与源码同步
//   node plugins/deepseek-armor/build.mjs --stdout mature   打印单个清单
import {mkdir,readFile,writeFile} from 'node:fs/promises';
import {fileURLToPath,pathToFileURL} from 'node:url';
import {dirname,join} from 'node:path';
import {PRESETS} from './presets.mjs';
import {beforeRequestSource,afterResponseSource} from './hooks.mjs';
import {manifestBytes,utf8,validateManifest} from './manifest.mjs';

export const DIST=join(dirname(fileURLToPath(import.meta.url)),'dist');

export function buildManifest(preset){
  const manifest={
    schema:'kivotos.plugin.v2',
    id:'kivotos.armor.'+preset.key,
    name:preset.name,
    version:preset.version,
    effects:{traceFinish:true},
    hooks:{
      beforeRequest:beforeRequestSource(preset),
      afterResponse:afterResponseSource(preset),
    },
  };
  const errors=validateManifest(manifest);
  if(errors.length)throw new Error(manifest.id+' 清单不合格：'+errors.join('；'));
  return manifest;
}

export function buildManifests(){
  return PRESETS.map(buildManifest);
}

export function fileNameFor(manifest){return manifest.id+'.json'}

export async function writeDist(){
  await mkdir(DIST,{recursive:true});
  const rows=[];
  for(const manifest of buildManifests()){
    const file=join(DIST,fileNameFor(manifest));
    await writeFile(file,JSON.stringify(manifest,null,2)+'\n','utf8');
    rows.push(report(manifest));
  }
  return rows;
}

export function report(manifest){
  const hooks=manifest.hooks??{};
  return {
    id:manifest.id,
    name:manifest.name,
    before:hooks.beforeRequest?utf8(hooks.beforeRequest):0,
    after:hooks.afterResponse?utf8(hooks.afterResponse):0,
    manifest:manifestBytes(manifest),
  };
}

async function check(){
  const stale=[];
  for(const manifest of buildManifests()){
    const path=join(DIST,fileNameFor(manifest));
    let onDisk='';
    try{onDisk=await readFile(path,'utf8')}catch{stale.push(manifest.id+' 缺失');continue}
    if(onDisk!==JSON.stringify(manifest,null,2)+'\n')stale.push(manifest.id+' 与源码不一致');
  }
  if(stale.length){console.error('dist 需要重新生成：\n'+stale.join('\n'));process.exitCode=1;return}
  console.log('dist 与源码一致。');
}

async function main(argv){
  const flag=argv[2]??'';
  if(flag==='--check')return check();
  if(flag==='--stdout'){
    const key=argv[3];
    const preset=PRESETS.find(row=>row.key===key);
    if(!preset){console.error('未知预设 '+key);process.exitCode=1;return}
    console.log(JSON.stringify(buildManifest(preset),null,2));
    return;
  }
  const rows=await writeDist();
  for(const row of rows)console.log(`${row.id}  ${row.name}  钩子 ${row.before}/${row.after} 字节  清单 ${row.manifest} 字节`);
  console.log('已写入 '+DIST);
}

if(process.argv[1]&&import.meta.url===pathToFileURL(process.argv[1]).href){
  await main(process.argv);
}
