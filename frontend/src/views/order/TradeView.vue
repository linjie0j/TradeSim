<script setup>
import { computed, onScopeDispose, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useAuth } from '../../composables/useAuth'
import { useFund } from '../../composables/useFund'
import { getMyAccount } from '../../api/account'
import { findSecurities, getLatestDailyBar, getSecurity } from '../../api/security'
import { previewOrder, submitOrder } from '../../api/order'
import { boards, isSecurityId } from '../../utils/marketData'
import { formatMoney, isFundBalance } from '../../utils/money'
import { matchesOrder, orderInput, orderLabel, validQuote } from '../../utils/orderContract'
import { clearOrder, lockOrder, readOrder, sameOrder, saveOrder } from '../../utils/pendingOrderOperation'

const route = useRoute()
const { currentUser, refreshUser, identityVersion } = useAuth()
const { state, account, balances, queryError, load } = useFund({ includeFlows: false })
const price = ref(''), quantity = ref('100'), stock = ref(null), bar = ref(null)
const options = ref([]), stockId = ref(''), stockError = ref(''), barError = ref('')
const quote = ref(null), previewError = ref(''), previewing = ref(false)
const pending = ref(null), storageError = ref(''), confirming = ref(null)
const busy = ref(false), notice = ref(''), success = ref(null)
let lookup = 0, selection = 0, revision = 0, timer, disposed = false
const input = computed(() => orderInput(stock.value, price.value, quantity.value))
const rule = computed(() => ({ STAR: '200 股起，逐股递增，最多 10 万股', CHINEXT: '100 股的整数倍，最多 30 万股',
  MAIN: '100 股的整数倍，最多 100 万股' })[stock.value?.board])
const ready = computed(() => state.value === 'active' && input.value && quote.value?.canSubmit
  && !storageError.value && !pending.value && !busy.value)
const metrics = { orderAmount: '委托金额', estimatedFee: '预计手续费', frozenAmount: '需冻结资金' }

function restore() {
  pending.value = null
  storageError.value = ''
  if (!account.value || !currentUser.value) return
  try { pending.value = readOrder(currentUser.value.id, account.value.id) }
  catch (e) { storageError.value = e.message }
}
watch([account, currentUser], restore, { immediate: true })

async function search(keyword = '') {
  const version = ++lookup
  try {
    const result = await findSecurities({ pageNum: 1, pageSize: 20, keyword: keyword.trim() || undefined })
    if (version === lookup) {
      options.value = result.records
      stockError.value = ''
    }
  } catch (e) { if (version === lookup) stockError.value = e.message }
}

async function select(id) {
  const version = ++selection
  stock.value = null
  bar.value = null
  stockError.value = barError.value = price.value = ''
  if (!id) return
  try {
    const row = await getSecurity(id)
    if (version !== selection) return
    stock.value = row
    quantity.value = row.board === 'STAR' ? '200' : '100'
    try {
      const data = await getLatestDailyBar(id)
      if (version === selection) bar.value = data
    } catch (e) {
      if (version === selection) barError.value = e.code === 3003 ? '暂无日线，请手动输入限价' : e.message
    }
  } catch (e) { if (version === selection) stockError.value = e.message }
}

watch(() => route.query.securityId, id => {
  stockId.value = isSecurityId(id) ? id : ''
  select(stockId.value)
  search()
}, { immediate: true })

function estimate() {
  const version = ++revision
  clearTimeout(timer)
  quote.value = null
  previewError.value = ''
  confirming.value = null
  previewing.value = false
  const snapshot = input.value
  if (!snapshot || state.value !== 'active') return
  previewing.value = true
  timer = setTimeout(async () => {
    try {
      const result = await previewOrder(snapshot)
      if (version !== revision) return
      if (!validQuote(result) || !isFundBalance(result.availableBalance)
          || typeof result.canSubmit !== 'boolean') throw new Error('预估响应异常，请重试。')
      quote.value = result
    } catch (e) {
      if (version === revision) previewError.value = e.message
    } finally { if (version === revision) previewing.value = false }
  }, 280)
}
watch([input, state], estimate, { flush: 'sync' })
onScopeDispose(() => { disposed = true; revision++; selection++; lookup++; clearTimeout(timer) })

