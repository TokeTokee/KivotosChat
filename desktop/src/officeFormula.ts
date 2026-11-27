// Evaluate only the numeric formula subset supported by the mobile Office copy editor.
type Reference={sheet:string;col:number;row:number};
type Value=number|null|'text';
type Node={kind:'number';value:number}|{kind:'cell';ref:Reference}|{kind:'range';from:Reference;to:Reference}
  |{kind:'op';name:string;args:Node[]}|{kind:'function';name:string;args:Node[]};
function unsupported():never{throw new Error('此公式超出本地计算范围');}
function finite(n:number){if(!Number.isFinite(n))unsupported();return Number(n.toPrecision(15));}
function cellRef(sheet:string,column:string,rowText:string):Reference{
  const col=Array.from(column.toUpperCase()).reduce((n,c)=>n*26+c.charCodeAt(0)-64,0),row=Number(rowText);
  if(col>16384||row>1048576)unsupported();return {sheet:sheet.toLowerCase(),col,row};
}
const precedence:Record<string,number>={'=':1,'<>':1,'>':1,'<':1,'>=':1,'<=':1,'+':2,'-':2,'*':3,'/':3,'^':4};
function parseFormula(formula:string,sheet:string):Node{
  if(!formula||formula.length>480||(formula.match(/\(/g)?.length??0)>24)unsupported();
  let rest=formula.trim(),nodes=0;
  function take(re:RegExp){const m=re.exec(rest);if(m)rest=rest.slice(m[0].length).trimStart();return m;}
  function reference(defaultSheet:string){
    const m=take(/^(?:(?:'((?:[^']|'')+)'|([\p{L}\p{N}_.]+))!)?\$?([A-Z]{1,3})\$?([1-9]\d{0,6})(?![A-Z\d_.])/iu);
    if(m)return cellRef(m[1]?.replace(/''/g,"'")??m[2]??defaultSheet,m[3]!,m[4]!);
  }
  function expr(level=1):Node{
    if(++nodes>180)unsupported();
    let left:Node;
    const sign=take(/^[+-]/);
    if(sign)left={kind:'op',name:sign[0]==='-'?'negate':'positive',args:[expr(5)]};
    else if(take(/^\(/)){left=expr();if(!take(/^\)/))unsupported();}
    else{
      const fn=take(/^([A-Z][A-Z0-9_.]*)\s*\(/i);
      if(fn){
        const args:Node[]=[];
        if(!take(/^\)/)){do{args.push(expr());}while(take(/^,/));if(!take(/^\)/))unsupported();}
        left={kind:'function',name:fn[1]!.toUpperCase(),args};
      }else{
        const ref=reference(sheet);
        if(ref){if(take(/^:/)){const to=reference(ref.sheet);if(!to||to.sheet!==ref.sheet)unsupported();left={kind:'range',from:ref,to};}
          else left={kind:'cell',ref};}
        else{const n=take(/^(?:\d+(?:\.\d*)?|\.\d+)(?:e[+-]?\d{1,3})?/i);if(!n)unsupported();left={kind:'number',value:finite(Number(n[0]))};}
      }
    }
    while(take(/^%/))left={kind:'op',name:'percent',args:[left]};
    for(;;){
      const op=/^(<>|>=|<=|[=><+*^/-])/.exec(rest)?.[0];
      if(!op||precedence[op]!<level)break;
      rest=rest.slice(op.length).trimStart();
      left={kind:'op',name:op,args:[left,expr(precedence[op]!+1)]};
    }return left;
  }
  const node=expr();if(rest)unsupported();return node;
}
type Fetch=(ref:Reference)=>Value;
export function calculateFormula(formula:string,sheet:string,fetch:Fetch){
  function value(n:Node):Value{
    if(n.kind==='number')return n.value;
    if(n.kind==='cell')return fetch(n.ref);
    if(n.kind==='range')unsupported();
    const number=(node:Node|undefined)=>{if(!node)unsupported();const v=value(node);if(v==='text')unsupported();return v??0;};
    if(n.kind==='op'){
      const a=number(n.args[0]);
      if(n.name==='percent')return finite(a/100);if(n.name==='negate')return -a;if(n.name==='positive')return a;
      const b=number(n.args[1]);
      switch(n.name){case '+':return finite(a+b);case '-':return finite(a-b);case '*':return finite(a*b);case '/':return finite(a/b);
        case '^':return finite(a**b);case '=':return Number(a===b);case '<>':return Number(a!==b);case '>':return Number(a>b);
        case '<':return Number(a<b);case '>=':return Number(a>=b);case '<=':return Number(a<=b);default:unsupported();}
    }
    const args=n.args;
    if(n.name==='IF'){if(args.length!==3)unsupported();return value(args[number(args[0])!==0?1:2]!);}
    if(['INT','TRUNC','SQRT','ABS'].includes(n.name)){
      if(args.length!==1)unsupported();const v=number(args[0]);
      return finite(n.name==='INT'?Math.floor(v):n.name==='TRUNC'?Math.trunc(v):n.name==='SQRT'?Math.sqrt(v):Math.abs(v));
    }
    if(n.name==='MOD'){if(args.length!==2)unsupported();const a=number(args[0]),b=number(args[1]);return finite(a-b*Math.floor(a/b));}
    if(['ROUND','ROUNDUP','ROUNDDOWN'].includes(n.name)){
      if(args.length!==2)unsupported();const x=number(args[0]),p=Math.trunc(number(args[1]));if(Math.abs(p)>20)unsupported();
      const factor=10**p,v=finite(Math.abs(x)*factor), rounded=n.name==='ROUNDUP'?Math.ceil(v):n.name==='ROUNDDOWN'?Math.floor(v):Math.round(v);
      return finite(Math.sign(x)*rounded/factor);
    }
    if(!['SUM','MIN','MAX','AVERAGE','PRODUCT','COUNT','MEDIAN'].includes(n.name))unsupported();
    const values:number[]=[];
    for(const arg of args){
      if(arg.kind!=='range'){const v=value(arg);if(typeof v==='number')values.push(v);continue;}
      const a=arg.from,b=arg.to,rows=Math.abs(a.row-b.row)+1,cols=Math.abs(a.col-b.col)+1;
      if(rows*cols>20000)unsupported();
      for(let r=0;r<rows;r++)for(let c=0;c<cols;c++){
        const v=fetch({sheet:a.sheet,row:Math.min(a.row,b.row)+r,col:Math.min(a.col,b.col)+c});if(typeof v==='number')values.push(v);
      }
    }
    switch(n.name){
      case 'COUNT':return values.length;
      case 'SUM':case 'AVERAGE':{const sum=values.reduce((s,n)=>finite(s+n),0);return n.name==='SUM'?sum:finite(sum/values.length);}
      case 'PRODUCT':return values.length?values.reduce((s,n)=>finite(s*n),1):0;
      case 'MIN':return values.length?values.reduce((a,b)=>Math.min(a,b)):0;
      case 'MAX':return values.length?values.reduce((a,b)=>Math.max(a,b)):0;
      case 'MEDIAN':{if(!values.length)unsupported();values.sort((a,b)=>a-b);return finite((values[(values.length-1)>>1]!+values[values.length>>1]!)/2);}
      default:unsupported();
    }
  }
  const result=value(parseFormula(formula,sheet));if(typeof result!=='number')unsupported();return result;
}
export function recalculateSheets(sheets:{name:string;xml:Document;path:string}[]){
  const cells=new Map<string,Map<string,Element>>();
  const key=(row:number,col:number)=>row+':'+col;
  for(const s of sheets){const map=new Map<string,Element>();cells.set(s.name.toLowerCase(),map);
    for(const cell of Array.from(s.xml.getElementsByTagNameNS('*','c'))){
      const addr=/^([A-Z]{1,3})([1-9]\d{0,6})$/.exec(cell.getAttribute('r')??'');
      if(addr){const pos=cellRef(s.name,addr[1]!,addr[2]!);map.set(key(pos.row,pos.col),cell);}
    }
  }
  const values=new Map<Element,number>(), failed=new Set<Element>(), visiting=new Set<Element>();
  let visits=0,computed=0,skipped=0;
  const read:Fetch=({sheet,row,col})=>{
    if(++visits>500000||!cells.has(sheet))unsupported();
    const cell=cells.get(sheet)!.get(key(row,col));if(!cell)return null;
    const f=Array.from(cell.children).find(c=>c.localName==='f');
    if(!f){const t=cell.getAttribute('t');
      if(t==='e')unsupported();if(t&&t!=='n')return 'text';
      const n=Array.from(cell.children).find(c=>c.localName==='v')?.textContent;return n?.trim()?finite(Number(n)):null;}
    if(values.has(cell))return values.get(cell)!;
    if(failed.has(cell)||visiting.has(cell)||visiting.size>=40||!['','normal'].includes(f.getAttribute('t')??''))unsupported();
    visiting.add(cell);
    try{const n=calculateFormula(f.textContent??'',sheet,read);values.set(cell,n);return n;}
    catch(e){failed.add(cell);throw e;}finally{visiting.delete(cell);}
  };
  const parts:Record<string,string>={};
  for(const s of sheets){let changed=false;const sheet=s.name.toLowerCase();
    for(const [address,cell] of cells.get(sheet)!){
      if(!Array.from(cell.children).some(c=>c.localName==='f'))continue;
      const [row,col]=address.split(':').map(Number);
      try{
        const n=read({sheet,row:row!,col:col!});let cache=Array.from(cell.children).find(c=>c.localName==='v');
        if(!cache){cache=s.xml.createElementNS(cell.namespaceURI,'v');cell.insertBefore(cache,Array.from(cell.children).find(c=>c.localName==='extLst')??null);}
        cache.textContent=String(n);cell.setAttribute('t','n');computed++;changed=true;
      }catch{skipped++;}
    }if(changed)parts[s.path]=new XMLSerializer().serializeToString(s.xml);
  }return {parts,computed,skipped};
}
