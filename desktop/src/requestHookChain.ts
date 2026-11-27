export type HookPhase='before'|'after';
export type HookSlot={index:number;phase:HookPhase};
type Listener={script:{id:string};slots:HookSlot[];call:(slot:HookSlot,event:unknown,signal?:AbortSignal)=>Promise<unknown>;notify:(name:string,value:unknown)=>void};

/** Make the view for each listener after the previous valid patch has committed. */
export function runRequestChain<P extends Listener>(
    peers:readonly P[], phase:HookPhase, live:(peer:P)=>boolean, check:()=>void,
    view:()=>unknown, apply:(patch:any,peer:P,event:any)=>Promise<void>,signal?:AbortSignal,trace?:(message:string)=>void,measure?:(ms:number,timeout:boolean)=>void,
):Promise<void>|undefined{
    if(!peers.some(p=>p.slots.some(s=>s.phase===phase)))return;
    return (async()=>{
        for(const peer of peers)for(const slot of peer.slots.filter(s=>s.phase===phase)){
            check();if(!live(peer))continue;
            const start=performance.now();
            let timeout=false;
            try{
                const event=view();
                const patch=await peer.call(slot,event,signal);check();
                if(patch!=null&&live(peer))await apply(patch,peer,event);
            trace?.(peer.script.id+" · "+phase+" · "+Math.round(performance.now()-start)+" ms");
            }catch(error){
                timeout=error instanceof Error && error.message==='native-hook-timeout';
                check();
                trace?.(peer.script.id+' · '+phase+' · '+String(error).slice(0,160));
                peer.notify('diagnostic',peer.script.id+' · '+phase+' · '+String(error).slice(0,160)+' · '+Math.round(performance.now()-start)+' ms');
            }finally{measure?.(Math.round(performance.now()-start),timeout)}
            check();
        }
    })();
}
