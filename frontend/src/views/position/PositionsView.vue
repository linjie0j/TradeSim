<script setup>
import { ref, watch, onUnmounted } from 'vue'
import { listPositions } from '../../api/position'
import { useAuth } from '../../composables/useAuth'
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
    const response = await listPositions(query)
    if (current()) data.value = validatePage(response, query, false)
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
  <h1>证券持仓</h1><RouterLink style="font-size:13px" to="/portfolio">查看持仓盈亏 →</RouterLink>
  <el-card shadow="never">
    <form @submit.prevent="load()">
      <el-input v-model.trim="filters.securityId" clearable placeholder="证券 ID" maxlength="19" />
      <el-button type="primary" native-type="submit">查询</el-button>
    </form>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <el-table v-else v-loading="busy" :data="data?.records || []" empty-text="暂无证券持仓">
      <el-table-column prop="securityCode" label="证券代码" min-width="115" />
      <el-table-column prop="securityName" label="证券名称" min-width="115" />
      <el-table-column prop="totalQuantity" label="总数量" min-width="115" />
      <el-table-column prop="availableQuantity" label="可卖数量" min-width="115" />
      <el-table-column prop="frozenQuantity" label="冻结数量" min-width="115" />
      <el-table-column prop="t1LockedQuantity" label="T+1 锁定" min-width="115" />
      <el-table-column prop="costAmount" label="成本金额" min-width="115" />
      <el-table-column prop="averageCost" label="平均成本" min-width="115" />
      <el-table-column label="操作" fixed="right" width="92">
        <template #default="{ row }">
          <el-button type="primary" link :disabled="row.availableQuantity === '0'"
            @click="$router.push({ name: 'trade', query: { securityId: row.securityId, side: 'SELL' } })">卖出</el-button>
        </template>
      </el-table-column>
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
