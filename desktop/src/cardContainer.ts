const limit = 1024 * 1024;
const signature = [137,80,78,71,13,10,26,10];
const decoder = new TextDecoder('utf-8',{fatal:true});
const crcTable = Array.from({length:256},(_,n)=>{
  for(let bit=0;bit<8;bit++) n = n & 1 ? 0xedb88320 ^ (n >>> 1) : n >>> 1;
  return n >>> 0;
});
async function inflate(data:Uint8Array) {
  const reader=new Blob([new Uint8Array(data)]).stream().pipeThrough(new DecompressionStream('deflate')).getReader();
  const chunks:Uint8Array[]=[];let size=0;
  try {
    for(;;){const part=await reader.read();if(part.done)break;
      size+=part.value.length;if(size>2*limit){await reader.cancel();throw Error('角色卡文本过大。');}
      chunks.push(part.value);
    }
  }finally{reader.releaseLock();}
  const output=new Uint8Array(size);let cursor=0;
  for(const chunk of chunks){output.set(chunk,cursor);cursor+=chunk.length;}
  return output;
}
export async function characterCardText(file:Blob) {
  if(file.size>16*limit)throw Error('角色卡超过 16 MiB。');
  const data=new Uint8Array(await file.arrayBuffer());
  if(!signature.every((v,i)=>data[i]===v)){
    if(data.length>limit)throw Error('JSON 角色卡超过 1 MiB。');
    return decoder.decode(data);
  }
  const view=new DataView(data.buffer), cards=new Map<string,string>();
  let offset=8,ended=false;
  while(offset+12<=data.length){
    const size=view.getUint32(offset),end=offset+8+size;
    if(end+4>data.length)throw Error('PNG 数据不完整。');
    let crc=-1;for(let i=offset+4;i<end;i++)crc=(crc>>>8)^crcTable[(crc^data[i]!)&255]!;
    if(((crc^-1)>>>0)!==view.getUint32(end))throw Error('PNG 校验失败。');
    const type=String.fromCharCode(...data.subarray(offset+4,offset+8)),body=data.subarray(offset+8,end);
    offset=end+4;
    if(type==='IEND'){ended=size===0;break;}
    if(!['tEXt','zTXt','iTXt'].includes(type))continue;
    let pos=body.indexOf(0);
    if(pos<1||pos>79)continue;
    const key=String.fromCharCode(...body.subarray(0,pos++));
    if(!['ccv3','chara'].includes(key))continue;
    if(cards.has(key))throw Error('PNG 包含重复角色卡。');
    let compressed=type==='zTXt';
    if(type==='iTXt'){
      const flag=body[pos++];if(flag!==0&&flag!==1)throw Error('PNG 压缩标志无效。');
      compressed=flag===1;
    }
    if(type!=='tEXt'&&body[pos++]!==0)throw Error('不支持此 PNG 压缩方式。');
    if(type==='iTXt'){for(let i=0;i<2;i++){const zero=body.indexOf(0,pos);if(zero<0)throw Error('PNG 文本块不完整。');pos=zero+1;}}
    const payload=compressed?await inflate(body.subarray(pos)):body.subarray(pos);
    if(payload.length>2*limit)throw Error('角色卡文本过大。');
    const encoded=decoder.decode(payload).trim();
    const raw=encoded.startsWith('{')?encoded:decoder.decode(Uint8Array.from(atob(encoded),c=>c.charCodeAt(0)));
    if(new TextEncoder().encode(raw).length>limit)throw Error('角色卡 JSON 过大。');
    cards.set(key,raw);
  }
  if(!ended)throw Error('PNG 文件不完整。');
  const raw=cards.get('ccv3')??cards.get('chara');
  if(!raw)throw Error('此图片没有内嵌角色卡。');
  return raw;
}
