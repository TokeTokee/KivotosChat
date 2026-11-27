import type { Message } from './model';
export function compactDialogueHistory(rows:Message[],enabled:boolean,user:string,actor:string){
  const normal=()=>({recent:rows.slice(-36),excerpt:''});
  if(!enabled || rows.length<=12)return normal();
  let characters=0;
  for(let i=rows.length-1;i>=Math.max(0,rows.length-36) && characters<12000;i--)characters+=rows[i]!.text.length;
  if(characters<12000)return normal();
  const older=rows.slice(-36,-12).filter(m=>!m.revoked && !m.failed && !m.syncDetails?.taskPending);
  const lines=older.map(m=>{
    const text=m.text.trim().replace(/\s+/gu,' ');
    const compact=text.length<=90?text:text.slice(0,52)+'…'+text.slice(-36);
    return (m.mine?user:m.speaker||actor).slice(0,32)+'：'+compact;
  });
  return {recent:rows.slice(-12),excerpt:lines.length?'较早消息摘录（按先后顺序）\n'+lines.join('\n'):''};
}
