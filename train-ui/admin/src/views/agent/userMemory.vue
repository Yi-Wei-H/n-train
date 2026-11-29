<template>
  <div class="page">
    <el-card class="search-card" shadow="never">
      <el-form inline @submit.prevent="search">
        <el-form-item label="昵称">
          <el-input v-model="query.nickname" placeholder="模糊匹配" clearable style="width: 160px" @keyup.enter="search" />
        </el-form-item>
        <el-form-item label="用户 ID">
          <el-input v-model="query.userId" placeholder="精确匹配" clearable class="mono" style="width: 180px" @keyup.enter="search" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="loading" @click="search">查询</el-button>
        </el-form-item>
        <span class="search-note">
          <PageNote>
            <p>记忆按账户存储：深记忆（人物画像与已确定的事）、记忆笔记（近期可能需要的事与待验证的事）。</p>
            <p>管理员只能查看和清空，不能修改内容。</p>
          </PageNote>
        </span>
      </el-form>
    </el-card>

    <el-card class="table-card" shadow="never">
      <el-table :data="rows" v-loading="loading">
        <el-table-column prop="userId" label="用户 ID" width="180" class-name="mono" />
        <el-table-column prop="nickname" label="昵称" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">{{ row.nickname || '—' }}</template>
        </el-table-column>
        <el-table-column label="记忆开关" width="110" align="center">
          <template #default="{ row }">
            <button
              type="button"
              class="switch sm neutral"
              role="switch"
              :aria-checked="row.enabled"
              :aria-busy="switchingId === row.userId"
              :aria-label="`用户 ${row.userId} 的记忆开关`"
              v-perm="'a:user-memory:setting'"
              @click="toggle(row)"
            ><i /></button>
          </template>
        </el-table-column>
        <el-table-column label="记忆开关状态" width="120" align="center">
          <template #default="{ row }">
            <el-tag :type="switchTagOf(row).type" effect="plain">{{ switchTagOf(row).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="记忆笔记内容状态" width="130" align="center">
          <template #default="{ row }">
            <el-tag :type="contentTagOf(row.noteHasContent).type" effect="plain">{{ contentTagOf(row.noteHasContent).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="记忆笔记更新时间" width="180" class-name="mono">
          <template #default="{ row }">{{ row.noteUpdatedAt || '—' }}</template>
        </el-table-column>
        <el-table-column label="深记忆内容状态" width="130" align="center">
          <template #default="{ row }">
            <el-tag :type="contentTagOf(row.deepHasContent).type" effect="plain">{{ contentTagOf(row.deepHasContent).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="深记忆更新时间" width="180" class-name="mono">
          <template #default="{ row }">{{ row.deepUpdatedAt || '—' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="110" fixed="right" align="center">
          <template #default="{ row }">
            <el-tooltip content="查看记忆" placement="top" :show-after="0">
              <el-button
                class="row-action"
                text
                circle
                v-perm="'a:user-memory:list'"
                aria-label="查看记忆"
                @click="viewMemory(row)"
              ><el-icon><Memo /></el-icon></el-button>
            </el-tooltip>
          </template>
        </el-table-column>
      </el-table>
      <div class="table-foot">
        <el-pagination
          layout="total, prev, pager, next"
          :total="total"
          :page-size="query.pageSize"
          v-model:current-page="query.pageNum"
          @current-change="load"
        />
      </div>
    </el-card>
  </div>
</template>

<script setup>
// 用户记忆列表：会员为主分页（昵称模糊/用户 ID 精确），记忆开关与两份文档的更新时间由 agent 侧批量补全
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import request from '../../utils/request'
import { maskPhone } from '../../utils/mask'
import PageNote from '../../components/PageNote.vue'

const router = useRouter()
const rows = ref([])
const total = ref(0)
const loading = ref(false)
// 正在切换开关的行：请求期间锁定该行，不换控件、行高不变
const switchingId = ref(null)
const query = reactive({ pageNum: 1, pageSize: 10, nickname: '', userId: '' })

async function load() {
  loading.value = true
  try {
    const body = { pageNum: query.pageNum, pageSize: query.pageSize }
    if (query.nickname.trim()) body.nickname = query.nickname.trim()
    if (/^\d+$/.test(query.userId.trim())) body.userId = query.userId.trim()
    const page = await request.post('/agent/user-memory/list', body)
    rows.value = (page.list || []).map(r => ({ ...r, phone: r.phone ? maskPhone(r.phone) : '' }))
    total.value = page.total
  } finally {
    loading.value = false
  }
}

/** 查询按钮与回车：回到第一页再查 */
function search() {
  query.pageNum = 1
  load()
}

/** 内容状态：与详情页「有内容 / 空」同一口径；null 表示还没有这份文档的记录 */
function contentTagOf(hasContent) {
  if (hasContent === null || hasContent === undefined) return { label: '—', type: 'info' }
  return hasContent ? { label: '有内容', type: 'success' } : { label: '空', type: 'info' }
}

/** 开关旁的状态标签：稳定态按开关显示，请求中显示「切换中…」，失败回滚后短暂显示「已回滚」 */
function switchTagOf(row) {
  if (row.rolledBack) return { label: '已回滚', type: 'danger' }
  if (switchingId.value === row.userId) return { label: '切换中…', type: 'info' }
  return row.enabled ? { label: '已开启', type: 'success' } : { label: '已关闭', type: 'info' }
}

/** 乐观更新：点击立即切到目标状态，成功保持，失败回滚 */
async function toggle(row) {
  if (switchingId.value !== null) return
  const previous = row.enabled
  row.enabled = !row.enabled
  row.rolledBack = false
  switchingId.value = row.userId
  try {
    const setting = await request.put(`/agent/user-memory/${row.userId}/setting`, null, { params: { enabled: row.enabled ? 1 : 2 } })
    // 以服务端返回为准，与目标不一致则静默校正
    row.enabled = setting.enabled === 1
  } catch {
    row.enabled = previous
    row.rolledBack = true
    ElMessage.error('设置失败，已恢复')
    setTimeout(() => { row.rolledBack = false }, 2000)
  } finally {
    switchingId.value = null
  }
}

function viewMemory(row) {
  router.push({ path: '/agent/user-memory/detail', query: { userId: String(row.userId) } })
}

onMounted(load)
</script>
