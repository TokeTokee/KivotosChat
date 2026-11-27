import type {Workspace} from './model.ts';
export type ActivityEntry = {at:number; world:string; action:string; by:string; preview:string};
// Compare committed content. Typing a draft or moving between pages is not a message event.
export function activityChanges(previous:Workspace, next:Workspace, now=Date.now()):ActivityEntry[] {
  const entries:ActivityEntry[]=[];
  function add(world:string,action:string,by:string,preview='') {
    entries.push({at:now,world,action,by,preview:preview.slice(0,160)});
    if(entries.length>1200)entries.splice(0,400);
  }
  const roles=new Map(previous.conversations.map(r=>[r.id,r]));
  for(const r of next.conversations){
    const old=roles.get(r.id);
    if(!old)add(r.world,'新建会话',r.name);
    const msgs=new Map(old?.messages.map(m=>[m.id,m]));
    for(const m of r.messages){
      const before=msgs.get(m.id);
      const by=m.mine?next.profile.name:m.speaker||r.name;
      if(!before)add(r.world,m.revoked?'消息已撤回':m.proactive?'主动消息':m.mine?'发送消息':'角色回复',by,m.revoked?'':m.text);
      else if(m.revoked!==before.revoked)add(r.world,'撤回消息',by);
      else if(m.favorite!==before.favorite)add(r.world,m.favorite?'收藏消息':'取消收藏',by,m.text);
    }
    if(old?.affinityScore!==r.affinityScore)add(r.world,'更新好感',r.name,String(r.affinityScore??''));
    if(old && old.notes!==r.notes)add(r.world,'更新角色记忆',r.name);
  }
  const postKey=(p:Workspace['posts'][number])=>[p.world,p.author,p.id].join('/');
  const posts=new Map(previous.posts.map(p=>[postKey(p),p]));
  const names=new Map(next.conversations.map(r=>[r.id,r.name]));
  for(const p of next.posts){
    const key=postKey(p),old=posts.get(key),by=names.get(p.author)??next.profile.name;
    if(!old)add(p.world,'发布动态',by,p.text);
    else if(p.text!==old.text||p.photoKey!==old.photoKey)add(p.world,'编辑动态',by,p.text);
    if(old&&!!old.saved!==!!p.saved)add(p.world,p.saved?'收藏动态':'取消收藏动态',next.profile.name,p.text);
    if(p.liked!==!!old?.liked)add(p.world,p.liked?'赞了动态':'取消点赞',next.profile.name,p.text);
    for(const [id,name] of Object.entries(p.roleLikes??{}))if(!Object.prototype.hasOwnProperty.call(old?.roleLikes??{},id))add(p.world,'赞了动态',name,p.text);
    const seen=new Set(old?.comments.map(c=>c.id));
    for(const c of p.comments)if(!seen.has(c.id))add(p.world,c.replyTo?'回复评论':'评论动态',c.name,c.text);
    posts.delete(key);
  }
  for(const p of posts.values())add(p.world,'删除动态',names.get(p.author)??next.profile.name);
  const relations=new Map(previous.relations.map(r=>[[r.from,r.to].sort().join('/'),JSON.stringify(r)]));
  for(const r of next.relations)if(relations.get([r.from,r.to].sort().join('/'))!==JSON.stringify(r)){
    const role=next.conversations.find(x=>x.id===r.from||x.id===r.to);
    if(role)add(role.world,'更新关系',role.name,r.label);
  }
  return entries.slice(-1000);
}
