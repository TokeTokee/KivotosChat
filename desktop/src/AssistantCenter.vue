<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { invoke } from '@tauri-apps/api/core';
import ActorPicker from './ActorPicker.vue';
import { activeTier, remoteRpc, serviceConfig } from './remoteBackend';
import { assistantEnabled, type FileBackend, type Role, type Workspace } from './model';

type AdapterKind = 'openclaw' | 'hermes';
type AdapterState = {
  kind: AdapterKind;
  host?: string;
  port: number;
  model: string;
  models?: string[];
  enabled: boolean;
  hasToken: boolean;
  installedHint: boolean;
  issue?: string;
  latencyMs?: number;
};
type ProbeStatus = {
  state: 'idle' | 'testing' | 'ok' | 'warn' | 'err';
  summary: string;
  detail?: string;
  latencyMs?: number;
};

const props = defineProps<{
  workspace: Workspace;
  rooms: Role[];
  room?: Role;
  initialWifiKind?: AdapterKind;
}>();

const emit = defineEmits<{
  pickRoom: [id: string];
  persist: [];
  setTaskRecognition: [enabled: boolean];
  gotoSettings: [tab: 'model' | 'data'];
  notify: [msg: string];
}>();

const probes = reactive<Record<'wifi' | 'openclaw' | 'hermes' | 'wifi-openclaw' | 'wifi-hermes', ProbeStatus>>({
  wifi: { state: 'idle', summary: '未检测' },
  openclaw: { state: 'idle', summary: '未检测' },
  hermes: { state: 'idle', summary: '未检测' },
  'wifi-openclaw': { state: 'idle', summary: '未检测' },
  'wifi-hermes': { state: 'idle', summary: '未检测' },
});

const testingAll = ref(false);
const wifiKind = ref<AdapterKind>(props.initialWifiKind ?? 'openclaw');
watch(() => props.initialWifiKind, (v) => { if (v && v !== wifiKind.value) wifiKind.value = v; });
const adapterState = ref<AdapterState>();
const wifiHost = ref('127.0.0.1');
const wifiPort = ref(18789);
const wifiToken = ref('');
const wifiModel = ref('');
const wifiModels = ref<string[]>([]);
const wifiBusy = ref(false);
const wifiNote = ref('');
const lanAddresses = ref<string[]>([]);

