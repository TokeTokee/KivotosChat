export type SyncReport = {
  at: number; route: 'wifi' | 'server' | 'waiting' | 'paused' | 'error';
  pending: number; bytes: number; files: number; problem?: string; relay?:boolean;
};
export const syncRoute = { wifi: '本地网络已连接', server: '服务器已连接', waiting: '电脑已监听，尚未收到手机连接', paused: '同步已暂停', error: '本轮未完成' };
export function reportText(report: SyncReport) {
  const detail = [report.pending ? `${report.pending} 条（约 ${Math.ceil(report.bytes / 1024)} KiB）待对端确认` : '',
    report.files ? `${report.files} 个文件等待传输` : '', report.problem ?? ''].filter(Boolean);
  return syncRoute[report.route] + (detail.length ? ' · ' + detail.join(' · ') :
    ['wifi', 'server'].includes(report.route) ? ' · 当前队列已同步' : '');
}
export function syncProblem(error: unknown): string {
  const text = String(error);
  if(String(error).includes("正被其他进程占用"))return "TCP 18766 正被其他进程占用，请退出旧版客户端后重试";
  if (/\b(401|403)\b/.test(text)) return '服务器拒绝访问，请核对服务器令牌';
  if (/\b404\b/.test(text)) return '服务器未提供设备同步接口，请核对根地址和服务端版本';
  if (/配对|签名|认证|密钥|OperationError/.test(text)) return '请核对两端配对码或服务器令牌';
  if (/时间/.test(text)) return '请检查两端系统时间';
  if (/空间|磁盘|disk|space/i.test(text)) return '接收设备存储空间不足';
  if (/写入|保存聊天|再次|changed/.test(text)) return '本机数据正在更新，将自动重试';
  if (/校验|分块|文件/.test(text)) return '文件传输未完成，可暂停后继续';
  return '连接未完成，请检查网络、设备地址或防火墙';
}
export function appendReport(history: SyncReport[], report: SyncReport): SyncReport[] {
  const last = history[history.length - 1];
  const equal = last && ['relay', 'route', 'pending', 'bytes', 'files', 'problem'].every(key =>
    last[key as keyof SyncReport] === report[key as keyof SyncReport]);
  if (equal && report.at - last.at < 60000) return history;
  return [...history.slice(-39), report];
}
export function syncBackoff(failures: number) { return Math.min(60000, 5000 * 2 ** Math.min(Math.max(0, failures - 1), 4)); }
export function connectionInfo(address: string, code: string) {
  const parsed = parseConnectionInfo(`kivotos-sync://pair?v=1&address=${encodeURIComponent(address)}&code=${code}`);
  return `kivotos-sync://pair?v=1&address=${encodeURIComponent(parsed.address)}&code=${parsed.code}`;
}
export function parseConnectionInfo(text: string): { address: string; code: string } {
  if (text.length > 600) throw new Error('连接信息过长');
  let url: URL;
  try { url = new URL(text.trim()); } catch { throw new Error('请粘贴另一端复制的连接信息'); }
  if (url.protocol !== 'kivotos-sync:' || url.host !== 'pair' || url.pathname || url.hash ||
      url.searchParams.get('v') !== '1' || [...url.searchParams.keys()].length !== 3 ||
      [...url.searchParams.keys()].some(key => !['v', 'address', 'code'].includes(key))) throw new Error('连接信息格式无效');
  const code = url.searchParams.get('code') ?? '';
  const address = url.searchParams.get('address') ?? '';
  const match = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):18766$/.exec(address);
  if (!/^[0-9a-f]{64}$/.test(code) || !match) throw new Error('请复制完整地址和 64 位配对码');
  const [a, b, c, d] = match.slice(1).map(Number) as [number, number, number, number];
  if ([a,b,c,d].some(n => n > 255) || !(a === 10 || a === 172 && b >= 16 && b <= 31 || a === 192 && b === 168 || a === 169 && b === 254 || a === 127))
    throw new Error('连接信息须包含局域网 IPv4 地址');
  return { address, code };
}
export function prettySize(bytes: number) {
  return bytes < 1024 ? bytes + ' B' : bytes < 1048576 ? (bytes / 1024).toFixed(1) + ' KiB' :
    bytes < 1073741824 ? (bytes / 1048576).toFixed(1) + ' MiB' : (bytes / 1073741824).toFixed(2) + ' GiB';
}

export function pairingCheck(pair:string):string{
  return /^[a-f0-9]{64}$/u.test(pair)?pair.slice(0,4).toUpperCase()+'-'+pair.slice(4,8).toUpperCase():'';
}
