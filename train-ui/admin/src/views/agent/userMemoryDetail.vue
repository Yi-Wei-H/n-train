<template>
  <div class="page">
    <div class="page-back">
      <el-button link @click="back">
        <el-icon><ArrowLeft /></el-icon>返回用户记忆列表
      </el-button>
    </div>

    <el-card class="search-card" shadow="never">
      <el-form inline>
        <el-form-item label="用户">
          <code class="mono">{{ userId || '—' }}</code>
        </el-form-item>
        <el-form-item>
          <el-button :loading="loading" @click="load">刷新</el-button>
        </el-form-item>
        <span class="search-note">
          <PageNote>
            <p>记忆按账户存储：深记忆（人物画像与已确定的事）、记忆笔记（近期可能需要的事与待验证的事）。</p>
            <p>管理员只能查看和清空，不能修改内容。</p>
          </PageNote>
        </span>
      </el-form>
    </el-card>

    <el-card v-loading="loading" class="table-card" shadow="never">
      <el-empty v-if="!view && !loading" :image-size="72" description="缺少用户 ID，请从用户记忆列表进入" />
      <template v-else>
        <div class="memory-user">
          <div class="memory-user-main">
            <span class="cell-label">用户</span>
            <code class="mono">{{ view.userId }}</code>
            <span>{{ view.nickname }}</span>
            <code class="mono muted">{{ view.phone }}</code>
          </div>
          <el-tag :type="view.enabled ? 'success' : 'info'" effect="plain">
            记忆{{ view.enabled ? '已开启' : '已关闭' }}
          </el-tag>
        </div>

        <div class="memory-grid">
          <section v-for="doc in docs" :key="doc.key" class="memory-doc">
            <div class="memory-doc-head">
              <div class="memory-doc-title">
                <h3>{{ doc.title }}</h3>
                <el-tag :type="doc.data.content ? 'success' : 'info'" size="small" effect="plain">
                  {{ doc.data.content ? '有内容' : '空' }}
                </el-tag>
              </div>
              <el-popconfirm
                :title="`确认清空该用户的${doc.title}？`"
                :confirm-button-text="'清空' + doc.title"
                confirm-button-type="danger"
                width="280"
                @confirm="clearDoc(doc.key)"
              >
                <template #reference>
                  <el-button
                    v-perm="'a:user-memory:clear'"
                    type="danger"
                    plain
                    size="small"
                    :disabled="!doc.data.content"
                  >清空</el-button>
                </template>
                <template #content>
                  <div class="popconfirm-body">
                    仅清空{{ doc.title }}，{{ doc.other }}不受影响；清空后无法恢复。
                  </div>
                </template>
              </el-popconfirm>
            </div>
            <div class="memory-doc-meta">
              <span>更新时间 <code class="mono">{{ doc.data.updatedAt || '—' }}</code></span>
              <span v-if="doc.key === 'deep'">上次整理 <code class="mono">{{ doc.data.lastDreamAt || '—' }}</code></span>
              <span>{{ doc.data.content ? `${doc.data.content.length} 字` : '—' }}</span>
            </div>
            <div v-if="doc.data.content" class="expand-box memory-doc-body">{{ doc.data.content }}</div>
            <div v-else class="memory-doc-empty">暂无内容</div>
          </section>
        </div>
      </template>
    </el-card>
  </div>
</template>

<script setup>
// 管理员只读查看 + 分别清空，无编辑入口；手机号返回明文、展示前掩码
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import request from '../../utils/request'
import { maskPhone } from '../../utils/mask'
import PageNote from '../../components/PageNote.vue'

const route = useRoute()
const router = useRouter()
const loading = ref(false)
const view = ref(null)
const userId = String(route.query.userId || '')

const docs = computed(() => view.value ? [
  { key: 'deep', title: '深记忆', other: '记忆笔记', data: view.value.deep },
  { key: 'note', title: '记忆笔记', other: '深记忆', data: view.value.note }
] : [])

async function load() {
  if (!/^\d+$/.test(userId)) {
    view.value = null
    return
  }
  loading.value = true
  try {
    const data = await request.get(`/agent/user-memory/${userId}`)
    view.value = { ...data, nickname: data.nickname || '—', phone: data.phone ? maskPhone(data.phone) : '—' }
  } finally {
    loading.value = false
  }
}

async function clearDoc(key) {
  await request.delete(`/agent/user-memory/${view.value.userId}/${key}`)
  ElMessage.success(key === 'deep' ? '已清空深记忆' : '已清空记忆笔记')
  await load()
}

function back() {
  router.push('/agent/user-memory')
}

onMounted(load)
</script>

<style scoped>
.memory-user {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 16px;
  border-bottom: 1px solid var(--border);
  font-size: 13px;
  line-height: 20px;
}

.memory-user-main {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.cell-label {
  color: var(--text-3);
}

.mono.muted {
  color: var(--text-3);
}

.memory-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  padding: 12px 16px 16px;
}

.memory-doc {
  min-width: 0;
  padding: 12px;
  border: 1px solid var(--border);
  border-radius: var(--r-panel);
  background: var(--bg-card);
}

.memory-doc-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.memory-doc-title {
  display: flex;
  align-items: center;
  gap: 8px;
}

.memory-doc-title h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  line-height: 22px;
  color: var(--text-1);
}

.memory-doc-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 16px;
  margin: 6px 0 10px;
  color: var(--text-3);
  font-size: 12px;
  line-height: 18px;
}

.memory-doc-body {
  max-height: 420px;
  overflow: auto;
  font-size: 13px;
  line-height: 21px;
}

.memory-doc-empty {
  padding: 20px 0;
  border: 1px dashed var(--border);
  border-radius: var(--r-control);
  color: var(--text-3);
  font-size: 13px;
  text-align: center;
}

.popconfirm-body {
  max-width: 240px;
  line-height: 20px;
}

@media (max-width: 1200px) {
  .memory-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
