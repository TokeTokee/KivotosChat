export const promptSlotOrder=['rules','character','examples','author_note','worldbook','memory'] as const;
export type PromptSlot=typeof promptSlotOrder[number];
export type PromptSections=Partial<Record<PromptSlot,string>>;
export function nativePromptSlots(first:string,base:string,sections:PromptSections) {
  if(!first.startsWith(base))return null;
  let budget=30000;
  const messages:{role:string;content:string}[]=[],layout:Record<string,number>={};
  for(const slot of promptSlotOrder){
    layout[slot]=messages.length;
    const text=((sections[slot]??'')+(slot==='rules'?first.slice(base.length):'')).slice(0,budget);
    if(text){messages.push({role:'system',content:text});budget-=text.length}
    if(slot==='character'){layout.before_character_definition=layout[slot]!;layout.after_character_definition=messages.length}
    if(slot==='examples'){layout.before_example_messages=layout[slot]!;layout.after_example_messages=messages.length}
    if(slot==='author_note'){layout.before_author_note=layout[slot]!;layout.after_author_note=messages.length}
  }
  layout.history=messages.length;return {messages,layout};
}
