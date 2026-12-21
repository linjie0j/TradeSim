<script setup>
import { computed, ref, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { usePortfolio } from '../../composables/usePortfolio'
import { decimal,rate,period,rangeOK,labels,reasons,stamp,tone } from '../../utils/portfolioFormat'
import { metrics,historyOptions,ring,slices } from '../../utils/portfolioChart'
import PortfolioSummary from './PortfolioSummary.vue'
import PortfolioChart from './PortfolioChart.vue'
import QueryState from './QueryState.vue'

const summary=usePortfolio('summary'), history=usePortfolio('history'), allocation=usePortfolio('allocation')
const positions=usePortfolio('positions'), sales=usePortfolio('realized-pnl')
const realized=ref(useRoute().query.tab==='realized')
const source=computed(()=>realized.value?sales:positions)
const pageData=computed(()=>realized.value?sales.data:positions.data?.page)
const busy=computed(()=>[summary,history,allocation,source.value].some(x=>x.loading))
const metric=ref('totalAssets'), days=ref(30), range=ref(period(30)), draft=ref({...range.value})
const error=ref(''),filterError=ref('')
const security=ref(''),from=ref(''),to=ref(''),query=ref({page:1,pageSize:5})
const line=computed(()=>history.data && historyOptions(history.data.points,metric.value))
const donut=computed(()=>allocation.data && ring(allocation.data))
function selectRange(n){
  const q=n?period(n):{...draft.value}
  if(!rangeOK(q.startDate,q.endDate)){error.value='请选择有效日期，含首尾最多 366 天';return}
  error.value=''
  days.value=n
  draft.value={...q}
  range.value=q
  history.run(q)
}
function loadPage(page){
  query.value={...query.value,page}
  source.value.run(query.value)
}
function search(reset=false){
  if(reset)security.value=from.value=to.value=''
  if(security.value && (!/^[1-9]\d{0,18}$/.test(security.value)||BigInt(security.value)>9223372036854775807n)){
    filterError.value='请输入有效证券 ID';return
  }
  if(from.value && to.value && from.value>to.value){filterError.value='开始日期不能晚于结束日期';return}
  filterError.value=''
  query.value={pageSize:5,securityId:security.value,startDate:from.value,endDate:to.value}
  loadPage(1)
}
function changeTab(value){
  if(value===realized.value)return
  source.value.clear()
  realized.value=value
  search(true)
}
function refresh(){
  if(busy.value)return
  summary.run()
  allocation.run()
  history.run(range.value)
  source.value.run(query.value)
}
onMounted(refresh)
const columns=computed(()=>realized.value?
  {marketTradeDate:'交易日期',executionQuantity:'卖出股数',executionPrice:'卖出价',executionAmount:'卖出金额',commission:'佣金',sellNetAmount:'净收入',allocatedSellCost:'分摊成本',realizedPnl:'已实现盈亏'}:
  {totalQuantity:'持仓',sellableQuantity:'可卖',frozenQuantity:'冻结',lockedQuantity:'T+1 锁定',averageCost:'平均成本',valuationPrice:'估值价',marketValue:'市值',unrealizedPnl:'浮动盈亏',unrealizedPnlRate:'浮动收益率'})
function cell(x,k){
  if(k==='marketTradeDate')return x[k]
  if(k.endsWith('Rate'))return rate(x[k])
  return decimal(x[k],k.endsWith('Quantity')?0:k.endsWith('Price')||k.endsWith('Cost')?4:2,k.endsWith('Pnl'))
}
</script>

<template>
  <div class="pf">
    <header class="row"><h1>资产总览</h1><el-button type="primary" :loading="busy" @click="refresh">刷新资产</el-button></header>
    <QueryState :source="summary" @retry="summary.run()"><PortfolioSummary :data="summary.data"/></QueryState>
    <template v-if="![2002,2004].includes(summary.error?.code)">
      <div class="plots">
        <section class="surface panel trend">
          <div class="row">
            <h2>资产趋势 <small>{{ metric==='cumulativeReturn'?'%':'元' }}</small></h2>
            <div class="switch"><button v-for="(text,k) in metrics" :key="k" :aria-pressed="metric===k" @click="metric=k">{{ text }}</button></div>
          </div>
          <div class="controls">
            <button v-for="n in [7,30,90,365]" :key="n" :aria-pressed="days===n" @click="selectRange(n)">{{ n===365?'近一年':'近'+n+'日' }}</button>
            <details><summary>自定义日期</summary>
              <form @submit.prevent="selectRange(0)">
                <input aria-label="开始日期" type="date" v-model="draft.startDate"> 至
                <input aria-label="结束日期" type="date" v-model="draft.endDate">
                <el-button native-type="submit" size="small">应用</el-button>
                <span role="alert" v-if="error">{{ error }}</span>
              </form>
            </details>
          </div>
          <QueryState :source="history" @retry="history.run(range)">
            <template #default="{data}">
              <PortfolioChart v-if="data.points.some(x=>x[metric]!==null)" :options="line"/>
              <div class="empty" v-else>{{ !data.points.length?'所选期间尚无已发布快照':metric.endsWith('Return')?'暂无可用收益率':'暂无完整估值' }}</div>
              <small>{{ data.startDate }} 至 {{ data.endDate }} · {{ data.points.length }} 个交易日
                <span v-if="data.points.some(x=>x.dataGap)"> · 存在快照缺口</span>
                <span v-if="data.points.some(x=>x.cumulativeEstimated||x.valuationStatus==='ESTIMATED')"> · 含估算</span>
              </small>
              <p v-if="data.points.some(x=>x[metric+'Reason']==='RETURN_OUT_OF_RANGE')" aria-live="polite">
                收益率超出计算范围 · {{ data.points.filter(x=>x[metric+'Reason']==='RETURN_OUT_OF_RANGE').length }} 个交易日
              </p>
            </template>
          </QueryState>
        </section>
        <section class="surface panel allocation">
          <div class="row"><h2>资产分布 <small>元</small></h2><small>{{ allocation.data?.valuationDate||'—' }}</small></div>
          <QueryState :source="allocation" @retry="allocation.run()">
            <template #default="{data}">
              <div v-if="donut" class="ring">
                <PortfolioChart :options="donut"/>
                <div><small>总资产</small><b>{{ decimal(data.totalAssets) }}</b></div>
              </div>
              <p v-else>{{ data.unpricedPositionCount?'估值不完整，仅展示已知金额':'总资产为零，暂无分布' }}</p>
              <div class="legend" tabindex="0" aria-label="资产明细，可滚动">
                <div v-for="(x,i) in slices(data)" :key="i" :title="x.name+' · '+x.status">
                  <i :style="{background:x.color}"/><span>{{ x.name }}</span><b>{{ decimal(x.value) }}</b><span>{{ rate(x.ratio,false) }}</span>
                </div>
              </div>
            </template>
          </QueryState>
        </section>
      </div>
      <section class="surface panel records">
        <div class="row">
          <div class="switch"><button :aria-pressed="!realized" @click="changeTab(false)">持仓盈亏</button><button :aria-pressed="realized" @click="changeTab(true)">已实现盈亏</button></div>
          <form @submit.prevent="search()">
            <input placeholder="证券 ID" v-model.trim="security" maxlength="19">
            <template v-if="realized"><input aria-label="成交起日" type="date" v-model="from">至<input aria-label="成交止日" type="date" v-model="to"></template>
            <el-button native-type="submit" type="primary" plain>筛选</el-button>
            <el-button @click="search(true)">重置</el-button>
          </form>
        </div>
        <p v-if="filterError" role="alert">{{ filterError }}</p>
        <QueryState :source="source" @retry="source.run(query)">
          <div v-if="!pageData.items.length" class="empty">{{ realized?'暂无符合条件的卖出成交':'暂无符合条件的持仓' }}</div>
          <div v-else class="scroll">
            <table><thead><tr><th>证券 / ID</th><th v-for="c in columns" :key="c">{{ c }}</th><th>{{ realized?'成本来源':'估值状态 / 价格日' }}</th><th v-if="!realized">操作</th></tr></thead>
              <tbody><tr v-for="x in pageData.items" :key="x.executionId||x.positionId">
                <td><RouterLink :to="'/market/'+x.securityId">{{ x.securityName }}</RouterLink><small>{{ x.securityCode }} · {{ x.securityId }}</small></td>
                <td v-for="(_,k) in columns" :key="k" :data-key="k" :title="x[k]??'暂无估值'" :class="tone(cell(x,k))">{{ cell(x,k) }}
                  <small v-if="k==='averageCost'">余 {{ decimal(x.remainingCost,4) }}</small>
                </td>
                <td v-if="realized" :title="'成交 '+x.executionId+' · 委托 '+x.orderId+' · 确认 '+stamp(x.confirmedAt)+' · 记账 '+stamp(x.accountingEventAt)">{{ x.allocationSource==='PERSISTED'?'成交记录':'历史重放' }}</td>
                <template v-else>
                  <td>{{ reasons[x.valuationReason]||labels[x.valuationStatus] }}<small>{{ x.priceDate||'—' }}</small></td>
                  <td><RouterLink v-if="summary.data?.accountStatus==='ACTIVE' && x.sellableQuantity!=='0'" :to="{name:'trade',query:{securityId:x.securityId,side:'SELL'}}">卖出</RouterLink><span v-else>—</span></td>
                </template>
              </tr></tbody>
            </table>
          </div>
          <small v-if="pageData.total">共 {{ pageData.total }} 条</small>
          <el-pagination v-if="pageData.total" layout="prev, pager, next" :pager-count="5" :current-page="query.page" :page-size="5" :total="pageData.total" @current-change="loadPage"/>
        </QueryState>
      </section>
      <details class="surface panel"><summary>估值与收益率说明</summary>
        <p>当前资产含冻结资金和全部持仓。历史以交易日上海时间 15:00 为截止，休市日不补点，缺失或未发布的快照不按零处理。累计盈亏为已实现与浮动盈亏之和。</p>
        <p>收益率采用 Modified Dietz 方法，根据资金转入、转出发生的时间进行加权计算。大额资金进出可能显著影响收益率。首日尚无完整周期，行情缺失或分母非正时收益率不可用。资产清零后重新入金可能重建基线。累计回报不会因查询范围改变而重置。</p>
      </details>
    </template>
  </div>
</template>
<style scoped src="./portfolio.css"></style>
