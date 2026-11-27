export type ExtensionChunks=Record<string,Record<string,unknown>>;
export type TransferResult={outgoing:Record<string,Record<string,unknown>|null>; baseline:Record<string,string>;library:null|{scripts:import('./chatExtensions').ScriptRow[];registry:Record<string,unknown>};prefs:Record<string,string|null>};
export function runExtensionTransfer(library:unknown,prefs:Record<string,string>,previous:Record<string,string>,wire:ExtensionChunks,publish:boolean,openVault:typeof import('./chatExtensionVault.js').createExtensionVault):Promise<TransferResult|null>;


export function runManualExtensionTransfer(...args:Parameters<typeof runExtensionTransfer>):Promise<TransferResult & {offer:import('./chatExtensions').Extension|null}>;
