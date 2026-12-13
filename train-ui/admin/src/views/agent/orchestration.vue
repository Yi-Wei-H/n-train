<template>
  <div class="page">
    <el-card class="search-card" shadow="never">
      <el-tabs v-model="tab" class="page-tabs">
        <el-tab-pane label="节点树" name="node" />
        <el-tab-pane label="工具库" name="tool" />
        <el-tab-pane label="提示词" name="prompt" />
      </el-tabs>
      <el-form inline @submit.prevent="applyFilter">
        <el-form-item label="搜索">
          <el-input
            v-model="keyword" placeholder="名称 / 标识 / 说明" clearable
            style="width: 200px" @input="applyFilter" @clear="applyFilter"
          />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="loading" @click="load">刷新</el-button>
        </el-form-item>
        <span class="search-note">
          <PageNote>
            <p>节点树决定对话怎么走：路由节点判定意图，业务节点承接对话；节点说明非空时会原样进入上级路由提示词。</p>
            <p>根节点唯一且固定为路由类型，新增节点请用行内「新增下级」；停用一个节点前，它的下级必须全部停用。</p>
            <p>提示词是节点的衍生表：每个节点必须写提示词，删除节点会连同提示词与历史版本一起删除；是否生效跟随节点状态。</p>
            <p>工具库的行由启动对账按代码里的 @Tool 补齐，后台只能改说明与启停；工具组由代码声明，不可挂到对话节点的组（如 AI记忆）不参与勾选。</p>
            <p>提示词页签列出全部提示词并标出所属节点；记忆与其他提示词不属于节点，由代码按名称调用、SQL 手工新增。</p>
            <p>提示词保存即产生新版本，历史版本只增不改；没有内置模板可回落，正文为空视为未配置。</p>
          </PageNote>
        </span>
      </el-form>
    </el-card>

    <!-- ==================== 节点树 ==================== -->
    <el-card v-if="tab === 'node'" class="table-card" shadow="never">
      <div class="table-toolbar">
        <span class="table-title">节点树</span>
        <span class="spacer"></span>
        <span class="hint">新增请用行内「新增下级」</span>
      </div>
      <el-table
        :data="nodeRows" row-key="id" :tree-props="{ children: 'children' }"
        default-expand-all v-loading="loading"
      >
        <el-table-column prop="nodeName" label="名称" min-width="160" />
        <el-table-column prop="nodeKey" label="标识" width="150" class-name="mono" />
        <el-table-column label="类型" width="80" align="center">
          <template #default="{ row }">
            <el-tag :type="tagOf(NODE_TYPES, row.nodeType).type" effect="plain">{{ tagOf(NODE_TYPES, row.nodeType).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="description" label="节点说明" min-width="240" show-overflow-tooltip>
          <template #default="{ row }">{{ row.description || '—' }}</template>
        </el-table-column>
        <el-table-column label="提示词" width="100" align="center">
          <template #default="{ row }">
            <span v-if="row.promptVersion" class="mono">v{{ row.promptVersion }}</span>
            <el-tag v-else type="danger" effect="plain" size="small">未配置</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="工具数" width="80" align="right">
          <template #default="{ row }">
            <el-tooltip :content="toolSummary(row)" placement="top" :show-after="0">
              <span class="mono">{{ (row.toolNames || []).length }}</span>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-switch
              :model-value="row.status === 1" size="small" class="is-neutral"
              v-perm="'a:node:save'" :disabled="nodePending(row) || (row.status === 2 && ancestorDisabled(row.parentId))"
              :aria-busy="nodePending(row) ? 'true' : 'false'"
              @change="(v) => toggleNodeStatus(row, v)"
            />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="140" align="center" fixed="right">
          <template #default="{ row }">
            <el-tooltip content="新增下级" placement="top" :show-after="0">
              <el-button
                class="row-action" text circle v-perm="'a:node:save'"
                aria-label="新增下级" @click="openCreate(row)"
              ><el-icon><Plus /></el-icon></el-button>
            </el-tooltip>
            <el-tooltip content="编辑" placement="top" :show-after="0">
              <el-button
                class="row-action" text circle v-perm="'a:node:save'"
                aria-label="编辑" @click="openEdit(row)"
              ><el-icon><Edit /></el-icon></el-button>
            </el-tooltip>
            <el-popconfirm :title="`确认删除节点「${row.nodeName}」？`" @confirm="removeNode(row)">
              <template #reference>
                <span class="row-action-wrap">
                  <el-tooltip :content="deleteTip(row)" placement="top" :show-after="0">
                    <el-button
                      class="row-action is-danger" text circle v-perm="'a:node:delete'"
                      :disabled="!canDelete(row)" aria-label="删除"
                    ><el-icon><Delete /></el-icon></el-button>
                  </el-tooltip>
                </span>
              </template>
            </el-popconfirm>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- ==================== 工具库 ==================== -->
    <el-card v-if="tab === 'tool'" class="table-card" shadow="never">
      <div class="table-toolbar">
        <span class="table-title">工具库</span>
        <span class="spacer"></span>
        <span class="hint">按工具组折叠；后台只能改说明与启停</span>
      </div>
      <el-table
        :data="toolRows" row-key="id" :tree-props="{ children: 'children' }"
        default-expand-all v-loading="loading"
      >
        <el-table-column label="工具" min-width="220">
          <template #default="{ row }">
            <template v-if="row.isGroup">
              <span class="group-name">{{ row.groupName }}</span>
              <span class="cell-sub mono">{{ row.toolGroup }}</span>
              <el-tag v-if="!row.mountable" type="info" effect="plain" size="small">不可挂到对话节点</el-tag>
            </template>
            <template v-else>
              <span>{{ row.displayName }}</span>
              <span class="cell-sub mono">{{ row.toolName }}</span>
              <el-tag v-if="row.missing === 1" type="danger" effect="plain" size="small">代码中已无</el-tag>
            </template>
          </template>
        </el-table-column>
        <el-table-column label="读写" width="80" align="center">
          <template #default="{ row }">
            <el-tag v-if="!row.isGroup" :type="tagOf(RISK_LEVELS, row.riskLevel).type" effect="plain">
              {{ tagOf(RISK_LEVELS, row.riskLevel).label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="description" label="说明" min-width="260" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="!row.isGroup">{{ row.description || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="挂在哪些节点" min-width="200">
          <template #default="{ row }">
            <template v-if="!row.isGroup">
              <el-tag v-for="k in row.nodeKeys || []" :key="k" class="node-chip" effect="plain" size="small">{{ k }}</el-tag>
              <span v-if="!(row.nodeKeys || []).length">—</span>
            </template>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-switch
              v-if="!row.isGroup" :model-value="row.status === 1" size="small" class="is-neutral"
              v-perm="'a:tool:save'" :disabled="toolPending(row)"
              :aria-busy="toolPending(row) ? 'true' : 'false'"
              @change="(v) => toggleToolStatus(row, v)"
            />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="80" align="center" fixed="right">
          <template #default="{ row }">
            <el-tooltip v-if="!row.isGroup" content="编辑说明" placement="top" :show-after="0">
              <el-button
                class="row-action" text circle v-perm="'a:tool:save'"
                aria-label="编辑说明" @click="openToolEdit(row)"
              ><el-icon><Edit /></el-icon></el-button>
            </el-tooltip>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- ==================== 提示词 ==================== -->
    <el-card v-if="tab === 'prompt'" class="table-card" shadow="never">
      <div class="table-toolbar">
        <span class="table-title">提示词</span>
        <span class="spacer"></span>
        <span class="hint">节点提示词随节点增删；记忆与其他提示词由 SQL 新增，这里只能改正文</span>
      </div>
      <el-table :data="promptRows" v-loading="loading">
        <el-table-column prop="name" label="名称" min-width="180" />
        <el-table-column label="类型" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="tagOf(PROMPT_TYPES, row.promptType).type" effect="plain">
              {{ tagOf(PROMPT_TYPES, row.promptType).label }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="所属节点" min-width="170">
          <template #default="{ row }">
            <el-tag v-if="row.nodeKey" class="node-chip" effect="plain" size="small">{{ row.nodeKey }}</el-tag>
            <span v-else class="cell-sub">不属于节点（代码按名称调用）</span>
          </template>
        </el-table-column>
        <el-table-column prop="version" label="版本" width="80" align="right" class-name="mono">
          <template #default="{ row }">v{{ row.version }}</template>
        </el-table-column>
        <el-table-column prop="remark" label="最近一次变更说明" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">{{ row.remark || '—' }}</template>
        </el-table-column>
        <el-table-column prop="updatedAt" label="更新时间" width="180" class-name="mono">
          <template #default="{ row }">{{ row.updatedAt || '—' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="130" align="center" fixed="right">
          <template #default="{ row }">
            <el-tooltip content="历史版本" placement="top" :show-after="0">
              <el-button
                class="row-action" text circle v-perm="'a:prompt:save'"
                aria-label="历史版本" @click="openVersions(row)"
              ><el-icon><Clock /></el-icon></el-button>
            </el-tooltip>
            <el-tooltip content="编辑提示词" placement="top" :show-after="0">
              <el-button
                class="row-action" text circle v-perm="'a:prompt:save'"
                aria-label="编辑提示词" @click="openPromptEdit(row)"
              ><el-icon><Edit /></el-icon></el-button>
            </el-tooltip>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>

  <!-- ==================== 节点弹窗 ==================== -->
  <el-dialog
    v-model="nodeDialog" :title="form.id ? '编辑节点' : '新增节点'" width="700px" top="5vh"
    class="form-dialog" destroy-on-close
  >
    <el-tabs v-model="formTab">
      <el-tab-pane label="基本信息" name="base">
        <el-form :model="form" label-width="110px">
          <el-form-item label="上级节点">
            <span>{{ form.parentName }}</span>
          </el-form-item>
          <el-form-item label="名称" required>
            <el-input v-model="form.nodeName" maxlength="64" show-word-limit placeholder="管理端展示用" />
          </el-form-item>
          <el-form-item label="标识" required>
            <el-input
              v-model="form.nodeKey" class="mono" maxlength="32" show-word-limit
              placeholder="路由模型输出的意图值，如 ticket_buy"
            />
          </el-form-item>
          <el-form-item label="类型">
            <el-radio-group v-model="form.nodeType" :disabled="form.parentId === 0 || form.parentId === '0'">
              <el-radio v-for="t in NODE_TYPES" :key="t.value" :value="t.value">{{ t.label }}</el-radio>
            </el-radio-group>
            <div v-if="form.parentId === 0 || form.parentId === '0'" class="form-hint">根节点固定为路由类型</div>
          </el-form-item>
          <el-form-item label="节点说明" :required="form.nodeType === 2">
            <el-input
              v-model="form.description" type="textarea" :rows="3" maxlength="255" show-word-limit
              placeholder="这个节点管什么；非空时原样进入上级路由提示词"
            />
            <div class="form-hint">写给路由模型看的话，不要写内部备注；当前版本仍需同步修改顶层路由提示词，树形引擎上线后将自动拼入路由提示词</div>
            <div v-if="hasInternalDescNote(form.description)" class="form-hint is-warning">
              节点说明包含「临时/调试」等内部备注词，建议改为面向路由模型的业务描述
            </div>
          </el-form-item>
          <el-form-item label="触发词">
            <el-input v-model="form.triggerWords" maxlength="255" show-word-limit placeholder="逗号分隔，如 下单,购票,买票" />
            <div class="form-hint">命中时服务端强制切到本节点（后续步骤启用，当前只存不用）</div>
          </el-form-item>
          <el-form-item label="注入长期记忆">
            <el-switch v-model="form.injectMemory" class="is-neutral" />
          </el-form-item>
          <el-form-item label="FSM 状态">
            <el-input v-model="form.fsmState" class="mono" maxlength="32" placeholder="如 CHAT / QUERY_FILLING" />
            <div class="form-hint">过渡字段：当前映射到现有状态机，树形引擎上线后退役</div>
          </el-form-item>
          <el-form-item label="排序">
            <el-input-number v-model="form.sortNo" :min="0" :max="999" />
          </el-form-item>
          <el-form-item label="状态">
            <el-radio-group v-model="form.status">
              <el-radio
                v-for="s in ON_OFF" :key="s.value" :value="s.value"
                :disabled="s.value === 1 && form.parentId && ancestorDisabled(form.parentId)"
              >{{ s.label }}</el-radio>
            </el-radio-group>
            <div class="form-hint">停用前，这个节点的所有下级必须都已停用</div>
            <div v-if="form.parentId && ancestorDisabled(form.parentId)" class="form-hint">
              上级节点已停用，本节点只能停用；请先启用上级节点
            </div>
          </el-form-item>
        </el-form>
      </el-tab-pane>

      <el-tab-pane label="提示词" name="prompt">
        <el-alert
          type="info" :closable="false" show-icon class="prompt-safety-alert"
          title="安全约束由系统在每次调用时自动追加，不在此编辑。"
        />
        <el-form :model="form" label-width="110px">
          <el-form-item label="system" required>
            <el-input
              v-model="form.systemPrompt" type="textarea" :rows="10" class="mono"
              placeholder="节点必须有提示词；新增节点时必填"
              @input="promptDirty = true"
            />
          </el-form-item>
          <el-form-item label="user" required>
            <el-input
              v-model="form.userPrompt" type="textarea" :rows="8" class="mono"
              placeholder="需包含 {userContent}、{historyMessages} 等变量"
              @input="promptDirty = true"
            />
          </el-form-item>
          <el-form-item label="变更说明">
            <el-input v-model="form.remark" maxlength="255" show-word-limit placeholder="这一版改了什么" @input="promptDirty = true" />
          </el-form-item>
          <el-form-item>
            <div class="prompt-toolbar">
              <el-button :loading="checking" @click="checkNodePrompt">校验与预览</el-button>
              <span class="form-hint">
                提示词与节点同一生命周期：保存节点时一并落库{{ form.id ? '；正文与变更说明都没改动时不会产生新版本' : '' }}。
              </span>
            </div>
          </el-form-item>
        </el-form>
      </el-tab-pane>

      <el-tab-pane label="工具" name="tool">
        <div v-if="!toolGroupsForForm.length" class="hint">没有可挂载的工具</div>
        <div v-for="g in toolGroupsForForm" :key="g.code" class="tool-group">
          <div class="tool-group-head">
            <span>{{ g.name }}</span>
            <span class="cell-sub mono">{{ g.code }}</span>
            <el-tag v-if="!g.mountable" type="info" effect="plain" size="small">不可挂到对话节点</el-tag>
          </div>
          <el-checkbox-group v-model="form.toolNames">
            <div v-for="t in g.tools" :key="t.toolName" class="tool-item">
              <el-checkbox :value="t.toolName">
                <span>{{ t.displayName }}</span>
                <span class="cell-sub mono">{{ t.toolName }}</span>
                <el-tag :type="tagOf(RISK_LEVELS, t.riskLevel).type" effect="plain" size="small">
                  {{ tagOf(RISK_LEVELS, t.riskLevel).label }}
                </el-tag>
              </el-checkbox>
              <div v-if="toolHint(t)" class="tool-hint" :class="toolHint(t).type">{{ toolHint(t).text }}</div>
            </div>
          </el-checkbox-group>
        </div>
      </el-tab-pane>
    </el-tabs>
    <template #footer>
      <el-button @click="nodeDialog = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="saveNode">保存</el-button>
    </template>
  </el-dialog>

  <!-- ==================== 工具说明弹窗 ==================== -->
  <el-dialog v-model="toolDialog" title="编辑工具" width="560px" top="5vh" class="form-dialog" destroy-on-close>
    <el-form :model="toolForm" label-width="90px">
      <el-form-item label="工具">
        <span>{{ toolForm.displayName }}</span>
        <span class="cell-sub mono">{{ toolForm.toolName }}</span>
      </el-form-item>
      <el-form-item label="说明">
        <el-input
          v-model="toolForm.description" type="textarea" :rows="4" maxlength="512" show-word-limit
          placeholder="给管理员看的一句话说明"
        />
      </el-form-item>
      <el-form-item label="状态">
        <el-radio-group v-model="toolForm.status">
          <el-radio v-for="s in ON_OFF" :key="s.value" :value="s.value">{{ s.label }}</el-radio>
        </el-radio-group>
        <div class="form-hint">停用的工具即使挂在节点上也不会生效</div>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="toolDialog = false">取消</el-button>
      <el-button type="primary" :loading="toolSaving" @click="saveTool">保存</el-button>
    </template>
  </el-dialog>

  <!-- ==================== 提示词弹窗 ==================== -->
  <el-dialog v-model="promptDialog" title="编辑提示词" width="700px" top="5vh" class="form-dialog" destroy-on-close>
    <el-alert
      type="info" :closable="false" show-icon class="prompt-safety-alert"
      title="安全约束由系统在每次调用时自动追加，不在此编辑。"
    />
    <el-form :model="promptForm" label-width="110px">
      <el-form-item label="名称">
        <span>{{ promptForm.name }}</span>
        <el-tag class="node-chip" :type="tagOf(PROMPT_TYPES, promptForm.promptType).type" effect="plain" size="small">
          {{ tagOf(PROMPT_TYPES, promptForm.promptType).label }}
        </el-tag>
      </el-form-item>
      <el-form-item label="system" required>
        <el-input v-model="promptForm.systemPrompt" type="textarea" :rows="10" class="mono" />
      </el-form-item>
      <el-form-item label="user" required>
        <el-input v-model="promptForm.userPrompt" type="textarea" :rows="8" class="mono" />
      </el-form-item>
      <el-form-item label="变更说明">
        <el-input v-model="promptForm.remark" maxlength="255" show-word-limit placeholder="这一版改了什么" />
      </el-form-item>
      <el-form-item>
        <div class="prompt-toolbar">
          <el-button :loading="checking" @click="checkStandalonePrompt">校验与预览</el-button>
          <span class="form-hint">名称、类型与所属节点不可改；保存即产生新版本，历史只增不改。</span>
        </div>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="promptDialog = false">取消</el-button>
      <el-button type="primary" :loading="promptSaving" @click="savePrompt">保存</el-button>
    </template>
  </el-dialog>

  <!-- ==================== 提示词校验与预览弹窗 ==================== -->
  <el-dialog
    v-model="checkDialog" title="提示词校验与样例预览" width="760px" top="5vh"
    class="form-dialog" destroy-on-close
  >
    <template v-if="checkResult">
      <el-alert
        :type="checkResult.valid ? 'success' : 'error'" :closable="false" show-icon
        :title="checkResult.valid ? '校验通过，可以保存' : '校验不通过，请修正后再保存'"
      />
      <ul v-if="checkResult.errors?.length" class="check-list is-danger">
        <li v-for="(err, idx) in checkResult.errors" :key="idx">{{ err }}</li>
      </ul>
      <ul v-if="checkResult.warnings?.length" class="check-list is-warning">
        <li v-for="(warn, idx) in checkResult.warnings" :key="idx">{{ warn }}</li>
      </ul>
      <div v-if="checkResult.contractMatched" class="contract-box">
        <div class="hint">契约标识：<span class="mono">{{ checkResult.contractKey }}</span></div>
        <div class="contract-row">
          <span class="contract-label">system 变量：</span>
          <span v-if="!checkResult.allowedSystemVars?.length" class="hint">无</span>
          <el-tag
            v-for="v in checkResult.allowedSystemVars || []" :key="`s-${v}`"
            size="small" effect="plain" class="node-chip mono"
            :type="(checkResult.requiredSystemVars || []).includes(v) ? 'danger' : 'info'"
          >{{ v }}{{ (checkResult.requiredSystemVars || []).includes(v) ? '（必含）' : '' }}</el-tag>
        </div>
        <div class="contract-row">
          <span class="contract-label">user 变量：</span>
          <span v-if="!checkResult.allowedUserVars?.length" class="hint">无</span>
          <el-tag
            v-for="v in checkResult.allowedUserVars || []" :key="`u-${v}`"
            size="small" effect="plain" class="node-chip mono"
            :type="(checkResult.requiredUserVars || []).includes(v) ? 'danger' : 'info'"
          >{{ v }}{{ (checkResult.requiredUserVars || []).includes(v) ? '（必含）' : '' }}</el-tag>
        </div>
      </div>
      <el-form label-width="80px" class="version-preview">
        <el-form-item label="system">
          <el-input :model-value="checkResult.renderedSystem || ''" type="textarea" :rows="7" readonly class="mono" />
        </el-form-item>
        <el-form-item label="user">
          <el-input :model-value="checkResult.renderedUser || ''" type="textarea" :rows="7" readonly class="mono" />
        </el-form-item>
      </el-form>
    </template>
    <template #footer>
      <el-button @click="checkDialog = false">关闭</el-button>
    </template>
  </el-dialog>

  <!-- ==================== 提示词历史版本弹窗 ==================== -->
  <el-dialog
    v-model="versionDialog" :title="`历史版本 · ${versionTarget.name}`"
    width="900px" top="5vh" class="form-dialog" destroy-on-close
  >
    <el-alert
      type="info" :closable="false" show-icon
      title="回滚不会删除历史：会用所选版本的正文生成一个新版本，名称、类型与所属节点保持不变。"
    />
    <el-table
      :data="versionRows" v-loading="versionLoading" size="small" height="220" class="version-table"
      highlight-current-row @row-click="(row) => (versionPreview = row)"
    >
      <el-table-column label="版本" width="110" class-name="mono">
        <template #default="{ row }">
          v{{ row.version }}
          <el-tag v-if="row.version === versionTarget.currentVersion" type="success" effect="plain" size="small">当前</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="生成时间" width="180" class-name="mono">
        <template #default="{ row }">{{ row.createdAt || '—' }}</template>
      </el-table-column>
      <el-table-column label="操作人" min-width="140" class-name="mono">
        <template #default="{ row }">{{ row.operatorId || '—' }}</template>
      </el-table-column>
      <el-table-column label="操作" width="150" align="center">
        <template #default="{ row }">
          <el-button text size="small" @click="versionPreview = row">查看</el-button>
          <el-popconfirm :title="`确认回滚到 v${row.version}？将生成一个新版本`" @confirm="rollback(row.version)">
            <template #reference>
              <span class="row-action-wrap">
                <el-button
                  text size="small" type="primary" v-perm="'a:prompt:save'"
                  :disabled="row.version === versionTarget.currentVersion"
                >回滚</el-button>
              </span>
            </template>
          </el-popconfirm>
        </template>
      </el-table-column>
    </el-table>

    <div v-if="versionPreview" class="version-preview">
      <div class="hint">预览 v{{ versionPreview.version }} · {{ versionPreview.createdAt || '—' }}</div>
      <el-form label-width="70px">
        <el-form-item label="system">
          <el-input :model-value="versionPreview.systemPrompt" type="textarea" :rows="6" readonly class="mono" />
        </el-form-item>
        <el-form-item label="user">
          <el-input :model-value="versionPreview.userPrompt" type="textarea" :rows="5" readonly class="mono" />
        </el-form-item>
      </el-form>
    </div>
    <div v-else-if="!versionLoading && !versionRows.length" class="hint">
      这条提示词还没有历史快照：种子写入的首版不带快照，保存一次后才会产生历史。
    </div>
    <template #footer>
      <el-button @click="versionDialog = false">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
// AI 编排：节点树（结构 + 提示词 + 工具挂载）、工具库、提示词（节点提示词与记忆/其他提示词）
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import request from '../../utils/request'
import PageNote from '../../components/PageNote.vue'
import { useOptimisticSwitch } from '../../composables/useOptimisticSwitch'
import { NODE_TYPES, ON_OFF, PROMPT_TYPES, RISK_LEVELS, groupNameOf, requireFields, tagOf } from './constants'

const tab = ref('node')
const keyword = ref('')
const loading = ref(false)

// 原始数据（服务端返回）与当前展示行（按关键字过滤后）
const tree = ref([])
const tools = ref([])
const prompts = ref([])
const nodeRows = ref([])
const toolRows = ref([])
const promptRows = ref([])

const toolMap = computed(() => new Map(tools.value.map((t) => [t.toolName, t])))
/** 节点 id → 该节点的提示词行 */
const promptByNodeId = computed(() => {
  const map = new Map()
  for (const p of prompts.value) {
    if (p.nodeId !== null && p.nodeId !== undefined) map.set(String(p.nodeId), p)
  }
  return map
})

/** 节点 id → 节点，用于取上级名称与提示词的所属节点 */
const flatNodes = computed(() => {
  const map = new Map()
  const walk = (list) => {
    for (const n of list || []) {
      map.set(String(n.id), n)
      walk(n.children)
    }
  }
  walk(tree.value)
  return map
})

/** 组是否可挂：组内只要有一个工具可挂就算可挂（可挂性由服务端按白名单推导） */
const groupMountable = computed(() => {
  const map = new Map()
  for (const t of tools.value) {
    if (!map.has(t.toolGroup)) map.set(t.toolGroup, false)
    if (t.mountable) map.set(t.toolGroup, true)
  }
  return map
})

async function load() {
  loading.value = true
  try {
    const [t, toolList, promptList] = await Promise.all([
      request.get('/orch/tree'),
      request.get('/orch/tools'),
      request.get('/orch/prompts')
    ])
    tree.value = t || []
    tools.value = toolList || []
    prompts.value = promptList || []
    applyFilter()
  } finally {
    loading.value = false
  }
}

function matches(values) {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return true
  return values.some((v) => String(v || '').toLowerCase().includes(kw))
}

/** 按关键字重算三个页签的展示行（命中自身或任一后代即保留） */
function applyFilter() {
  const walk = (nodes) => (nodes || [])
    .map((n) => ({ ...n, children: walk(n.children) }))
    .filter((n) => n.children.length > 0 || matches([n.nodeName, n.nodeKey, n.description]))
  nodeRows.value = walk(tree.value)

  const groups = new Map()
  for (const t of tools.value) {
    if (!matches([t.displayName, t.toolName, t.description, t.toolGroup])) continue
    if (!groups.has(t.toolGroup)) {
      groups.set(t.toolGroup, {
        id: `g:${t.toolGroup}`,
        isGroup: true,
        toolGroup: t.toolGroup,
        groupName: t.groupName || groupNameOf(t.toolGroup),
        mountable: groupMountable.value.get(t.toolGroup) === true,
        children: []
      })
    }
    groups.get(t.toolGroup).children.push({ ...t, id: `t:${t.toolName}`, rawId: t.id })
  }
  toolRows.value = [...groups.values()]

  // 提示词页签列出全部提示词，并标出所属节点
  promptRows.value = prompts.value
    .filter((p) => matches([p.name, p.remark, nodeKeyOfPrompt(p)]))
    .map((p) => ({ ...p, nodeKey: nodeKeyOfPrompt(p) }))
}

function nodeKeyOfPrompt(prompt) {
  if (prompt.nodeId === null || prompt.nodeId === undefined) return ''
  return flatNodes.value.get(String(prompt.nodeId))?.nodeKey || ''
}

// ---------- 展示辅助 ----------

function toolSummary(row) {
  const names = (row.toolNames || []).map((n) => toolMap.value.get(n)?.displayName || n)
  return names.length ? names.join('、') : '未挂工具'
}

function hasInternalDescNote(text) {
  return /临时|调试/.test(String(text || ''))
}

function deleteTip(row) {
  if ((row.children || []).length) return '有下级节点，不可删除'
  return '删除（提示词与历史版本一并删除）'
}

/** 服务端同样会拦：有下级节点的节点不可删，前端先行置灰 */
function canDelete(row) {
  return !(row.children || []).length
}

// ---------- 节点：行内开关与删除 ----------

/** 上级链（父节点及其所有祖先）是否有停用节点：服务端同样会拦，前端先行禁用启用选项 */
function ancestorDisabled(parentId) {
  let cur = flatNodes.value.get(String(parentId))
  while (cur) {
    if (cur.status === 2) return true
    cur = cur.parentId ? flatNodes.value.get(String(cur.parentId)) : null
  }
  return false
}

/** 行内开关只改状态，仍按节点保存接口提交全量字段（服务端整行覆盖）；不带 prompt 即不动提示词 */
function nodeBodyOf(row, status) {
  return {
    id: row.id,
    parentId: row.parentId ?? 0,
    nodeKey: row.nodeKey,
    nodeName: row.nodeName,
    nodeType: row.nodeType,
    description: row.description || null,
    triggerWords: row.triggerWords || null,
    injectMemory: row.injectMemory ? 1 : 0,
    fsmState: row.fsmState || null,
    sortNo: row.sortNo ?? 0,
    status,
    toolNames: [...(row.toolNames || [])]
  }
}

const { isPending: nodePending, toggle: toggleNode } = useOptimisticSwitch(
  (row, enabled) => request.post('/orch/node', nodeBodyOf(row, enabled ? 1 : 2)),
  { on: 1, off: 2, onSuccess: () => ElMessage.success('已更新') }
)

function toggleNodeStatus(row, enabled) {
  return toggleNode(row, enabled)
}

async function removeNode(row) {
  await request.delete(`/orch/node/${row.id}`)
  ElMessage.success('已删除')
  load()
}

// ---------- 节点：弹窗 ----------

const nodeDialog = ref(false)
const formTab = ref('base')
const saving = ref(false)
const promptDirty = ref(false)

function emptyNodeForm() {
  return {
    id: null, parentId: 0, parentName: '（根）',
    nodeKey: '', nodeName: '', nodeType: 2, description: '',
    triggerWords: '', injectMemory: false, fsmState: '', sortNo: 0, status: 1,
    toolNames: [], systemPrompt: '', userPrompt: '', remark: ''
  }
}
const form = reactive(emptyNodeForm())

/** 弹窗工具页签：不可挂的组整组隐藏，已挂的除外（要能取消勾选） */
const toolGroupsForForm = computed(() => {
  const groups = new Map()
  for (const t of tools.value) {
    const mounted = form.toolNames.includes(t.toolName)
    const mountable = groupMountable.value.get(t.toolGroup) === true
    if (!mountable && !mounted) continue
    if (!groups.has(t.toolGroup)) {
      groups.set(t.toolGroup, {
        code: t.toolGroup,
        name: t.groupName || groupNameOf(t.toolGroup),
        mountable,
        tools: []
      })
    }
    groups.get(t.toolGroup).tools.push(t)
  }
  return [...groups.values()]
})

function toolHint(t) {
  if (t.missing === 1) return { type: 'is-danger', text: '代码中已无此工具，保存会被拒绝，请取消勾选' }
  if (groupMountable.value.get(t.toolGroup) !== true) {
    return { type: 'is-danger', text: '所在组不可挂到对话节点，保存会被拒绝，请取消勾选' }
  }
  if (t.status === 2) return { type: 'is-warning', text: '已停用，挂上也不会生效' }
  return null
}

/** 载入该节点的提示词正文（按 node_id 找；新增节点时为空） */
function fillPrompt(nodeId) {
  const p = nodeId ? promptByNodeId.value.get(String(nodeId)) : null
  form.systemPrompt = p?.systemPrompt || ''
  form.userPrompt = p?.userPrompt || ''
  form.remark = ''
  promptDirty.value = false
}

function openCreate(parent) {
  const parentOff = parent ? ancestorDisabled(parent.id) : false
  Object.assign(form, emptyNodeForm(), {
    parentId: parent ? parent.id : 0,
    parentName: parent ? parent.nodeName : '（根）',
    // 上级链有停用节点时新增即停用，避免出现「父停子启」
    status: parentOff ? 2 : 1
  })
  fillPrompt(null)
  formTab.value = 'base'
  nodeDialog.value = true
}

function openEdit(row) {
  const parent = flatNodes.value.get(String(row.parentId))
  Object.assign(form, emptyNodeForm(), {
    id: row.id,
    parentId: row.parentId ?? 0,
    parentName: parent ? parent.nodeName : '（根）',
    nodeKey: row.nodeKey,
    nodeName: row.nodeName,
    nodeType: row.nodeType,
    description: row.description || '',
    triggerWords: row.triggerWords || '',
    injectMemory: row.injectMemory === 1,
    fsmState: row.fsmState || '',
    sortNo: row.sortNo ?? 0,
    status: row.status,
    toolNames: [...(row.toolNames || [])]
  })
  fillPrompt(row.id)
  formTab.value = 'base'
  nodeDialog.value = true
}

async function saveNode() {
  const missing = requireFields(form, [['节点名称', form.nodeName], ['节点标识', form.nodeKey]])
  if (missing) return ElMessage.warning(missing)
  if (form.nodeType === 2 && !form.description.trim()) return ElMessage.warning('业务节点必须填写节点说明')
  // 新增节点必须写提示词；编辑时只有改动过才提交，否则不动提示词
  const needPrompt = !form.id || promptDirty.value
  if (needPrompt) {
    const lack = requireFields(form, [['system 提示词', form.systemPrompt], ['user 提示词', form.userPrompt]])
    if (lack) return ElMessage.warning(lack)
  }
  const body = {
    id: form.id || null,
    parentId: form.parentId ?? 0,
    nodeKey: form.nodeKey.trim(),
    nodeName: form.nodeName.trim(),
    nodeType: form.nodeType,
    description: form.description.trim() || null,
    triggerWords: form.triggerWords.trim() || null,
    injectMemory: form.injectMemory ? 1 : 0,
    fsmState: form.fsmState.trim() || null,
    sortNo: form.sortNo ?? 0,
    status: form.status,
    toolNames: [...form.toolNames]
  }
  if (needPrompt) {
    body.prompt = {
      systemPrompt: form.systemPrompt,
      userPrompt: form.userPrompt,
      remark: form.remark.trim() || null
    }
  }
  saving.value = true
  try {
    await request.post('/orch/node', body)
    ElMessage.success('保存成功')
    nodeDialog.value = false
    load()
  } finally {
    saving.value = false
  }
}

// ---------- 工具库 ----------

const toolDialog = ref(false)
const toolSaving = ref(false)
const toolForm = reactive({ rawId: null, toolName: '', displayName: '', description: '', status: 1 })

const { isPending: toolPending, toggle: toggleTool } = useOptimisticSwitch(
  (row, enabled) => request.put('/orch/tool', { id: row.rawId, status: enabled ? 1 : 2 }),
  { on: 1, off: 2, onSuccess: () => ElMessage.success('已更新') }
)

function toggleToolStatus(row, enabled) {
  return toggleTool(row, enabled)
}

function openToolEdit(row) {
  Object.assign(toolForm, {
    rawId: row.rawId,
    toolName: row.toolName,
    displayName: row.displayName,
    description: row.description || '',
    status: row.status
  })
  toolDialog.value = true
}

async function saveTool() {
  toolSaving.value = true
  try {
    await request.put('/orch/tool', {
      id: toolForm.rawId,
      // 传空串而不是 null：null 在服务端表示「不改这一列」，清空说明必须传空串
      description: toolForm.description.trim(),
      status: toolForm.status
    })
    ElMessage.success('保存成功')
    toolDialog.value = false
    load()
  } finally {
    toolSaving.value = false
  }
}

// ---------- 提示词（独立编辑） ----------

const promptDialog = ref(false)
const promptSaving = ref(false)
const promptForm = reactive({
  id: null, name: '', promptType: null, systemPrompt: '', userPrompt: '', remark: ''
})

function openPromptEdit(row) {
  Object.assign(promptForm, {
    id: row.id,
    name: row.name,
    promptType: row.promptType,
    systemPrompt: row.systemPrompt,
    userPrompt: row.userPrompt,
    remark: ''
  })
  promptDialog.value = true
}

async function savePrompt() {
  const lack = requireFields(promptForm, [
    ['system 提示词', promptForm.systemPrompt],
    ['user 提示词', promptForm.userPrompt]
  ])
  if (lack) return ElMessage.warning(lack)
  promptSaving.value = true
  try {
    await request.post('/orch/prompt', {
      id: promptForm.id,
      systemPrompt: promptForm.systemPrompt,
      userPrompt: promptForm.userPrompt,
      remark: promptForm.remark.trim() || null
    })
    ElMessage.success('保存成功，已生成新版本')
    promptDialog.value = false
    load()
  } finally {
    promptSaving.value = false
  }
}

// ---------- 提示词校验与预览 ----------

const checkDialog = ref(false)
const checking = ref(false)
const checkResult = ref(null)

async function runPromptCheck(payload) {
  const lack = requireFields(payload, [
    ['system 提示词', payload.systemPrompt],
    ['user 提示词', payload.userPrompt]
  ])
  if (lack) return ElMessage.warning(lack)
  checking.value = true
  try {
    checkResult.value = await request.post('/orch/prompt/check', payload)
    checkDialog.value = true
  } finally {
    checking.value = false
  }
}

function checkNodePrompt() {
  return runPromptCheck({
    promptId: form.id ? promptByNodeId.value.get(String(form.id))?.id || null : null,
    nodeKey: form.nodeKey?.trim() || null,
    promptType: form.nodeType,
    systemPrompt: form.systemPrompt,
    userPrompt: form.userPrompt
  })
}

function checkStandalonePrompt() {
  return runPromptCheck({
    promptId: promptForm.id,
    promptType: promptForm.promptType,
    systemPrompt: promptForm.systemPrompt,
    userPrompt: promptForm.userPrompt
  })
}

// ---------- 提示词历史版本与回滚 ----------

const versionDialog = ref(false)
const versionLoading = ref(false)
const versionRows = ref([])
const versionPreview = ref(null)
const versionTarget = reactive({ id: null, name: '', currentVersion: null })

async function openVersions(row) {
  Object.assign(versionTarget, { id: row.id, name: row.name, currentVersion: row.version })
  versionRows.value = []
  versionPreview.value = null
  versionDialog.value = true
  versionLoading.value = true
  try {
    const list = await request.get(`/orch/prompt/${row.id}/versions`)
    versionRows.value = list || []
    // 默认预览比当前更早的那个版本，方便直接对比
    versionPreview.value = versionRows.value.find((v) => v.version < row.version) || versionRows.value[0] || null
  } finally {
    versionLoading.value = false
  }
}

async function rollback(version) {
  await request.post(`/orch/prompt/${versionTarget.id}/rollback/${version}`)
  ElMessage.success(`已回滚到 v${version}，并生成新版本`)
  versionDialog.value = false
  load()
}

onMounted(load)</script>

<style scoped>
.cell-stack {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
}

.group-name {
  margin-right: 6px;
  font-weight: 600;
}

.node-chip + .node-chip {
  margin-left: 4px;
}

.tool-group {
  padding: 10px 12px;
  margin-bottom: 10px;
  border: 1px solid var(--border);
  border-radius: 6px;
}

.tool-group-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
  font-weight: 600;
}

.tool-item {
  padding: 2px 0;
}

.tool-hint {
  margin: 0 0 4px 24px;
  font-size: 12px;
  line-height: 18px;
  color: var(--text-3);
}

.tool-hint.is-danger {
  color: var(--danger-text);
}

.tool-hint.is-warning {
  color: var(--warning-text, var(--text-3));
}

.version-table {
  margin-top: 10px;
}

.version-preview {
  margin-top: 12px;
}

.prompt-safety-alert {
  margin-bottom: 12px;
}

.prompt-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
}

.form-hint.is-warning {
  color: var(--warning-text, #b88230);
}

.check-list {
  margin: 10px 0 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 20px;
}

.check-list.is-danger {
  color: var(--danger-text);
}

.check-list.is-warning {
  color: var(--warning-text, #b88230);
}

.contract-box {
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: 6px;
}

.contract-row {
  margin-top: 6px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
}

.contract-label {
  font-size: 12px;
  color: var(--text-2);
}
</style>
