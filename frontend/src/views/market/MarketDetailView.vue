<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { getDailyBars, getLatestDailyBar, getSecurity } from '../../api/security'
import WatchlistButton from '../../components/market/WatchlistButton.vue'
import DailyBarTable from '../../components/market/DailyBarTable.vue'
import DailyCandleChart from '../../components/market/DailyCandleChart.vue'
import {
  boards, changeTone, defaultHistoryRange, displayPercent, displayValue,
  exchanges, historyRangeError, isSecurityId, listingLabels, stLabels
} from '../../utils/marketData'

const route = useRoute()
const security = ref(null)
const latest = ref(null)
const bars = ref([])
const detailState = ref('loading')
const latestState = ref('loading')
const historyState = ref('idle')
const detailError = ref('')
const latestError = ref('')
const historyError = ref('')
const range = reactive({ startDate: '', endDate: '' })
let revision = 0
let historyRevision = 0
let lastQuery

const descending = computed(() => [...bars.value].reverse())
const latestTone = computed(() => changeTone(latest.value?.changePercent))
const quoteFields = [
  ['openPrice', '开盘（元）'], ['highPrice', '最高（元）'], ['lowPrice', '最低（元）'],
  ['preClosePrice', '前收（元）'], ['volume', '成交量（股）'], ['amount', '成交额（元）']
]

async function queryHistory(params) {
  const page = revision
  const request = ++historyRevision
  lastQuery = params
  historyState.value = 'loading'
  historyError.value = ''

  try {
    const data = await getDailyBars(route.params.securityId, params)
    if (page !== revision || request !== historyRevision) return
    bars.value = [...data].sort((a, b) => a.tradeDate.localeCompare(b.tradeDate))
    historyState.value = bars.value.length ? 'ready' : 'empty'
  } catch (error) {
    if (page !== revision || request !== historyRevision) return
    historyState.value = 'error'
    historyError.value = error.message
  }
}

function submitRange() {
  const error = historyRangeError(range.startDate, range.endDate)
  if (error) {
    historyError.value = error
    return
  }
  queryHistory({ ...range })
}

async function loadLatest(initial = false) {
  const page = revision
  latestState.value = 'loading'
  try {
    const bar = await getLatestDailyBar(route.params.securityId)
    if (page !== revision) return
    latest.value = bar
    latestState.value = 'ready'
  } catch (error) {
    if (page !== revision) return
    if (error.code === 3003) {
      latestState.value = 'empty'
    } else {
      latestError.value = error.message
      latestState.value = 'error'
    }
  }
  if ((initial || historyState.value === 'idle') && historyRevision === 0) {
    if (latest.value) Object.assign(range, defaultHistoryRange(latest.value.tradeDate))
    await queryHistory(latest.value ? { ...range } : undefined)
  }
}

async function loadDetail() {
  const page = ++revision
  historyRevision = 0
  security.value = null
  latest.value = null
  bars.value = []
  detailError.value = ''
  latestError.value = ''
  historyError.value = ''
  latestState.value = 'loading'
  historyState.value = 'idle'
  Object.assign(range, { startDate: '', endDate: '' })

  const id = route.params.securityId
  if (!isSecurityId(id)) {
    detailState.value = 'error'
    detailError.value = '证券 ID 无效'
    return
  }

  detailState.value = 'loading'
  try {
    const record = await getSecurity(id)
    if (page !== revision) return
    security.value = record
    detailState.value = 'ready'
  } catch (error) {
    if (page !== revision) return
    detailState.value = 'error'
    detailError.value = error.message
    return
  }
  await loadLatest(true)
}

watch(() => route.params.securityId, loadDetail, { immediate: true })
onBeforeUnmount(() => { revision++ })
</script>

