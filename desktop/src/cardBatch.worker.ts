import {prepareCards} from './cardBatch';
self.onmessage=async({data})=>{
  const {files,world,user}=data;
  const result=await prepareCards(files,world,user,n=>{self.postMessage({progress:n+1});return true});
  self.postMessage(result);
};
