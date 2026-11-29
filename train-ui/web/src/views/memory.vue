<template>
  <div class="page page-plain memory-page">
    <PageNav title="记忆" />

    <div class="memory-body">
      <div class="notice action">
        <AppIcon name="info" size="sm" />
        <span class="grow">开启后，AI 会从对话中整理你的偏好与近况，用于后续对话。你可以随时查看、清空或关闭。</span>
      </div>

      <section class="card section-gap">
        <div class="row switch-row">
          <div class="grow">
            <div class="switch-title">
              <span class="t-strong">记忆</span>
              <span v-if="!loading" class="chip switch-chip" :class="switchChipClass">{{ switchChipText }}</span>
            </div>
            <div class="caption">关闭后不再整理，也不再用于对话；已有内容会保留</div>
          </div>
          <button
            type="button"
            class="switch touch"
            role="switch"
            :aria-checked="enabled"
            :aria-busy="switchBusy || loading"
            :disabled="loading"
            aria-label="记忆"
            @click="toggle"
          ><i /></button>
        </div>
      </section>

      <!-- 加载中：两块骨架占位，避免先闪一下「暂无内容」 -->
      <template v-if="loading">
        <section v-for="n in 2" :key="n" class="card section-gap">
          <div class="card-head"><span class="skeleton skeleton-title" /></div>
          <div class="doc-skeleton"><span class="skeleton skeleton-line" /></div>
        </section>
      </template>
      <template v-else-if="loadFailed">
        <section class="card section-gap">
          <div class="empty">
            <span>记忆加载失败</span>
            <button type="button" class="btn neutral sm" @click="load">重新加载</button>
          </div>
        </section>
      </template>
      <template v-else>
        <section v-for="doc in docs" :key="doc.key" class="card section-gap">
          <div class="card-head">
            <h2>{{ doc.title }}</h2>
            <span class="caption">{{ doc.data.updatedAt ? '更新于 ' + doc.data.updatedAt : '暂无内容' }}</span>
          </div>
          <div v-if="doc.data.content" class="doc-body">{{ doc.data.content }}</div>
          <div v-else class="doc-empty">暂无内容</div>
          <div class="doc-actions">
            <button
              type="button"
              class="btn danger-plain sm"
              :disabled="!doc.data.content || clearing === doc.key"
              @click="clearDoc(doc.key)"
            >{{ clearing === doc.key ? '清空中…' : '清空' + doc.title }}</button>
          </div>
        </section>
      </template>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { showConfirmDialog } from 'vant'
import { showSuccessToast } from '../utils/toast'
import agentApi from '../utils/agentApi'
import PageNav from '../components/PageNav.vue'
import AppIcon from '../components/AppIcon.vue'

// 后端开关取值：1 开启、2 关闭
const STATUS_ON = 1
// 设置已在别处变更（服务端乐观锁拒绝）
const DATA_CONFLICT = 44000

const loading = ref(true)
const loadFailed = ref(false)
const enabled = ref(false)
const switchBusy = ref(false)
// 开关旁的状态：done 为稳定态（按 enabled 显示已开启/已关闭），saving 请求中，rolledBack 失败回滚后短暂显示
const switchState = ref('done')
const clearing = ref('')
const view = ref(null)

const docs = computed(() => view.value ? [
  { key: 'deep', title: '深记忆', other: '记忆笔记', data: view.value.deep },
  { key: 'note', title: '记忆笔记', other: '深记忆', data: view.value.note }
] : [])

const switchChipText = computed(() => ({
  done: enabled.value ? '已开启' : '已关闭',
  saving: enabled.value ? '开启中…' : '关闭中…',
  rolledBack: '已回滚'
}[switchState.value]))

const switchChipClass = computed(() => ({
  done: enabled.value ? 'success' : 'info',
  saving: 'info',
  rolledBack: 'danger'
}[switchState.value]))

