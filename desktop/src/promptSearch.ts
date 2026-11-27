export function promptMatches(text:string,query:string):number[]{
  const term=query.trim();
  if(!term)return [];
  const pattern=term.replace(/[.*+?^${}()|[\]\\]/g,'\\$&');
  return Array.from(text.matchAll(new RegExp(pattern,'giu')),hit=>hit.index!);
}

export function promptHitPage(pages:string[],offset:number):number{
  let end=0;
  for(let i=0;i<pages.length;i++){
    end+=pages[i]!.length;
    if(offset<end)return i;
  }
  return pages.length-1;
}

export function promptExcerpt(text:string,offset:number,length:number){
  let start=Math.max(0,offset-64), end=Math.min(text.length,offset+length+64);
  if(start>0 && /[\uDC00-\uDFFF]/u.test(text[start]!))start--;
  if(end<text.length && /[\uDC00-\uDFFF]/u.test(text[end]!))end++;
  return {before:(start?'…':'')+text.slice(start,offset), match:text.slice(offset,offset+length),
    after:text.slice(offset+length,end)+(end<text.length?'…':'')};
}
