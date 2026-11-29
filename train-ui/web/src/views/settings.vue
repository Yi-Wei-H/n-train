<template>
  <div class="page page-plain settings-page">
    <PageNav title="设置" />

    <div class="card-list">
      <section class="card">
        <button type="button" class="menu-row" @click="$router.push('/memory')">
          <span class="menu-icon"><AppIcon name="memory" size="lg" /></span>
          <span class="grow">
            <span class="menu-text">记忆</span>
            <span v-if="memoryEnabled !== null" class="caption menu-sub">{{ memoryEnabled ? '已开启' : '已关闭' }}</span>
          </span>
          <AppIcon name="chevron-right" class="muted" />
        </button>
      </section>

      <section class="card">
        <div class="card-head">
          <h2>外观</h2>
          <span class="caption">浅色 / 深色 / 跟随系统</span>
        </div>
        <div class="appearance-body">
          <ThemeToggle block />
        </div>
      </section>
    </div>

    <div class="logout-wrap">
      <button type="button" class="btn danger-plain touch block" @click="logout">退出登录</button>
    </div>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { showConfirmDialog } from 'vant'
import { useRouter } from 'vue-router'
import { showSuccessToast } from '../utils/toast'
import agentApi from '../utils/agentApi'
import { useUserStore } from '../stores/user'
import PageNav from '../components/PageNav.vue'
import AppIcon from '../components/AppIcon.vue'
import ThemeToggle from '../components/ThemeToggle.vue'

const router = useRouter()
const user = useUserStore()
// null 表示还没取到：副文案留空，不误显示成「已关闭」
const memoryEnabled = ref(null)

/** 记忆开关只是入口的副文案，取不到就留空；静默请求，失败不弹提示打断用户 */
onMounted(async () => {
  try {
    const view = await agentApi.get('/ai/memories', { silent: true })
    memoryEnabled.value = view.setting?.enabled === 1
  } catch {
    memoryEnabled.value = null
  }
})

async function logout() {
  try {
    await showConfirmDialog({ title: '退出登录' })
  } catch { return }
  user.logout()
  showSuccessToast('已退出')
  router.push('/login')
}
</script>

<style scoped>
.settings-page {
  padding-bottom: calc(24px + env(safe-area-inset-bottom));
}

.menu-row {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  min-height: 52px;
  padding: 10px 16px;
  border: 0;
  border-radius: inherit;
  background: transparent;
  color: var(--text-1);
  font: 400 15px/24px var(--font-sans);
  text-align: left;
  cursor: pointer;
}

.menu-row:active {
  background: var(--bg-subtle);
}

.menu-icon {
  width: 32px;
  height: 32px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--bg-subtle);
  color: var(--text-2);
}

.menu-text {
  display: block;
}

.menu-sub {
  display: block;
}

.appearance-body {
  padding: 0 16px 16px;
}

.appearance-body :deep(.theme-toggle.block button) {
  height: 40px;
}

.logout-wrap {
  margin: 24px 16px 0;
}
</style>
