import {isObject,type Role} from './model.ts';
import {readCharacterCard} from './docText.ts';

export function roleRecordCard(role:Role) {
  const raw=role.sourceCardJson;
  const original=raw?JSON.parse(raw):{};
  const fields=isObject(original.data)?original.data:original;
  const data={...fields,name:role.name,first_mes:role.greeting,
    creator_notes:fields.creator_notes??role.cardNotes??'',extensions:{...fields.extensions,signature:role.bio}};
  if(!raw || role.persona!==readCharacterCard(raw).persona){
    Object.assign(data,{description:role.persona,personality:'',scenario:'',mes_example:''});
  }
  if(role.lore?.length&&!data.character_book)data.character_book={entries:role.lore.map(e=>({keys:e.keys.split(/[,，]/).filter(Boolean),comment:e.title,content:e.text,enabled:e.enabled}))};
  return {...original,spec:original.spec??'chara_card_v2',spec_version:original.spec_version??'2.0',data};
}