<template>
  <div class="detail-page">
    <RouterLink v-if="route.query.from === 'watchlist'" class="back-link" to="/watchlist">← 返回自选证券</RouterLink>
    <RouterLink v-else class="back-link" :to="{ name: 'market' }">← 返回证券列表</RouterLink>
    <section v-if="detailState === 'loading'" class="surface panel" role="status">正在加载证券信息…</section>
    <section v-else-if="detailState === 'error'" class="surface panel" role="alert">
      <h1>{{ detailError }}</h1>
      <el-button v-if="isSecurityId(route.params.securityId) && detailError !== '证券不存在'" @click="loadDetail">重试</el-button>
    </section>
    <template v-else-if="security">
      <section class="surface panel">
        <header class="security-title">
          <div>
            <p>{{ exchanges[security.exchange] }} · {{ boards[security.board] }}</p>
            <h1>{{ security.name }} <span>{{ security.code }}</span></h1>
          </div>
          <div class="status-tags">
            <el-tag effect="plain" :type="security.listingStatus === 'LISTED' ? 'success' : 'info'">{{ listingLabels[security.listingStatus] }}</el-tag>
            <el-tag effect="plain" :type="security.currentStStatus === 'ST' ? 'danger' : 'info'">{{ stLabels[security.currentStStatus] }}</el-tag>
            <RouterLink :to="{ name: 'trade', query: { securityId: security.securityId } }">
              <el-button type="primary">模拟买入</el-button>
            </RouterLink>
            <WatchlistButton :key="security.securityId" :security="security" />
          </div>
        </header>
        <dl class="info-grid">
          <div><dt>上市日期</dt><dd>{{ displayValue(security.listDate) }}</dd></div>
          <div><dt>退市日期</dt><dd>{{ displayValue(security.delistDate) }}</dd></div>
          <div><dt>ST 状态确认日期</dt><dd>{{ displayValue(security.stStatusDate) }}</dd></div>
          <div><dt>最后同步时间</dt><dd><time :datetime="security.lastSyncTime">{{ displayValue(security.lastSyncTime?.replace('T', ' ')) }}</time></dd></div>
        </dl>
      </section>

      <section class="surface panel" aria-label="最新日线">
        <h2>最新日线</h2>
        <p v-if="latestState === 'loading'" class="muted" role="status">正在查询最新日线…</p>
        <p v-else-if="latestState === 'empty'" class="muted">该证券暂无日线行情。</p>
        <div v-else-if="latestState === 'error'" role="alert">
          <p>{{ latestError }}</p>
          <el-button @click="loadLatest()">重试</el-button>
        </div>
        <template v-else>
          <p class="quote-date">{{ latest.tradeDate }} · {{ latest.tradeStatus === 0 ? '停牌' : '正常交易' }}</p>
          <dl class="quote-grid">
            <div :class="latestTone"><dt>收盘（元）</dt><dd>{{ displayValue(latest.closePrice) }}</dd></div>
            <div :class="latestTone"><dt>涨跌幅</dt><dd>{{ displayPercent(latest.changePercent) }}</dd></div>
            <div v-for="[field, label] in quoteFields" :key="field">
              <dt>{{ label }}</dt><dd>{{ displayValue(latest[field]) }}</dd>
            </div>
          </dl>
        </template>
      </section>

      <section class="surface panel" aria-label="历史行情">
        <h2>历史行情</h2>
        <form class="date-query" @submit.prevent="submitRange">
          <label>开始日期 <input v-model="range.startDate" type="date" min="1000-01-01" max="9999-12-31"></label>
          <label>结束日期 <input v-model="range.endDate" type="date" min="1000-01-01" max="9999-12-31"></label>
          <el-button type="primary" native-type="submit" :loading="historyState === 'loading'">查询历史</el-button>
        </form>
        <p v-if="historyError" class="query-error" role="alert">{{ historyError }}</p>
        <p v-if="historyState === 'loading'" class="muted" role="status">正在查询历史行情…</p>
        <el-button v-else-if="historyState === 'error'" @click="queryHistory(lastQuery)">重试行情查询</el-button>
        <el-empty v-else-if="historyState === 'empty'" description="所选区间内没有实际日线" />
        <template v-else-if="historyState === 'ready'">
          <div class="chart-heading">
            <h3>日 K 线</h3>
            <span>红涨 · 绿跌 · 灰平</span>
          </div>
          <DailyCandleChart :bars="bars" />
          <DailyBarTable :bars="descending" />
        </template>
      </section>
    </template>
  </div>
</template>

<style scoped>
.detail-page { display: grid; gap: 18px; min-width: 0; }
.back-link { justify-self: start; font-size: 13px; }
.panel { padding: 22px; min-width: 0; }
.security-title { display: flex; justify-content: space-between; gap: 14px; flex-wrap: wrap; align-items: center; }
.security-title p, .quote-date { color: #526680; font-size: 13px; margin: 0 0 8px; }
.security-title h1 { margin: 0; font-size: 28px; color: #1b2d46; }
.security-title h1 span { font-size: .65em; color: #516d9b; font-variant-numeric: tabular-nums; }
.status-tags { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.info-grid, .quote-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 16px; margin: 20px 0 0; }
.info-grid dt, .quote-grid dt { font-size: 12px; color: #526680; margin-bottom: 8px; }
.info-grid dd, .quote-grid dd { margin: 0; overflow-wrap: anywhere; font-variant-numeric: tabular-nums; }
.quote-date { margin-top: 8px; }
.quote-grid > div { padding: 12px; background: #f3f6fa; border-radius: 6px; }
.quote-grid dd { font-weight: 650; }
.rise, .query-error { color: #b62e3a; }
.fall { color: #117550; }
.date-query { display: flex; align-items: end; flex-wrap: wrap; gap: 12px; margin: 16px 0; }
.date-query label { display: grid; gap: 5px; font-size: 13px; color: #42556f; }
.date-query input { padding: 4px 8px; height: 32px; border: 1px solid #c9d4e2; border-radius: 8px; background: white; color: #182438; }
.chart-heading { display: flex; justify-content: space-between; align-items: center; gap: 10px; }
.chart-heading h3 { margin: 0; font-size: 14px; }
.chart-heading span { color: #526680; font-size: 12px; }
@media (max-width: 1000px) {
  .info-grid, .quote-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 600px) {
  .panel { padding: 14px; }
  .security-title h1 { font-size: 24px; }
}
</style>
