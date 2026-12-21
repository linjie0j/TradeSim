<script setup>
import { onScopeDispose, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { listOrders, getOrder, cancelOrder } from '../../api/order'
import { getSecurity } from '../../api/security'
import { getMyFunds } from '../../api/fund'
import { useAuth } from '../../composables/useAuth'
import { getPosition } from '../../api/position'
import { statusText as orderLabel, validOrder, resource } from '../../utils/orderContract'
import { formatMoney } from '../../utils/money'
import { isStringId } from '../../utils/apiContract'

const route = useRoute()
const { currentUser, refreshUser } = useAuth()
const page = ref(1), size = ref(10), total = ref(0), rows = ref([])
const side = ref(''), status = ref(''), dates = ref([]), names = ref({}), balances = ref(null)
const loading = ref(false), error = ref(''), note = ref(''), missing = ref(false)
const detail = ref(null), target = ref(null), sending = ref(false), detailError = ref('')
let version = 0, detailVersion = 0, disposed = false, timer
const stamp = value => value ? value.slice(0, 19).replace('T', ' ') : '—'
const statuses = { PENDING: '待处理', FILLED: '已成交', CANCELED: '已撤销', EXPIRED: '已到期未成交' }
const money = { orderAmount: '委托金额', estimatedFee: '预计手续费' }
const times = { createTime: '受理时间', expireTime: '撤单截止', closeTime: '关闭时间' }

async function label(id) {
  if (names.value[id]) return
  try {
    const s = await getSecurity(id)
    names.value[id] = s.name + ' · ' + s.code
  } catch { /* Historical orders are still usable when a quote cannot be loaded. */ }
}
async function load(first = false, silent = false) {
  const seq = ++version
  if (first) page.value = 1
  if (!silent) { loading.value = true; error.value = ''; missing.value = false }
  const params = { page: page.value, pageSize: size.value }
  if (side.value) params.side = side.value
  if (status.value) params.status = status.value
  if (dates.value?.length === 2) [params.startDate, params.endDate] = dates.value
  try {
    const result = await listOrders(params)
    if (seq !== version) return
    if (!Array.isArray(result.records) || !result.records.every(validOrder)
        || result.page !== params.page || result.pageSize !== params.pageSize
        || !Number.isSafeInteger(result.total)) throw new Error('委托列表格式异常，请重试。')
    rows.value = result.records
    total.value = result.total
    error.value = ''
    for (const id of new Set(rows.value.map(r => r.securityId))) label(id)
    if (target.value && !rows.value.some(r => r.orderId === target.value.orderId && r.canCancel)
        && detail.value?.orderId !== target.value.orderId) target.value = null
  } catch (e) {
    if (seq !== version) return
    missing.value = e.code === 2002
    error.value = e.message
    rows.value = []
    total.value = 0
  } finally { if (seq === version) loading.value = false }
}

async function inspect(id) {
  const seq = ++detailVersion
  detailError.value = ''
  try {
    const row = await getOrder(id)
    if (seq !== detailVersion) return
    if (!validOrder(row) || row.orderId !== id) throw new Error('委托详情异常。')
    detail.value = row
    label(row.securityId)
    if (!row.canCancel) target.value = null
  } catch (e) {
    if (seq === detailVersion) { detailError.value = e.message; detail.value = null }
  }
}

async function revoke() {
  const row = target.value
  if (!row?.canCancel || sending.value) return
  sending.value = true
  const uid = currentUser.value.id
  try {
    if ((await refreshUser())?.id !== uid || disposed) return
    const result = await cancelOrder(row.orderId)
    if (disposed) return
    if (!validOrder(result) || result.orderId !== row.orderId) throw new Error()
    note.value = '委托 ' + result.orderId + ' ' + orderLabel(result) + (result.status === 'FILLED' ? '，已完成结算。' : result.status === 'PENDING' ? '，等待撮合或结算，冻结仍保留。' : '，冻结已解除。')
    if (detail.value) detail.value = result
    if (result.status !== 'PENDING' && status.value === 'PENDING' && rows.value.length === 1 && page.value > 1) page.value--
  } catch {
    note.value = '撤单结果待确认，请核对最新详情。若仍可撤销，可再次申请。'
    if (!disposed) {
      await inspect(row.orderId)
      if (detail.value?.orderId === row.orderId) note.value = '重新查询结果 · ' + orderLabel(detail.value)
    }
  } finally {
    target.value = null
    sending.value = false
    if (!disposed) refresh(row.securityId)
  }
}

const shares = ref('')
let refreshId = 0
async function refresh(id) {
  load()
  const seq = ++refreshId
  shares.value = ''
  const [cash, holding] = await Promise.allSettled([getMyFunds(), id ? getPosition(id) : null])
  if (disposed || seq !== refreshId) return
  balances.value = cash.value ?? null
  if (id) shares.value = holding.value
    ? (names.value[id] || id) + ' · 可卖 ' + holding.value.availableQuantity + ' 股 · 冻结 ' + holding.value.frozenQuantity + ' 股'
    : holding.reason?.code === 1009 ? '该证券暂无持仓' : '持仓刷新失败，请在持仓页重查'
}
function closeDetail() { detailVersion++; detail.value = null }
watch(() => route.query.orderId, id => {
  if (isStringId(id)) inspect(id)
}, { immediate: true })
onMounted(() => {
  refresh()
  timer = setInterval(() => {
    if (document.hidden || sending.value || loading.value) return
    if (rows.value.some(r => r.status === 'PENDING')) load(false, true)
    if (detail.value?.status === 'PENDING') inspect(detail.value.orderId)
  }, 10000)
})
onScopeDispose(() => { disposed = true; clearInterval(timer); version++; detailVersion++ })
</script>

<template>
  <div class="orders">
    <header class="page-heading">
      <div><div class="eyebrow">ORDERS</div><h1>交易委托</h1><RouterLink style="font-size:13px" to="/portfolio">资产总览 →</RouterLink></div>
      <RouterLink to="/trade"><el-button type="primary">模拟交易</el-button></RouterLink>
    </header>
    <p v-if="balances" class="muted">可用 {{ formatMoney(balances.availableBalance) }} 元 · 冻结 {{ formatMoney(balances.frozenBalance) }} 元</p>
    <p v-if="shares">{{ shares }}</p>
    <p v-if="rows.some(r => r.expiryPending)">等待行情同步或系统结算，截止后不可撤单，冻结资源仍保留。</p>
    <el-alert v-if="note" :title="note" type="info" @close="note = ''" />
    <el-alert v-if="detailError" :title="detailError" type="error" @close="detailError = ''" />
    <section class="surface panel">
      <div class="filters">
        <el-select v-model="side" clearable placeholder="全部方向" style="width: 130px" @change="load(true)">
          <el-option label="买入" value="BUY" /><el-option label="卖出" value="SELL" />
        </el-select>
        <el-select v-model="status" clearable placeholder="全部状态" aria-label="委托状态" style="width: 216px" @change="load(true)">
          <el-option v-for="(title, value) in statuses" :key="value" :value="value" :label="title" />
        </el-select>
        <el-date-picker v-model="dates" type="daterange" value-format="YYYY-MM-DD" start-placeholder="开始日期"
          end-placeholder="结束日期" range-separator="至" @change="load(true)" />
        <el-button @click="refresh()">刷新</el-button>
      </div>
      <div v-if="error" role="alert">
        <p v-if="missing">尚未开立模拟证券账户。<RouterLink to="/account">前往开户</RouterLink></p>
        <p v-else>{{ error }} <el-button @click="refresh()">重试</el-button></p>
      </div>
      <template v-else>
        <el-table v-loading="loading" :data="rows" row-key="orderId" empty-text="暂无符合条件的委托">
          <el-table-column label="方向" width="72">
            <template #default="{ row }">{{ row.side === 'SELL' ? '卖出' : '买入' }}</template>
          </el-table-column>
          <el-table-column label="证券 / 委托号" min-width="168">
            <template #default="{ row }">
              <strong>{{ names[row.securityId] || '证券 ' + row.securityId }}</strong><br />
              <small>#{{ row.orderId }}</small>
            </template>
          </el-table-column>
          <el-table-column label="提交日 / 目标日" min-width="166">
            <template #default="{ row }">{{ row.tradeDate }}<br />{{ row.targetTradeDate || '—' }}</template>
          </el-table-column>
          <el-table-column label="限价 × 股数" min-width="135" align="right">
            <template #default="{ row }">{{ row.orderPrice }} × {{ row.orderQuantity }}</template>
          </el-table-column>
          <el-table-column label="金额 / 预计佣金" min-width="148" align="right">
            <template #default="{ row }">{{ formatMoney(row.orderAmount) }}<br />{{ formatMoney(row.estimatedFee) }}</template>
          </el-table-column>
          <el-table-column label="初始冻结 / 当前占用" min-width="140" align="right">
            <template #default="{ row }">{{ resource(row) }}<br />{{ row.status === 'PENDING' ? '仍冻结' : '无占用' }}</template>
          </el-table-column>
          <el-table-column label="状态" min-width="165">
            <template #default="{ row }">
              <el-tag :type="row.expiryPending ? 'warning' : row.canCancel ? 'primary' : 'info'">{{ orderLabel(row) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" fixed="right" width="128">
            <template #default="{ row }">
              <el-button link type="primary" @click="inspect(row.orderId)">详情</el-button>
              <el-button v-if="row.canCancel" link type="danger" @click="target = row">撤单</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-pagination background layout="total, sizes, prev, pager, next" :page-sizes="[10, 20, 50, 100]"
          :total="total" :current-page="page" :page-size="size"
          @size-change="value => { size = value; load(true) }" @current-change="value => { page = value; load() }" />
      </template>
    </section>
    <el-drawer :model-value="!!detail" title="委托详情" size="min(460px, 96vw)" @close="closeDetail">
      <template v-if="detail">
        <h2>{{ names[detail.securityId] || '证券 ' + detail.securityId }}</h2>
        <p>限价{{ detail.side === 'SELL' ? '卖出' : '买入' }} · {{ orderLabel(detail) }}</p>
        <dl>
          <dt>提交日 / 目标日</dt><dd>{{ detail.tradeDate }} / {{ detail.targetTradeDate || '—' }}</dd>
          <dt>初始冻结</dt><dd>{{ resource(detail) }} · {{ detail.status === 'PENDING' ? '仍冻结' : '无占用' }}</dd>
          <dt>委托号</dt><dd>{{ detail.orderId }}</dd>
          <dt>限价 × 股数</dt><dd>{{ detail.orderPrice }} × {{ detail.orderQuantity }}</dd>
          <template v-for="(title, field) in money" :key="field">
            <dt>{{ title }}</dt><dd>{{ formatMoney(detail[field]) }} 元</dd>
          </template>
          <template v-for="(title, field) in times" :key="field">
            <dt>{{ title }}</dt><dd>{{ stamp(detail[field]) }}</dd>
          </template>
        </dl>
        <p class="muted">原请求标识 {{ detail.requestId }}</p>
        <el-button @click="inspect(detail.orderId)">刷新详情</el-button>
        <el-button v-if="detail.canCancel" type="danger" plain @click="target = detail">撤单</el-button>
      </template>
    </el-drawer>
    <el-dialog :model-value="!!target" title="确认撤单" width="min(440px, 94vw)" @close="target = null">
      <p v-if="target">委托 #{{ target.orderId }} · {{ names[target.securityId] || target.securityId }}。撤单成功将释放 {{ target.side === 'SELL' ? target.orderQuantity + ' 股' : formatMoney(target.frozenAmount) + ' 元' }}。目标日 15:00 起不可撤单。</p>
      <template #footer>
        <el-button :disabled="sending" @click="target = null">返回</el-button>
        <el-button type="danger" :loading="sending" @click="revoke">确认撤单</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.orders { display: grid; grid-template-columns: minmax(0, 1fr); gap: 16px; }
.panel { min-width: 0; padding: 20px; }
.filters { display: flex; gap: 12px; flex-wrap: wrap; margin-bottom: 20px; }
.filters :deep(.el-date-editor) { max-width: 340px; }
.el-pagination { margin-top: 18px; overflow: auto; }
dl { display: grid; grid-template-columns: auto 1fr; gap: 18px; }
dd { text-align: right; margin: 0; font-variant-numeric: tabular-nums; }
p { line-height: 1.7; overflow-wrap: anywhere; }
</style>
