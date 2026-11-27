export type PromptPart={role:string;content:string};
export function promptUsage(messages:PromptPart[]){
  const byRole:Record<string,number>={};
  let characters=0,ascii=0;
  for(const message of messages){
    let length=0;
    for(const char of message.content){length++;if(char.charCodeAt(0)<128)ascii++;}
    byRole[message.role]=(byRole[message.role]??0)+length;
    characters+=length;
  }
  return {messages:messages.length,characters,byRole,estimatedTokens:Math.ceil(ascii/4)+characters-ascii};
}
