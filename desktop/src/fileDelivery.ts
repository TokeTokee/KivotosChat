import type { Role,Workspace } from './model';

const formats:Record<string,string>={word:'docx',docx:'docx','文档':'docx',excel:'xlsx',xlsx:'xlsx','表格':'xlsx',ppt:'pptx',pptx:'pptx','幻灯片':'pptx','演示文稿':'pptx',txt:'txt','文本':'txt',csv:'csv',md:'md',markdown:'md',html:'html','网页':'html',json:'json'};
export type DeliveryKind='docx'|'xlsx'|'pptx'|'csv'|'txt'|'md'|'html'|'json';
export function readingQuestion(text:string){
  return /(?:不用|不要|别|无需|不用再|不需要|先不|暂不|不想)[^，。！？,；;]{0,12}(?:生成|创建|制作|做|写|转换|转成|保存|导出|发给)|(?:怎么|如何|为什么|能否教我|教我|教程|是什么意思).{0,16}(?:制作|创建|做|转|建|用|保存|生成)|(?:是什么|怎么打开|是什么格式)/u.test(text);
}
export function deliveryFormat(request:string):DeliveryKind|undefined{
  if(readingQuestion(request))return;
  const text=request.toLowerCase().replace(/^@\S+\s+/u,'').replace(/\s+/gu,'');
  const type='(powerpoint|excel|word|docx|xlsx|pptx?|幻灯片|演示文稿|csv|markdown|md|txt|html|网页|json|文本|文档|表格)';
  const verb='(?:做成|做个|做一|做份|帮我做|制作|生成|创建|整理成|整理为|保存为|存成|写成|转换成?|转成|转为|导出为?|另存为|输出为?|给我一)';
  const match=new RegExp(verb+'(?:一份|一个|一张|个|份|张|成|为|可以编辑的|新的|一下|一个新的){0,3}'+type,'iu').exec(text)
    ??new RegExp(type+'(?:格式)?(?:的)?(?:文档|文件|表格)?(?:帮我|给我)?(?:做一份|做一个|生成一份|导出一份)','iu').exec(text);
  return match?(match[1]!.toLowerCase()==='powerpoint'?'pptx':formats[match[1]!.toLowerCase()] as DeliveryKind):undefined;
}
export function refersToMaterials(text:string,names:string[]){
  return /材料|资料|附件|原文|内容|这个|这份|这张|刚才|给出|发的|把它|该文件|上面|这几个|这几份/.test(text)||names.some(n=>text.includes(n))||/^\s*(请|帮我)?(做|转|导出|生成|制作|保存).{0,5}(word|excel|pptx?|docx|xlsx|文档|表格)[。！!吧\s]*$/iu.test(text);
}
export function assistantActors(work:Workspace,room:Role|undefined,request='',savedId=''){
  if(!room)return [];
  if(room.kind==='role')return [room];
  const roster=room.members.flatMap(id=>{
    const actor=work.conversations.find(r=>r.id===id&&r.world===room.world)??room.actorCards?.[id];
    return actor?[{id,name:actor.name,persona:actor.persona}]:[];
  });
  const ranked=[...roster].sort((a,b)=>Number(b.id===savedId)-Number(a.id===savedId)||Number(request.includes('@'+b.name))-Number(request.includes('@'+a.name)));
  return ranked.filter((a,i)=>ranked.findIndex(b=>b.id===a.id)===i).slice(0,2);
}

export function assistantActor(work:Workspace,room:Role|undefined,request='',savedId=''){return assistantActors(work,room,request,savedId)[0];}
