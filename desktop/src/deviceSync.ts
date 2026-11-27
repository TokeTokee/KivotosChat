import {eraseFloors} from './model.ts';
import {compareChatOrder,observeRelayDate,readChatTurn} from './chatOrder.ts';
import {readScope,newestScope,permits,mirrorRecord,allowsFile,type Scope,type PeerRole} from './syncScope.ts';
import {routeWire,readRoute} from './linearStage.ts';
import {readStage} from './storyStage.ts';
import { invoke } from '@tauri-apps/api/core';
import { isId, isObject, newRole, roleMemories, setRoleMemories, validPalette, validScore, type Message, type Role, type Workspace } from './model.ts';
import { reportText, syncProblem, type SyncReport } from './syncExperience.ts';
import {collectPreviews} from './mediaPreview.ts';
import {contextKinds,contextRows,applyContext} from './contextSync.ts';
import { applySocial, socialKinds, socialRows } from './socialSync.ts';

export type Tier = 1 | 2 | 3;
export type SyncSettings = { tier: Tier; code: string; server: string; token: string; autoFiles?: boolean; paused?: boolean; preferredAddress?: string; scope?: Scope; wifiAssistant?:boolean; stageWifi?:boolean; stageServer?:boolean; relayOnly?:boolean };
type RecordData = Record<string, unknown>;
type Event = { key: string; at: number; side: 'desktop' | 'android'; value: RecordData | null };
type Wire = { id: string; data: string; file: boolean };
type Exchange = { relayDate?:string; peerProgress?:{total:number;remaining:number}; accepted: string[]; done: string[]; received: Wire[]; phone?: boolean; attempt?: { at: number; issue: string } };
export type DeviceFile = {
  id: string; name: string; size: number; digest: string; auto: boolean; owner: 'android' | 'desktop';
  published?: boolean; wanted?: string; demand?: { offset: number; request: string; cloud?:boolean };
  ready?: boolean; offset?: number;
  room?: string; mode?: 'dialogue' | 'story';
  hasCaption?:boolean; messageId?: string; draft?: boolean; removed?: boolean; removePending?: boolean; created?: number; instruction?: string; answer?: string;
  batchId?:string;batchIndex?:number;review?:{id:string;name:string;text:string};artifact?:boolean;workspaceFile?:string;workspaceSaved?:boolean;workspaceIssue?:string;workspaceAttempt?:number;actorId?:string;actorName?:string;reissue?: string; repairStamp?:string; answerAt?:number;
  stagePack?:string; edition?:number; stageRoutes?:number; stageAttempt?:string; stageInstalled?:boolean; stageIssue?:string; stageRetry?:number;
  sendOriginal?: boolean;
  paused?: boolean; servedAt?: number; sentBytes?: number;
};
type FilePacket = { type: 'card'; card: DeviceFile } |
  { type: 'remove'; id: string } |
  { type: 'want' | 'block'; id: string; offset: number; request: string; bytes?: string };
const fileId = /^[a-f0-9-]{36}$/;
const blockSize = 512 * 1024;
export const autoSize = 32 * 1024 * 1024;
type Row = { key: string; value: RecordData };
type Stamp = Pick<Event, 'at' | 'side'>;
type BioStamp = Stamp & {text:string};
type Ledger = { targetHashes?:Record<string,string>; bios?:Record<string,BioStamp>; carry?:{sig:Ledger['signatures'];seen:Ledger['seen']}; inventory?:Record<string,boolean>; completedMirror?:string; sentMirror?:string; revision?:string; lanes?:Record<string,string>; seen: Record<string, Stamp>; signatures: Record<string, string>; pending: Record<string, Event>; lastClock: number };

const utf8 = new TextEncoder();
const utf8Text = new TextDecoder('utf-8', { fatal: true });
const hex = (raw: Uint8Array) => Array.from(raw, b => b.toString(16).padStart(2, '0')).join('');
const unhex = (value: string) => Uint8Array.from(value.match(/../g) ?? [], b => parseInt(b, 16));
const hash = async (value: string) => hex(new Uint8Array(await crypto.subtle.digest('SHA-256', utf8.encode(value))));
const codePattern = /^[0-9a-f]{64}$/;
const segment = '/[a-zA-Z0-9_-]{1,80}';
const keyPattern = new RegExp('^(?:(?:world|room)' + segment + '|(?:message|memory|relationship|chapter|grant|filepref|addon|reset|pref|transfer|calendar|wlore|wref|lore|reference|review|study|media)(?:' + segment + '){2}|post(?:' + segment + '){3}|(?:comment|like)(?:' + segment + '){4})$');
const number = (v: unknown) => typeof v === 'number' && Number.isSafeInteger(v) && v >= 0 ? v : 0;
const string = (v: unknown, limit: number) => typeof v === 'string' ? v.slice(0, limit) : '';
const json = (value: unknown) => JSON.stringify(value);
const groups = (workspace: Workspace) => new Map(workspace.conversations.map(role => [role.id, role]));
export const newPairCode = () => hex(crypto.getRandomValues(new Uint8Array(32)));
const reset = (): Ledger => ({ seen: {}, signatures: {}, pending: {}, lastClock: 0 });

function rows(state: Workspace, includeRoutingDefaults=false): Row[] {
  const worlds = state.worlds.map(world => ({ key: 'world/' + world.id,
    value: { id: world.id, name: world.name, parent: world.parent, createdAt: world.created, strict: world.id !== 'base' && world.strict === true,
      ...(typeof world.affinityEnabled === 'boolean' ? { affinityEnabled: world.affinityEnabled } : {}) } }));
  const index = groups(state);
  const rooms = state.conversations.flatMap(role => {
    const room = { key: 'room/' + role.id, value: { id: role.id, world: role.world, ...(role.temporary?{temporary:true,temporaryMode:role.temporaryMode??"dialogue"}:{}), name: role.name, persona: role.persona,
      ...(typeof role.fileAssistantEnabled==='boolean'||typeof role.desktopTaskRecognition==='boolean'?{fileAssistantEnabled:role.fileAssistantEnabled??role.desktopTaskRecognition}:{}), ...(typeof role.desktopTaskRecognition==='boolean'?{quickTaskRecognition:role.desktopTaskRecognition}:{}), ...(typeof role.loreEnabled==='boolean'?{loreEnabled:role.loreEnabled}:{}), greeting: role.greeting, bio: role.bio, createdAt: role.created,
      ...(typeof role.signature === 'string' ? { signature: role.signature } : {}),
      ...(validPalette(role.palette) ? { palette: role.palette } : {}),
      ...(validScore(role.affinityScore) || role.affinityScore === null ? { affinityScore: role.affinityScore } : {}),
      stagePreset:role.stagePreset??'',stageOutfit:role.stageOutfit??0,stageStyle:role.stageStyle??'step',stageRoute:routeWire(role.stageRoute),
      freeWorld:role.freeWorld===true, present:role.presentActors??role.members,
      members: role.members.map(id => ({ id, name: index.get(id)?.name || role.actorCards?.[id]?.name || '角色', persona: index.get(id)?.persona || role.actorCards?.[id]?.persona || '',...(role.freeWorld?{location:role.actorLocations?.[id]??''}:{}) })) } };
    const messages = role.messages.filter(message => !message.failed).map(m => ({ key: 'message/' + role.id + '/' + m.id,
      value: { id: m.id, ...(m.scriptHidden?{scriptHidden:true}:{}), ...(m.scriptSystem?{scriptSystem:true}:{}), text: m.text, mine: m.mine, time: m.at, ...(m.turn?{turn:m.turn}:{}), mode: m.mode, speaker: m.speaker ?? '',
        replyToId: m.replyTo ?? '', favorite: m.favorite === true, status: m.revoked ? 'revoked' : m.proactive ? 'proactive' : 'complete',
        ...(m.syncDetails ?? {}), stage:m.revoked?undefined:m.stage, ...(m.revoked?{knowledgeCitations:undefined,passages:undefined}:{passages:m.passages}) } }));
    const notes = roleMemories(role).map(memory => ({ key: 'memory/' + role.id + '/' + memory.id, value: memory }));
    return [room, ...messages, ...notes];
  });
  const edges = state.relations.map(edge => {
    const [first, second] = [edge.from, edge.to].sort();
    return { key: 'relationship/' + first + '/' + second,
      value: { first, second, label: edge.label, firstView: first === edge.from ? edge.detail : edge.otherDetail ?? '',
        secondView: first === edge.from ? edge.otherDetail ?? '' : edge.detail, chatEnabled: edge.use,
        source: edge.syncSource ?? '', roomEnabled: edge.syncRoomEnabled ?? false } };
  });
  const scenes = state.worlds.flatMap(world => (world.sceneEvents ?? []).flatMap(event => {
    if (!world.strict || world.id === 'base' || event.syncExternal) return [];
    const from = state.conversations.find(room => !room.temporary && room.world === world.id && room.id === event.after.from)
      ?? state.conversations.find(room => !room.temporary && room.world === world.id);
    if (!from || from.messages.some(message => message.id === event.id)) return [];
    const position = { location: event.after.place, time: event.after.time };
    const text = [event.transition, event.after.facts].filter(Boolean).join('\n') || '已确认：' + event.after.place;
    return [{ key: 'message/' + from.id + '/' + event.id, value: { id: event.id, text, time: event.after.updated, mine: false,
      status: 'complete', mode: 'story', detail: 'worldline-scene-record', confirmedStoryPosition: position,
      strictScene: { id: event.id, position, present: event.after.cast, openedAt: event.after.updated,
        opening: true, momentText: text.slice(0, 320) } } }];
  }));
  const routing:Row[] = [];
  if(state.defaultFileBackend || includeRoutingDefaults)routing.push({key:'filepref/global/default',value:{id:'default',backend:state.defaultFileBackend??'wifi'}});
  for(const role of state.conversations)if(role.fileBackend!==undefined || includeRoutingDefaults)
    routing.push({key:'filepref/room/'+role.id,value:{id:role.id,backend:role.fileBackend??''}});
  return [...worlds, ...rooms, ...routing, ...state.conversations.flatMap(r=>r.senderGrant?[{key:'grant/'+r.id+'/'+r.senderGrant.epoch,value:{id:String(r.senderGrant.epoch),owner:r.senderGrant.owner}}]:[]), ...scenes, ...edges, ...socialRows(state),...contextRows(state)];
}