const openClawServerProviders = computed(() =>
  props.workspace.providers.filter((p) => p.model === 'openclaw/main' && p.hasKey && /^https:\/\//i.test(p.base))
);

const currentChatBackend = computed({
  get() {
    const rb = props.room?.remoteBackend;
    if (!rb) return 'api';
    if (rb.kind === 'wifi-openclaw' || rb.kind === 'wifi-hermes' || rb.kind === 'hermes') return rb.kind;
    return 'openclaw';
  },
  set(val: string) {
    if (!props.room) return;
    if (val === 'api') {
      delete props.room.remoteBackend;
    } else if (val === 'wifi-openclaw' || val === 'wifi-hermes' || val === 'hermes') {
      props.room.remoteBackend = { kind: val };
    } else if (val === 'openclaw') {
      const p = openClawServerProviders.value[0];
      props.room.remoteBackend = { kind: 'openclaw', provider: p?.id };
    }
    emit('persist');
  },
});

function statusClass(state: ProbeStatus['state']) {
  if (state === 'ok') return 'ok';
  if (state === 'err') return 'err';
  if (state === 'warn' || state === 'testing') return 'warn';
  return 'idle';
}

async function testWifiAssistant() {
  probes.wifi = { state: 'testing', summary: '测试中…' };
  const t0 = performance.now();
  try {
    const [cfg, addrs] = await Promise.all([
      invoke<{ tier?: number; code?: string; wifiAssistant?: boolean; paused?: boolean } | null>('sync_read_local', { name: 'sync_settings' }),
      invoke<string[]>('sync_addresses').catch(() => [] as string[]),
    ]);
    lanAddresses.value = Array.isArray(addrs) ? addrs : [];
    const ms = Math.round(performance.now() - t0);
    if (!cfg || (cfg.tier ?? 1) < 2) {
      probes.wifi = {
        state: 'warn',
        summary: '本机可用（未跨端）',
        detail: '当前档位为 Base，电脑端本机文件助手可用；若需手机同 Wi-Fi 互联，请到「设备与数据」选择 Plus/Pro 并配对。',
        latencyMs: ms,
      };
      return;
    }
    if (!cfg.code) {
      probes.wifi = {
        state: 'warn',
        summary: '待配对手机',
        detail: '尚未生成配对码，点击「请求连接」可开启局域网发现并前往配对。',
        latencyMs: ms,
      };
      return;
    }
    const diag = await invoke<{ ok?: boolean; detail?: string; lan?: string; version?: string }>('sync_diagnostics', {
      code: cfg.code,
      desktop: null,
    }).catch((e) => ({ ok: false, detail: String(e) }));
    const ms2 = Math.round(performance.now() - t0);
    if (diag?.ok !== false && cfg.wifiAssistant) {
      probes.wifi = {
        state: 'ok',
        summary: '已就绪',
        detail: `局域网监听正常${lanAddresses.value.length ? ' · ' + lanAddresses.value[0] : ''}${diag?.detail ? ' · ' + diag.detail : ''}`,
        latencyMs: ms2,
      };
    } else if (!cfg.wifiAssistant) {
      probes.wifi = {
        state: 'warn',
        summary: '未开启共享权限',
        detail: '已配对但尚未允许手机访问共享文件，点击「请求连接」一键开启。',
        latencyMs: ms2,
      };
    } else {
      probes.wifi = {
        state: 'err',
        summary: '连接异常',
        detail: diag?.detail || '局域网自检未通过，请确认电脑与手机在同一 Wi-Fi 并允许局域网访问。',
        latencyMs: ms2,
      };
    }
  } catch (e) {
    probes.wifi = { state: 'err', summary: '检测失败', detail: String(e) };
  }
}

async function connectWifiAssistant() {
  probes.wifi = { state: 'testing', summary: '请求连接中…' };
  try {
    const cfg = (await invoke<Record<string, unknown> | null>('sync_read_local', { name: 'sync_settings' })) ?? {};
    const tier = Number(cfg.tier ?? 1);
    if (tier < 2 || !cfg.code) {
      emit('notify', '请先在「设备与数据」选择 Plus/Pro 并与手机完成配对');
      emit('gotoSettings', 'data');
      await testWifiAssistant();
      return;
    }
    if (!cfg.wifiAssistant) {
      await invoke('sync_write_local', { name: 'sync_settings', value: { ...cfg, wifiAssistant: true } });
    }
    await invoke('sync_discoverable', { enable: true }).catch(() => {});
    emit('notify', '已开启 Wi-Fi 文件助手并广播局域网发现');
    await testWifiAssistant();
  } catch (e) {
    probes.wifi = { state: 'err', summary: '请求连接失败', detail: String(e) };
  }
}

async function testOpenClawServer() {
  probes.openclaw = { state: 'testing', summary: '测试中…' };
  const t0 = performance.now();
  try {
    const cfg = await serviceConfig();
    const provider =
      props.workspace.providers.find((p) => p.id === props.room?.remoteBackend?.provider && p.model === 'openclaw/main') ??
      openClawServerProviders.value[0];
    if (!provider) {
      probes.openclaw = {
        state: 'warn',
        summary: '未配置服务器网关',
        detail: '请添加 model 为 openclaw/main 且地址为 https:// 的 OpenClaw（服务器）模型配置。',
      };
      return;
    }
    const base = provider.base.trim().replace(/\/$/, '').replace(/(?:\/chat\/completions|\/models)$/, '');
    const list = await invoke<string[]>('fetch_models', {
      id: provider.id,
      base: base.endsWith('/v1') ? base : base + '/v1',
    });
    const ms = Math.round(performance.now() - t0);
    if (Array.isArray(list) && list.includes('openclaw/main')) {
      probes.openclaw = {
        state: (cfg?.tier ?? 1) === 3 ? 'ok' : 'warn',
        summary: (cfg?.tier ?? 1) === 3 ? '服务器已连通' : '网关可达（需 Pro 档）',
        detail: `${provider.name} · ${provider.base}`,
        latencyMs: ms,
      };
    } else {
      probes.openclaw = {
        state: 'warn',
        summary: '缺少 openclaw/main 模型',
        detail: `已连通 ${provider.name}，但返回模型列表中未包含 openclaw/main。`,
        latencyMs: ms,
      };
    }
  } catch (e) {
    probes.openclaw = { state: 'err', summary: '服务器连接失败', detail: String(e) };
  }
}

async function connectOpenClawServer() {
  if (!openClawServerProviders.value.length) {
    emit('notify', '请先在「模型与 API」中添加 HTTPS 的 openclaw/main 服务器配置');
    emit('gotoSettings', 'model');
    return;
  }
  await testOpenClawServer();
  if (probes.openclaw.state === 'ok' && props.room) {
    props.room.fileBackend = 'openclaw';
    emit('persist');
    emit('notify', '已连接并将 OpenClaw（服务器）设为当前会话文件助手');
  }
}

async function testHermesServer() {
  probes.hermes = { state: 'testing', summary: '测试中…' };
  const t0 = performance.now();
  try {
    const cfg = await serviceConfig();
    if (!cfg || cfg.tier !== 3 || !cfg.server) {
      probes.hermes = {
        state: 'warn',
        summary: '未配置 Pro 中转服务器',
        detail: 'Hermes（服务器）经中转服务器跨网络转发，请在「设备与数据」选择 Pro 档并填写服务器地址。同 Wi-Fi 下可直接使用下方「Wi-Fi 版 Hermes」。',
      };
      return;
    }
    const res = await remoteRpc<{ schema?: string; worker?: { connected?: boolean; ready?: boolean } }>(
      'workshop',
      { action: 'hermes-list', thread: 'desktop:probe' },
      cfg.server
    );
    const ms = Math.round(performance.now() - t0);
    if (res?.schema !== 'kivotos-hermes-mobile-v1') {
      probes.hermes = { state: 'err', summary: '服务端版本不匹配', detail: '请升级中转服务端。', latencyMs: ms };
    } else if (res.worker?.connected && res.worker?.ready) {
      probes.hermes = { state: 'ok', summary: '服务器已连通', detail: 'Hermes 服务端与工作节点在线就绪。', latencyMs: ms };
    } else if (res.worker?.connected) {
      probes.hermes = { state: 'warn', summary: '网关启动中', detail: '工作节点已连上服务器，但 Hermes 网关尚未就绪。', latencyMs: ms };
    } else {
      probes.hermes = { state: 'err', summary: '工作节点离线', detail: '中转服务器在线，但没有主电脑连入 Hermes 服务。', latencyMs: ms };
    }
  } catch (e) {
    probes.hermes = { state: 'err', summary: '服务器连接失败', detail: String(e) };
  }
}

async function connectHermesServer() {
  const cfg = await serviceConfig();
  if (!cfg || cfg.tier !== 3 || !cfg.server) {
    emit('notify', '请先在「设备与数据」配置 Pro 中转服务器');
    emit('gotoSettings', 'data');
    return;
  }
  probes.hermes = { state: 'testing', summary: '请求连接服务器…' };
  try {
    await testHermesServer();
    if (probes.hermes.state === 'ok') {
      if (props.room) {
        props.room.fileBackend = 'hermes';
        emit('persist');
      }
      emit('notify', 'Hermes（服务器）连接成功');
    } else {
      const pair = await remoteRpc<{ code?: string }>('workshop', { action: 'hermes-pair', thread: 'desktop:probe' }, cfg.server).catch(() => null);
      if (pair?.code) {
        probes.hermes = {
          state: 'warn',
          summary: '已生成配对码',
          detail: `在运行 Hermes 的电脑输入配对码：${pair.code}，完成后重新点「测试连接」。`,
        };
      }
    }
  } catch (e) {
    probes.hermes = { state: 'err', summary: '请求连接失败', detail: String(e) };
  }
}

async function loadWifiAdapter(kind: AdapterKind, silent = false) {
  wifiKind.value = kind;
  if (!silent) {
    wifiBusy.value = true;
    wifiNote.value = '';
    wifiToken.value = '';
    wifiModels.value = [];
  }
  try {
    const st = await invoke<AdapterState>('assistant_adapter', { kind, action: 'status' });
    adapterState.value = st;
    wifiHost.value = st.host || '127.0.0.1';
    wifiPort.value = st.port || (kind === 'hermes' ? 8642 : 18789);
    wifiModel.value = st.model || '';
    wifiModels.value = st.model ? [st.model] : [];
  } catch (e) {
    if (!silent) wifiNote.value = String(e);
  } finally {
    if (!silent) wifiBusy.value = false;
  }
}

async function testWifiAdvanced(targetKind: AdapterKind = wifiKind.value) {
  const key = targetKind === 'openclaw' ? 'wifi-openclaw' : 'wifi-hermes';
  probes[key] = { state: 'testing', summary: '测试中…' };
  const isCurrent = targetKind === wifiKind.value;
  if (isCurrent) {
    wifiBusy.value = true;
    wifiNote.value = '';
  }
  try {
    const args: Record<string, unknown> = { kind: targetKind, action: 'detect' };
    if (isCurrent) {
      args.host = wifiHost.value.trim() || '127.0.0.1';
      args.port = wifiPort.value || null;
      if (wifiToken.value) args.token = wifiToken.value;
    }
    const r = await invoke<AdapterState>('assistant_adapter', args);
    if (isCurrent) {
      adapterState.value = r;
      wifiHost.value = r.host || '127.0.0.1';
      wifiPort.value = r.port;
      if (r.models?.length) {
        wifiModels.value = r.models;
        wifiModel.value = r.models.includes(wifiModel.value) ? wifiModel.value : r.models.includes(r.model) ? r.model : r.models[0]!;
      }
      wifiNote.value = r.issue ? `检测未通过：${r.issue}` : `连接成功（${r.latencyMs ?? 0} ms），发现 ${r.models?.length ?? 0} 个可用模型。`;
    }
    if (r.issue) {
      probes[key] = { state: 'err', summary: '未连通', detail: r.issue, latencyMs: r.latencyMs };
    } else {
      probes[key] = {
        state: r.enabled ? 'ok' : 'warn',
        summary: r.enabled ? '已连接启用' : '网关可达（待启用）',
        detail: `${r.host || '127.0.0.1'}:${r.port} · ${r.models?.length ?? 0} 个模型`,
        latencyMs: r.latencyMs,
      };
    }
  } catch (e) {
    probes[key] = { state: 'err', summary: '检测失败', detail: String(e) };
    if (isCurrent) wifiNote.value = String(e);
  } finally {
    if (isCurrent) wifiBusy.value = false;
  }
}

async function connectWifiAdvanced(targetKind: AdapterKind = wifiKind.value) {
  const key = targetKind === 'openclaw' ? 'wifi-openclaw' : 'wifi-hermes';
  probes[key] = { state: 'testing', summary: '请求连接中…' };
  const isCurrent = targetKind === wifiKind.value;
  if (isCurrent) {
    wifiBusy.value = true;
    wifiNote.value = '';
  }
  try {
    const args: Record<string, unknown> = { kind: targetKind, action: 'connect' };
    if (isCurrent) {
      args.host = wifiHost.value.trim() || '127.0.0.1';
      args.port = wifiPort.value || null;
      if (wifiToken.value) args.token = wifiToken.value;
      if (wifiModel.value) args.model = wifiModel.value;
    }
    const r = await invoke<AdapterState>('assistant_adapter', args);
    if (isCurrent) {
      adapterState.value = r;
      wifiHost.value = r.host || '127.0.0.1';
      wifiPort.value = r.port;
      wifiToken.value = '';
      if (r.models?.length) wifiModels.value = r.models;
      wifiModel.value = r.model || r.models?.[0] || '';
      wifiNote.value = `已连接并启用 Wi-Fi 版 ${targetKind === 'hermes' ? 'Hermes' : 'OpenClaw'}（${r.latencyMs ?? 0} ms），同一 Wi-Fi 下电脑和已配对手机均可免服务器直连使用。`;
    }
    probes[key] = {
      state: 'ok',
      summary: '已连接启用',
      detail: `${r.host || '127.0.0.1'}:${r.port} · 模型 ${r.model}`,
      latencyMs: r.latencyMs,
    };
    emit('notify', `Wi-Fi 版 ${targetKind === 'hermes' ? 'Hermes' : 'OpenClaw'} 已连接`);
  } catch (e) {
    probes[key] = { state: 'err', summary: '连接失败', detail: String(e) };
    if (isCurrent) wifiNote.value = String(e);
  } finally {
    if (isCurrent) wifiBusy.value = false;
  }
}

async function disableWifiAdvanced() {
  wifiBusy.value = true;
  wifiNote.value = '';
  try {
    const r = await invoke<AdapterState>('assistant_adapter', { kind: wifiKind.value, action: 'disable' });
    adapterState.value = r;
    const key = wifiKind.value === 'openclaw' ? 'wifi-openclaw' : 'wifi-hermes';
    probes[key] = { state: 'idle', summary: '已关闭' };
    wifiNote.value = '已关闭当前 Wi-Fi 版助手连接。';
  } catch (e) {
    wifiNote.value = String(e);
  } finally {
    wifiBusy.value = false;
  }
}

function applyWifiBackendToRoom(asDefault = false) {
  const val: FileBackend = wifiKind.value === 'openclaw' ? 'wifi-openclaw' : 'wifi-hermes';
  if (asDefault) {
    props.workspace.defaultFileBackend = val;
    emit('persist');
    emit('notify', `已将 Wi-Fi 版 ${wifiKind.value === 'hermes' ? 'Hermes' : 'OpenClaw'} 设为全局默认文件助手`);
  } else if (props.room) {
    props.room.fileBackend = val;
    props.room.fileAssistantEnabled = true;
    emit('persist');
    emit('notify', `已为「${props.room.name}」启用 Wi-Fi 版 ${wifiKind.value === 'hermes' ? 'Hermes' : 'OpenClaw'}`);
  }
}

async function testAllBackends() {
  if (testingAll.value) return;
  testingAll.value = true;
  try {
    await Promise.all([
      testWifiAssistant(),
      testOpenClawServer(),
      testHermesServer(),
      testWifiAdvanced('openclaw'),
      testWifiAdvanced('hermes'),
    ]);
  } finally {
    testingAll.value = false;
  }
}

async function copyDocUrl(installation = false) {
  const url = installation
    ? wifiKind.value === 'hermes'
      ? 'https://hermes-agent.nousresearch.com/docs/getting-started/installation'
      : 'https://docs.openclaw.ai/platforms/windows'
    : wifiKind.value === 'hermes'
      ? 'https://hermes-agent.nousresearch.com/docs/user-guide/features/api-server'
      : 'https://docs.openclaw.ai/gateway/openai-http-api';
  try {
    await navigator.clipboard.writeText(url);
    wifiNote.value = '已复制官方教程链接';
  } catch {
    wifiNote.value = url;
  }
}

watch(wifiKind, (k) => void loadWifiAdapter(k));
onMounted(() => {
  void serviceConfig();
  void loadWifiAdapter(wifiKind.value);
  void invoke<string[]>('sync_addresses').then((list) => {
    if (Array.isArray(list)) lanAddresses.value = list;
  }).catch(() => {});
});
</script>

<template>
  <div class="assistant-center">
    <section class="content-card">
      <div class="section-heading">
        <div>
          <h3>助手与后端中心</h3>
          <p class="hint">集中管理本会话后端、Wi-Fi 助手、服务器转发版 OpenClaw / Hermes 与同 Wi-Fi 直连高级模式。</p>
        </div>
        <button type="button" class="button primary" :disabled="testingAll" @click="testAllBackends">
          {{ testingAll ? '正在检测全部…' : '一键检测全部助手' }}
        </button>
      </div>
      <div class="probe-overview">
        <span :class="['probe-chip', statusClass(probes.wifi.state)]">Wi-Fi 文件助手 · {{ probes.wifi.summary }}</span>
        <span :class="['probe-chip', statusClass(probes.openclaw.state)]">OpenClaw（服务器）· {{ probes.openclaw.summary }}</span>
        <span :class="['probe-chip', statusClass(probes.hermes.state)]">Hermes（服务器）· {{ probes.hermes.summary }}</span>
        <span :class="['probe-chip', statusClass(probes['wifi-openclaw'].state)]">Wi-Fi 版 OpenClaw · {{ probes['wifi-openclaw'].summary }}</span>
        <span :class="['probe-chip', statusClass(probes['wifi-hermes'].state)]">Wi-Fi 版 Hermes · {{ probes['wifi-hermes'].summary }}</span>
      </div>
      <label class="toggle-line fallback-toggle">
        <input
          type="checkbox"
          :checked="workspace.assistantAutoFallback === true"
          @change="workspace.assistantAutoFallback = ($event.target as HTMLInputElement).checked; emit('persist')"
        />
        所选助手离线或离开 Wi-Fi 时，自动平滑回落到普通聊天模型（防中断）
      </label>
    </section>

    <section class="content-card">
      <div class="section-heading">
        <h3>会话与默认后端选择</h3>
        <span v-if="room" class="status-pill">{{ room.name }}</span>
      </div>
      <div class="form-grid">
        <ActorPicker v-if="room" label="当前配置的会话" :people="rooms" :value="room.id" @pick="r => emit('pickRoom', r.id)" />
        <label>
          全局默认文件助手后端
          <select
            :value="workspace.defaultFileBackend ?? 'wifi'"
            @change="workspace.defaultFileBackend = ($event.target as HTMLSelectElement).value as FileBackend; emit('persist')"
          >
            <option value="wifi">Wi-Fi 文件助手（局域网直连）</option>
            <option value="wifi-openclaw">Wi-Fi 版 OpenClaw（高级·同 Wi-Fi 免服务器）</option>
            <option value="wifi-hermes">Wi-Fi 版 Hermes（高级·同 Wi-Fi 免服务器）</option>
            <option :disabled="activeTier < 3" value="openclaw">OpenClaw（服务器转发 · Pro）</option>
            <option :disabled="activeTier < 3" value="hermes">Hermes（服务器转发 · Pro）</option>
          </select>
        </label>
      </div>
      <template v-if="room">
        <div class="toggle-group">
          <label class="toggle-line">
            <input type="checkbox" :checked="assistantEnabled(room)" @change="emit('setTaskRecognition', ($event.target as HTMLInputElement).checked)" />
            启用本会话的文件助手
          </label>
          <label v-if="assistantEnabled(room)" class="toggle-line">
            <input type="checkbox" :checked="room.desktopTaskRecognition === true" @change="room.desktopTaskRecognition = ($event.target as HTMLInputElement).checked; emit('persist')" />
            快速识别文字制作任务（各档位均可使用已配置模型）
          </label>
        </div>
        <div class="form-grid">
          <label>
            本会话聊天后端
            <select v-model="currentChatBackend">
              <option value="api">普通聊天模型（直接 API）</option>
              <option value="wifi-openclaw">Wi-Fi 版 OpenClaw（高级·同 Wi-Fi 免服务器）</option>
              <option value="wifi-hermes">Wi-Fi 版 Hermes（高级·同 Wi-Fi 免服务器）</option>
              <option :disabled="activeTier < 3" value="openclaw">OpenClaw（服务器转发 · Pro）</option>
              <option :disabled="activeTier < 3" value="hermes">Hermes（服务器转发 · Pro）</option>
            </select>
          </label>
          <label v-if="assistantEnabled(room)">
            本会话文件助手后端
            <select
              :value="room.fileBackend ?? ''"
              @change="room.fileBackend = (($event.target as HTMLSelectElement).value || null) as FileBackend | null; emit('persist')"
            >
              <option value="">跟随全局默认</option>
              <option value="wifi">Wi-Fi 文件助手（局域网直连）</option>
              <option value="wifi-openclaw">Wi-Fi 版 OpenClaw（高级·同 Wi-Fi 免服务器）</option>
              <option value="wifi-hermes">Wi-Fi 版 Hermes（高级·同 Wi-Fi 免服务器）</option>
              <option :disabled="activeTier < 3" value="openclaw">OpenClaw（服务器转发 · Pro）</option>
              <option :disabled="activeTier < 3" value="hermes">Hermes（服务器转发 · Pro）</option>
            </select>
          </label>
        </div>
      </template>
    </section>

    <section class="content-card">
      <div class="section-heading">
        <h3>三种文件助手连接管理</h3>
        <small class="hint">可分别测试连通性或一键请求连接</small>
      </div>
      <div class="backend-grid">
        <article class="backend-tile">
          <div class="tile-top">
            <strong>Wi-Fi 文件助手</strong>
            <span :class="['probe-chip', statusClass(probes.wifi.state)]">{{ probes.wifi.summary }}<template v-if="probes.wifi.latencyMs !== undefined"> · {{ probes.wifi.latencyMs }}ms</template></span>
          </div>
          <p class="hint">同一 Wi-Fi 局域网直连，电脑本地生成文档并与配对手机共享文件，无需服务器。</p>
          <p v-if="probes.wifi.detail" class="probe-detail">{{ probes.wifi.detail }}</p>
          <div class="action-row">
            <button type="button" class="button" :disabled="probes.wifi.state === 'testing'" @click="testWifiAssistant">测试连接</button>
            <button type="button" class="button primary" :disabled="probes.wifi.state === 'testing'" @click="connectWifiAssistant">请求连接</button>
          </div>
        </article>

        <article class="backend-tile">
          <div class="tile-top">
            <strong>OpenClaw（服务器）</strong>
            <span :class="['probe-chip', statusClass(probes.openclaw.state)]">{{ probes.openclaw.summary }}<template v-if="probes.openclaw.latencyMs !== undefined"> · {{ probes.openclaw.latencyMs }}ms</template></span>
          </div>
          <p class="hint">经 HTTPS 服务器转发（Pro），出门在外跨网络也可远程调用 OpenClaw 网关。</p>
          <p v-if="probes.openclaw.detail" class="probe-detail">{{ probes.openclaw.detail }}</p>
          <div class="action-row">
            <button type="button" class="button" :disabled="probes.openclaw.state === 'testing'" @click="testOpenClawServer">测试连接</button>
            <button type="button" class="button primary" :disabled="probes.openclaw.state === 'testing'" @click="connectOpenClawServer">请求连接</button>
          </div>
        </article>

        <article class="backend-tile">
          <div class="tile-top">
            <strong>Hermes（服务器）</strong>
            <span :class="['probe-chip', statusClass(probes.hermes.state)]">{{ probes.hermes.summary }}<template v-if="probes.hermes.latencyMs !== undefined"> · {{ probes.hermes.latencyMs }}ms</template></span>
          </div>
          <p class="hint">经中转服务器转发（Pro），跨网络远程转交 Hermes Agent 执行任务与工具。</p>
          <p v-if="probes.hermes.detail" class="probe-detail">{{ probes.hermes.detail }}</p>
          <div class="action-row">
            <button type="button" class="button" :disabled="probes.hermes.state === 'testing'" @click="testHermesServer">测试连接</button>
            <button type="button" class="button primary" :disabled="probes.hermes.state === 'testing'" @click="connectHermesServer">请求连接</button>
          </div>
        </article>
      </div>
    </section>

    <section class="content-card advanced-wifi">
      <div class="section-heading">
        <div>
          <h3>高级 Wi-Fi 助手设置（免服务器局域网直连）</h3>
          <p class="hint">同一 Wi-Fi 下无需公网服务器转发，直接连接本机或局域网内的 OpenClaw / Hermes；已配对手机也可走加密局域网通道直接调用。</p>
        </div>
        <span v-if="adapterState" :class="['probe-chip', adapterState.enabled ? 'ok' : 'idle']">
          {{ adapterState.enabled ? '已启用' : '未启用' }}
        </span>
      </div>

      <nav class="theme-buttons" aria-label="高级 Wi-Fi 助手类型">
        <button type="button" :class="['button', { primary: wifiKind === 'openclaw' }]" :disabled="wifiBusy" @click="wifiKind = 'openclaw'">
          Wi-Fi 版 OpenClaw（直连）
        </button>
        <button type="button" :class="['button', { primary: wifiKind === 'hermes' }]" :disabled="wifiBusy" @click="wifiKind = 'hermes'">
          Wi-Fi 版 Hermes（直连）
        </button>
      </nav>

      <p v-if="adapterState" class="hint">
        {{ adapterState.installedHint ? '检测到本机安装痕迹' : '未检测到本机安装痕迹（也可填同 Wi-Fi 其他设备的局域网 IP）' }}
        <template v-if="lanAddresses.length"> · 本机局域网 IP：{{ lanAddresses.join(' / ') }}</template>
      </p>

      <div class="form-grid">
        <label>
          网关地址（本机或同 Wi-Fi 局域网 IP）
          <div class="inline-field">
            <input v-model="wifiHost" :disabled="wifiBusy" placeholder="127.0.0.1 或 192.168.x.x" />
            <button type="button" class="quiet" :disabled="wifiBusy" @click="wifiHost = '127.0.0.1'">填本机</button>
          </div>
        </label>
        <label>
          API 端口
          <input v-model.number="wifiPort" :disabled="wifiBusy" type="number" min="1" max="65535" />
        </label>
        <label>
          网关访问令牌（Token）
          <input
            v-model="wifiToken"
            :disabled="wifiBusy"
            type="password"
            autocomplete="off"
            :placeholder="adapterState?.hasToken ? '已保存，留空沿用当前令牌' : '输入网关访问令牌（若无鉴权可留空）'"
          />
        </label>
        <label v-if="wifiModels.length">
          网关模型
          <select v-model="wifiModel" :disabled="wifiBusy">
            <option v-for="m in wifiModels" :key="m" :value="m">{{ m }}</option>
          </select>
        </label>
      </div>

      <div class="action-row">
        <button type="button" class="button" :disabled="wifiBusy" @click="testWifiAdvanced()">测试连接</button>
        <button type="button" class="button primary" :disabled="wifiBusy" @click="connectWifiAdvanced()">请求连接并启用</button>
        <button v-if="adapterState?.enabled && room" type="button" class="button" :disabled="wifiBusy" @click="applyWifiBackendToRoom(false)">设为本会话后端</button>
        <button v-if="adapterState?.enabled" type="button" class="button" :disabled="wifiBusy" @click="applyWifiBackendToRoom(true)">设为全局默认</button>
        <button v-if="adapterState?.enabled" type="button" class="quiet danger" :disabled="wifiBusy" @click="disableWifiAdvanced">关闭连接</button>
      </div>

      <p v-if="wifiBusy || wifiNote" class="probe-detail" role="status">{{ wifiBusy ? '正在测试 / 连接网关…' : wifiNote }}</p>

      <details>
        <summary>同 Wi-Fi 直连配置说明（{{ wifiKind === 'hermes' ? 'Hermes' : 'OpenClaw' }}）</summary>
        <ol v-if="wifiKind === 'hermes'" class="guide-list">
          <li>安装并配置好 Hermes Agent（Windows 本机、WSL 或同 Wi-Fi 的局域网主机均可）。</li>
          <li>在 <code>.env</code> 中开启 <code>API_SERVER_ENABLED=true</code>、<code>API_SERVER_PORT=8642</code>（同机用 <code>127.0.0.1</code>，跨机填局域网 IP），运行 <code>hermes gateway run</code>。</li>
          <li>点击上方「测试连接」或「请求连接并启用」；手机端配对这台电脑后，在手机「工具 → 助手与后端中心」选择「Wi-Fi 版 Hermes」即可免服务器直连。</li>
        </ol>
        <ol v-else class="guide-list">
          <li>通过 OpenClaw Windows Hub 或命令行启动 OpenClaw 网关并配置好模型。</li>
          <li>开启 <code>gateway.http.endpoints.chatCompletions.enabled</code>，默认端口 <code>18789</code>。</li>
          <li>填入令牌后点击「测试连接」或「请求连接并启用」；已配对手机可在同一 Wi-Fi 下经加密局域网直连此电脑上的 OpenClaw。</li>
        </ol>
        <div class="action-row">
          <button type="button" class="quiet" @click="copyDocUrl(true)">复制官方安装文档</button>
          <button type="button" class="quiet" @click="copyDocUrl(false)">复制 API 配置文档</button>
        </div>
      </details>
    </section>
  </div>
</template>

<style scoped>
.assistant-center {
  display: grid;
  gap: 0;
}
.probe-overview {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 10px 0 12px;
}
.probe-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 560;
  border: 1px solid var(--line);
  background: var(--input);
  color: var(--muted);
}
.probe-chip.ok {
  background: color-mix(in srgb, #16a34a 14%, transparent);
  border-color: color-mix(in srgb, #16a34a 35%, transparent);
  color: #15803d;
}
.probe-chip.warn {
  background: color-mix(in srgb, #d97706 14%, transparent);
  border-color: color-mix(in srgb, #d97706 35%, transparent);
  color: #b45309;
}
.probe-chip.err {
  background: color-mix(in srgb, #dc2626 12%, transparent);
  border-color: color-mix(in srgb, #dc2626 35%, transparent);
  color: #b91c1c;
}
.fallback-toggle {
  margin-top: 6px;
}
.toggle-group {
  display: grid;
  gap: 8px;
  margin: 12px 0;
}
.backend-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(230px, 1fr));
  gap: 12px;
}
.backend-tile {
  display: flex;
  flex-direction: column;
  gap: 9px;
  padding: 14px 15px;
  border-radius: 13px;
  border: 1px solid var(--line);
  background: var(--input);
}
.tile-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
.probe-detail {
  margin: 0;
  font-size: 12.5px;
  color: var(--muted);
  overflow-wrap: anywhere;
  line-height: 1.5;
}
.advanced-wifi {
  display: grid;
  gap: 12px;
}
.inline-field {
  display: flex;
  gap: 6px;
  align-items: center;
}
.inline-field input {
  flex: 1;
  min-width: 0;
}
.guide-list {
  margin: 8px 0 10px 18px;
  font-size: 13px;
  color: var(--muted);
  display: grid;
  gap: 5px;
  line-height: 1.55;
}
.guide-list code {
  padding: 1px 5px;
  border-radius: 5px;
  background: var(--input);
  font-size: 12px;
}
</style>
