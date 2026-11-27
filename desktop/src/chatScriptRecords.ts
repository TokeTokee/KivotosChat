import { makeId, type Mode, type Role, type Message } from './model.ts';
import { compareChatOrder, newChatTurn } from './chatOrder.ts';
import { validLore, type LoreEntry } from './conversationReview.ts';

const unavailable = () => new Error('记录已变化，请重新读取当前会话');
function text(value: unknown, max: number, label: string, empty = false): string {
  if (typeof value !== 'string' || (!empty && !value.trim()) || value.length > max) throw new Error(label + '无效');
  return value;
}
type RecordItem = Record<string, unknown>;
function records(value: unknown, limit: number): RecordItem[] {
  if (!Array.isArray(value) || value.length > limit || value.some(item => !item || typeof item !== 'object' || Array.isArray(item))) throw new Error('记录列表无效');
  return value;
}

export function editScriptMessages(room: Role, mode: Mode, request: RecordItem): Message[] {
  if (request.op === 'rotate') {
    const visible=room.messages.filter(r=>r.mode===mode&&!r.failed&&!r.revoked).sort(compareChatOrder);
    const begin=Number(request.begin),mid=Number(request.middle),end=Number(request.end);
    if (![begin,mid,end].every(Number.isSafeInteger)||begin<0||mid<begin||end<mid||end>visible.length ||
        JSON.stringify(visible.slice(begin,end).map(r=>r.id))!==JSON.stringify(request.ids)) throw unavailable();
    if (begin===mid||mid===end) return room.messages;
    const order=[...visible.slice(0,begin),...visible.slice(mid,end),...visible.slice(begin,mid),...visible.slice(end)];
    const touched=new Set(visible.slice(begin,end).map(r=>r.turn?.at??r.at));
    const moved=order.map((r,i)=>{const at=visible[i]!.turn?.at??visible[i]!.at;
      return touched.has(at)?{...r,turn:{at,id:'th-slot-'+String(i).padStart(12,'0'),part:0}}:r});
    const ids=new Set(visible.map(r=>r.id));let pos=0;
    return room.messages.map(row=>ids.has(row.id)?moved[pos++]!:row);
  }
  const changes = records(request.changes, 200);
  if (request.op === 'append') {
    const next = [...room.messages];
    for (const change of changes) {
      if (change.role !== 'user' && change.role !== 'assistant' && change.role !== 'system') throw new Error('消息身份无效');
      const id = makeId();
      const at = Date.now();
      if(change.hidden!==undefined && typeof change.hidden!=='boolean')throw new Error('隐藏状态无效');
      next.push({ id, at, ...(typeof change.text==='string'&&/(?:<html\b|\x60{3}html)/i.test(change.text)?{syncDetails:{scriptFloorSource:change.text}}:{}), ...(change.hidden?{scriptHidden:true}:{}),...(change.role==='system'?{scriptSystem:true}:{}), turn: newChatTurn(id, next, at), mode, mine: change.role === 'user',
        text: text(change.text, 24000, '消息正文'), speaker: text(change.name ?? '', 200, '发言人', true) });
    }
    if(typeof request.before==='string'&&changes.length){
      const visible=next.filter(m=>m.mode===mode&&!m.revoked&&!m.failed).sort(compareChatOrder);
      const begin=visible.findIndex(m=>m.id===request.before);if(begin<0)throw unavailable();
      const end=visible.length,middle=end-changes.length;
      return editScriptMessages({...room,messages:next},mode,{op:'rotate',begin,middle,end,ids:visible.slice(begin).map(m=>m.id)});
    }
    return next;
  }
  if (request.op !== 'replace' && request.op !== 'delete') throw new Error('未知楼层操作');
  const edits = new Map(changes.map(change => [text(change.id, 160, '消息 ID'), change]));
  if (edits.size !== changes.length) throw new Error('重复的楼层');
  const next = room.messages.map(row => {
    const change = edits.get(row.id);
    if (!change) return row;
    if (row.mode !== mode || row.failed || row.revoked || row.text !== change.before) throw unavailable();
    edits.delete(row.id);
    if (request.op === 'replace') {
      if(change.beforeHidden!==undefined && change.beforeHidden!==!!row.scriptHidden ||
         change.beforeRole!==undefined && change.beforeRole!==(row.scriptSystem?'system':row.mine?'user':'assistant'))throw unavailable();
      if(change.hidden!==undefined && typeof change.hidden!=='boolean' || change.role!==undefined && !['user','assistant','system'].includes(String(change.role)))throw new Error('楼层属性无效');
      return { ...row,...(change.hidden!==undefined?{scriptHidden:change.hidden===true}:{}),
        ...(change.role?{scriptSystem:change.role==='system',mine:change.role==='user'}:{}),
        ...(change.text!==undefined?{text:text(change.text,24000,'消息正文')}:{}) };
    }
    return { ...row, revoked: true, favorite: false, text: '', photoKey: undefined };
  });
  if (edits.size) throw unavailable();
  return next;
}

const splitKeys = (s?:string) => (s ?? '').split(/[,，、;\n]+/).map(k=>k.trim()).filter(Boolean);
export function scriptBook(room: Role) {
  const rows = room.lore ?? [];
  return { revision: JSON.stringify(rows), entries: rows.map(row => ({
    id:row.id, name:row.title, content:row.text, enabled:row.enabled, keys:splitKeys(row.keys),
    secondary:splitKeys(row.secondary), selective:!!row.selective, constant:!row.keys.trim() && !row.secondary?.trim(),
    order:row.priority ?? 100
  })) };
}
export function editScriptBook(room: Role, request: RecordItem): LoreEntry[] {
  const before = room.lore ?? [];
  if (request.revision !== JSON.stringify(before)) throw unavailable();
  const serialized=new Map(scriptBook(room).entries.map(row=>[row.id,row]));
  const byId = new Map(before.map(row=>[row.id,row]));
  const used = new Set<string>();
  const entries = records(request.entries, 400).map(item=>{
    const id = text(item.id, 80, '条目编号');
    if (used.has(id)) throw new Error('条目编号重复');
    used.add(id);
    const previous=serialized.get(id);
    if(previous && Object.entries(previous).every(([key,v])=>JSON.stringify(item[key])===JSON.stringify(v)))return byId.get(id)!;
    const keywords = (value:unknown) => {
      if (!Array.isArray(value) || value.length>6) throw new Error('关键词过多');
      return value.map(k=>{const key=text(k,32,'关键词');if(/[,，、;\n]/.test(key)) throw new Error('关键词包含分隔符');return key}).join(',');
    };
    const keys = keywords(item.keys), secondary = keywords(item.secondary);
    if (typeof item.enabled!=='boolean' || typeof item.selective!=='boolean' || typeof item.constant!=='boolean' || typeof item.order!=='number' || !Number.isInteger(item.order) || item.order<0 || item.order>1000) throw new Error('世界书条目属性无效');
    if (item.constant && (keys||secondary) || !item.constant && !keys && !secondary) throw new Error('激活方式与关键词不一致');
    const row:LoreEntry = {...byId.get(id),id,title:text(item.name,80,'条目名称'),text:text(item.content,2400,'条目正文'),enabled:item.enabled,keys,secondary,selective:item.selective,priority:item.order};
    if (!validLore(row)) throw new Error('条目格式无效');
    return row;
  });
  if(new TextEncoder().encode(JSON.stringify(entries)).length>256*1024)throw new Error('世界书超过 256 KiB');
  return entries;
}