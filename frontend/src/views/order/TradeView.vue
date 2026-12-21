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
import { getPosition } from '../../api/position'
import { latest, valid } from '../../utils/portfolio'
import { matchesOrder, orderInput, statusText, resource, validQuote, validSellQuote } from '../../utils/orderContract'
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
const side = ref('BUY')
const selling = computed(() => side.value === 'SELL')
const action = computed(() => selling.value ? '卖出' : '买入')
const position = ref(null), positionError = ref(''), reading = ref(false)
const startRead = latest(() => identityVersion.value)
const startQuote = latest(() => identityVersion.value)
const holdings = computed(() => selling.value && quote.value ? quote.value : position.value)
const fields = { totalQuantity: '总持仓', availableQuantity: '可卖', frozenQuantity: '冻结', t1LockedQuantity: 'T+1 锁定' }
const input = computed(() => orderInput(stock.value, price.value, quantity.value, side.value, position.value))
const all = computed(() => position.value?.availableQuantity || '0')
const canUseAll = computed(() => !!orderInput(stock.value, '1', all.value, 'SELL', position.value))

async function readPosition() {
  const current = startRead()
  position.value = null
  positionError.value = ''
  reading.value = false
  const id = stock.value?.securityId
  if (!id || state.value !== 'active') return
  reading.value = true
  try {
    const row = await getPosition(id)
    if (!current()) return
    if (!valid(row, false) || row.securityId !== id) throw new Error('持仓响应不匹配')
    position.value = row
  } catch (e) {
    if (current() && e.code !== 1009) positionError.value = e.message
  } finally { if (current()) reading.value = false }
}
watch([stock, state, () => account.value?.id], readPosition, { flush: 'sync' })
watch(side, () => {
  success.value = null
  price.value = ''
  quantity.value = stock.value?.board === 'STAR' ? '200' : '100'
  readPosition()
}, { flush: 'sync' })
const rule = computed(() => ({ STAR: '200 股起，逐股递增，最多 10 万股', CHINEXT: '100 股的整数倍，最多 30 万股',
  MAIN: '100 股的整数倍，最多 100 万股' })[stock.value?.board])
const ready = computed(() => state.value === 'active' && input.value && quote.value?.canSubmit && quote.value.targetTradeDate
  && (!selling.value || (!reading.value && !positionError.value && !!position.value))
  && !storageError.value && !pending.value && !busy.value)
const hint = computed(() => {
  if (previewing.value) return '预估中…'
  if (previewError.value) return previewError.value
  if (quote.value?.reasonMessage) return quote.value.reasonMessage
  if (selling.value && stock.value && !reading.value && !positionError.value && all.value === '0') return '暂无可卖股份，请核对冻结及 T+1 锁定数量。'
  return quote.value?.canSubmit ? '当前可提交，以最终受理结果为准。' : '请选择证券并输入有效价格与数量。'
})
const metrics = computed(() => selling.value
  ? { orderAmount: '预计成交金额', estimatedCommission: '预计佣金', estimatedNetProceeds: '预计净收入' }
  : { orderAmount: '委托金额', estimatedFee: '预计手续费', frozenAmount: '需冻结资金' })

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
  success.value = null
  notice.value = ''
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

watch(() => route.query, query => {
  const id = query.securityId
  side.value = query.side === 'SELL' ? 'SELL' : 'BUY'
  stockId.value = isSecurityId(id) ? id : ''
  select(stockId.value)
  search()
}, { immediate: true })

function estimate() {
  revision++
  const current = startQuote()
  const direction = side.value
  clearTimeout(timer)
  quote.value = null
  previewError.value = ''
  confirming.value = null
  previewing.value = false
  const snapshot = input.value
  if (!snapshot || state.value !== 'active' || (selling.value && (reading.value || positionError.value))) return
  previewing.value = true
  timer = setTimeout(async () => {
    try {
      const result = await previewOrder(snapshot, direction)
      if (!current()) return
      if (direction === 'SELL' ? !validSellQuote(result, snapshot)
        : !validQuote(result) || !isFundBalance(result.availableBalance) || typeof result.canSubmit !== 'boolean') throw new Error('预估响应异常，请重试。')
      quote.value = result
    } catch (e) {
      if (current()) previewError.value = e.message
    } finally { if (current()) previewing.value = false }
  }, 280)
}
watch([input, state, side, reading, positionError, () => account.value?.id, identityVersion], estimate, { flush: 'sync' })
onScopeDispose(() => { disposed = true; startRead(); startQuote(); revision++; selection++; lookup++; clearTimeout(timer) })

