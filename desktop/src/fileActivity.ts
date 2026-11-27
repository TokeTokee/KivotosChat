import { inject, type InjectionKey } from 'vue';

export type FileActivity = (action:string, name:string) => void;
export const fileActivityKey:InjectionKey<FileActivity> = Symbol('file activity');
export const useFileActivity = () => inject(fileActivityKey, () => {});