function apply(state: Workspace, event: Event, parentDeleted:boolean, buffers:Map<Role,Map<string,Message>>): boolean {
  const [type, parent, id] = event.key.split('/');
  const v = event.value;
  if(type&&contextKinds.includes(type))return applyContext(state,event.key,v);
  if (type && socialKinds.includes(type)) return applySocial(state, event.key, v, parentDeleted);
  if (!parent || (v && ((type === 'relationship' && (v.first !== parent || v.second !== id)) ||
      (type !== 'relationship' && v.id !== (id || parent))))) return false;
  if(type==='addon'){
    if(!/^addon\/[0-9a-f]{64}\/(?:0|[0-9a-f]{64}-[1-9]\d{0,3})$/.test(event.key))return false;
    if(v&&(typeof v.body!=='string'||v.body.length>32000||typeof v.revision!=='string'||!/^[0-9a-f]{64}$/.test(v.revision)||!Number.isInteger(v.count)||Number(v.count)<1||Number(v.count)>1024))return false;
    const records=state.addonWire??={};
    if(v)records[event.key]=v;else delete records[event.key];
    return true;
  }
  if(type==='filepref'){
    if(!v)return true;
    const backend=v.backend;
    if(backend!==''&&backend!=='wifi'&&backend!=='openclaw'&&backend!=='hermes'&&backend!=='wifi-openclaw'&&backend!=='wifi-hermes')return false;
    if(parent==='global'&&id==='default'&&backend){state.defaultFileBackend=backend;return true;}
    const room=parent==='room'&&state.conversations.find(r=>r.id===id);
    if(!room)return false;
    room.fileBackend=backend||null;
    return true;
  }
  if (type === 'world') {
    if (!v) return true;
    const old = state.worlds.find(world => world.id === parent);
    if (v.dependencyOnly && old)return true;
    const data = { id: parent, name: parent === 'base' ? '本' : string(v.name, 40) || '世界线',
      parent: isId(v.parent) ? v.parent : '', created: number(v.createdAt), strict: parent !== 'base' && v.strict === true,
      ...(typeof v.affinityEnabled === 'boolean' ? { affinityEnabled: v.affinityEnabled } : {}) };
    if (old) Object.assign(old, data);
    else state.worlds.push({ ...data, about: '' });
    return true;
  }
  if (type === 'room') {
    const old = state.conversations.find(role => role.id === parent);
    if (!v) {
      // Keep a local room when the other device deletes it. Message tombstones are independent.
      return true;
    }
    if (!isId(v.world) || !state.worlds.some(world => world.id === v.world) || (old && old.world !== v.world)) return false;
    const name = string(v.name, 80).trim();
    if (!name) return false;
    if(old && v.temporary===true){old.temporary=true;if(v.temporaryMode==="story"||v.temporaryMode==="dialogue")old.temporaryMode=v.temporaryMode;}
    if(old && v.dependencyOnly){if('stageRoute' in v)old.stageRoute=readRoute(v.stageRoute);return true;}
    const role = old ?? newRole(v.world, name);
    if(v.temporary===true){role.temporary=true;role.temporaryMode=v.temporaryMode==="story"?"story":"dialogue";}
    if (!old) { role.id = parent; state.conversations.push(role); }
    const members = Array.isArray(v.members) ? v.members.filter(isObject).map(member => member.id).filter(isId).slice(0, 50) : [];
    if(typeof v.fileAssistantEnabled==='boolean')role.fileAssistantEnabled=v.fileAssistantEnabled;
    if(typeof v.quickTaskRecognition==='boolean')role.desktopTaskRecognition=!!role.fileAssistantEnabled&&v.quickTaskRecognition;
    if(typeof v.loreEnabled==='boolean')role.loreEnabled=v.loreEnabled;
    Object.assign(role, { name, persona: string(v.persona, 16000), greeting: string(v.greeting, 1000),
      bio: typeof v.bio==='string' ? string(v.bio, 1200) : role.bio, created: number(v.createdAt), members, kind: members.length ? 'group' : 'role' });
    if(v.freeWorld===true && Array.isArray(v.members)){role.actorCards=Object.fromEntries(v.members.filter(isObject).filter(m=>isId(m.id)).map(m=>[m.id,{name:string(m.name,100),persona:string(m.persona,6000)}]));role.actorLocations=Object.fromEntries(v.members.filter(isObject).filter(m=>isId(m.id)&&typeof m.location==='string').map(m=>[m.id,string(m.location,100)]));}
    if(typeof v.stagePreset==='string')role.stagePreset=v.stagePreset.slice(0,100);
    if(typeof v.stageOutfit==='number')role.stageOutfit=Math.max(0,Math.min(63,Math.trunc(v.stageOutfit)));
    if(v.stageStyle==='step'||v.stageStyle==='linear'||v.stageStyle==='short')role.stageStyle=v.stageStyle;
    if('stageRoute' in v)role.stageRoute=readRoute(v.stageRoute);
    if(typeof v.freeWorld==='boolean'){role.freeWorld=v.freeWorld;role.presentActors=v.freeWorld&&Array.isArray(v.present)?v.present.filter((id):id is string=>members.includes(String(id))):undefined;}
    if (typeof v.signature === 'string') role.signature = string(v.signature, 100);
    if (validPalette(v.palette)) role.palette = v.palette;
    if (v.affinityScore === null || validScore(v.affinityScore)) role.affinityScore = v.affinityScore;
    return true;
  }
  const role = state.conversations.find(item => item.id === (parent === 'local-user' && type === 'relationship' ? id : parent));
  if (!role) return !v;
  if(type==='grant' && id){
    if(!v)return true;
    const epoch=Number(id);
    if(!Number.isSafeInteger(epoch)||epoch<=0||String(epoch)!==id||typeof v.owner!=='string'||!/^(phone|[0-9a-f]{12})$/.test(v.owner))return false;
    if(epoch>(role.senderGrant?.epoch??0) || epoch===role.senderGrant?.epoch && v.owner>role.senderGrant.owner)role.senderGrant={owner:v.owner,epoch};
    return true;
  }
  if (type === 'message' && id) {
    let indexed=buffers.get(role);
    if(!indexed){indexed=new Map(role.messages.map(m=>[m.id,m]));buffers.set(role,indexed);}
    if (!v) { indexed.delete(id); return true; }
    if (typeof v.text !== 'string' || (v.mode !== 'dialogue' && v.mode !== 'story')) return false;
    const old = indexed.get(id);
    const syncDetails = Object.fromEntries(Object.entries(v).filter(([key]) =>
      ['planMark','strictScene', 'storyRecord', 'confirmedStoryPosition', 'mentionsUser', 'speakerId', 'detail', 'knowledgeCitations'].includes(key)));
    const passages=Array.isArray(v.passages)?v.passages.filter(p=>isObject(p)&&typeof p.file==='string'&&typeof p.name==='string'&&p.name.length<=120&&Number.isSafeInteger(p.start)&&Number(p.start)>=0&&typeof p.text==='string'&&p.text.length<=1500).slice(0,4) as import('./referenceLibrary').Passage[]:old?.passages;
    const message = { id, scriptHidden:v.scriptHidden===true || undefined, scriptSystem:v.scriptSystem===true || undefined, stage:v.status!=='revoked' && v.mode==='story' && v.mine!==true ? readStage(v.stage) : undefined, passages:v.status==='revoked'?undefined:passages, mode: v.mode as 'dialogue' | 'story', text: v.text, mine: v.mine === true, at: number(v.time), turn:readChatTurn(v.turn)??old?.turn,
      speaker: string(v.speaker, 80), replyTo: isId(v.replyToId) ? v.replyToId : undefined,
      favorite: v.favorite === true, revoked: v.status === 'revoked', proactive: v.status === 'proactive' || old?.proactive === true, syncDetails };
    if (old) Object.assign(old, message);
    else indexed.set(id,{...message,syncedHistory:true});
    if (!role.temporary && v.mode === 'story' && isObject(v.strictScene) && isId(v.strictScene.id)) {
      const world = state.worlds.find(item => item.id === role.world && item.strict && item.id !== 'base');
      const stamp = v.strictScene;
      const position = isObject(stamp.position) ? stamp.position : {};
      const place = string(position.location, 100);
      if (world && stamp.opening === true && place && Array.isArray(stamp.present) &&
          !world.sceneEvents?.some(row => row.id === stamp.id) && message.at >= (world.scene?.updated ?? 0)) {
        const old = world.scene;
        const revision = Math.max(world.sceneEpoch ?? 0, old?.revision ?? 0) + 1;
        const validCast = new Set(state.conversations.filter(item => item.world === role.world).map(item => item.id));
        const scene = { place, time: string(position.time, 100), cast: stamp.present.filter(isId).filter(id => validCast.has(id)),
          facts: string(stamp.momentText, 320), from: role.id, updated: message.at, revision };
        world.scene = scene; world.sceneEpoch = revision;
        world.sceneEvents = [...(world.sceneEvents ?? []).slice(-199), { id: v.strictScene.id, before: old ?? null, after: scene,
          transition: string(v.text, 1600), syncExternal: true }];
      }
      const revision = world?.sceneEvents?.find(row => row.id === stamp.id)?.after.revision;
      const stored = indexed.get(id);
      if (stored && revision) stored.sceneRevision = revision;
    }
    return true;
  }
  if (type === 'memory' && id) {
    const current = roleMemories(role).filter(memory => memory.id !== id);
    if (v && typeof v.text === 'string') current.push({ ...v, id });
    setRoleMemories(role, current);
    return true;
  }
  if (type === 'relationship' && id) {
    const second = state.conversations.find(item => item.id === id);
    if (v && parent !== 'local-user' && id !== 'local-user' && second?.world !== role.world) return false;
    const edge = state.relations.find(item => [item.from, item.to].sort().join('/') === parent + '/' + id);
    if (edge) state.relations = state.relations.filter(item => item !== edge);
    if (v && string(v.label, 60)) state.relations.push({ from: parent, to: id, label: string(v.label, 60),
      detail: string(v.firstView, 500), otherDetail: string(v.secondView, 500), use: v.chatEnabled === true,
      syncSource: string(v.source, 300), syncRoomEnabled: v.roomEnabled === true });
    return true;
  }
  return false;
}

