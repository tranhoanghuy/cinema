<template>
  <Teleport to="body">
    <div class="fixed bottom-4 right-4 z-[100] flex flex-col gap-2 pointer-events-none">
      <TransitionGroup name="toast">
        <div
          v-for="t in toasts"
          :key="t.id"
          :class="['pointer-events-none flex items-center gap-3 px-4 py-3 rounded-lg shadow-2xl text-sm font-medium min-w-[240px] max-w-sm', toastClass(t.type)]"
        >
          <span class="shrink-0 text-base">{{ toastIcon(t.type) }}</span>
          <span class="flex-1 leading-snug">{{ t.message }}</span>
        </div>
      </TransitionGroup>
    </div>
  </Teleport>
</template>

<script setup lang="ts">
import { useToast } from '@/composables/useToast'

const { toasts } = useToast()

function toastClass(type: string): string {
  const map: Record<string, string> = {
    success: 'bg-green-900/90 border border-green-700 text-green-100',
    error:   'bg-red-900/90 border border-red-700 text-red-100',
    info:    'bg-surface-card border border-surface-border text-white'
  }
  return map[type] ?? map.info
}

function toastIcon(type: string): string {
  return ({ success: '✓', error: '✕', info: 'ℹ' } as Record<string, string>)[type] ?? 'ℹ'
}
</script>

<style scoped>
.toast-enter-active,
.toast-leave-active { transition: all 0.3s cubic-bezier(0.4, 0, 0.2, 1); }
.toast-enter-from,
.toast-leave-to     { opacity: 0; transform: translateX(100%); }
.toast-move         { transition: transform 0.3s ease; }
</style>