function confirm(recovery) {
  if (recovery ? !pending.value : !ready.value) return
  confirming.value = { recovery, side: recovery ? pending.value.side : side.value, input: recovery ? pending.value.input : input.value,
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
    op = recovery ? intent.original : saveOrder(userId, accountId, intent.input, intent.side)
    if (!sameOrder(op)) throw new Error('原委托已变化，请重新核对。')
    pending.value = op
    const row = await submitOrder(op)
    if (!current()) return
    if (!matchesOrder(row, op)) throw new Error('委托回执不匹配。')
    clearOrder(op)
    if (intent.revision === revision) {
      success.value = row
      price.value = ''
    }
    await load()
  } catch (e) {
    if (!current()) return
    const rejected = e.businessResponse && [400, 404, 409].includes(e.status)
      && ![4009, 4012].includes(e.code)
    if (op && !recovery && rejected) {
      try { clearOrder(op) } catch (failure) { storageError.value = failure.message }
    }
    if (intent.revision !== revision) return
    notice.value = e.code === 4009 ? '原键存在冲突，请人工核对委托历史。' : e.message
    if (e.code === 4012) await refreshUser().catch(() => null)
    if (e.code === 4013) await readPosition()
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
      <div><div class="eyebrow">LIMIT ORDER</div><h1>模拟交易</h1><RouterLink style="font-size:13px" to="/portfolio">资产总览 →</RouterLink></div>
      <RouterLink to="/orders">查看委托记录 →</RouterLink>
    </header>
    <el-alert v-if="notice || storageError" :title="storageError || notice" type="error" :closable="false" />
    <section v-if="pending" class="surface panel pending">
      <h2>委托结果待确认</h2>
      <p>{{ pending.side === 'SELL' ? '卖出' : '买入' }} · 证券 ID {{ pending.input.securityId }} · 限价 {{ pending.input.orderPrice }} 元 × {{ pending.input.orderQuantity }} 股</p>
      <p>请求标识 {{ pending.key }}</p>
      <p>请先核对委托记录。若上次未受理，重试可能首次下单。</p>
      <el-button type="warning" :disabled="busy || !account" @click="confirm(true)">使用原键重试</el-button>
    </section>
    <el-alert v-if="success" type="success" :closable="false"
      :title="(success.side === 'SELL' ? '卖出' : '买入') + '委托 ' + success.orderId + ' · ' + statusText(success)">
      {{ success.orderPrice }} 元 × {{ success.orderQuantity }} 股 · 目标日 {{ success.targetTradeDate }}
      · 初始冻结 {{ resource(success) }} · {{ success.status === 'PENDING' ? '仍在冻结' : '本单已无冻结' }}
      <RouterLink :to="{ name: 'orders', query: { orderId: success.orderId } }">查看委托</RouterLink>
    </el-alert>
    <section v-if="state !== 'active'" class="surface panel">
      <p v-if="state === 'loading'">正在核对账户…</p>
      <p v-else-if="state === 'notOpened'">尚未开户，请先 <RouterLink to="/account">开立证券账户</RouterLink>。</p>
      <p v-else-if="state === 'uninitialized'">尚未初始化资金，请前往 <RouterLink to="/funds">资金管理</RouterLink>。</p>
      <p v-else-if="state === 'error'">{{ queryError }} <el-button @click="load()">重试</el-button></p>
      <p v-else>账户已销户，可查看历史委托。</p>
    </section>
    <div v-else class="grid">
      <section class="surface panel">
        <el-radio-group v-model="side" :disabled="busy" aria-label="委托方向" class="switch">
          <el-radio-button value="BUY">买入</el-radio-button>
          <el-radio-button value="SELL">卖出</el-radio-button>
        </el-radio-group>
        <el-form label-position="top" :disabled="busy">
          <el-form-item label="委托证券">
            <el-select v-model="stockId" filterable remote :remote-method="search" @change="select"
              placeholder="输入证券代码或名称" @visible-change="open => open && search()">
              <el-option v-for="s in options" :key="s.securityId" :value="s.securityId" :label="s.code + ' · ' + s.name" />
            </el-select>
          </el-form-item>
          <p v-if="stockError" role="alert">{{ stockError }}
            <el-button @click="stockId ? select(stockId) : search()">重试</el-button>
          </p>
          <div v-if="stock" class="reference">
            <strong>{{ stock.name }} · {{ stock.code }} · {{ stock.exchange }} · {{ boards[stock.board] }}</strong>
            <div v-if="stock.currentStStatus !== 'NORMAL' || stock.listingStatus !== 'LISTED'">证券状态不支持委托</div>
            <div v-if="bar">已同步日线收盘 {{ bar.closePrice }} 元 · {{ bar.tradeDate }}</div>
            <div v-else>{{ barError || '正在读取历史行情…' }}</div>
          </div>
          <el-form-item label="委托价格（元）">
            <el-input v-model="price" inputmode="decimal" maxlength="11" placeholder="请输入限价，最多两位小数" />
          </el-form-item>
          <el-form-item label="委托数量（股）">
            <el-input v-model="quantity" inputmode="numeric" maxlength="8" placeholder="请输入股数" />
          </el-form-item>
          <div v-if="selling && stock">
            <el-button @click="readPosition" :disabled="reading">刷新持仓</el-button>
            <el-button :disabled="!canUseAll" @click="quantity = all">全部可卖</el-button>
            <span v-if="!reading && !positionError && !canUseAll">
              {{ all === '0' ? '暂无可卖股份' : '全部可卖量不符合板块步长、上限或整仓零股条件' }}
            </span>
            <p>仅持仓不足起点且全部可卖时可一次清仓，预计净收入须为正。</p>
          </div>
          <p class="muted">{{ rule }}</p>
          <p v-if="stock && price && !input" role="alert">请检查价格格式、数量范围及板块步长。</p>
        </el-form>
      </section>
      <section class="surface panel">
        <h2>{{ action }}预估</h2>
        <p v-if="reading">正在核对持仓…</p>
        <p v-else-if="positionError">{{ positionError }} <el-button @click="readPosition">重查持仓</el-button></p>
        <div v-else-if="stock" class="holdings">
          <div v-for="(name, key) in fields" :key="key">
            {{ name }}<strong>{{ holdings?.[key] || '0' }} 股</strong>
          </div>
        </div>
        <dl v-if="balances">
          <dt>可用资金</dt><dd>{{ formatMoney(quote?.availableBalance ?? balances.availableBalance) }} 元</dd>
          <dt>目标撮合日</dt><dd>{{ quote?.targetTradeDate || '—' }}</dd>
          <dt>已冻结资金</dt><dd>{{ formatMoney(balances.frozenBalance) }} 元</dd>
          <template v-for="(label, field) in metrics" :key="field">
            <dt>{{ label }}</dt><dd>{{ quote ? formatMoney(quote[field]) + ' 元' : '—' }}</dd>
          </template>
        </dl>
        <p role="status">{{ hint }}</p>
        <p v-if="selling">卖出仅冻结股份，成交前可用资金不增加。</p>
        <p class="muted">上海时间 09:30–11:30、13:00–15:00 可委托。下一实际交易日 15:00 截止撤单，收盘后等待日线同步，全成或不成。买入成交受 T+1 限制。模拟佣金不代表券商收费。</p>
        <el-button type="primary" :disabled="!ready" :loading="busy" @click="confirm(false)">提交{{ action }}委托</el-button>
        <el-button :disabled="!input || busy" @click="estimate">重新预估</el-button>
      </section>
    </div>
    <el-dialog :model-value="!!confirming" :title="confirming?.side === 'SELL' ? '确认限价卖出' : '确认限价买入'" width="min(440px, 94vw)" @close="confirming = null">
      <template v-if="confirming">
        <p>{{ confirming.recovery ? '证券 ID ' + confirming.input.securityId : stock.name + ' ' + stock.code }}</p>
        <p>限价 {{ confirming.input.orderPrice }} 元 × {{ confirming.input.orderQuantity }} 股</p>
        <p v-if="confirming.recovery">仅重试原请求。若此前未受理，本次可能首次冻结资金或股份。</p>
        <p v-else-if="selling">预计佣金 {{ quote.estimatedCommission }} 元，预计净收入 {{ quote.estimatedNetProceeds }} 元，冻结 {{ quote.estimatedFrozenQuantity }} 股。</p>
        <p v-else>预计手续费 {{ quote.estimatedFee }} 元，合计冻结 {{ quote.frozenAmount }} 元。</p>
        <p v-if="!confirming.recovery">目标撮合日 {{ quote.targetTradeDate }}，15:00 后不可撤单。未成交将解除冻结。</p>
      </template>
      <template #footer>
        <el-button @click="confirming = null">返回</el-button>
        <el-button type="primary" @click="send">确认提交</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.switch { margin-bottom: 20px; }
.holdings { display: grid; grid-template-columns: repeat(auto-fit,minmax(90px,1fr)); padding: 14px; gap: 12px; border-radius: 8px; background: #f2f7fd; }
.holdings strong { display: block; margin-top: 6px; color: #155bc1; }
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