function payload(raw: unknown): Event[] {
  if (!Array.isArray(raw) || raw.length > 150000) throw new Error('同步记录格式无效');
  const events: Event[] = [];
  for (const item of raw) {
    if (!isObject(item) || typeof item.key !== 'string' || !keyPattern.test(item.key) || !number(item.at) ||
        item.at as number > Date.now() + 86400000 || (item.side !== 'android' && item.side !== 'desktop') ||
        (item.value !== null && !isObject(item.value))) throw new Error('同步记录格式无效或设备时间错误');
    events.push(item as Event);
  }
  return events;
}

const newer = (a: Stamp, b?: Stamp) => !b || a.at > b.at || (a.at === b.at && a.side > b.side);
const recordKinds = ['world', 'room', 'message', 'memory', 'relationship', ...socialKinds,'grant',...contextKinds,'filepref','addon'];
const rank = (event: Event) => recordKinds.indexOf(event.key.split('/')[0] ?? '');
function bioStamp(event:Event):BioStamp|undefined {
  if(!event.key.startsWith('room/')||typeof event.value?.bio!=='string'||event.value.dependencyOnly)return;
  const v=event.value.bioStamp;
  if(isObject(v)&&Number.isSafeInteger(v.at)&&Number(v.at)>=0&&Number(v.at)<=Date.now()+86400000&&(v.side==='desktop'||v.side==='android'))
    return {at:Number(v.at),side:v.side,text:event.value.bio.slice(0,1200)};
  return {at:event.value.bio?event.at:0,side:event.side,text:event.value.bio.slice(0,1200)};
}
export function mergePortable(state: Workspace, events: Event[], seen?: Ledger['seen'], signatures?: Ledger['signatures']) {
  const applied: Event[] = [];
  const buffers=new Map<Role,Map<string,Message>>();
  function flush(){
    for(const [role,rows] of buffers){
      const removed=new Set(role.messages.filter(m=>!rows.has(m.id)).map(m=>m.id));
      role.messages=[...rows.values()].sort((a,b)=>compareChatOrder(a,b)||(a.id<b.id?-1:a.id>b.id?1:0));
      eraseFloors(role,removed);
    }
    buffers.clear();
  }
  const postChanges = new Map<string,boolean>();
  for (const event of [...events].sort((a, b) => rank(a) - rank(b))) {
    if (seen && !newer(event, seen[event.key])) continue;
    const [kind,world,owner,post] = event.key.split('/');
    const parent = 'post/' + [world,owner,post].join('/');
    const deleted = (kind==='comment' || kind==='like') && (postChanges.get(parent) ?? (signatures?.[parent]===''));
    if(kind!=='message'&&buffers.size)flush();
    if (!apply(state, event, deleted,buffers)) throw new Error('同步记录无法关联到本地世界线或会话');
    if (kind==='post') postChanges.set(event.key,event.value===null);
    if (seen) seen[event.key] = { at: event.at, side: event.side };
    applied.push(event);
  }
  flush();
  return applied;
}

export function portableExport(workspace: Workspace, world?: string) {
  const at = Date.now();
  let source = workspace;
  if (world !== undefined) {
    const selected = workspace.worlds.find(item => item.id === world);
    if (!selected) throw new Error('世界线已变更，请重新选择');
    const conversations = workspace.conversations.filter(room => room.world === world);
    const ids = new Set(['local-user', ...conversations.map(room => room.id)]);
    source = { ...workspace, worlds: [selected], conversations,
      relations: workspace.relations.filter(edge => ids.has(edge.from) && ids.has(edge.to)) };
  }
  return { format: 'kivotos-device-data', version: 1, events: rows(source).map(row => ({ ...row, at, side: 'desktop' })) };
}

export function portableImport(workspace: Workspace, raw: unknown) {
  if (!isObject(raw) || raw.format !== 'kivotos-device-data' || raw.version !== 1) throw new Error('请选择双端交换包');
  const { fresh } = importSelection(workspace, payload(raw.events));
  return mergePortable(workspace, fresh).length;
}

function importSelection(workspace: Workspace, events: Event[]) {
  const known = new Set(rows(workspace).map(row => row.key));
  const unique = new Map(events.filter(row => row.value !== null).map(row => [row.key, row]));
  if (unique.get('world/base')?.value?.affinityEnabled === true &&
      workspace.worlds.find(w => w.id === 'base')?.affinityEnabled === undefined &&
      !workspace.conversations.some(room => room.world === 'base')) known.delete('world/base');
  return { fresh: [...unique.values()].filter(row => !known.has(row.key)), total: unique.size };
}

export function previewPortable(workspace: Workspace, raw: unknown) {
  if (!isObject(raw) || raw.format !== 'kivotos-device-data' || raw.version !== 1) throw new Error('请选择双端交换包');
  const events = payload(raw.events);
  const { fresh, total } = importSelection(workspace, events);
  // Resolve references on a copy before asking to import; malformed packages never partially apply.
  mergePortable(JSON.parse(json(workspace)), fresh);
  return { added: fresh.length, kept: total - fresh.length,
    worlds: [...new Map(events.filter(row => row.value && row.key.startsWith('world/')).map(row => [row.key, string(row.value?.name, 40)])).values()],
    dialogue: fresh.filter(row => row.key.startsWith('message/') && row.value?.mode === 'dialogue').length,
    story: fresh.filter(row => row.key.startsWith('message/') && row.value?.mode === 'story').length,
    counts: recordKinds.slice(0,9).map(type => fresh.filter(row => row.key.startsWith(type + '/')).length) };
}

function base64(data: Uint8Array) {
  let text = '';
  for (let offset = 0; offset < data.length; offset += 8192)
    text += String.fromCharCode(...data.subarray(offset, offset + 8192));
  return btoa(text);
}

