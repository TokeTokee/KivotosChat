const chartNs='http://schemas.openxmlformats.org/drawingml/2006/chart';
const drawNs='http://schemas.openxmlformats.org/drawingml/2006/main';
const wordNs='http://schemas.openxmlformats.org/wordprocessingml/2006/main';
const spaceNs='http://www.w3.org/XML/1998/namespace';
function elements(node:Element|Document,tag:string){return Array.from(node.getElementsByTagNameNS('*',tag));}
function direct(node:Element,tag:string){return Array.from(node.children).find(n=>n.localName===tag);}
function ensure(node:Element,ns:string,tag:string,before?:Element|null){
  const local=tag.split(':').pop()!;
  const old=Array.from(node.children).find(n=>n.namespaceURI===ns&&n.localName===local);
  if(old)return old;
  const result=node.ownerDocument.createElementNS(ns,tag);
  node.insertBefore(result,before??null);
  return result;
}
function nextOutside(node:Element,prior:string[]){return Array.from(node.children).find(n=>!prior.includes(n.localName));}
function columnNumber(s:string){return Array.from(s).reduce((n,c)=>n*26+c.charCodeAt(0)-64,0);}
function columnLetters(n:number){let s='';while(n>0){n--;s=String.fromCharCode(65+n%26)+s;n=Math.floor(n/26);}return s;}
function addressParts(address:string){
  const m=/^([A-Z]{1,3})([1-9]\d{0,6})$/.exec(address);
  if(!m||columnNumber(m[1]!)>16384||Number(m[2])>1048576)throw Error('单元格地址不在 Excel 工作表范围内。');
  return {col:columnNumber(m[1]!),row:Number(m[2])};
}
export function chartSource(formula:string,position:number) {
  const m=/^(?:'((?:[^']|'')+)'|([^'!:\[\]]+))!\$?([A-Z]{1,3})\$?([1-9]\d{0,6})(?::\$?([A-Z]{1,3})\$?([1-9]\d{0,6}))?$/.exec(formula.trim());
  if(!m)throw Error('仅支持本工作簿内的单行或单列图表来源。');
  const sheet=(m[1]?.replace(/''/g,"'")||m[2])!;
  if(/[\[\]:]/.test(sheet))throw Error('图表源不在本工作簿内。');
  const start=addressParts(m[3]!+m[4]!),end=addressParts((m[5]??m[3]!)+(m[6]??m[4]!));
  if(!Number.isInteger(position)||position<1||end.col<start.col||end.row<start.row||start.col!==end.col&&start.row!==end.row||
    position>1+Math.max(end.col-start.col,end.row-start.row))throw Error('数据点不在该图表的有效来源范围内。');
  return {sheet,address:columnLetters(start.col+(start.row===end.row?position-1:0))+(start.row+(start.row!==end.row?position-1:0))};
}
export function writeCell(doc:Document,address:string,text:string,formula=false){
  const {col,row}=addressParts(address);const ns=doc.documentElement.namespaceURI!;
  const data=elements(doc,'sheetData')[0];
  if(!data)throw Error('工作表缺少数据区。');
  const rows=elements(data,'row');let r=rows.find(n=>Number(n.getAttribute('r'))===row);
  if(!r){r=doc.createElementNS(ns,'row');r.setAttribute('r',String(row));data.insertBefore(r,rows.find(n=>Number(n.getAttribute('r'))>row)??null);}
  const cells=elements(r,'c');let cell=cells.find(n=>n.getAttribute('r')===address);
  if(!cell){cell=doc.createElementNS(ns,'c');cell.setAttribute('r',address);r.insertBefore(cell,cells.find(n=>addressParts(n.getAttribute('r')!).col>col)??null);}
  const previous=direct(cell,'f');
  if(formula){
    const expression=text.trim().replace(/^=/,'');
    if(!expression||expression.length>8192)throw Error('请输入有效的 Excel 公式。');
    if(previous?.hasAttribute('t') && previous.getAttribute('t')!=='normal')throw Error('请在工作表软件中编辑数组或共享公式。');
    for(const n of Array.from(cell.children))if(['v','is','f'].includes(n.localName))n.remove();
    cell.removeAttribute('t');
    const f=doc.createElementNS(ns,'f');f.textContent=expression;cell.insertBefore(f,cell.firstChild);return;
  }
  if(previous)throw Error('目标格含有公式，请选择公式编辑。');
  for(const n of Array.from(cell.children))if(n.localName==='v'||n.localName==='is')n.remove();
  const numeric=/^[+-]?(?:0|[1-9]\d*)(?:\.\d+)?(?:[Ee][+-]?\d+)?$/.test(text)&&Number.isFinite(Number(text))&&text.replace(/[^\d]/g,'').length<=15;
  cell.setAttribute('t',numeric?'n':'inlineStr');
  const value=numeric?ensure(cell,ns,'v',cell.firstElementChild):ensure(ensure(cell,ns,'is',cell.firstElementChild),ns,'t');
  value.textContent=text;if(!numeric)value.setAttributeNS(spaceNs,'xml:space','preserve');
  const dim=elements(doc,'dimension')[0];
  if(dim){
    let maxCol=col,maxRow=row;
    for(const p of elements(doc,'c')){const addr=addressParts(p.getAttribute('r')!);maxCol=Math.max(maxCol,addr.col);maxRow=Math.max(maxRow,addr.row);}
    dim.setAttribute('ref','A1:'+columnLetters(maxCol)+maxRow);
  }
}
export function markRecalculation(book:Document){
  const root=book.documentElement;
  const calc=ensure(root,root.namespaceURI!,'calcPr',nextOutside(root,['fileVersion','fileSharing','workbookPr','workbookProtection','bookViews','sheets','functionGroups','externalReferences','definedNames']));
  calc.setAttribute('calcMode','auto');calc.setAttribute('fullCalcOnLoad','1');calc.setAttribute('forceFullCalc','1');
}
export function addWordSection(doc:Document,heading:string,bodyText:string,space:number,pageBreak:boolean){
  if(!heading.trim()||heading.length>240||!bodyText.trim()||!Number.isInteger(space)||space<0||space>48)throw Error('请输入章节标题、正文和 0–48 磅的段后距。');
  const parent=elements(doc,'body')[0]!, section=direct(parent,'sectPr');
  for(const [i,line] of [heading.trim(),...bodyText.trim().split(/\r?\n/)].entries()){
    const p=doc.createElementNS(wordNs,'w:p'), pr=ensure(p,wordNs,'w:pPr');
    if(i===0){ensure(pr,wordNs,'w:keepNext');if(pageBreak)ensure(pr,wordNs,'w:pageBreakBefore');}
    ensure(pr,wordNs,'w:spacing').setAttributeNS(wordNs,'w:after',String(space*20));
    if(i===0)ensure(pr,wordNs,'w:outlineLvl').setAttributeNS(wordNs,'w:val','0');
    const r=ensure(p,wordNs,'w:r');
    if(i===0){const rp=ensure(r,wordNs,'w:rPr');ensure(rp,wordNs,'w:b');ensure(rp,wordNs,'w:sz').setAttributeNS(wordNs,'w:val','32');}
    const t=ensure(r,wordNs,'w:t');t.setAttributeNS(spaceNs,'xml:space','preserve');t.textContent=line;parent.insertBefore(p,section??null);
  }
}
export type ChartChange={op:string;value:string;series:number;point:number;legend:string;show:boolean;isExcel:boolean};
export function editChart(doc:Document,change:ChartChange):ReturnType<typeof chartSource>|undefined{
  const chart=direct(doc.documentElement,'chart'),plot=chart&&direct(chart,'plotArea');
  if(!chart||!plot)throw Error('图表缺少绘图区。');
  const {op,value}=change;
  if(op==='chartTitle'){
    if(!value.trim()||value.length>240)throw Error('图表标题须为 1–240 字符。');
    const title=ensure(chart,chartNs,'c:title',chart.firstElementChild), tx=ensure(title,chartNs,'c:tx',title.firstElementChild);
    let rich=direct(tx,'rich');if(!rich){tx.replaceChildren();rich=ensure(tx,chartNs,'c:rich');ensure(rich,drawNs,'a:bodyPr');ensure(rich,drawNs,'a:lstStyle');}
    const parts=elements(rich,'t');const first=parts.shift()??ensure(ensure(ensure(rich,drawNs,'a:p'),drawNs,'a:r'),drawNs,'a:t');
    first.textContent=value;for(const t of parts)t.textContent='';direct(chart,'autoTitleDeleted')?.setAttribute('val','0');
  }else if(op==='chartLegend'){
    if(change.legend==='hidden'){direct(chart,'legend')?.remove();return;}
    const legend=ensure(chart,chartNs,'c:legend',plot.nextElementSibling);
    ensure(legend,chartNs,'c:legendPos',legend.firstElementChild).setAttribute('val',change.legend);
  }else if(op==='chartLabels'){
    const groups=Array.from(plot.children).filter(n=>['barChart','lineChart','areaChart','scatterChart','pieChart','doughnutChart','radarChart','bubbleChart'].includes(n.localName));
    if(!groups.length)throw Error('此图表类型不支持数据标签。');
    for(const group of groups){
      const labels=ensure(group,chartNs,'c:dLbls',nextOutside(group,['grouping','barDir','varyColors','scatterStyle','radarStyle','ser']));
      ensure(labels,chartNs,'c:showVal',nextOutside(labels,['dLbl','delete','numFmt','spPr','txPr','dLblPos','showLegendKey'])).setAttribute('val',change.show?'1':'0');
    }
  }else{
    const ser=elements(plot,'ser')[change.series-1];if(!ser)throw Error('系列编号不存在。');
    if(op==='chartValue'){
      if(!value.trim()||!Number.isFinite(Number(value))||!/^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:e[+-]?\d+)?$/i.test(value))throw Error('请输入有效数值。');
      const values=direct(ser,'val')??direct(ser,'yVal'),ref=values&&direct(values,'numRef');
      if(!values)throw Error('系列没有数值。');
      if(ref&&(!change.isExcel||direct(doc.documentElement,'externalData')))throw Error('外部或嵌入数据源请在原 Office 工作簿修改。');
      const source=ref?chartSource(direct(ref,'f')?.textContent??'',change.point):undefined;
      const cache=direct(values,'numLit')??(ref&&direct(ref,'numCache'));
      const pt=cache&&elements(cache,'pt').find(n=>Number(n.getAttribute('idx'))===change.point-1);
      const cell=pt&&direct(pt,'v');if(!cell)throw Error('没有此数据点的缓存。');
      cell.textContent=value;return source;
    }
    if(op!=='chartColor'||!/^#[\da-fA-F]{6}$/.test(value))throw Error('请输入如 #4472C4 的系列颜色。');
    const type=ser.parentElement?.localName??'';
    if(!['barChart','bar3DChart','areaChart','area3DChart','lineChart','line3DChart','scatterChart','radarChart','bubbleChart'].includes(type))throw Error('此图表以单个数据点设色。');
    const style=ensure(ser,chartNs,'c:spPr',nextOutside(ser,['idx','order','tx']));
    const target=['lineChart','line3DChart','scatterChart','radarChart'].includes(type)?ensure(style,drawNs,'a:ln',Array.from(style.children).find(n=>['effectLst','effectDag','scene3d','sp3d','extLst'].includes(n.localName))):style;
    for(const fill of Array.from(target.children))if(['noFill','solidFill','gradFill','pattFill','grpFill','blipFill'].includes(fill.localName))fill.remove();
    const color=ensure(target,drawNs,'a:solidFill',nextOutside(target,['xfrm','prstGeom','custGeom']));
    ensure(color,drawNs,'a:srgbClr').setAttribute('val',value.slice(1).toUpperCase());
  }
}
