<template>
  <el-tooltip placement="bottom-end" effect="light" :show-after="0" popper-class="page-note-popper">
    <template #content>
      <div class="page-note"><slot /></div>
    </template>
    <button type="button" class="page-note-btn" aria-label="注意事项">
      <svg class="page-note-icon" viewBox="0 0 24 24" aria-hidden="true">
        <circle cx="12" cy="12" r="10" />
        <path d="M12 16v-4M12 8h.01" />
      </svg>
    </button>
  </el-tooltip>
</template>

<style scoped>
.page-note-btn {
  width: 20px;
  height: 20px;
  display: grid;
  place-items: center;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: var(--text-3);
  cursor: pointer;
  transition: background-color var(--dur), color var(--dur);
}

.page-note-icon {
  width: 14px;
  height: 14px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.75;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.page-note-btn:hover {
  background: var(--bg-subtle);
  color: var(--text-1);
}
</style>