/** 拉取记忆视图与开关；首次加载失败展示重试入口（失败提示由请求拦截器统一弹出） */
async function load() {
  loading.value = true
  loadFailed.value = false
  try {
    view.value = await agentApi.get('/ai/memories')
    enabled.value = view.value.setting?.enabled === STATUS_ON
  } catch {
    loadFailed.value = !view.value
  } finally {
    loading.value = false
  }
}

/**
 * 开关乐观更新：点击立即切到目标状态并锁定，不等接口；
 * 成功以服务端返回为准（与目标不一致则静默校正），失败 150ms 回滚。
 * 请求带读到的版本：设置已在别处变更时服务端拒绝，回滚并提示刷新。
 */
async function toggle() {
  if (switchBusy.value || !view.value?.setting) return
  const previous = enabled.value
  const target = !enabled.value
  enabled.value = target
  switchBusy.value = true
  switchState.value = 'saving'
  try {
    const setting = await agentApi.put('/ai/memories/setting', {
      enabled: target ? STATUS_ON : 2,
      version: view.value.setting.version
    })
    view.value.setting = setting
    enabled.value = setting.enabled === STATUS_ON
  } catch (e) {
    enabled.value = previous
    switchState.value = 'rolledBack'
    // 失败提示由请求拦截器统一弹出服务端文案，这里只负责回滚
    // 版本冲突（设置已在别处变更）：回滚后重新拉取，让用户看到最新状态
    if (e?.code === DATA_CONFLICT) {
      await load()
      enabled.value = view.value.setting?.enabled === STATUS_ON
    }
    // 回滚提示停留一会儿后回到稳定态，避免「已回滚」长期挂在行内
    setTimeout(() => { if (switchState.value === 'rolledBack') switchState.value = 'done' }, 2000)
  } finally {
    if (switchState.value === 'saving') switchState.value = 'done'
    switchBusy.value = false
  }
}

async function clearDoc(key) {
  const doc = docs.value.find(d => d.key === key)
  try {
    await showConfirmDialog({
      title: `清空${doc.title}`,
      message: `仅清空${doc.title}，${doc.other}不受影响；清空后无法恢复。`,
      confirmButtonText: `清空${doc.title}`,
      confirmButtonColor: '#d92d20'
    })
  } catch { return }
  clearing.value = key
  try {
    await agentApi.delete(`/ai/memories/${key}`)
    showSuccessToast(`已清空${doc.title}`)
    // 重新拉取：清空会把整理位置前移并递增纪元，以服务端状态为准
    await load()
  } catch {
    // 失败提示由请求拦截器统一弹出
  } finally {
    clearing.value = ''
  }
}

onMounted(load)
</script>

<style scoped>
.memory-page {
  padding-bottom: calc(24px + env(safe-area-inset-bottom));
}

.memory-body {
  padding: 12px var(--page-pad) 0;
}

.switch-row {
  padding: 12px 16px;
}

/* 标题与状态同行；chip 定高，请求中切换文案不改变行高 */
.switch-title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 22px;
}

.switch-chip {
  flex-shrink: 0;
}

.doc-body {
  margin: 0 16px;
  padding: 12px;
  border-radius: var(--r-control);
  background: var(--bg-subtle);
  color: var(--text-1);
  font: 400 13px/21px var(--font-sans);
  white-space: pre-wrap;
  word-break: break-word;
}

.doc-empty {
  margin: 0 16px;
  padding: 24px 12px;
  border: 1px dashed var(--border);
  border-radius: var(--r-control);
  color: var(--text-3);
  font-size: 13px;
  line-height: 20px;
  text-align: center;
}

/* 加载骨架：标题短条 + 正文长条，占位高度与真实内容接近 */
.skeleton-title {
  display: block;
  width: 64px;
  height: 22px;
}

.doc-skeleton {
  padding: 0 16px 16px;
}

.skeleton-line {
  display: block;
  width: 100%;
  height: 96px;
  border-radius: var(--r-control);
}

.doc-actions {
  display: flex;
  justify-content: flex-end;
  padding: 10px 16px 14px;
}
</style>
