import { invoke } from '@tauri-apps/api/core';
import { onMounted, onBeforeUnmount, ref, type Ref } from 'vue';
import { calendarGreeting, defaultCompanion, onlinePolicy, eligibleActors, eligiblePost, installationId, newPost, nextContact, senderDevice, welcomeDue } from './companion.ts';
import { makeId, messagePrompt, type Mode, type Post, type Provider, type Role, type Workspace } from './model.ts';
import { segmentCount, splitChat, typingDelay } from './chatRhythm.ts';
import { sceneConflict, sceneRevision } from './strictStory.ts';
import { canContact, deliveryPermit, maintainHosting } from './cloudCompanion.ts';
import { cancelConversationReply, generateConversationReply, usesRemote } from './remoteBackend.ts';

export function useCompanion(work: Ref<Workspace>, ready: Ref<boolean>, error: Ref<string>, busy: Ref<Record<string,string>>,
  providerFor: (role: Role) => Provider | undefined, persist: () => Promise<void>) {
  const status = ref('');
  let running = false, stopped = false, timer: ReturnType<typeof setInterval>, activeJob = '';
  const retryAfter = new Map<string,number>();
  const configured = (role: Role) => usesRemote(role) || !!providerFor(role);
  function route(role:Role) {
    const remote = usesRemote(role) ? role.remoteBackend : undefined;
    const provider = remote ? work.value.providers.find(p=>p.id===remote.provider) : providerFor(role);
    return JSON.stringify([remote?.kind,remote?.provider,provider?.id,provider?.base,provider?.model,provider?.hasKey]);
  }
  async function heartbeat() {
    if (stopped || !ready.value || error.value) return;
    const state=work.value;
    try { await maintainHosting(state,state.companion ?? defaultCompanion(),()=>!stopped && work.value===state,persist,configured); }
    catch(e) { status.value = '托管连接 · ' + String(e).slice(0,180); }
  }
  const pause = (ms: number) => new Promise(resolve => setTimeout(resolve, ms));
  async function tick() {
    if (stopped || running || !ready.value || error.value) return;
    running = true;
    try {
      const state = work.value, world = state.selectedWorld, now = Date.now();
      const config = state.companion ?? defaultCompanion();
      if (work.value !== state || stopped) return;
      const install = installationId();
      const posts = state.posts.filter(p => p.world === world);
      const occupied = (role: Role) => !!busy.value[role.id+':dialogue'] || !!busy.value[role.id+':story'];
      const available = (role: Role, where=world) => role.world === where && role.kind === 'role' && !role.temporary && !role.muted &&
        senderDevice(role.id, install,role.senderGrant) === 'desktop' && canContact(role.id) && configured(role) && !occupied(role);
      const direct = posts.flatMap(p => p.comments.filter(c => c.author === 'local-user' && c.replyAt && c.replyAt <= now &&
        !p.comments.some(r => r.direct && r.replyTo === c.id)).map(c => ({ post: p, target: c })))
        .find(d => state.conversations.some(r => r.id === (d.target.replyActor || d.post.author) && available(r)));
      const day = new Date(now).toLocaleDateString('en-CA');
      const actors = eligibleActors(state, config, install, now).filter(r=>available(r) && now>=(retryAfter.get(r.id) ?? 0));
      const greeting=calendarGreeting(config,new Date(now));
      if(greeting){
        const {occasion,day}=greeting;
        const greetingId=(role:Role)=>'greeting-'+role.id+'-'+day;
        const canGreet=(role:Role)=>role.world==='base'&&role.kind==='role'&&!role.temporary&&!role.muted&&
          senderDevice(role.id,install,role.senderGrant)==='desktop'&&(config.intensity==='base'||canContact(role.id))&&configured(role)&&!occupied(role);
        const actor=state.conversations.find(r=>canGreet(r)&&!r.messages.some(m=>m.id===greetingId(r))&&now>=(retryAfter.get(r.id)??0));
        if(actor){const id=greetingId(actor),model=providerFor(actor),permit=config.intensity==='base'?'base-local':deliveryPermit(actor.id);retryAfter.set(actor.id,now+120000);activeJob=makeId();
          const body=(await generateConversationReply(state,actor,{job:activeJob,id:model?.id??'',base:model?.base??'',model:model?.model??'',messages:[...messagePrompt(state,actor,'dialogue'),{role:'user',content:'今天是'+occasion+'，请发一条自然的祝福消息。'}]})).trim();
          const livePermit=(state.companion??defaultCompanion()).intensity==='base'?'base-local':deliveryPermit(actor.id);
          if(body&&work.value===state&&canGreet(actor)&&permit===livePermit&&!actor.messages.some(m=>m.id===id)&&calendarGreeting(state.companion??defaultCompanion(),new Date())?.occasion===occasion){
            actor.messages.push({id,text:body,mine:false,mode:'dialogue',at:Date.now(),proactive:true});await persist()
          }
          return
        }
      }
      if (document.hidden && !config.background) return;
      let changed = false;
      const runtime = state.contactRuntime ??= {};
      for (const role of actors) {
        const policy = onlinePolicy(config,role.id);
        if (!runtime[role.id] || runtime[role.id]!.day !== day) {
          runtime[role.id] = { due: nextContact(policy, now), day, used: 0 }; changed = true;
        }
      }
      const free = actors.filter(a => runtime[a.id]!.used < onlinePolicy(config,a.id).limit)
        .sort((a,b) => runtime[a.id]!.due - runtime[b.id]!.due);
      // Exactly one device spends a post's random-reaction budget, including during network partitions.
      const localPosts = posts.filter(p => senderDevice(p.id, install) === 'desktop');
      const welcome = localPosts.filter(p => (config.intensity!=='plus' || free.some(a=>runtime[a.id]!.due<=now)) && welcomeDue(p, config, now)).sort((a,b) => a.at-b.at)[0];
      let actor = direct ? state.conversations.find(r => r.id === (direct.target.replyActor || direct.post.author)) :
        (welcome ? free.find(a => (config.intensity!=='plus' || runtime[a.id]!.due<=now) && !welcome.comments.some(c => c.author === a.id) && eligiblePost(welcome,a,config)) ??
          free.find(a => (config.intensity!=='plus' || runtime[a.id]!.due<=now) && eligiblePost(welcome,a,config)) : undefined);
      let post: Post | undefined = direct?.post ?? (actor ? welcome : undefined);
      actor ??= free.find(a => runtime[a.id]!.due <= now);
      if (!actor) { if (changed) await persist(); return; }
      const role = actor, policy = onlinePolicy(config,role.id);
      const provider = providerFor(role), grant = deliveryPermit(role.id), selectedRoute=route(role);
      if (!grant) return;
      if (!direct) {
        const clock = runtime[role.id]!;
        clock.due = nextContact(policy, now);
        retryAfter.set(role.id,now+120000);
        if (!post && Math.random()*100 < config.chance) {
          const pool = localPosts.filter(p => eligiblePost(p,role,config) && now-p.at >= 0 && now-p.at < 30*86400000 &&
            !p.comments.some(c => c.author === role.id && !c.direct));
          post = pool[Math.floor(Math.random()*pool.length)];
        }
      } else {
        // Persistent retry delay also prevents spinning on API errors.
        direct.target.replyAt = now + 120000;
      }
      const publish = !post && config.actors[role.id]?.posts === true && Math.random() < .16;
      const latestInput = () => role.messages.filter(m => m.mine && !m.revoked).slice(-1)[0]?.id;
      const user = latestInput(), policyAtStart = JSON.stringify(config);
      const current = () => !stopped && ready.value && !error.value && work.value === state && work.value.selectedWorld === world &&
        state.conversations.includes(role) && available(role) && latestInput() === user && route(role) === selectedRoute && deliveryPermit(role.id) === grant &&
        !state.drafts[role.id + ':dialogue'] && !state.drafts[role.id + ':story'] &&
        (!document.hidden || config.background) && JSON.stringify(state.companion ?? defaultCompanion()) === policyAtStart;
      await persist();
      if (!current()) return;
      const ask = async (messages: { role: string; content: string }[]) => {
        activeJob = makeId();
        return (await generateConversationReply(state,role,{ id: provider?.id ?? '', model: provider?.model ?? '', base: provider?.base ?? '', job: activeJob, messages })).trim();
      };
      function delivered() {
        retryAfter.delete(role.id);
        if (direct) return;
        const clock=runtime[role.id]!, today=new Date(Date.now()).toLocaleDateString('en-CA');
        clock.used=clock.day===today ? clock.used+1 : 1;
        clock.day=today;
      }
      const identity = { role:'system', content:'你是'+role.name+'。角色设定：'+role.persona.slice(0,3500)+'。像在手机上真实发动态或评论，只输出正文，避免描写动作、旁白或代替别人说话。' };
      if (post) {
        const source = post;
        const prompt = '动态正文：'+post.text.slice(0,1500)+'\n近期评论：'+post.comments.slice(-6).map(c=>c.name+'：'+c.text.slice(0,160)).join('\n')+
          (direct ? '\n请简短回复'+direct.target.name+'的评论：'+direct.target.text : '\n请自然写一条相关的短评论。');
        const body = (await ask([identity,{role:'user',content:prompt}])).slice(0,400);
        if (!current() || !body || !state.posts.includes(source) || (!direct && !eligiblePost(source,role,config))) return;
        if (direct && (!source.comments.includes(direct.target) || source.comments.some(c => c.direct && c.replyTo === direct.target.id))) return;
        source.comments.push({id:makeId(),author:role.id,name:role.name,text:body,at:Date.now(),direct:!!direct,replyTo:direct?.target.id});
        delivered();
        if (direct) delete direct.target.replyAt;
        else (source.roleLikes ??= {})[role.id] = role.name;
      } else if (publish) {
        const recent = posts.filter(p=>p.author===role.id).slice(0,3).map(p=>p.text.slice(0,150)).join('\n');
        const body = (await ask([identity,{role:'user',content:'发一条自然、简短的个人近况，避免重复最近的话题：'+recent}])).slice(0,600);
        if (!current() || !body) return;
        state.posts.unshift(newPost(role.id,world,body,config));
        delivered();
      } else {
        let lane: Mode = policy.lane === 'story' ? 'story' : policy.lane === 'follow' ? state.mode : 'dialogue';
        if (policy.lane === 'ai') {
          const recent = role.messages.filter(m=>!m.revoked).slice(-8).map(m=>m.mode+' '+m.text.slice(0,180)).join('\n');
          const result = await ask([{role:'system',content:'根据最近互动判断接下来适合手机发消息或线下剧情。只返回 dialogue 或 story。'},
            {role:'user',content:recent || '没有近期互动。'}]);
          if (!current()) return;
          lane = result.toLowerCase() === 'story' ? 'story' : 'dialogue';
        }
        const line = state.worlds.find(w=>w.id===world);
        if (!line || sceneConflict(line,role,lane,'')) return;
        const revision = sceneRevision(state,world,lane), count = lane === 'story' ? 1 : segmentCount();
        const messages = messagePrompt(state,role,lane);
        messages.push({role:'user',content:'请以角色身份主动联系我，自然承接近期话题或分享新近况。'+(policy.focus?'用户设置的联系偏好：'+policy.focus+'。':'')+(count > 1 ? '可以分成'+count+'条短消息，每条单独一行。':'')});
        const body = await ask(messages);
        if (!current() || sceneRevision(state,world,lane)!==revision || sceneConflict(line,role,lane,body)) return;
        const parts = splitChat(body,count);
        for (const [index,text] of parts.entries()) {
          if (index) await pause(typingDelay(text));
          if (!current() || sceneRevision(state,world,lane)!==revision) return;
          role.messages.push({id:makeId(),text,mine:false,mode:lane,proactive:true,at:Date.now()});
          if (index===0) delivered();
          await persist();
          if (state.desktopNotifications && !document.hasFocus() && !role.muted)
            void invoke('notify_reply',{room:role.id,avatar:role.avatar,title:role.name,preview:text,quiet:index>0}).catch(()=>{});
        }
      }
      status.value = role.name + (post ? ' 已回复动态' : publish ? ' 已发布动态' : ' 已主动联系');
      await persist();
    } catch (e) { status.value = '本次主动联系未完成 · ' + String(e).slice(0,220); }
    finally { running = false; activeJob = ''; }
  }
  onMounted(()=>{
    const pulse=()=>{void heartbeat();void tick();};
    pulse();
    timer = setInterval(pulse,10000);
  });
  onBeforeUnmount(()=>{ stopped = true; clearInterval(timer); if(activeJob) void cancelConversationReply(activeJob).catch(()=>{}); });
  return { status };
}