function confirm(recovery) {
  if (recovery ? !pending.value : !ready.value) return
  confirming.value = { recovery, input: recovery ? pending.value.input : input.value,
    accountId: account.value.id, userId: currentUser.value.id, identity: identityVersion.value,
    original: pending.value, revision }
}

async function send() {
  const intent = confirming.value
  if (busy.value || !intent) return
  busy.value = true
  confirming.value = null
  notice.value = ''
  success.value = null
  const { userId, accountId, recovery } = intent
  const current = () => !disposed && identityVersion.value === intent.identity
    && currentUser.value?.id === userId && account.value?.id === accountId
  let unlock, op
  try {
    unlock = lockOrder(userId, accountId)
    if ((await refreshUser())?.id !== userId || (await getMyAccount()).id !== accountId || !current()) {
      throw new Error('身份或账户已变化，未发送。')
    }
    if (!recovery && intent.revision !== revision) throw new Error('输入已变更，请重新预估。')
    op = recovery ? intent.original : saveOrder(userId, accountId, intent.input)
    if (!sameOrder(op)) throw new Error('原委托已变化，请重新核对。')
    pending.value = op
    const row = await submitOrder(op)
    if (!current()) return
    if (!matchesOrder(row, op)) throw new Error('委托回执不匹配。')
    clearOrder(op)
    success.value = row
    price.value = ''
    await load()
  } catch (e) {
    if (!current()) return
    const rejected = e.businessResponse && [400, 404, 409].includes(e.status)
      && ![4009, 4012].includes(e.code)
    if (op && !recovery && rejected) {
      try { clearOrder(op) } catch (failure) { storageError.value = failure.message }
    }
    notice.value = e.code === 4009 ? '原键存在冲突，请人工核对委托历史。' : e.message
    if (e.code === 4012) await refreshUser()
    if (!recovery) estimate()
  } finally {
    unlock?.()
    if (!disposed) { busy.value = false; restore() }
  }
}
</script>

