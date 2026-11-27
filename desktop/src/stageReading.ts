export const narrativePresets=[
  {id:"natural",label:"跟随剧情",guide:""},
  {id:"everyday",label:"日常相处",guide:"把注意力放在现场的小事、角色间不同的习惯和自然停顿。让一处细节带来新的互动。"},
  {id:"mystery",label:"线索探查",guide:"通过角色可观察到的细节推进调查。区分推测和亲眼所见；让老师决定要追问的线索，保留尚未揭晓的答案。"},
  {id:"improv",label:"角色即兴",guide:"让一个在场角色主动做一件与自己有关的事。另一人可以接招、拆台或误会；用行动的后果引出下一拍。"},
  {id:"intimate",label:"细腻相处",guide:"从两人记得的小事起笔。让迟疑、追问或一句意料之外的实话改变彼此的态度，给老师留一次真正能表态的机会。"},
  {id:"ensemble",label:"群像互动",guide:"让在场角色带着各自的目标彼此回应。可以旁听或持不同意见，延续已经作出的决定。"}
] as const;
export function narrativePreset(id:unknown){return narrativePresets.find(p=>p.id===id)??narrativePresets[0];}
export type ReadingLevel=0|1|2;
export type StageReading={length:ReadingLevel;speed:ReadingLevel;reveal:0|1|2|3;size:ReadingLevel;prefetch:number;minLines:number;maxLines:number;flash:boolean;narrative?:typeof narrativePresets[number]['id']};
export const defaultReading:StageReading={length:1,speed:1,reveal:1,size:1,prefetch:10,minLines:30,maxLines:40,flash:false};
export function readStagePrefs(value:unknown):StageReading {
  const row=(value && typeof value==='object'?value:{}) as Partial<StageReading>;
  const level=(n:unknown):ReadingLevel=>n===0||n===2?n:1;
  const length=level(row.length),[low,high]=chapterRanges[length];
  const valid=Number.isInteger(row.minLines)&&Number.isInteger(row.maxLines)&&row.minLines!>=3&&row.maxLines!<=60&&row.minLines!<=row.maxLines!;
  return {...(narrativePreset(row.narrative).guide?{narrative:narrativePreset(row.narrative).id}:{}),length,minLines:valid?row.minLines!:low,maxLines:valid?row.maxLines!:high,flash:row.flash===true,speed:level(row.speed),reveal:row.reveal===3?3:level(row.reveal),size:level(row.size),prefetch:Number.isInteger(row.prefetch)?Math.max(0,Math.min(30,row.prefetch!)):10};
}
export const chapterRanges=[[6,10],[30,40],[45,55]] as const;
export function readingDelay(chars:number,speed:ReadingLevel){
  const regular=Math.min(9500,Math.max(2200,1200+85*chars));
  return Math.round(regular*[1.45,1,.67][speed]!);
}

export class StageScriptFormatError extends Error {
  constructor(reason='模型返回的剧本 JSON 不完整或无法解析。'){super(reason);}
}

// A length-limited provider keeps the same output allowance but gets a shorter writing target.
export class StageBatchSizing {
  private target:[number,number];
  constructor(min:number,max:number){this.target=[min,max];}

  async request<T>(checkCurrent:()=>void,generate:(target:[number,number])=>Promise<T>):Promise<T>{
    let formatRetry:[number,number]|undefined;
    for(let attempt=0;attempt<2;attempt++){
      const [min,max]=formatRetry??this.target;
      try{return await generate([min,max]);}
      catch(error){
        if(error instanceof StageScriptFormatError){
          checkCurrent();
          if(attempt===1)throw Error('模型返回的剧本仍无法解析：'+error.message);
          formatRetry=[Math.max(3,Math.floor(min/2)),Math.max(3,Math.floor(max/2))];
          continue;
        }
        if((error instanceof Error?error.message:error)!=='STAGE_OUTPUT_LENGTH')throw error;
        checkCurrent();
        if(max===3)throw Error('模型连 3 句完整剧本也未能输出。请检查接口输出上限，或更换演出模型。');
        const smaller=Math.max(3,Math.floor(max/2));
        if(smaller<this.target[1])this.target=[Math.max(3,Math.floor(min/2)),smaller];
        if(attempt===1)throw Error('本批缩短至 '+min+'～'+max+' 句后仍达到输出上限。可手动重试更短的一批，或检查模型的输出上限。');
      }
    }
    throw Error('未取得剧本');
  }
}
