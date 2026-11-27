export type ChatTurn = { id: string; at: number; part: number };
type Timed = {id:string; at:number; turn?:ChatTurn};
let relayOffset=0;
let measuredAt=0;

export function observeRelayDate(date:string|undefined,started:number,ended=Date.now()){
  if(!date || ended<started || ended-started>5000)return;
  const timestamp=Date.parse(date);
  if(Number.isFinite(timestamp)){
    relayOffset=timestamp+500-(started+ended)/2;
    measuredAt=ended;
  }
}
export function newChatTurn(id:string,history:readonly Timed[],now=Date.now()):ChatTurn{
  const adjusted=now+(Math.abs(now-measuredAt)<300000?relayOffset:0);
  return {id,at:history.reduce((at,m)=>Math.max(at,(m.turn?.at??m.at)+1),Math.floor(adjusted)),part:0};
}
export function readChatTurn(raw:unknown):ChatTurn|undefined{
  if(!raw || typeof raw!=='object')return;
  const {at,id,part}=raw as ChatTurn;
  if(typeof id==='string'&&id.length>0&&id.length<=160&&Number.isSafeInteger(at)&&at>0&&at<=253402300799999&&Number.isInteger(part)&&part>=0&&part<=65535)return {id,at,part};
}
export function compareChatOrder(a:Timed,b:Timed){
  const delta=(a.turn?.at??a.at)-(b.turn?.at??b.at);
  if(delta)return delta;
  if(!a.turn || !b.turn)return Number(Boolean(a.turn))-Number(Boolean(b.turn));
  if(a.turn.id!==b.turn.id)return a.turn.id<b.turn.id?-1:1;
  return a.turn.part-b.turn.part || (a.id<b.id?-1:a.id>b.id?1:0);
}