export async function wireKeys(code: string) {
  if (!codePattern.test(code)) throw new Error('请从 Windows 端复制完整的配对码');
  return {
    pair: await hash('kivotos-pair-v1:' + code),
    lanKey: await hash('kivotos-lan-v1:' + code),
    cipher: await crypto.subtle.importKey('raw', unhex(await hash('kivotos-data-v1:' + code)), 'AES-GCM', false, ['encrypt', 'decrypt']),
  };
}

async function seal(cipher: CryptoKey, id: string, value: unknown, file = false): Promise<Wire> {
  const nonce = crypto.getRandomValues(new Uint8Array(12));
  const raw = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv: nonce, additionalData: utf8.encode('desktop:' + id) },
    cipher, utf8.encode(json(value))));
  const bytes = new Uint8Array(nonce.length + raw.length);
  bytes.set(nonce); bytes.set(raw, 12);
  return { id, data: base64(bytes), file };
}

async function decrypt(cipher: CryptoKey, row: Wire): Promise<unknown> {
  if (!codePattern.test(row.id) || row.data.length > 950000) throw new Error('不支持的同步记录');
  const bytes = Uint8Array.from(atob(row.data), s => s.charCodeAt(0));
  const clear = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: bytes.subarray(0, 12),
    additionalData: utf8.encode('android:' + row.id) }, cipher, bytes.subarray(12));
  return JSON.parse(utf8Text.decode(clear));
}

async function unseal(cipher: CryptoKey, row: Wire): Promise<Event[]> {
  // decrypt verifies the peer direction; side belongs to the version stamp, including replayed records.
  return payload(await decrypt(cipher, row));
}

export function assistantReadable(file:DeviceFile){
  if(!file.ready||file.removed||file.draft)return false;
  return /\.(txt|md|csv|tsv|json|log)$/i.test(file.name) && file.size<=4194304 ||
    /\.(docx|xlsx|xls|pptx|ods|rtf|zip|doc|ppt)$/i.test(file.name) && file.size<=12582912 ||
    /\.(pdf|png|jpg|jpeg|bmp|tif|tiff)$/i.test(file.name) && file.size<=33554432;
}
const fileLedger = (keys: Awaited<ReturnType<typeof wireKeys>>) => 'sync_files_' + keys.pair;
export const localFiles = async (code: string) => {
  const name = fileLedger(await wireKeys(code));
  return await invoke<DeviceFile[] | null>('sync_read_local', { name }) ?? [];
};
export const saveLocalFiles = async (code: string, files: DeviceFile[]) => {
  const name = fileLedger(await wireKeys(code));
  return invoke('sync_write_local', { name, value: files });
};

export async function requeueLocalSync(code: string) {
  const keys = await wireKeys(code);
  const name = 'sync_' + keys.pair;
  const ledger = await invoke<Ledger | null>('sync_read_local', { name }) ?? reset();
  for (const key of Object.keys(ledger.signatures)) {
    if (ledger.signatures[key]) delete ledger.signatures[key];
  }
  await invoke('sync_write_local', { name, value: ledger });
  const files = await localFiles(code);
  for (const file of files) if (file.owner === 'desktop' && !file.removed && !file.draft) {
    delete file.published;
    file.reissue = crypto.randomUUID();
  }
  await saveLocalFiles(code, files);
}

async function fileStatus(id: string, size: number) {
  return invoke<{ ready: boolean; offset: number }>('sync_file_status', { id, size });
}

function stageIdentity(row:Record<string,unknown>):row is Record<string,unknown>&{stagePack:string;edition:number}{
  return typeof row.stagePack==='string'&&/^[a-z0-9][a-z0-9_-]{0,59}$/.test(row.stagePack)&&Number.isSafeInteger(row.edition)&&(row.edition as number)>=1;
}
export function stageRouteEnabled(settings:SyncSettings,cloud:boolean){
  return cloud?settings.tier===3&&settings.stageServer===true:settings.tier>=2&&settings.stageWifi===true;
}
export function maySendStagePacket(f:DeviceFile,settings:SyncSettings,scope:Scope,cloud:boolean,preferred:boolean){
  const side=f.owner==='android'?'phone':'desktop',routes=f.stageRoutes??0;
  if(!stageRouteEnabled(settings,cloud)||!(routes&(cloud?2:1))||(scope.source!=='merge'&&scope.source!==side))return false;
  if(f.demand)return f.demand.cloud===cloud;
  return preferred||(cloud&&(!(routes&1)||!settings.stageWifi));
}
type PackRequest={type:'stageRequest'; id:string; at:number; cloud:boolean};
type PackRun=PackRequest & {notify:boolean; catalog?:string[]};
const packRunKey=(pair:string)=>'kivotos-stage-run-v2:'+pair;
function packRun(pair:string):PackRun|undefined{
  const raw=globalThis.localStorage?.getItem(packRunKey(pair));
  if(!raw)return;
  const run=JSON.parse(raw) as PackRun;
  if(Date.now()-run.at<86400000)return run;
}
function storeRun(pair:string,run:PackRun){localStorage.setItem(packRunKey(pair),JSON.stringify(run));}
function acceptPackRequest(pair:string,packet:Record<string,unknown>,cloud:boolean){
  const at=packet.at,id=packet.id;
  if(typeof id!=='string'||!fileId.test(id)||typeof at!=='number'||!Number.isSafeInteger(at)||at>Date.now()+60000||Date.now()-at>=86400000||packet.cloud!==cloud)return;
  const prior=packRun(pair);
  if(prior&&(prior.at>at||prior.at===at&&prior.id>=id))return;
  storeRun(pair,{type:'stageRequest',id,at,cloud,notify:false});
}
export async function probeSyncRoute(settings:SyncSettings,cloud:boolean){
  if(settings.tier<(cloud?3:2)||!settings.code||settings.paused)throw Error('请先保存配对设置并继续同步。');
  if(!cloud&&settings.tier===3&&settings.relayOnly)throw Error('当前策略为仅服务器，请先切换为 Wi-Fi 优先并保存。');
  if(cloud&&(!settings.server||!settings.token))throw Error('请先填写 HTTPS 服务器地址和访问令牌。');
  const {pair}=await wireKeys(settings.code);
  const reply=await invoke<Exchange>('sync_exchange',{body:{pair,side:'desktop',put:[],check:[],ack:[]},server:cloud?settings.server:null,token:cloud?settings.token:null});
  if(!reply||![reply.accepted,reply.done,reply.received].every(Array.isArray))throw Error('未收到有效的设备同步回执。');
  if(!cloud&&!reply.phone)throw Error('手机尚未连接，请在同一网络打开手机端设备同步。');
  return pair;
}
export async function startPackSync(settings:SyncSettings,cloud:boolean){
  const pair=await probeSyncRoute(settings,cloud);
  storeRun(pair,{type:'stageRequest',id:crypto.randomUUID(),at:Date.now(),cloud,notify:true});
}
async function prepareStageFiles(settings:SyncSettings,scope:Scope,files:DeviceFile[],pair:string,run?:PackRun){
  if(!stageRouteEnabled(settings,false)&&!stageRouteEnabled(settings,true))return false;
  const {syncPackCatalog,installSyncedPack}=await import('./stageLibrary');
  const catalog=await syncPackCatalog();
  if(run&&!run.catalog){
    run.catalog=catalog.filter(p=>p.token).map(p=>p.id+'/'+p.edition);
    if(packRun(pair)?.id===run.id)storeRun(pair,run);
  }
  const selected=(id:string,edition:number|undefined)=>!run||run.catalog!.includes(id+'/'+edition);
  let changed=false;
  const routes=(stageRouteEnabled(settings,false)?1:0)|(stageRouteEnabled(settings,true)?2:0);
  for(const f of files){
    if(f.stagePack&&f.owner==='desktop'&&selected(f.stagePack,f.edition)&&(f.stageRoutes!==routes||f.stageAttempt!==run?.id)){f.stageRoutes=routes;f.stageAttempt=run?.id;f.published=false;changed=true;}
    if(!f.stagePack||!f.edition||f.removed||f.owner!=='android'||scope.source==='desktop')continue;
    if(f.stageInstalled&&f.stageAttempt===run?.id)continue;
    f.stageAttempt=run?.id;f.stageInstalled=false;
    const edition=f.edition;
    if(catalog.some(p=>p.id===f.stagePack&&p.edition>=edition)){f.stageInstalled=true;delete f.wanted;changed=true;continue;}
    if(f.paused||(f.stageRetry??0)>Date.now()||!((f.stageRoutes??0)&routes))continue;
    try{
      if(!f.ready&&f.wanted&&(await fileStatus(f.id,f.size)).ready){f.ready=true;delete f.wanted;}
      if(f.ready){await installSyncedPack(f.id,f.stagePack,f.edition);f.stageInstalled=true;}
      else if(!f.wanted){await invoke('sync_file_space',{id:f.id,size:f.size});f.wanted=crypto.randomUUID();}
      else continue;
      delete f.stageIssue;
    }catch(e){f.stageIssue=String(e);f.stageRetry=Date.now()+60000;}
    changed=true;
  }
  if(scope.source!=='phone'&&files.filter(f=>!f.removed).length<1000){
    for(const pack of catalog){
      if(!pack.token||!selected(pack.id,pack.edition)||files.some(f=>f.stagePack===pack.id&&f.edition===pack.edition&&(f.owner==='desktop'||f.stageInstalled)))continue;
      const id=crypto.randomUUID();
      const blob=await invoke<{size:number;digest:string}>('stage_sync_export',{id,pack:pack.id,token:pack.token});
      files.push({...blob,id,stagePack:pack.id,edition:pack.edition,stageRoutes:routes,stageAttempt:run?.id,name:pack.title.slice(0,230)+'.zip',owner:'desktop',ready:true,auto:false,created:Date.now()});
      changed=true;break;
    }
  }
  return changed;
}
async function nextFilePacket(files: DeviceFile[]): Promise<FilePacket | undefined> {
  for (const file of files) {
    if (file.removed && file.removePending && file.room === 'kivotos-file-transfer-assistant') {
      return { type: 'remove', id: file.id };
    }
  }
  for (const file of files) {
    if (file.removed || file.draft || file.owner !== 'desktop' || file.published) continue;
    return { type: 'card', card: { id: file.id, name: file.name, size: file.size,
      digest: file.digest, auto: file.auto, stagePack:file.stagePack,edition:file.edition,stageRoutes:file.stageRoutes,owner: 'desktop', room: file.room, mode: file.mode, hasCaption:file.hasCaption,instruction:file.hasCaption===undefined?file.instruction:undefined, batchId:file.batchId,batchIndex:file.batchIndex,review:file.review,actorId:file.actorId,actorName:file.actorName,artifact:file.artifact,answer:file.answer, answerAt:file.answerAt, repairStamp:file.repairStamp, created:file.created, reissue: file.reissue, ...(file.sendOriginal?{sendOriginal:true}:{}) } };
  }
  for (const file of transferOrder(files)) {
    file.servedAt = Date.now();
    if (file.owner === 'desktop' && file.demand) {
      const { offset, request } = file.demand;
      const bytes = await invoke<string>('sync_read_wire_block', { id: file.id, offset });
      return { type: 'block', id: file.id, offset, request, bytes };
    }
    if (file.wanted) {
      const state = await fileStatus(file.id,file.size);
      if (!state.ready) return { type: 'want', id: file.id, request: file.wanted,
        offset: Math.floor(state.offset / blockSize) * blockSize };
    }
  }
  return undefined;
}

