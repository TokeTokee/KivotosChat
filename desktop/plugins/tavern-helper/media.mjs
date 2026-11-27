export function installMedia(host,api,observe) {
  const tracks=new Map();
  const signal='kivotos:tavern-helper:play';
  const report=e=>{document.querySelector('output').textContent=String(e?.message??e)};
  function track(type){
    if(!['bgm','ambient'].includes(type))throw Error('未知音轨 '+type);
    if(tracks.has(type))return tracks.get(type);
    const state={audio:new Audio(),list:[],current:null,settings:{enabled:true,volume:80,muted:false,mode:'repeat_all'}};
    tracks.set(type,state);apply(state);
    state.audio.addEventListener('ended',()=>{
      const {list,settings,current}=state;
      if(!settings.enabled||settings.mode==='play_one_and_stop'||!list.length)return;
      const i=list.findIndex(x=>x.url===current?.url);
      const next=settings.mode==='shuffle'?Math.floor(Math.random()*list.length):(i+1)%list.length;
      api.playAudio(type,list[next]);
    });
    return state;
  }
  function apply(s){const a=s.audio;a.volume=s.settings.volume/100;a.muted=s.settings.muted;a.loop=s.settings.mode==='repeat_one';if(!s.settings.enabled)a.pause()}
  function item(x){if(!x||typeof x.url!=='string'||! /^(https:\/\/|blob:)/i.test(x.url))throw Error('音频需要 HTTPS 或 Blob URL');return {title:x.title??x.url.split('/').at(-1),url:x.url}}
  const key={bucket:'audio',name:host.script.sourceId??host.script.id};
  let saves=Promise.resolve();
  function save(){
    const value=[...tracks].map(([type,s])=>({type,list:s.list,settings:s.settings}));
    saves=saves.then(()=>host.request('storage',{...key,action:'write',value})).catch(report);
  }
  api.getAudioList=type=>structuredClone(track(type).list);
  api.replaceAudioList=(type,rows)=>{track(type).list=rows.map(item);save()};
  api.appendAudioList=(type,rows)=>{const list=track(type).list;for(const r of rows.map(item))if(!list.some(x=>x.url===r.url))list.push(r);save()};
  api.getAudioSettings=type=>({...track(type).settings});
  api.setAudioSettings=(type,options)=>{
    const s=track(type),v={...s.settings,...options};
    if(!['repeat_one','repeat_all','shuffle','play_one_and_stop'].includes(v.mode)||!Number.isFinite(v.volume)||v.volume<0||v.volume>100)throw Error('播放模式或音量无效');
    s.settings=v;apply(s);save();
  };
  api.getCurrentAudio=type=>{const s=track(type),a=s.audio;return {src:s.current?.url??'',title:s.current?.title??'',playing:!a.paused&&!a.ended,progress:a.duration>0?a.currentTime/a.duration*100:0}};
  api.playAudio=(type,selected)=>{
    const s=track(type),x=item(selected);
    if(!s.settings.enabled)return;
    if(s.current?.url!==x.url){s.current=x;s.audio.src=x.url}
    host.post('event',{name:signal,args:[type]});
    return s.audio.play().catch(e=>{report(e);throw e});
  };
  api.pauseAudio=type=>track(type).audio.pause();
  observe(signal,type=>tracks.get(type)?.audio.pause());
  return async()=>{const record=await host.request('storage',{...key,action:'read'});
    for(const v of record?.value??[]){const s=track(v.type);s.list=v.list;s.settings=v.settings;apply(s)}};
}
