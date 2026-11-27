export function activeMention(text:string,start:number,end=start){
  if(start!==end || start<1 || start>text.length)return;
  const at=text.lastIndexOf('@',start-1);
  if(at<0 || at>0 && /[a-z0-9_@.+-]/i.test(text[at-1]!))return;
  const query=text.slice(at+1,start);
  if(query.length>80 || /[\s@，。！？,!?;；:：]/u.test(query))return;
  return {start:at,end:start,query};
}

export function memberPage<T extends {name:string}>(people:T[],query:string,page:number,size=8){
  const term=query.trim().toLocaleLowerCase();
  const matches=people.filter(p=>p.name.toLocaleLowerCase().includes(term));
  const pages=Math.max(1,Math.ceil(matches.length/size));
  const index=Math.max(0,Math.min(page,pages-1));
  return {items:matches.slice(index*size,(index+1)*size),index,pages,total:matches.length};
}