export function transferOrder(files: DeviceFile[]) {
  return files.filter(file => !file.draft && (file.owner === 'desktop' ? !!file.demand : !file.removed && !!file.wanted && !file.ready && !file.paused))
    .sort((a, b) => (a.servedAt ?? 0) - (b.servedAt ?? 0));
}
export function setDownloadPaused(file: DeviceFile, paused: boolean) {
  if (file.owner !== 'android' || file.ready) return;
  file.paused = paused;
  // Invalidate in-flight requests; they are acknowledged but never written after pausing.
  if (paused) delete file.wanted;
  else file.wanted = crypto.randomUUID();
}

async function receiveFile(raw: unknown, files: DeviceFile[],cloud:boolean) {
  if (!isObject(raw)) throw new Error('文件同步记录无效');
  if (raw.type === 'card') {
    const data = raw.card;
    if (!isObject(data) || typeof data.id !== 'string' || !fileId.test(data.id) || data.owner !== 'android' ||
        typeof data.digest !== 'string' || !codePattern.test(data.digest) || typeof data.name !== 'string' ||
        !data.name || data.name.length > 255 || typeof data.size !== 'number' || number(data.size) !== data.size ||
        data.size > 4 * 1024 ** 3) throw new Error('文件卡片无效');
    const existing=files.find(file=>file.id===data.id);
    if(data.stagePack&&!stageIdentity(data))throw Error('素材包标识无效');
    if(existing&&existing.stagePack&&existing.owner==='android'&&existing.digest===data.digest&&data.stagePack===existing.stagePack)existing.stageRoutes=Number(data.stageRoutes)&3;
    if (!existing) {
      if (files.filter(file=>!file.removed).length >= 1000) throw new Error('设备文件列表已满');
      const enough = !data.stagePack && data.auto === true && data.size <= autoSize &&
        await invoke('sync_file_space', { id: data.id, size: data.size }).then(() => true, () => false);
      files.push({ id: data.id, name: data.name, size: data.size, digest: data.digest, owner: 'android',
        stagePack:stageIdentity(data)?data.stagePack:undefined,edition:stageIdentity(data)?data.edition:undefined,stageRoutes:Number(data.stageRoutes)&3,
        auto: data.auto === true&&!data.stagePack, wanted: enough ? crypto.randomUUID() : undefined,
        artifact:data.artifact===true,actorId:isId(data.actorId)?data.actorId:undefined,actorName:typeof data.actorName==='string'?data.actorName.slice(0,80):undefined,
        messageId:isId(data.messageId)?data.messageId:undefined,
        instruction:typeof data.instruction==='string'?data.instruction.slice(0,8000):undefined, created:typeof data.created==='number' && Number.isSafeInteger(data.created) && data.created>0 && data.created<=Date.now()+86400000?data.created:Date.now(),
        room: isId(data.room) ? data.room : undefined, mode: data.mode === 'story' ? 'story' : 'dialogue' });
    }
    return;
  }
  if (raw.type === 'remove') {
    if (typeof raw.id !== 'string' || !fileId.test(raw.id)) return;
    const target = files.find(item => item.id === raw.id);
    if (target && target.room === 'kivotos-file-transfer-assistant') {
      target.removed = true; delete target.wanted; delete target.demand; delete target.removePending;
    }
    return;
  }
  const file = files.find(item => item.id === raw.id);
  if (file?.draft || file?.removed && (file.owner!=='desktop' || raw.type!=='want')) return;
  if (!file) throw new Error('等待文件卡片');
  if (typeof raw.request !== 'string' || !fileId.test(raw.request) || typeof raw.offset !== 'number' ||
      number(raw.offset) !== raw.offset || raw.offset > file.size || raw.offset % blockSize !== 0) throw new Error('分块编号无效');
  if (raw.type === 'want' && file.owner === 'desktop') {
    if (!file.demand || file.demand.request !== raw.request || file.demand.offset <= raw.offset) {
      file.demand = { offset: raw.offset, request: raw.request, cloud };
    }
    return;
  }
  if (raw.type !== 'block' || file.owner !== 'android' || typeof raw.bytes !== 'string' || raw.bytes.length > 700000)
    throw new Error('文件分块无效');
  if (file.paused || file.wanted !== raw.request || file.ready) return;
  try {
    await invoke('sync_save_wire_block', { id: file.id, size: file.size, digest: file.digest, offset: raw.offset, data:raw.bytes });
  } catch (error) {
    if (String(error).includes('完整校验失败')) {
      file.wanted = crypto.randomUUID();
      file.offset = 0;
    }
    throw error;
  }
  Object.assign(file, await fileStatus(file.id,file.size));
  if (file.ready) delete file.wanted;
}

