<script setup lang="ts">
import {ref,onMounted,onBeforeUnmount,watch} from 'vue';
const p=defineProps<{card:{html:string;title:string}}>();
const frame=ref<HTMLIFrameElement>(),height=ref(96),expanded=ref(!p.card.title);
const theme=new MutationObserver(send);
const scheme=matchMedia('(prefers-color-scheme: dark)');
function send(){const el=frame.value;if(!el)return;const css=getComputedStyle(el),body=getComputedStyle(document.body);const rgb=body.backgroundColor.match(/[\d.]+/g)?.map(Number);const dark=rgb&&rgb[3]!==0?(rgb[0]??255)*.21+(rgb[1]??255)*.72+(rgb[2]??255)*.07<128:scheme.matches;
el.contentWindow?.postMessage({html:p.card.html,theme:{dark,ink:css.color,bg:dark?'#202329':'#ffffff',font:parseFloat(css.fontSize)||16}},'*')}
function resize(e:MessageEvent){if(e.source===frame.value?.contentWindow&&Number.isFinite(e.data?.floorHeight))height.value=Math.min(480,Math.max(36,e.data.floorHeight))}
onMounted(()=>{window.addEventListener('message',resize);for(const el of [document.documentElement,document.body])theme.observe(el,{attributes:true,attributeFilter:['style','class','data-theme']});scheme.addEventListener('change',send)});
onBeforeUnmount(()=>{theme.disconnect();scheme.removeEventListener('change',send);window.removeEventListener('message',resize)});watch(()=>p.card.html,send);
</script><template><section class="card-floor"><button class="button" v-if="card.title" @click="expanded=!expanded" :aria-expanded="expanded">{{card.title}}</button><iframe v-show="expanded" ref="frame" sandbox="allow-scripts" src="http://chat-panel.localhost/floor.html" title="角色卡状态栏" :style="{height:height+'px'}" @load="send"/></section></template>
<style scoped>.card-floor{width:min(100%,540px)}iframe{width:100%;display:block;border:0;font:inherit}</style>