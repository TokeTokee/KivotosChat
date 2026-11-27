(() => {
 'use strict';let worker,started=false,timer,settled=false,phase='runtime-startup';
 window.startJob=job=>{
  if(started)return;started=true;
  const finish=result=>{
   if(settled)return;settled=true;clearTimeout(timer);worker?.terminate();
   const json=JSON.stringify({id:job.id,phase,...result});
   if(window.WorkshopResult)window.WorkshopResult.finish(json);
   else fetch('result',{method:'POST',headers:{'Content-Type':'application/json'},body:json}).catch(()=>{});
   document.getElementById('state').textContent=result.ok?'临时程序已结束':'临时程序未完成：'+phase;
  };
  const arm=(ms,error)=>{clearTimeout(timer);timer=setTimeout(()=>finish({ok:false,error,files:[]}),ms)};
  worker=new Worker('python-worker.js');
  worker.onmessage=e=>{if(settled)return;if(e.data.progress){
    const next=e.data.progress;if(!['runtime-loading','pillow-loading','font-loading','executing','collecting'].includes(next))return;
    phase=next;document.getElementById('state').textContent='临时程序阶段：'+phase;
    if(next==='executing')arm(75000,'program-execution-timeout');
    if(!window.WorkshopResult)fetch('progress',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({phase})}).catch(()=>{});
    return;
   }finish(e.data)};
  worker.onerror=()=>finish({ok:false,error:'runtime-error:'+phase,files:[]});
  arm(120000,'runtime-startup-timeout');worker.postMessage({code:job.code});
 };
 if(!window.WorkshopResult)fetch('job').then(r=>r.json()).then(window.startJob).catch(()=>{});
})();