function scopedRows(workspace:Workspace,scope:Scope,side:'desktop'|'phone'){
  const selection=scope[side],worlds=new Set(workspace.conversations.filter(r=>!selection.roles||selection.roles.includes(r.id)).map(r=>r.world));
  const addonRows=selection.roles===null&&selection.groups.includes('addons')?Object.entries(workspace.addonWire??{}).map(([key,value])=>({key,value})):[];
  if(selection.groups.length===1&&selection.groups.includes('addons'))return addonRows;
  return [...rows(workspace,scope.source!=='merge'),...addonRows].filter(r=>permits(scope,side,r.key,r.value)&&(!selection.roles||!['world','chapter','post','like','comment','wlore','wref','study','media'].includes(r.key.split('/')[0]!)||worlds.has(r.key.split('/')[1]!))).map(r=>{
    if(r.key.startsWith('world/')&&!selection.groups.includes('world'))return {...r,value:{id:r.value.id,name:r.value.name,dependencyOnly:true}};
    if(r.key.startsWith('room/')){
      if(!selection.groups.includes('story'))delete r.value.stageRoute;
      if(!selection.groups.includes('profile'))return {...r,value:{id:r.value.id,name:r.value.name,world:r.value.world,...(r.value.temporary===true?{temporary:true,temporaryMode:r.value.temporaryMode}:{}),dependencyOnly:true,...('stageRoute' in r.value?{stageRoute:r.value.stageRoute}:{})}};
    }
    return r;
  });
}
async function prepare(workspace: Workspace, ledger: Ledger, scope:Scope) {
  const source = scopedRows(workspace,scope,'desktop');
  const lanes = ledger.lanes ??= {};
  for(const row of source)if(row.key.startsWith('message/'))lanes[row.key]=String(row.value.mode);
  const available = new Set(source.map(row => row.key));
  const next = (key: string, value: RecordData | null, signature: string) => {
    const at = Math.max(Date.now(), ledger.lastClock + 1);
    ledger.lastClock = at;
    ledger.signatures[key] = signature;
    const stamp=ledger.carry?.sig[key]===signature&&ledger.carry.seen[key]||{at,side:'desktop' as const};
    if(key.startsWith('room/')&&typeof value?.bio==='string'){
      const bios=ledger.bios??={};
      const prior=bios[key];
      if(!prior||prior.text!==value.bio)bios[key]={text:value.bio,at:value.bio||prior?at:0,side:'desktop'};
      value={...value,bioStamp:{at:bios[key]!.at,side:bios[key]!.side}};
    }
    const event = { key, value, ...stamp };
    ledger.seen[key] = stamp;
    ledger.pending[key] = event;
  };
  const digests = await Promise.all(source.map(async ({ key, value }) => {
    const signature = json(value);
    return { key, value, signature: utf8.encode(signature).length <= 690000 ? await hash(signature) : '' };
  }));
  for (const { key, value, signature } of digests) {
    if(key.startsWith('media/')&&value)lanes[key]=value.slot+'/'+value.owner;
    if (key === 'world/base' && value.affinityEnabled === undefined && !workspace.conversations.some(r => r.world === 'base')) continue;
    if (signature && (ledger.signatures[key] !== signature || key.startsWith("room/") && typeof value.bio==="string" && !ledger.bios?.[key])) next(key, value, signature);
  }
  for (const key of Object.keys(ledger.signatures)) {
    if (!permits(scope,'desktop',key,null,lanes[key]))continue;
    if(key.startsWith('addon/')&&!available.has(key)&&ledger.signatures[key])next(key,null,'');
    if (!available.has(key) && ledger.signatures[key] !== '' && /^(message|memory|relationship)\//.test(key)
        && (key.startsWith('relationship/') || available.has('room/' + key.split('/')[1]))) next(key, null, '');
    const [kind,parentId]=key.split('/');
    if(kind && contextKinds.includes(kind)&&ledger.signatures[key]&&!available.has(key)&&available.has((kind==='wref'||kind==='wlore'||kind==='study'||kind==='media'?'world/':'room/')+parentId))next(key,null,'');
    if (!available.has(key) && ledger.signatures[key] && socialKinds.includes(key.split('/')[0]!) &&
        available.has('world/' + key.split('/')[1])) next(key, null, '');
  }
}

function page(ledger: Ledger, lan:boolean,addons=false) {
  const events: Event[] = [];
  let total = 2;
  for (const row of Object.values(ledger.pending).sort((a, b) => rank(a) - rank(b) || a.at - b.at)) {
    if(row.key.startsWith('addon/')!==addons)continue;
    const length = utf8.encode(json(row)).length + 1;
    if ((events.length && total + length > (lan?630000:300000)) || events.length >= (lan?384:192)) break;
    events.push(row);
    total += length;
  }
  return events;
}

export function roleCatalog(work:Workspace):PeerRole[]{
  const worlds=new Map(work.worlds.map(w=>[w.id,w.name]));
  return work.conversations.slice(0,4096).map(r=>({id:r.id,name:(r.name+(r.temporary?' · 临时':'')+' · '+(worlds.get(r.world)||r.world)).slice(0,80)}));
}

export type SyncView = {scope:Scope; peers:PeerRole[]; total:number; remaining:number; peer?:{total:number;remaining:number}; active:boolean};
let addonStart='',addonDone='';
export async function startAddonSync(settings:SyncSettings){
  if(settings.paused||settings.relayOnly||settings.tier<2)throw Error('请先连接 Wi-Fi 直连并恢复同步');
  await probeSyncRoute(settings,false);addonStart=crypto.randomUUID();addonDone='';
}
async function negotiateScope(settings:SyncSettings,keys:Awaited<ReturnType<typeof wireKeys>>,work:Workspace) {
  const name='sync_scope_'+keys.pair;
  const prior=await invoke<{scope:Scope; peers:PeerRole[]}|null>('sync_read_local',{name});
  let scope=newestScope(readScope(settings.scope),readScope(prior?.scope));
  let peers=prior?.peers??[];
  const catalog=roleCatalog(work);
  const consume=(value:unknown)=>{
    if(!isObject(value))return;
    scope=newestScope(scope,readScope(value.scope));
    if(Array.isArray(value.catalog))peers=value.catalog.filter(isObject).filter(r=>isId(r.id)&&typeof r.name==='string').map(r=>({id:String(r.id),name:String(r.name).slice(0,80)}));
  };
  const base={pair:keys.pair,side:'desktop',put:[],check:[],ack:[]};
  let inventory:{session:string;ids:string[]}|undefined;
  let addonSession='',addonCompleted=false;let supported=false;
  if(!(settings.tier===3&&settings.relayOnly)||settings.wifiAssistant)try {
    const hello=await invoke<{addonSession?:string;addonCompleted?:string;scopeVersion?:number;fileInventory?:{session:string;ids:string[]}}>('sync_exchange',{body:{...base,scopeHello:true,scope,catalog,addonStart,addonDone},server:null,token:null});
    if(hello?.scopeVersion===1){consume(hello);supported=true;addonCompleted=!!addonDone&&hello.addonCompleted===addonDone;if(addonCompleted)addonDone='';addonSession=hello.addonSession??'';addonStart='';if(hello.fileInventory && fileId.test(hello.fileInventory.session)&&Array.isArray(hello.fileInventory.ids))inventory=hello.fileInventory;}
  } catch { /* The data exchange reports the transport-specific error. */ }
  if(settings.tier===3&&settings.server&&settings.token){
    const rpc=(put:Wire[],ack:string[])=>invoke<Exchange>('sync_exchange',{body:{...base,scopeMailbox:true,put,ack},server:settings.server,token:settings.token});
    const info={scope,catalog},id=await hash('scope:'+Math.floor(Date.now()/60000)+':'+json(info));
    const reply=await rpc([await seal(keys.cipher,id,info)],[]).catch(()=>undefined);
    if(reply?.received.length){
      for(const packet of reply.received)consume(await decrypt(keys.cipher,packet));
      await invoke('sync_write_local',{name,value:{scope,peers}});
      await rpc([],reply.received.map(p=>p.id)).catch(()=>{});
    }
  }
  if(json(prior)!==json({scope,peers}))await invoke('sync_write_local',{name,value:{scope,peers}});
  return {scope,peers,supported,inventory,addonSession,addonCompleted};
}

// The sticker shelf is shared across worlds. Publish it once per selected scope.
function mediaInputs(work:Workspace,scope:Scope) {
  const selected=scope.desktop;
  const roles=work.conversations.filter(r=>selected.roles===null||selected.roles.includes(r.id));
  const worlds=work.worlds.filter(w=>selected.roles===null||roles.some(r=>r.world===w.id));
  const libraryWorld=worlds.find(w=>w.id==='base')??worlds[0];
  return {worlds,libraryWorld,roles};
}
let lastMediaInputs:unknown[]=[];
async function prepareMedia(scope:Scope,current:()=>Workspace,commit:(v:Workspace,expected?:string)=>Promise<void>,active:()=>boolean){
  if(scope.source==='phone'||!scope.desktop.groups.some(g=>g==='profile'||g==='context'))return;
  const work=current(),{worlds,libraryWorld,roles}=mediaInputs(work,scope);
  const fingerprint=()=>[scope.rev,work.profile.avatar,...worlds.flatMap(w=>[w.id,...(w.previews??[]).map(p=>p.url)]),
    ...roles.flatMap(r=>[r.id,r.avatar,r.coverKey]),...(work.stickers??[]).flatMap(id=>[id,work.stickerNames?.[id]])];
  const inputs=fingerprint();
  if(inputs.length===lastMediaInputs.length&&inputs.every((v,i)=>v===lastMediaInputs[i]))return;
  const before=json(work),next=JSON.parse(before) as Workspace;
  let changed=false;
  for(const world of worlds){
    const w=next.worlds.find(w=>w.id===world.id)!;
    await collectPreviews(next,w,scope.desktop,world===libraryWorld);
    const old=new Map((world.previews??[]).map(p=>[p.id,p]));
    changed ||= old.size!==w.previews!.length||w.previews!.some(p=>old.get(p.id)?.url!==p.url||old.get(p.id)?.label!==p.label);
  }
  if(!active())return;
  if(changed)await commit(next,before);
  if(changed||before===json(current()))lastMediaInputs=inputs;
}

