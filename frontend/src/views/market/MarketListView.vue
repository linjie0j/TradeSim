<script setup>
import { onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { findSecurities } from '../../api/security'
import { boards, exchanges, listingLabels } from '../../utils/marketData'

const router = useRouter()
const filters = reactive({ keyword: '', exchange: '', board: '' })
const page = ref(1)
const pageSize = ref(20)
const records = ref([])
const total = ref(0)
const loading = ref(true)
const errorMessage = ref('')
let timer
let requestId = 0

async function loadPage() {
  clearTimeout(timer)
  const id = ++requestId
  loading.value = true
  errorMessage.value = ''
  const params = { pageNum: page.value, pageSize: pageSize.value }
  const keyword = filters.keyword.trim()
  if (keyword) params.keyword = keyword
  if (filters.exchange) params.exchange = filters.exchange
  if (filters.board) params.board = filters.board

  try {
    const result = await findSecurities(params)
    if (id !== requestId) return
    total.value = result.total
    const last = Math.max(1, Math.ceil(total.value / pageSize.value))
    if (page.value > last) {
      page.value = last
      return loadPage()
    }
    records.value = result.records
  } catch (error) {
    if (id === requestId) {
      records.value = []
      errorMessage.value = error.message
    }
  } finally {
    if (id === requestId) loading.value = false
  }
}

function search() {
  page.value = 1
  loadPage()
}

function scheduleSearch() {
  clearTimeout(timer)
  requestId++
  loading.value = true
  timer = setTimeout(search, 280)
}

function changePage(value) {
  if (value === page.value || loading.value) return
  page.value = value
  loadPage()
}

function changeSize(value) {
  if (value === pageSize.value) return
  pageSize.value = value
  search()
}

const detailLink = row => ({ name: 'market-detail', params: { securityId: row.securityId } })
const openDetail = row => router.push(detailLink(row))

onMounted(loadPage)
onBeforeUnmount(() => {
  clearTimeout(timer)
  requestId++
})
</script>

<template>
  <div class="market-page">
    <header class="page-heading">
      <h1>证券行情</h1>
    </header>
    <section class="surface market-panel" aria-label="沪深 A 股证券列表">
      <form class="filter-row" @submit.prevent="search">
        <el-input v-model="filters.keyword" clearable maxlength="64"
          placeholder="搜索证券代码或名称" aria-label="搜索证券代码或名称" @input="scheduleSearch" />
        <el-select v-model="filters.exchange" aria-label="交易所" @change="search">
          <el-option label="全部市场" value="" />
          <el-option v-for="(label, value) in exchanges" :key="value" :label="label" :value="value" />
        </el-select>
        <el-select v-model="filters.board" aria-label="板块" @change="search">
          <el-option label="全部板块" value="" />
          <el-option v-for="(label, value) in boards" :key="value" :label="label" :value="value" />
        </el-select>
        <el-button type="primary" native-type="submit">搜索</el-button>
      </form>
      <div v-if="errorMessage" class="query-error" role="alert">
        <p>{{ errorMessage }}</p>
        <el-button @click="loadPage">重试</el-button>
      </div>
      <el-table v-else v-loading="loading" :data="records" row-key="securityId" class="security-table"
        :empty-text="loading ? '正在查询证券…' : '没有符合条件的证券'" @row-click="openDetail">
        <el-table-column label="证券代码" min-width="102">
          <template #default="{ row }"><span class="security-code">{{ row.code }}</span></template>
        </el-table-column>
        <el-table-column label="证券名称" min-width="130">
          <template #default="{ row }"><RouterLink :to="detailLink(row)" @click.stop>{{ row.name }}</RouterLink></template>
        </el-table-column>
        <el-table-column label="交易所" min-width="145">
          <template #default="{ row }">{{ exchanges[row.exchange] }}</template>
        </el-table-column>
        <el-table-column label="板块" min-width="86">
          <template #default="{ row }">{{ boards[row.board] }}</template>
        </el-table-column>
        <el-table-column label="上市状态" min-width="98">
          <template #default="{ row }">{{ listingLabels[row.listingStatus] }}</template>
        </el-table-column>
      </el-table>
      <div v-if="!errorMessage" class="pagination-row">
        <span aria-live="polite">共 {{ total.toLocaleString('zh-CN') }} 只证券</span>
        <el-pagination :current-page="page" :page-size="pageSize" :page-sizes="[10, 20, 50, 100]"
          :total="total" :disabled="loading" layout="sizes, prev, pager, next"
          :pager-count="5" @update:current-page="changePage" @update:page-size="changeSize" />
      </div>
    </section>
  </div>
</template>

<style scoped>
.market-page { display: grid; gap: 18px; min-width: 0; }
.market-panel { padding: 22px; min-width: 0; }
.filter-row {
  display: grid;
  grid-template-columns: minmax(150px, 1fr) minmax(135px, 190px) minmax(100px, 150px) auto;
  gap: 12px;
  margin-bottom: 18px;
}
.security-table { width: 100%; }
.security-table :deep(.el-table__row) { cursor: pointer; }
.security-code { color: #324766; font-weight: 600; font-variant-numeric: tabular-nums; }
.pagination-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  padding-top: 18px;
  color: #596a80;
  font-size: 13px;
}
.query-error { color: #b62e3a; }
@media (max-width: 800px) {
  .market-panel { padding: 14px; }
  .filter-row { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); }
  .filter-row > :first-child { grid-column: 1 / -1; }
  .pagination-row :deep(.el-pagination) { flex-wrap: wrap; height: auto; row-gap: 8px; }
}
</style>
