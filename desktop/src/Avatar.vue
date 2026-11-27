<script setup lang="ts">
import { avatarText, toneFor } from './model';
defineProps<{ name: string; src?: string; tone?: number; size?: 'small' | 'large' | 'profile' }>();
</script>

<template>
  <span :class="['avatar', 'tone-' + (tone ?? toneFor(name)), size && 'avatar-' + size]" aria-hidden="true">
    <img v-if="src" :src="src" alt="" /> <span v-else>{{ avatarText(name) }}</span>
  </span>
</template>
