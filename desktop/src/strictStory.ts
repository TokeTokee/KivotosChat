import type { Mode, Role, Workspace, World } from './model';

export type Scene = { revision: number; place: string; time: string; cast: string[]; facts: string; from: string; updated: number };
export type SceneEvent = { id: string; before: Scene | null; after: Scene; transition: string; syncExternal?: boolean };
export type SceneConflict = { reason: string; place?: string; time?: string };

const clean = (text: string) => text.trim().replace(/[\s　]+/g, '').replace(/^[「『“"（(]+|[」』”"）)]+$/g, '');
const noMove = /(?:没有|没|不会|如果|假如|打算|准备|想要|等会|以后|什么时候|问我|说要|要不要|能不能|你来|他去|她去|明天|昨天)[^，。；！？\n]{0,12}(?:到|在|去|进|抵达)/;

export function statedPlace(text: string): string | undefined {
  for (const part of text.split(/[，。；！？!?\n]/)) {
    if (noMove.test(part)) continue;
    const match = part.match(/(?:^|[（(])\s*(?:(?:我(?:们)?|老师|我俩)\s*)?(?:(?:现在|此刻|已经|已|就在)\s*)?(?:走进了?|来到了?|到了|抵达(?:了)?|进入了?|来到|身处|正在|在)\s*([\p{L}\p{N}·]{1,24}?)(?=$|[）)]|里(?:面)?$|里面的|和\p{L}{1,8}(?:聊天|见面)|门口集合|坐下|聊天|等人|会合|见面)/u);
    const place = clean(match?.[1] ?? '');
    if (place && !/^(?:等|聊|看|找|想|听|忙|吃|做|想象|休息|准备|路上|这里|那边|这边|那儿)/.test(place) && !/(?:吗|吧|呢|么)$/.test(place)) return place;
  }
  return undefined;
}

function timeText(text: string): string | undefined {
  const value = text.match(/(?:^|[（(，。\n])\s*(?:时间(?:是|转到|到了)?\s*[:：]?\s*)?((?:20\d{2}[-/]\d{1,2}[-/]\d{1,2}[ T])?(?:[01]?\d|2[0-3])[:：][0-5]\d)(?=\s|[，。；）)]|$)/)?.[1];
  return value?.replace(/[:：]/g, ':').replace(/\//g, '-');
}

function timeValue(text: string): [string, number] | null {
  const match = text.trim().match(/^(?:(20\d{2}-\d{1,2}-\d{1,2})[ T])?([01]?\d|2[0-3]):([0-5]\d)$/);
  return match ? [match[1]?.split('-').map(piece => piece.padStart(2, '0')).join('-') ?? '', Number(match[2]) * 60 + Number(match[3])] : null;
}

export function earlier(next: string, previous: string): boolean {
  const wanted = timeValue(next);
  const current = timeValue(previous);
  return !!wanted && !!current && (wanted[0] === current[0] ? wanted[1] < current[1]
    : !!wanted[0] && !!current[0] && wanted[0] < current[0]);
}

export function strictWorld(world: World | undefined): boolean {
  return !!world && world.id !== 'base' && world.strict === true;
}

export function roleCast(role: Role): string[] {
  return role.kind === 'group' ? (role.freeWorld ? role.presentActors??role.members : role.members) : [role.id];
}

export function sceneConflict(world: World, role: Role, mode: Mode, text: string): SceneConflict | null {
  if (role.temporary || mode !== 'story' || !strictWorld(world)) return null;
  const place = statedPlace(text);
  const time = timeText(text);
  if (!world.scene) return { reason: '先确认当前地点、时间和在场角色。', place, time };
  const scene = world.scene;
  if (place && clean(scene.place) !== clean(place)) {
    return { reason: `剧情当前在「${scene.place}」，本条写到了「${place}」。请确认转场。`, place, time };
  }
  if (time && earlier(time, scene.time)) return { reason: `本条时间 ${time} 早于当前 ${scene.time}。`, place, time };
  if (!roleCast(role).some(id => scene.cast.includes(id))) {
    return { reason: role.kind === 'role' ? `${role.name}当前不在场，请确认入场或会合。` : '这个群聊的成员当前都不在场，请先确认出场角色。', place, time };
  }
  if (time && clean(scene.time) !== clean(time)) return { reason: `本条把剧情时间推进到 ${time}，请确认。`, place, time };
  return null;
}

export function sceneRevision(work: Workspace, scope: string | Role, mode: Mode): number | null {
  if(typeof scope !== "string" && scope.temporary)return null;
  const row = work.worlds.find(item => item.id === (typeof scope === "string"?scope:scope.world));
  return mode === 'story' && strictWorld(row) ? row?.sceneEpoch ?? row?.scene?.revision ?? 0 : null;
}

export function promptFacts(work: Workspace, role: Role): string {
  const world = work.worlds.find(item => item.id === role.world);
  const scene = world?.scene;
  if (role.temporary || !strictWorld(world) || !scene || !roleCast(role).some(id => scene.cast.includes(id))) return '';
  const candidates = work.conversations.filter(item => !item.temporary && item.world === role.world && scene.cast.includes(item.id));
  const recent = work.conversations.filter(item => !item.temporary && item.world === role.world)
    .flatMap(room => room.messages.filter(message => message.mode === 'story' && message.sceneRevision === scene.revision && !message.revoked)
      .slice(-8).map(message => ({ at: message.at, text: `${message.mine ? '用户' : message.speaker || room.name}：${message.text.slice(0, 200)}` })))
    .sort((a, b) => a.at - b.at).slice(-8);
  const transition = world?.sceneEvents?.find(row => row.after.revision === scene.revision)?.transition;
  return [
    '严格世界线。当前已确认的场景如下。按照这些事实继续，不要自行把用户或在场角色移到其他地点，也不要让不在场的角色突然出现。',
    `地点：${scene.place}${scene.time ? `；时间：${scene.time}` : ''}；在场角色：${candidates.map(item => item.name).join('、')}。`,
    scene.facts ? `这场景中已确认发生的事：${scene.facts}` : '',
    transition ? `此前承接：${transition.slice(0, 900)}` : '',
    recent.length ? `当前场景的近期叙事：\n${recent.map(row => row.text).join('\n')}` : '',
  ].filter(Boolean).join('\n');
}
