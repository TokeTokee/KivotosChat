import {newRole,snapshot,type Role,type Mode} from './model';
import {compareChatOrder} from './chatOrder';

export function contactRecord(role:Role){
  const data={...snapshot(role.scriptCard??{}),name:role.name,description:role.persona,first_mes:role.greeting,creator_notes:role.bio};
  return {id:role.id,name:role.name,avatar:role.avatar,data,revision:JSON.stringify([data,role.avatar])};
}
export function scriptCharacter(old:Role|undefined,world:string,request:Record<string,unknown>){
  if((old?contactRecord(old).revision:null)!==(request.revision??null))throw Error('角色卡已变化，请重新读取');
  const data=request.data as Record<string,unknown>;
  if(!data||typeof data!=='object'||Array.isArray(data)||JSON.stringify(data).length>1048576)throw Error('角色卡无效');
  function field(k:string,max:number){const v=data[k]??'';if(typeof v!=='string'||v.length>max)throw Error('角色字段无效 '+k);return v}
  const name=field('name',100).trim();if(!name)throw Error('请填写角色名');
  const next={...(old??newRole(world,name)),name,persona:field('description',30000),greeting:field('first_mes',8000),bio:field('creator_notes',8000),scriptCard:snapshot(data)};
  if(request.avatar!==undefined){const avatar=request.avatar;if(typeof avatar!=='string'||(avatar&&!/^data:image\/(?:png|jpeg|webp);base64,/.test(avatar))||avatar.length>1400000)throw Error('角色头像无效');next.avatar=avatar}
  return next;
}
export function scriptHistory(room:Role,mode:Mode,user:string){
  return room.messages.filter(m=>m.mode===mode&&!m.revoked&&!m.failed).sort(compareChatOrder).map(m=>({
    name:m.mine?user:m.speaker||room.name,is_user:m.mine,mes:m.text,send_date:new Date(m.at).toISOString(),is_system:m.scriptHidden===true,extra:m.scriptSystem?{type:'narrator'}:{} }));
}