let acceptedLanBatch='', acceptedUntil=0;
export async function syncDesktop(settings: SyncSettings, current: () => Workspace,
  commit: (workspace: Workspace, expected?: string) => Promise<void>, active: () => boolean,
  report?: (value: SyncReport) => Promise<void>, view?: (value:SyncView)=>void, mayReceive:()=>boolean=()=>true) {
  if (settings.tier < 2 || !settings.code || settings.paused) return '';
  const keys = await wireKeys(settings.code);
  const run=packRun(keys.pair), onlyRelay=settings.tier===3&&settings.relayOnly;
  settings={...settings,stageWifi:!!run&&!run.cloud&&!onlyRelay,stageServer:!!run?.cloud};
  let {scope,peers,supported,inventory,addonSession,addonCompleted}=await negotiateScope(settings,keys,current());
  if(!active())return '';
  const manual=!!addonSession&&!onlyRelay;
  const mask=(s:Scope['desktop']):Scope['desktop']=>manual?{roles:null,groups:['addons']}:{...s,groups:s.groups.filter(g=>g!=='addons')};
  scope={...scope,desktop:mask(scope.desktop),phone:mask(scope.phone),...(manual?{source:'merge' as const,mirror:false}:{})};
  const addonSelected=(s:Scope['phone'])=>s.roles===null&&s.groups.includes('addons');
  let addonPrepared=false, addonReceived=false;
  if ((addonSelected(scope.desktop)||addonSelected(scope.phone)) && mayReceive()) {
    const {prepareExtensionSync}=await import('./extensionTransferHost');
    await prepareExtensionSync(current,commit,active,scope.source!=='phone'&&addonSelected(scope.desktop));
    addonPrepared=true;
  }
  if(mayReceive())await prepareMedia(scope,current,commit,active);
  if(!active())return '';
  const ledgerKey = (manual?'sync_addons_':'sync_') + keys.pair;
  const ledger = await invoke<Ledger | null>('sync_read_local', { name: ledgerKey }) ?? reset();
  if(mayReceive() && scope.source==='phone' && ledger.revision===scope.rev && ledger.targetHashes){
    await prepareMedia({...scope,source:'merge',desktop:scope.phone},current,commit,active);
    const target=new Map(scopedRows(current(),scope,'phone').map(r=>[r.key,r.value]));
    let changed=(await Promise.all(Object.entries(ledger.targetHashes).map(async ([key,digest])=>{
      const value=target.get(key);
      return (value?await hash(json(value)):'')!==digest;
    }))).some(Boolean);
    if(!changed&&scope.mirror&&ledger.completedMirror)changed=[...target.keys()].some(k=>mirrorRecord(k)&&!ledger.inventory?.[k]);
    if(changed&&active()){
      const rev=String(Math.max(Date.now(),Number(scope.rev.slice(0,13))+1))+'-'+crypto.randomUUID();
      const next=await negotiateScope({...settings,scope:{...settings.scope,rev} as Scope},keys,current());
      scope={...next.scope,desktop:mask(next.scope.desktop),phone:mask(next.scope.phone)};peers=next.peers;supported=next.supported;inventory=next.inventory;
    }
  }
  if ((ledger.revision??'')!==scope.rev){
    const carry=scope.source==='merge'?{sig:ledger.signatures,seen:ledger.seen}:undefined;
    Object.assign(ledger,reset(),{lastClock:ledger.lastClock,revision:scope.rev,carry,lanes:ledger.lanes??{},targetHashes:scope.source==='phone'?{}:undefined,inventory:{},completedMirror:'',sentMirror:'',previousRemaining:0,progressMax:0});
  }
  const save = () => invoke('sync_write_local', { name: ledgerKey, value: ledger });
  const files = manual ? [] : await localFiles(settings.code);
  let packProblem='';
  let archiveChanged=false;
  try{if(!manual)archiveChanged=await prepareStageFiles(settings,scope,files,keys.pair,run);}catch(e){packProblem='演出素材包 · '+String(e);archiveChanged=true;}

  for(const card of files.filter(f=>f.artifact&&f.owner==='android'&&f.room&&f.ready&&!f.removed&&!f.workspaceSaved&&allowsFile(scope,'phone',f.room)&&Date.now()-(f.workspaceAttempt??0)>30000).slice(0,6)){
    try{
      await invoke('sync_store_phone_delivery',{pair:keys.pair,room:card.room,id:card.id,name:card.name,digest:card.digest});
      card.workspaceSaved=true;delete card.workspaceIssue;
    }catch(e){card.workspaceIssue=String(e);card.workspaceAttempt=Date.now();}
    archiveChanged=true;
  }
  if(archiveChanged)await saveLocalFiles(settings.code,files);

  if(inventory){
    const known=new Set(inventory.ids),stamp=inventory.session+'/'+scope.rev;
    for(const file of files){
      if(file.owner==='desktop'&&!file.draft&&!file.removed&&file.published&&!known.has(file.id)&&file.repairStamp!==stamp&&(file.stagePack?scope.source!=='phone':allowsFile(scope,'desktop',file.room))){
        file.published=false;file.repairStamp=stamp;
      }
    }
  }
  const saveFiles = () => saveLocalFiles(settings.code, files);
  // Committing content always precedes acknowledging the corresponding transport batch.
  await prepare(current(), ledger,scope);
  delete ledger.carry;
  await save();
  const manifest=async(keys:string[])=>hash(keys.sort().join('\n'));
  const total=Object.keys(ledger.pending).length;
  let peer:Exchange['peerProgress'];
  const updateView=(receiving=false)=>view?.({scope,peers,total,remaining:Object.keys(ledger.pending).length,peer,active:receiving});
  const progress=ledger as Ledger&{progressMax?:number;previousRemaining?:number};
  if(total)progress.progressMax=progress.previousRemaining?Math.max(total,progress.progressMax??0):total;
  progress.previousRemaining=total;
  updateView();
  let relayIssue = '';
  let lanIssue = '';
  const sync = async (cloud: boolean, push: boolean) => {
    if (!active()) return undefined;
    if(!cloud&&scope.rev&&!supported){
      if(settings.tier===2)throw Error('未收到同步范围回执，请确认两端均已更新且已连接');
      return undefined;
    }
    const batch = push ? page(ledger,!cloud,manual&&!cloud) : [];
    const file = manual ? undefined : await nextFilePacket(files.filter(f=>{
      const side=f.owner==='android'?'phone':'desktop';
      if(f.removed&&f.removePending&&f.room==='kivotos-file-transfer-assistant')return push;
      if(!f.stagePack)return push&&allowsFile(scope,side,f.room);
      return (f.owner!=='desktop'||f.stageAttempt===run?.id)&&maySendStagePacket(f,settings,scope,cloud,push);
    }));
    if (file) await saveFiles();
    const transferId = await hash(json(batch.map(row => [row.key, row.at, row.side])));
    const filePacketId = file ? await hash(json(file)) : '';
    const receiptKey=keys.pair+scope.rev+transferId;
    const queued=!cloud&&receiptKey===acceptedLanBatch&&performance.now()<acceptedUntil;
    const put = batch.length&&!queued ? [await seal(keys.cipher, transferId, batch)] : [];
    const controlId=!manual && run?.notify && run.cloud===cloud ? await hash('stage:'+run.id):'';
    if(controlId&&run){
      const {type,id,at}=run;
      put.unshift(await seal(keys.cipher,controlId,{type,id,at,cloud},true));
    }
    let endId='';
    if(push&&!batch.length&&scope.mirror&&scope.source==='desktop'){
      const ids=Object.keys(ledger.signatures).filter(k=>mirrorRecord(k)&&ledger.signatures[k]);
      const digest=await manifest(ids);
      endId=await hash('mirror:'+scope.rev+':'+digest);
      if(ledger.sentMirror!==endId)put.push(await seal(keys.cipher,endId,{type:'mirrorEnd',revision:scope.rev,count:ids.length,digest},true));
    }
    if (file) {
      const packet = await seal(keys.cipher, filePacketId, file, true);
      if (put.reduce((n,r)=>n+r.data.length,0) + packet.data.length <= 980000) put.push(packet);
    }
    if (!active()) return undefined;
    const exchange = async (ack: string[]) => {
      try {
        const started=Date.now();
        const packet=await invoke<Exchange>('sync_exchange', {
          body: { pair: keys.pair, scopeRev:scope.rev, ...(manual?{addonSession}:{}), total:progress.progressMax??0, remaining:Object.keys(ledger.pending).length, side: 'desktop', put: ack.length ? [] : put,
            check: [controlId,batch.length ? transferId : '', filePacketId,endId&&ledger.sentMirror!==endId?endId:''].filter(Boolean), ack },
          server: cloud ? settings.server : null, token: cloud ? settings.token : null,
        });
        if(cloud)observeRelayDate(packet.relayDate,started);
        return packet;
      } catch (error) {
        if (cloud) relayIssue = '服务器 · ' + syncProblem(error);
        else if (settings.tier === 3 && settings.server && settings.token) lanIssue = '局域网 · ' + syncProblem(error);
        else throw error;
        return undefined;
      }
    };
    const response = await exchange([]);
    if (!response || !active()) return undefined;
    if(controlId&&response.done.includes(controlId)){
      const latest=packRun(keys.pair);
      if(latest?.id===run?.id&&latest)storeRun(keys.pair,{...latest,notify:false});
    }
    if(!cloud&&response.accepted.includes(transferId)){acceptedLanBatch=receiptKey;acceptedUntil=performance.now()+3500;}
    if(response.peerProgress)peer=response.peerProgress;
    updateView(!!response.phone && (total>0||!!file) || !!response.received.length);
    if(endId && response.done.includes(endId)){ledger.sentMirror=endId;await save();}
    if (response.done.includes(transferId)) {
      for (const row of batch) if (ledger.pending[row.key]?.at === row.at) delete ledger.pending[row.key];
      await save();
    }
    if (file && response.done.includes(filePacketId)) {
      if (file.type === 'card') {
        const current = files.find(row => row.id === file.card.id);
        if (current) current.published = true;
      } else if (file.type === 'remove') {
        const current = files.find(row => row.id === file.id);
        if (current) delete current.removePending;
      } else if (file.type === 'block') {
        const current = files.find(row => row.id === file.id);
        if (current?.demand?.request === file.request && current.demand.offset === file.offset) {
          current.sentBytes = Math.min(current.size, file.offset + blockSize);
          delete current.demand;
        }
      }
      await saveFiles();
    }
    if (response.received.length && mayReceive()) {
      const textRows = response.received.filter(row => !row.file);
      const incoming = (await Promise.all(textRows.map(row => unseal(keys.cipher, row)))).flat();
      updateView(true);
      const ack = textRows.map(row => row.id);
      if (!active()) return undefined;
      if(incoming.length)await prepare(current(), ledger,scope);
      const before = json(current());
      const copy = JSON.parse(before) as Workspace;
      const eligible=incoming.filter(r=>r.key.startsWith('addon/')===(manual&&!cloud)&&permits(scope,'phone',r.key,r.value,ledger.lanes?.[r.key]));
      const bios=ledger.bios??={};
      const bioKeys=new Set<string>();
      for(const row of eligible){
        const stamp=bioStamp(row);if(!stamp)continue;
        if(scope.source!=='merge'||newer(stamp,bios[row.key]))bios[row.key]=stamp;
        bioKeys.add(row.key);
        row.value={...row.value,bio:bios[row.key]!.text};
      }
      const changes = mergePortable(copy,eligible,ledger.seen,ledger.signatures);
      let bioChanged=false;
      for(const key of bioKeys){
        const role=copy.conversations.find(r=>r.id===key.slice(5)), b=bios[key]!;
        if(role&&role.bio!==b.text){role.bio=b.text;bioChanged=true;}
        const pending=ledger.pending[key];
        if(pending?.value&&!pending.value.dependencyOnly)pending.value={...pending.value,bio:b.text,bioStamp:{at:b.at,side:b.side}};
      }
      for (const change of changes) {
        ledger.lastClock = Math.max(ledger.lastClock, change.at);
        if (!newer(ledger.pending[change.key] ?? { at: 0, side: 'desktop' }, change))
          delete ledger.pending[change.key];
      }
      if (changes.length||bioChanged) {
        const projection = new Map(scopedRows(copy,scope,scope.source==='phone'?'phone':'desktop').map(row => [row.key, json(row.value)]));
        for (const row of changes) {
          if(scope.mirror && scope.source==='phone' && mirrorRecord(row.key)){
            ledger.inventory??={};if(row.value)ledger.inventory[row.key]=true;else delete ledger.inventory[row.key];
          }
          if(row.key.startsWith('message/')&&row.value)(ledger.lanes??={})[row.key]=String(row.value.mode);
          if(row.key.startsWith('media/')&&row.value)(ledger.lanes??={})[row.key]=row.value.slot+'/'+row.value.owner;
          const value = projection.get(row.key);
          ledger.signatures[row.key] = value ? await hash(value) : '';
          if(scope.source==='phone'&&(mirrorRecord(row.key)||row.key.startsWith('room/')))(ledger.targetHashes??={})[row.key]=ledger.signatures[row.key]!;
        }
        if (!active()) return undefined;
        await commit(copy, before);
        if(changes.some(e=>e.key.startsWith('addon/'))){
          addonReceived=true;
          const {prepareExtensionSync}=await import('./extensionTransferHost');
          await prepareExtensionSync(current,commit,active,scope.source!=='phone'&&addonSelected(scope.desktop));
        }
      }
      await save();
      let fileError: unknown;
      for (const row of response.received.filter(row => row.file)) {
        if (!active()) break;
        if(manual){ack.push(row.id);continue;}
        try {
          const packet=await decrypt(keys.cipher,row);
          if(isObject(packet)&&packet.type==='stageRequest'){acceptPackRequest(keys.pair,packet,cloud);}
          else if(isObject(packet)&&packet.type==='mirrorEnd'){
            if(scope.mirror && scope.source==='phone' && packet.revision===scope.rev && ledger.completedMirror!==packet.digest){
              const included=ledger.inventory??{},ids=Object.keys(included);
              if(ids.length===packet.count && await manifest(ids)===packet.digest){
                const before=json(current()), next=JSON.parse(before) as Workspace;
                const remove=scopedRows(next,scope,'phone').filter(r=>mirrorRecord(r.key)&&!included[r.key]).map(r=>({key:r.key,at:Date.now(),side:'android' as const,value:null}));
                if(!active())return undefined;
                if(remove.length){mergePortable(next,remove);await commit(next,before);}
                ledger.completedMirror=String(packet.digest);await save();
              }else throw Error("正在核对来源清单，请稍后重试。");
            }
          }else if(isObject(packet)){
            const card=packet.type==='card'&&isObject(packet.card)?packet.card:files.find(f=>f.id===packet.id);
            if(card){
              const side=card.owner==='android'?'phone':'desktop';
              const allowed=card.stagePack?(scope.source==='merge'||scope.source===side)&&(packet.type==='card'||stageRouteEnabled(settings,cloud)):allowsFile(scope,side,typeof card.room==='string'?card.room:undefined);
              if(allowed)await receiveFile(packet,files,cloud);
            }
          }
          ack.push(row.id);
        } catch (error) { fileError = error; }
      }
      if (!manual && response.received.some(row => row.file)) await saveFiles();
      const ackFailed = active() && ack.length > 0 && !(await exchange(ack));
      if (fileError) throw fileError;
      if (ackFailed) return undefined;
    }
    return response;
  };
  let lan = onlyRelay ? undefined : await sync(false, settings.tier === 2);
  if (settings.tier === 3 && lan?.phone) lan = await sync(false, true);
  if(lan?.phone&&active()&&Object.keys(ledger.pending).length>0&&Object.keys(ledger.pending).length<total) await sync(false,true);
  const relay = !manual && settings.tier === 3 && settings.server && settings.token && await sync(true, !lan?.phone);
  if (!active()) return '';
  const count = Object.keys(ledger.pending).length;
  const estimated = Math.ceil(utf8.encode(json(Object.values(ledger.pending))).length / 1024);
  const summary: SyncReport = { at: Date.now(), relay:!!relay, route: lan?.phone ? 'wifi' : relay ? 'server' : relayIssue ? 'error' : 'waiting',
    pending: count, bytes: estimated * 1024, files: files.filter(row => !row.draft && !row.removed && (row.stagePack?(scope.source==='merge'||scope.source===(row.owner==='desktop'?'desktop':'phone'))&&!!((row.stageRoutes??0)&((stageRouteEnabled(settings,false)?1:0)|(stageRouteEnabled(settings,true)?2:0))):allowsFile(scope,row.owner==='desktop'?'desktop':'phone',row.room)) && (!!row.wanted || !!row.demand || row.owner === 'desktop' && !row.published)).length };
  if (lan?.attempt) {
    summary.problem = lan.attempt.issue === 'pair' ? '局域网请求已到达，但配对码未通过，请重新复制连接信息' :
      lan.attempt.issue === 'clock' ? '局域网请求已到达，请校准手机和电脑的系统时间' : '局域网请求已到达，但未完成握手';
  }
  if (relayIssue) summary.problem = [summary.problem, lanIssue, relayIssue].filter(Boolean).join(' · ');
  if(packProblem)summary.problem=[summary.problem,packProblem].filter(Boolean).join(' · ');
  progress.previousRemaining=count;
  await save();
  updateView(false);
  await report?.(summary);
  if(manual&&lan?.phone&&addonPrepared&&!addonReceived&&mayReceive()&&!Object.keys(ledger.pending).some(k=>k.startsWith('addon/'))){addonDone=addonSession;return 'Wi-Fi 插件已交换，等待双端确认'}
  return addonCompleted?'Wi-Fi 插件同步完成，双端均已确认':reportText(summary);
}

