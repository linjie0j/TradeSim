<script setup>
import { ref } from 'vue'
import { listItems, removeItem } from '../../api/watchlist'
import { boards, exchanges, listingLabels, stLabels } from '../../utils/marketData'

const pageSize = 20
const page = ref(1)
const total = ref(0)
const rows = ref([])
const loading = ref(false)
const removing = ref('')
const failure = ref('')

async function load(target = page.value) {
  if (loading.value) return
  page.value = target
  loading.value = true
  failure.value = ''
  try {
    let data = await listItems(target, pageSize)
    // 当前页最后一条被移除时，回到有效页。
    if (!data.records.length && target > 1) {
      page.value = Math.max(1, Math.ceil(data.total / pageSize))
      data = await listItems(page.value, pageSize)
    }
    rows.value = data.records
    total.value = data.total
  } catch (error) {
    failure.value = error.message
  } finally {
    loading.value = false
  }
}

async function remove(id) {
  if (removing.value || loading.value) return
  removing.value = id
  try {
    await removeItem(id)
    await load()
  } catch (error) {
    failure.value = '移除结果未确认，' + error.message
  } finally {
    removing.value = ''
  }
}

load()
</script>

<template>
  <header class="page-heading">
    <div>
      <div class="eyebrow">WATCHLIST</div>
      <h1>自选证券</h1>
      <p>最近加入的证券排在前面。证券状态变化后仍会保留在这里。</p>
    </div>
    <RouterLink to="/market">浏览证券行情 →</RouterLink>
  </header>
  <section class="surface watchlist">
    <p v-if="loading" role="status">正在加载自选证券…</p>
    <div v-else-if="failure" role="alert">
      <p>{{ failure }}</p>
      <el-button @click="load()">重试</el-button>
    </div>
    <el-empty v-else-if="!rows.length" description="暂无自选证券">
      <RouterLink to="/market">前往证券详情添加自选</RouterLink>
    </el-empty>
    <template v-else>
      <div class="scroll">
        <table>
          <thead>
            <tr><th>证券名称 / 代码</th><th>市场</th><th>板块</th><th>上市状态</th><th>ST 状态</th><th>操作</th></tr>
          </thead>
          <tbody>
            <tr v-for="item in rows" :key="item.securityId">
              <td>
                <RouterLink :to="{ name: 'market-detail', params: { securityId: item.securityId }, query: { from: 'watchlist' } }">
                  {{ item.name }} <small>{{ item.code }}</small>
                </RouterLink>
              </td>
              <td>{{ exchanges[item.exchange] }}</td>
              <td>{{ boards[item.board] }}</td>
              <td>{{ listingLabels[item.listingStatus] }}</td>
              <td>
                <el-tag effect="plain" :type="item.currentStStatus === 'ST' ? 'danger' : 'info'">
                  {{ stLabels[item.currentStStatus] }}
                </el-tag>
              </td>
              <td>
                <el-button text type="danger" :loading="removing === item.securityId"
                  :disabled="!!removing" @click="remove(item.securityId)">移除自选</el-button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="pagination">
        <span aria-live="polite">共 {{ total.toLocaleString('zh-CN') }} 只证券</span>
        <el-pagination :current-page="page" :page-size="pageSize" :total="total" :disabled="!!removing"
          layout="prev, pager, next" :pager-count="5" @current-change="load" />
      </div>
    </template>
  </section>
</template>

<style scoped>
.watchlist { padding: 22px; min-width: 0; margin-top: 20px; }
.scroll { overflow-x: auto; }
table { width: 100%; text-align: left; border-collapse: collapse; white-space: nowrap; font-size: 14px; }
td, th { padding: 14px 12px; border-bottom: 1px solid #e8edf4; }
th { background: #f5f8fc; color: #526680; }
small { display: block; margin-top: 4px; color: #526680; font-variant-numeric: tabular-nums; }
.pagination {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  margin-top: 18px;
  gap: 10px;
  font-size: 13px;
  color: #526680;
}
.el-pagination { max-width: 100%; overflow-x: auto; }
.page-heading { flex-wrap: wrap; }
@media (max-width: 600px) { .watchlist { padding: 12px; } }
</style>
