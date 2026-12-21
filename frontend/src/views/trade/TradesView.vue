<script setup>
import { ref, watch, onUnmounted } from 'vue'
import { listTrades } from '../../api/trade'
import { useAuth } from '../../composables/useAuth'
import { settlement } from '../../utils/orderContract'
import { latest, validatePage } from '../../utils/portfolio'

const { identityVersion } = useAuth()
const start = latest(() => identityVersion.value)
const filters = ref({})
const page = ref(1)
const size = ref(20)
const data = ref(null)
const error = ref('')
const busy = ref(false)

async function load(n = 1) {
  const current = start()
  page.value = n
  const query = { page: n, pageSize: size.value }
  for (const [key, value] of Object.entries(filters.value)) if (value) query[key] = value
  busy.value = true
  error.value = ''
  data.value = null
  try {
    const response = await listTrades(query)
    if (current()) data.value = validatePage(response, query, true)
  } catch (e) {
    if (current()) error.value = e.code === 2002 ? '尚未开立证券账户' : e.message || '查询失败'
  } finally {
    if (current()) busy.value = false
  }
}

watch(identityVersion, () => {
  filters.value = {}
  load()
}, { immediate: true, flush: 'sync' })
onUnmounted(start)
</script>

<template>
  <h1>成交记录</h1><RouterLink style="font-size:13px" to="/portfolio?tab=realized">查看已实现盈亏 →</RouterLink>
  <el-card shadow="never">
    <form @submit.prevent="load()">
      <el-input v-model.trim="filters.securityId" clearable placeholder="证券 ID" maxlength="19" />
      <el-select v-model="filters.side" clearable placeholder="全部方向">
        <el-option label="买入" value="BUY" />
        <el-option label="卖出" value="SELL" />
      </el-select>
      <el-input v-model="filters.startDate" type="date" aria-label="起始日期" />
      <el-input v-model="filters.endDate" type="date" aria-label="结束日期" />
      <el-button type="primary" native-type="submit">查询</el-button>
    </form>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <el-table v-else v-loading="busy" :data="data?.records || []" empty-text="暂无成交记录">
      <el-table-column prop="marketTradeDate" label="行情日期" min-width="115" />
      <el-table-column prop="orderId" label="委托 ID" min-width="205" />
      <el-table-column prop="securityCode" label="证券代码" min-width="115" />
      <el-table-column prop="securityName" label="证券名称" min-width="115" />
      <el-table-column prop="side" label="方向" min-width="115" />
      <el-table-column prop="quantity" label="数量" min-width="115" />
      <el-table-column prop="price" label="成交价" min-width="115" />
      <el-table-column prop="amount" label="成交金额" min-width="115" />
      <el-table-column prop="commission" label="佣金" min-width="115" />
      <el-table-column label="实际结算（元）" min-width="165">
        <template #default="{ row }">{{ row.side === 'SELL' ? '净收入' : '支出' }} {{ settlement(row) }}</template>
      </el-table-column>
      <el-table-column prop="confirmedAt" label="确认时间" min-width="205" />
    </el-table>
    <el-pagination v-if="data" :current-page="page" v-model:page-size="size" :total="data.total"
      layout="total, sizes, prev, pager, next" :page-sizes="[10, 20, 50, 100]"
      @current-change="load" @size-change="load(1)" />
  </el-card>
</template>

<style scoped>
form { display: flex; flex-wrap: wrap; gap: 10px; margin-bottom: 18px }
form > :not(button) { width: 158px }
.el-pagination { margin-top: 18px; overflow-x: auto }
</style>
