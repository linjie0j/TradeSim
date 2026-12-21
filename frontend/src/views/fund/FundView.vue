<script setup>
import { computed, ref, watch } from 'vue'
import { useFund } from '../../composables/useFund'
import { formatMoney, INITIAL_FUND_AMOUNT, normalizeTransferAmount, transferAmountError } from '../../utils/money'

const {
  state, account, balances, queryError, notice, confirmedFlow, submitting, pending,
  flowPage, flowLoading, flowError, requestedPage, requestedSize, load, loadFlows,
  initialize, submitTransfer
} = useFund()

const pageSizes = [10, 20, 50, 100]
const flowTypes = { INIT: '初始资金', DEPOSIT: '模拟转入', WITHDRAW: '模拟转出', ORDER_FREEZE: '委托冻结', ORDER_UNFREEZE: '委托解冻', BUY_SETTLEMENT: '买入结算', SELL_SETTLEMENT: '卖出结算' }
const balanceFields = { totalBalance: '总资金', frozenBalance: '冻结资金', availableBalance: '可用资金' }
const dialog = ref('')
const amount = ref('')
const recovery = ref(null)
const normalized = computed(() => normalizeTransferAmount(amount.value))
const validation = computed(() => {
  if (!amount.value || !balances.value || !['DEPOSIT', 'WITHDRAW'].includes(dialog.value)) return ''
  return transferAmountError(dialog.value, normalized.value, balances.value)
})
const blocked = computed(() => submitting.value || pending.value.busy || Boolean(pending.value.error || pending.value.operation))
const title = computed(() => {
  if (dialog.value === 'initialize') return '确认初始化'
  if (dialog.value === 'recovery') return '确认重试原请求'
  return flowTypes[dialog.value]
})
const pageNumber = computed(() => flowLoading.value || flowError.value
  ? requestedPage.value : flowPage.value?.page ?? requestedPage.value)
const pageSize = computed(() => flowLoading.value || flowError.value
  ? requestedSize.value : flowPage.value?.pageSize ?? requestedSize.value)

function openDialog(action) {
  if (action === 'recovery') {
    if (pending.value.busy || pending.value.error || !pending.value.operation) return
    recovery.value = pending.value.operation
  } else if (blocked.value) {
    return
  }
  amount.value = ''
  dialog.value = action
}

function dismissDialog() {
  dialog.value = ''
  amount.value = ''
  recovery.value = null
}

watch(() => account.value?.id, dismissDialog, { flush: 'sync' })

function confirm() {
  const action = dialog.value
  if (!action || submitting.value || pending.value.busy || pending.value.error) return
  if (action === 'recovery' && recovery.value) {
    const original = recovery.value
    dismissDialog()
    return submitTransfer(original.flowType, original.amount, original.requestId)
  }
  if (blocked.value) return
  if (action === 'initialize') {
    dismissDialog()
    return initialize()
  }
  if (!normalized.value || validation.value) return
  const value = normalized.value
  dismissDialog()
  return submitTransfer(action, value)
}
</script>

