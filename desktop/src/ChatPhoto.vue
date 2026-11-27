<script setup lang="ts">
import { ref, watch, onUnmounted } from 'vue';
import { photoData } from './chatImages';

const props = defineProps<{
  id: string;
  small?: boolean;
  sticker?: boolean;
  zoomable?: boolean;
  collectible?: boolean;
  label?: string;
}>();
const emit = defineEmits<{ collect: [id: string] }>();

const url = ref('');
const loading = ref(true);
const loaded = ref(false);
const previewOpen = ref(false);

watch(
  () => props.id,
  async (id, _, cleanup) => {
    let current = true;
    cleanup(() => {
      current = false;
    });
    url.value = '';
    loading.value = true;
    loaded.value = false;
    const result = await photoData(id).catch(() => '');
    if (current) {
      url.value = result;
      loading.value = false;
    }
  },
  { immediate: true }
);

function onKey(e: KeyboardEvent) {
  if (e.key === 'Escape') previewOpen.value = false;
}
watch(previewOpen, (open) => {
  if (open) document.addEventListener('keydown', onKey);
  else document.removeEventListener('keydown', onKey);
});
onUnmounted(() => document.removeEventListener('keydown', onKey));

function openPreview() {
  if (props.zoomable && url.value) previewOpen.value = true;
}

function downloadImage() {
  if (!url.value) return;
  const ext = url.value.startsWith('data:image/webp') ? 'webp' : url.value.startsWith('data:image/png') ? 'png' : 'jpg';
  const a = document.createElement('a');
  a.href = url.value;
  a.download = `${(props.label || 'kivotos-image').replace(/[\\/:*?"<>|]/g, '_')}.${ext}`;
  a.click();
}
</script>

<template>
  <span v-if="loading" :class="['photo-skeleton', { small, sticker }]" aria-hidden="true" />
  <img
    v-else-if="url"
    :src="url"
    :class="['chat-photo', { small, sticker, zoomable, ready: loaded }]"
    :alt="label || (sticker ? '表情包' : '聊天图片')"
    :title="zoomable ? (label ? `${label} · 点击查看大图` : '点击查看大图') : (label || undefined)"
    loading="lazy"
    @load="loaded = true"
    @click="openPreview"
  />
  <span v-else class="hint photo-missing">{{ sticker ? '[表情]' : '本机暂无图片' }}</span>

  <Teleport to="body">
    <div v-if="previewOpen && url" class="photo-lightbox" role="dialog" aria-modal="true" aria-label="图片预览" @click.self="previewOpen = false">
      <div class="lightbox-card">
        <img :src="url" :alt="label || '图片预览'" class="lightbox-img" />
        <div class="lightbox-bar">
          <span v-if="label" class="lightbox-label">{{ label }}</span>
          <div class="lightbox-actions">
            <button v-if="collectible" type="button" class="button" @click="emit('collect', id); previewOpen = false">收藏到表情库</button>
            <button type="button" class="button" @click="downloadImage">保存原图</button>
            <button type="button" class="button primary" @click="previewOpen = false">关闭</button>
          </div>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
.chat-photo {
  display: block;
  max-width: min(260px, 100%);
  max-height: 240px;
  object-fit: contain;
  border-radius: 12px;
  opacity: 0;
  transition: opacity 180ms ease-out, transform 160ms ease;
}
.chat-photo.ready {
  opacity: 1;
}
.chat-photo.zoomable {
  cursor: zoom-in;
}
.chat-photo.sticker {
  max-width: 144px;
  max-height: 144px;
  border-radius: 16px;
  background: transparent;
  filter: drop-shadow(0 3px 10px rgba(22, 39, 66, 0.1));
}
.chat-photo.sticker.zoomable:hover {
  transform: scale(1.035);
}
.chat-photo.small {
  display: inline-block;
  vertical-align: middle;
  width: 44px;
  height: 44px;
  border-radius: 9px;
}
.photo-skeleton {
  display: inline-block;
  width: 136px;
  height: 136px;
  border-radius: 14px;
  background: linear-gradient(110deg, var(--input, #edf2f8) 25%, var(--surface, #fff) 50%, var(--input, #edf2f8) 75%);
  background-size: 200% 100%;
  animation: photo-shimmer 1.1s linear infinite;
}
.photo-skeleton.small {
  width: 44px;
  height: 44px;
  border-radius: 9px;
}
.photo-skeleton.sticker {
  width: 120px;
  height: 120px;
  border-radius: 16px;
}
@keyframes photo-shimmer {
  from { background-position: 200% 0; }
  to { background-position: -200% 0; }
}
.photo-missing {
  display: inline-block;
  padding: 4px 8px;
}
.photo-lightbox {
  position: fixed;
  inset: 0;
  z-index: 9999;
  display: grid;
  place-items: center;
  padding: 24px;
  background: rgba(15, 23, 42, 0.72);
  backdrop-filter: blur(8px);
}
.lightbox-card {
  display: grid;
  gap: 14px;
  max-width: min(90vw, 760px);
  max-height: 90vh;
  padding: 18px;
  border-radius: 18px;
  background: var(--surface, #fff);
  border: 1px solid var(--line, #dbe2ec);
  box-shadow: 0 24px 64px rgba(15, 23, 42, 0.35);
}
.lightbox-img {
  max-width: min(84vw, 720px);
  max-height: 70vh;
  object-fit: contain;
  border-radius: 12px;
  margin: 0 auto;
}
.lightbox-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.lightbox-label {
  font-size: 13px;
  color: var(--muted, #5c6a82);
}
.lightbox-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-left: auto;
}
</style>
