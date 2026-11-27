<script setup lang="ts">
import { invoke } from '@tauri-apps/api/core';
import { computed,ref } from 'vue';
import {applyOfficeEdit,officeSheets,type OfficeSource as Source} from './workspaceOffice';
import {useFileActivity} from './fileActivity';
const record=useFileActivity();
const src=ref<Source>(), busy=ref(false),status=ref(''),op=ref('replace'), find=ref(''),value=ref(''),part=ref(''),align=ref('center'),cell=ref('A1'),series=ref(1);
const support=ref(false),spacing=ref(8),pageBreak=ref(false),point=ref(1),legend=ref('r'),labels=ref(true);
const recalc=ref(false);
const charts=computed(()=>Object.keys(src.value?.parts??{}).filter(k=>k.includes('/charts/')));
const sheets=computed(()=>officeSheets(src.value));
async function open(){busy.value=true;status.value='';try{const selected=await invoke<Source|null>('open_office_copy');if(selected){src.value=selected;op.value='replace';part.value='';find.value='';value.value='';}}catch(e){status.value=String(e);}finally{busy.value=false;}}
async function save(){
  const s=src.value;if(!s||busy.value)return;busy.value=true;status.value='';
  try{
    const {output,calcNote}=applyOfficeEdit(s,{op:op.value,find:find.value,value:value.value,part:part.value,align:align.value,cell:cell.value,series:series.value,support:support.value,spacing:spacing.value,pageBreak:pageBreak.value,point:point.value,legend:legend.value,labels:labels.value,recalc:recalc.value});
    if(await invoke('save_office_copy',{token:s.token,parts:output})){status.value='已将修改保存至副本。'+calcNote;record('保存 Office 修改副本',s.name);}
  }catch(e){status.value=String(e);}finally{busy.value=false;}
}
</script>
<template><details class="content-card"><summary>编辑 Office 副本</summary>
  <div class="files-filters"><button class="button" :disabled="busy" @click="open">选择源文档</button><span>{{src?.name}}</span></div>
  <div v-if="src" class="form-grid"><label>操作 <select v-model="op"><option value="replace">替换正文</option><option v-if="src.kind!=='xlsx'" value="align">匹配段落对齐</option><template v-if="src.kind==='docx'"><option value="append">追加段落</option><option value="section">插入章节</option></template><option v-if="src.kind==='xlsx'" value="cell">修改单元格</option><option v-if="src.kind==='xlsx'" value="formula">写入 Excel 公式</option><template v-if="charts.length"><option value="chartTitle">图表标题</option><option value="chartColor">系列颜色</option><option value="chartValue">修改系列数据点</option><option value="chartLegend">图例位置</option><option value="chartLabels">数值标签</option></template></select></label>
    <template v-if="src.kind==='xlsx'"><button v-if="op!=='recalc'" class="quiet" @click="op='recalc'">仅重算公式</button><label v-if="op!=='recalc'"><input type="checkbox" v-model="recalc">修改后重算公式</label><span v-else>重算可识别的数值公式</span></template>
    <label v-if="op==='replace'"><input type="checkbox" v-model="support">包含页眉页脚、幻灯片备注和图表标题</label>
    <template v-if="op==='section'"><input v-model="find" maxlength="240" placeholder="章节标题"><label>段后距 <input type="number" v-model.number="spacing" min="0" max="48"></label><label><input type="checkbox" v-model="pageBreak">从新页开始</label></template>
    <input v-if="op==='replace'||op==='align'" v-model="find" placeholder="查找文字" maxlength="1000">
    <select v-if="op.startsWith('chart')" v-model="part" aria-label="图表"><option value="">第一张图表</option><option v-for="p in charts" :value="p" :key="p">{{p}}</option></select>
    <template v-if="['cell','formula'].includes(op)"><select v-model="part" aria-label="工作表"><option value="">第一张工作表</option><option v-for="s in sheets" :value="s.key" :key="s.key">{{s.name}}</option></select><input v-model="cell" placeholder="单元格"></template>
    <label v-if="op==='chartColor'||op==='chartValue'">系列编号 <input type="number" min="1" v-model.number="series"></label>
    <label v-if="op==='chartValue'">数据点 <input type="number" min="1" v-model.number="point"></label>
    <label v-if="op==='chartLabels'"><input type="checkbox" v-model="labels">显示数值标签</label>
    <select v-else-if="op==='chartLegend'" v-model="legend" aria-label="图例位置"><option value="l">左侧</option><option value="r">右侧</option><option value="t">顶部</option><option value="b">底部</option><option value="hidden">隐藏</option></select>
    <select v-else-if="op==='align'" v-model="align" aria-label="位置"><option value="left">左</option><option value="center">居中</option><option value="right">右</option></select>
    <textarea v-else-if="op!=='recalc'" v-model="value" :placeholder="op==='chartColor'?'#4472C4':'新内容'" maxlength="20000"></textarea>
    <button class="button primary" :disabled="busy" @click="save">保存修改后的副本</button>
  </div><p v-if="status" role="status">{{status}}</p>
</details></template>
