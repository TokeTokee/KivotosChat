import { createApp } from 'vue';
import App from './App.vue';
import './style.css';

createApp(App).mount('#app');

import {listen} from '@tauri-apps/api/event';
import {invoke,isTauri} from '@tauri-apps/api/core';
import {applyOfficeEdit,type OfficeEdit,type OfficeSource} from './workspaceOffice';
if(isTauri()){
  void listen<string>('workspace-office',async({payload:id})=>{
    try{
      const {source,edit}=await invoke<{source:OfficeSource;edit:Partial<OfficeEdit>}>('office_worker_input',{id});
      const {output,changes}=applyOfficeEdit(source,edit);
      await invoke('office_worker_finish',{id,parts:output,count:changes});
    }catch(e){await invoke('office_worker_finish',{id,error:String(e)});}
  }).then(()=>invoke('office_worker_ready'));
}
