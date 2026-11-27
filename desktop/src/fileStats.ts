import {invoke} from '@tauri-apps/api/core';
import type {DeviceFile} from './deviceSync';
type Stats={lines:number;nonblank:number;characters:number;duplicateGroups:number;examples:{line:number;count:number;text:string}[]};
export const fileStats=(file:DeviceFile)=>invoke<Stats>('sync_assistant_stats',{id:file.id,name:file.name});
export function formatStats(s:Stats){
  return ['正文共 '+s.lines+' 行，'+s.nonblank+' 行非空，'+s.characters+' 个非空白字符。','相同内容共有 '+s.duplicateGroups+' 组。',...s.examples.map(e=>'第 '+e.line+' 行起 · '+e.count+' 次 · '+e.text)].join('\n');
}
