import type { Message, Mode, Role, Workspace } from './model.ts';

export type GroupSource = { group: string; message: string; target: string };
const keyId = (value:unknown):value is string=>typeof value==='string' && /^[a-zA-Z0-9_-]{1,80}$/.test(value);
export function validGroupSource(raw:unknown):raw is GroupSource {
  const s=raw as Partial<GroupSource>|null;
  return !!s && keyId(s.group)&&keyId(s.target)&&keyId(s.message);
}
export function androidGroupSource(detail:unknown):GroupSource|undefined {
  if(typeof detail!=='string'||detail.length>30000||!detail.startsWith('group-private:'))return;
  try{
    const raw=JSON.parse(detail.slice('group-private:'.length));
    const ref={group:raw.sourceGroup,message:raw.sources?.[0]?.id,target:raw.target};
    if(validGroupSource(ref))return ref;
  }catch{return;}
}
export function sourceMessage(work: Workspace, room: Role, ref: GroupSource | undefined) {
  if (!ref || ref.target !== room.id || room.kind !== 'role') return;
  const group = work.conversations.find(r => r.id === ref.group && r.world === room.world &&
    r.kind === 'group' && r.members.includes(room.id));
  const message = group?.messages.find(m => m.id === ref.message && !m.revoked && !m.failed);
  if (group && message) return { group, message };
}

export function userMention(message: Message, name: string) {
  if (message.mine || message.revoked || message.failed) return false;
  if (message.syncDetails?.mentionsUser === true) return true;
  const aliases = [...new Set([name.trim(), '我', '老师', '用户', 'Sensei'])].filter(Boolean);
  return message.text.split(/[@＠]/).slice(1).some(rest => aliases.some(alias =>
    rest.toLocaleLowerCase().startsWith(alias.toLocaleLowerCase()) &&
    (!rest[alias.length] || /[\s，。！？、:：；,.!?;）)~～]/u.test(rest[alias.length]!))));
}

export function mentionsInWorld(work: Workspace) {
  const seen = new Set(work.readMentions ?? []);
  return work.conversations.filter(r => r.world === work.selectedWorld)
    .flatMap(room => room.messages.filter(m => userMention(m,work.profile.name)).map(message => {
      const key = room.id+'/'+message.id;
      return {room,message,key,unread:!message.syncedHistory&&!seen.has(key)};
    })).sort((a,b)=>b.message.at-a.message.at);
}

export function readingBoundary(room:Role, lane:Mode) {
  const at=room.readAt[lane];
  if(!at || !room.messages.some(m=>m.mode===lane && !m.syncedHistory && !m.mine && !m.revoked && m.at>at))return '';
  return room.messages.filter(m=>m.mode===lane && !m.revoked && m.at<=at).slice(-1)[0]?.id??'';
}