<template>
  <div class="fund-page">
    <header class="page-heading">
      <div>
        <h1>资金管理</h1><RouterLink style="font-size:13px" to="/portfolio">资产总览 · 资金余额仅含现金，总资产还包括证券市值 →</RouterLink>
        <p>查看模拟资金、办理转入转出并查询资金流水。</p>
      </div>
      <RouterLink class="account-link" :to="{ name: 'account' }">证券账户</RouterLink>
    </header>

    <el-alert v-if="notice" :type="notice.type" :title="notice.text" :closable="false" show-icon />
    <section v-if="confirmedFlow" class="surface fund-card" aria-label="已确认资金流水">
      <h2>已确认资金流水</h2>
      <p>{{ flowTypes[confirmedFlow.flowType] }} {{ formatMoney(confirmedFlow.amount) }} 元</p>
      <dl class="flow-detail">
        <dt>流水 ID</dt><dd>{{ confirmedFlow.flowId }}</dd>
        <dt>请求 ID</dt><dd>{{ confirmedFlow.requestId }}</dd>
        <dt>变动前后可用余额</dt>
        <dd>{{ formatMoney(confirmedFlow.balanceBefore) }} → {{ formatMoney(confirmedFlow.balanceAfter) }} 元</dd>
        <dt>发生时间</dt><dd>{{ confirmedFlow.createTime.replace('T', ' ') }}</dd>
      </dl>
    </section>

    <section v-if="state === 'loading'" class="surface fund-card" aria-busy="true">
      <p role="status">正在查询资金状态…</p>
    </section>
    <section v-else-if="state === 'error'" class="surface fund-card">
      <h2>无法查询资金状态</h2>
      <p role="alert">{{ queryError }}</p>
      <el-button type="primary" :disabled="submitting" @click="load()">重新查询</el-button>
    </section>
    <section v-else-if="state === 'notOpened'" class="surface fund-card">
      <h2>尚未开立模拟证券账户</h2>
      <p>开户后可申请初始模拟资金。</p>
      <el-button type="primary" @click="$router.push({ name: 'account' })">前往开户</el-button>
    </section>

    <template v-else>
      <el-alert v-if="pending.error" type="error" :title="pending.error" :closable="false" show-icon />
      <section v-if="pending.operation" class="surface fund-card" aria-label="待确认资金请求">
        <h2>待确认资金请求</h2>
        <p>{{ flowTypes[pending.operation.flowType] }} {{ formatMoney(pending.operation.amount) }} 元</p>
        <p class="request-id">请求 ID {{ pending.operation.requestId }}</p>
        <el-alert v-if="pending.operation.conflict" type="error" title="原请求存在幂等冲突，请人工核对。"
                  :closable="false" show-icon />
        <p class="muted">重试会使用原请求标识、类型和金额。请确认原请求后再办理新的资金业务。</p>
        <el-button type="warning" plain :disabled="pending.busy" @click="openDialog('recovery')">
          {{ pending.busy ? '资金请求处理中…' : '重试原请求' }}
        </el-button>
      </section>
      <el-alert v-else-if="pending.busy" type="info" title="正在处理本账户的资金操作。" :closable="false" show-icon />

      <section class="surface fund-card">
        <div class="section-heading">
          <h2>{{ account.status === 'CLOSED' ? '历史资金账户' : '模拟资金账户' }}</h2>
          <el-button :disabled="submitting" @click="load()">重新查询</el-button>
        </div>
        <p class="muted">证券账户 {{ account.accountName }}（{{ account.id }}）</p>

        <template v-if="balances">
          <dl class="balance-grid">
            <div v-for="(label, field) in balanceFields" :key="field">
              <dt>{{ label }}</dt>
              <dd>{{ formatMoney(balances[field]) }} <span>元</span></dd>
            </div>
          </dl>
          <div v-if="state === 'active'" class="fund-actions">
            <el-button type="primary" :disabled="blocked" @click="openDialog('DEPOSIT')">模拟转入</el-button>
            <el-button :disabled="blocked" @click="openDialog('WITHDRAW')">模拟转出</el-button>
          </div>
          <p v-else class="muted">证券账户已销户，可查询历史余额和流水。</p>
        </template>
        <template v-else-if="state === 'uninitialized'">
          <p>资金账户尚未初始化。可申请 {{ formatMoney(INITIAL_FUND_AMOUNT) }} 元模拟资金。</p>
          <el-button type="primary" :disabled="blocked" @click="openDialog('initialize')">初始化模拟资金</el-button>
        </template>
        <p v-else class="muted">证券账户已销户且从未初始化资金。</p>
      </section>

      <section v-if="balances" class="surface fund-card" aria-labelledby="fund-flow-heading">
        <h2 id="fund-flow-heading">资金流水</h2>
        <el-alert v-if="flowError" class="flow-status" type="error" :title="'查询资金流水失败。' + flowError"
                  :closable="false" show-icon />
        <el-button v-if="flowError" class="flow-status" @click="loadFlows(requestedPage, requestedSize)">重查流水</el-button>
        <el-table
          v-loading="flowLoading"
          :data="flowError ? [] : flowPage?.records ?? []"
          :aria-busy="flowLoading"
          :empty-text="flowLoading ? '正在查询…' : flowError ? '流水暂不可用' : '本页暂无流水'"
          row-key="flowId"
          class="flow-table"
        >
          <el-table-column prop="flowId" label="流水 ID" min-width="105" />
          <el-table-column label="流水类型" min-width="108">
            <template #default="{ row }">{{ flowTypes[row.flowType] }}</template>
          </el-table-column>
          <el-table-column label="结算说明" min-width="165">
            <template #default="{ row }">
              {{ row.flowType === 'BUY_SETTLEMENT' ? '从冻结款扣除' : row.flowType === 'SELL_SETTLEMENT' ? '净收入转入可用' : '—' }}
            </template>
          </el-table-column>
          <el-table-column prop="executionId" label="成交 ID" min-width="115" />
          <el-table-column label="关联委托" min-width="108">
            <template #default="{ row }">
              <RouterLink v-if="row.orderId" :to="{ name: 'orders', query: { orderId: row.orderId } }">{{ row.orderId }}</RouterLink>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column v-for="(label, field) in { amount: '可用变动（元）', settlementAmount: '结算金额（元）', balanceBefore: '可用前（元）', balanceAfter: '可用后（元）', frozenBefore: '冻结前（元）', frozenAfter: '冻结后（元）' }"
                           :key="field" :label="label" align="right" min-width="150">
            <template #default="{ row }">{{ field === 'settlementAmount' && !row[field] ? '—' : formatMoney(row[field]) }}</template>
          </el-table-column>
          <el-table-column label="发生时间" min-width="220">
            <template #default="{ row }">{{ row.createTime.replace('T', ' ') }}</template>
          </el-table-column>
          <el-table-column prop="requestId" label="请求 ID" min-width="316" />
        </el-table>
        <el-button v-if="!flowLoading && flowPage?.page > 1 && flowPage.records.length === 0"
                   @click="loadFlows(1, pageSize)">返回第一页</el-button>
        <el-pagination
          v-if="flowPage"
          class="pagination"
          background
          layout="total, sizes, prev, pager, next"
          :current-page="pageNumber"
          :page-size="pageSize"
          :page-sizes="pageSizes"
          :total="flowPage.total"
          @update:current-page="loadFlows($event, pageSize)"
          @update:page-size="loadFlows(1, $event)"
        />
      </section>
    </template>

    <el-dialog :model-value="Boolean(dialog)" :title="title" width="min(460px, calc(100vw - 36px))"
               @update:model-value="dismissDialog">
      <template v-if="dialog === 'initialize'">
        <p>初始资金为 {{ formatMoney(INITIAL_FUND_AMOUNT) }} 元，每个证券账户只可初始化一次。</p>
        <p>全部为虚拟资金，不涉及真实支付。</p>
      </template>
      <template v-else-if="dialog === 'recovery' && recovery">
        <p>{{ flowTypes[recovery.flowType] }} {{ formatMoney(recovery.amount) }} 元</p>
        <p class="request-id">原请求 ID {{ recovery.requestId }}</p>
      </template>
      <div v-else>
        <el-form label-position="top" @submit.prevent="confirm">
          <el-form-item label="金额（元）" :error="validation">
            <el-input v-model="amount" type="textarea" :rows="1" resize="none" inputmode="decimal"
                      autocomplete="off" placeholder="输入金额，最多两位小数" />
          </el-form-item>
          <el-button v-if="dialog === 'WITHDRAW'" text :disabled="balances?.availableBalance === '0.00'"
                     @click="amount = balances.availableBalance">全部转出</el-button>
          <p v-if="normalized && !validation">确认办理{{ flowTypes[dialog] }} {{ formatMoney(normalized) }} 元。</p>
        </el-form>
      </div>
      <template #footer>
        <el-button @click="dismissDialog">取消</el-button>
        <el-button type="primary"
                   :disabled="submitting || pending.busy || Boolean(pending.error) || (dialog !== 'initialize' && dialog !== 'recovery' && (!normalized || Boolean(validation)))"
                   @click="confirm">{{ dialog === 'initialize' ? '确认初始化' : dialog === 'recovery' ? '确认重试' : '确认提交' }}</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.fund-page {
  display: grid;
  gap: 20px;
}

.fund-card {
  min-width: 0;
  padding: 24px;
}

.fund-card p {
  line-height: 1.65;
}

.account-link {
  color: #1d539b;
  white-space: nowrap;
}

.section-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.balance-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
  margin-block: 22px;
}

.balance-grid div {
  background: #f4f7fc;
  border-radius: 8px;
  padding: 16px;
}

.balance-grid dt,
.flow-detail dt {
  color: #52637b;
}

.balance-grid dd {
  margin: 8px 0 0;
  font-size: clamp(17px, 2vw, 27px);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.balance-grid dd span {
  font-size: 13px;
  font-weight: 400;
}

.flow-detail {
  display: grid;
  grid-template-columns: max-content 1fr;
  gap: 8px 16px;
}

.flow-detail dd {
  margin: 0;
  overflow-wrap: anywhere;
}

.request-id {
  overflow-wrap: anywhere;
}

.flow-table,
.flow-status {
  margin-top: 14px;
}

.pagination {
  margin-top: 18px;
  flex-wrap: wrap;
  gap: 8px;
}

@media (max-width: 650px) {
  .balance-grid {
    grid-template-columns: 1fr;
  }

  .fund-card {
    padding: 16px;
  }
}
</style>