<template>
  <div class="trade">
    <header class="page-heading">
      <div><div class="eyebrow">LIMIT ORDER</div><h1>模拟买入</h1></div>
      <RouterLink to="/orders">查看委托记录 →</RouterLink>
    </header>
    <el-alert v-if="notice || storageError" :title="storageError || notice" type="error" :closable="false" />
    <section v-if="pending" class="surface panel pending">
      <h2>委托结果待确认</h2>
      <p>证券 ID {{ pending.input.securityId }} · 限价 {{ pending.input.orderPrice }} 元 × {{ pending.input.orderQuantity }} 股</p>
      <p>请求标识 {{ pending.key }}</p>
      <p>请先核对委托记录。若上次未受理，重试可能首次下单。</p>
      <el-button type="warning" :disabled="busy" @click="confirm(true)">使用原键重试</el-button>
    </section>
    <el-alert v-if="success" type="success" :closable="false"
      :title="'委托 ' + success.orderId + ' · ' + orderLabel(success) + ' · 初始冻结 ' + formatMoney(success.frozenAmount) + ' 元'" />
    <section v-if="state !== 'active'" class="surface panel">
      <p v-if="state === 'loading'">正在核对账户…</p>
      <p v-else-if="state === 'notOpened'">尚未开户，请先 <RouterLink to="/account">开立证券账户</RouterLink>。</p>
      <p v-else-if="state === 'uninitialized'">尚未初始化资金，请前往 <RouterLink to="/funds">资金管理</RouterLink>。</p>
      <p v-else-if="state === 'error'">{{ queryError }} <el-button @click="load()">重试</el-button></p>
      <p v-else>账户已销户，可查看历史委托。</p>
    </section>
    <div v-else class="grid">
      <section class="surface panel">
        <h2>当日限价委托</h2>
        <el-form label-position="top" :disabled="busy">
          <el-form-item label="买入证券">
            <el-select v-model="stockId" filterable remote :remote-method="search" @change="select"
              placeholder="输入证券代码或名称" @visible-change="open => open && search()">
              <el-option v-for="s in options" :key="s.securityId" :value="s.securityId" :label="s.code + ' · ' + s.name" />
            </el-select>
          </el-form-item>
          <p v-if="stockError" role="alert">{{ stockError }}</p>
          <div v-if="stock" class="reference">
            <strong>{{ stock.name }} · {{ stock.code }} · {{ boards[stock.board] }}</strong>
            <div v-if="bar">历史收盘 {{ bar.closePrice }} 元 · {{ bar.tradeDate }}</div>
            <div v-else>{{ barError || '正在读取历史行情…' }}</div>
          </div>
          <el-form-item label="委托价格（元）">
            <el-input v-model="price" inputmode="decimal" maxlength="11" placeholder="请输入限价，最多两位小数" />
          </el-form-item>
          <el-form-item label="委托数量（股）">
            <el-input v-model="quantity" inputmode="numeric" maxlength="8" placeholder="请输入股数" />
          </el-form-item>
          <p class="muted">{{ rule }}</p>
          <p v-if="stock && price && !input" role="alert">请检查价格格式、数量范围及板块步长。</p>
        </el-form>
      </section>
      <section class="surface panel">
        <h2>资金预估</h2>
        <dl v-if="balances">
          <dt>可用资金</dt><dd>{{ formatMoney(quote?.availableBalance ?? balances.availableBalance) }} 元</dd>
          <dt>已冻结资金</dt><dd>{{ formatMoney(balances.frozenBalance) }} 元</dd>
          <template v-for="(label, field) in metrics" :key="field">
            <dt>{{ label }}</dt><dd>{{ quote ? formatMoney(quote[field]) + ' 元' : '—' }}</dd>
          </template>
        </dl>
        <p role="status">{{ previewing ? '预估中…' : previewError || quote?.reasonMessage || (quote?.canSubmit ? '当前可提交，以最终受理结果为准。' : '请选择证券并输入有效价格与数量。') }}</p>
        <p class="muted">上海时间 09:30–11:30、13:00–15:00。15:00 到期。手续费仅预估，不实际收取。</p>
        <el-button type="primary" :disabled="!ready" :loading="busy" @click="confirm(false)">提交买入委托</el-button>
        <el-button :disabled="!input || busy" @click="estimate">重新预估</el-button>
      </section>
    </div>
    <el-dialog :model-value="!!confirming" title="确认限价买入" width="min(440px, 94vw)" @close="confirming = null">
      <template v-if="confirming">
        <p>{{ confirming.recovery ? '证券 ID ' + confirming.input.securityId : stock.name + ' ' + stock.code }}</p>
        <p>限价 {{ confirming.input.orderPrice }} 元 × {{ confirming.input.orderQuantity }} 股</p>
        <p v-if="confirming.recovery">仅重试原请求。若此前未受理，本次可能首次冻结资金。</p>
        <p v-else>预计手续费 {{ quote.estimatedFee }} 元，合计冻结 {{ quote.frozenAmount }} 元。</p>
        <p>当日 15:00 到期，仅模拟冻结，不产生实际成交。</p>
      </template>
      <template #footer>
        <el-button @click="confirming = null">返回</el-button>
        <el-button type="primary" @click="send">确认提交</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.trade { display: grid; gap: 18px; }
.grid { display: grid; grid-template-columns: 1.1fr 1fr; gap: 20px; }
.panel { padding: clamp(16px, 3vw, 28px); min-width: 0; overflow-wrap: anywhere; }
h2 { margin: 0 0 20px; font-size: 18px; }
.reference { background: #f2f7fd; padding: 14px; margin-bottom: 18px; line-height: 1.8; border-radius: 8px; }
dl { display: grid; grid-template-columns: auto 1fr; gap: 18px; }
dd { margin: 0; text-align: right; font-weight: 600; font-variant-numeric: tabular-nums; }
dd:last-child { color: #155bc1; font-size: 19px; }
p { line-height: 1.65; }
.pending { border-left: 4px solid #d99a32; }
@media (max-width: 900px) { .grid { grid-template-columns: 1fr; } }
</style>
