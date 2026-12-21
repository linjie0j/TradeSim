<script setup>
import { decimal,rate,tone,stamp,labels,reasons } from '../../utils/portfolioFormat'
defineProps({data:Object,compact:Boolean})
const fields={availableBalance:'可用资金',frozenBalance:'冻结资金',cashAssets:'现金资产',totalMarketValue:'持仓市值',
  knownMarketValue:'已知持仓市值',remainingCost:'持仓剩余成本',netCapital:'净投入本金',unrealizedPnl:'浮动盈亏',realizedPnl:'已实现盈亏'}
const signed = (d,k) => decimal(d[k],2,k.endsWith('Pnl'))
</script>
<template>
  <section class="pf-summary surface">
    <div :class="['primary',{compact}]">
      <div><span>总资产（人民币元）</span> <el-tag size="small" :type="data.valuationStatus==='COMPLETE'?'success':'warning'">{{ labels[data.valuationStatus] }}</el-tag>
        <strong data-key="totalAssets">{{ decimal(data.totalAssets) }}</strong></div>
      <div><span>累计盈亏（元）</span><strong data-key="totalPnl" :class="tone(signed(data,'totalPnl'))">{{ signed(data,'totalPnl') }}</strong></div>
      <div v-for="k in compact?['cumulativeReturn']:['cumulativeReturn','dailyReturn']" :key="k">
        <span>{{ k==='dailyReturn'?'最新周期收益率':'累计收益率' }}</span>
        <strong :data-key="k" :class="tone(rate(data[k]))">{{ rate(data[k]) }}</strong>
        <small v-if="data[k+'Reason']">{{ reasons[data[k+'Reason']] }}</small>
      </div>
    </div>
    <div class="breakdown">
      <div v-for="k in compact?['availableBalance','totalMarketValue']:Object.keys(fields)" :key="k">
        <span>{{ fields[k] }}</span><b :data-key="k" :title="data[k]??'暂无完整估值'" :class="tone(signed(data,k))">{{ signed(data,k) }}</b>
      </div>
    </div>
    <div class="dates">
      <span>{{ data.accountStatus==='CLOSED'?'已销户 · 历史只读':'账户正常' }}</span>
      <span>估值日 {{ data.valuationDate||'—' }}</span><span v-if="!compact">计算于 {{ stamp(data.calculatedAt) }}</span>
      <span>收益起算 {{ data.returnStartDate||'—' }}　截止 {{ data.returnValuationDate||'—' }}</span>
      <span v-if="data.cumulativeReturn===null&&!data.cumulativeReturnReason">
        {{ data.unpricedPositionCount?'行情缺失，收益率暂不可用':!data.returnValuationDate?'暂无已发布收益率':!data.returnStartDate?'尚未建立收益基准':'当前周期收益率不可用' }}
      </span>
      <RouterLink v-if="compact" to="/portfolio">查看完整资产 →</RouterLink>
    </div>
    <p v-if="data.unpricedPositionCount">有 {{ data.unpricedPositionCount }} 只持仓暂时无法估值，当前仅展示已知资产信息。</p>
    <p v-else-if="data.valuationStatus==='ESTIMATED'">部分持仓采用最近有效收盘价估算，实际价格日期见持仓明细。</p>
  </section>
</template>
<style scoped>
.pf-summary{padding:21px 24px;font-size:13px;color:#61728a;font-variant-numeric:tabular-nums}
.primary,.breakdown{display:grid;gap:14px 32px}
.primary{grid-template-columns:1.45fr repeat(3,1fr);align-items:center}
strong,b{color:#192e4d;overflow-wrap:anywhere}
strong{display:block;font-size:24px;margin-top:7px;line-height:1.2}
.primary.compact{grid-template-columns:1.45fr 1fr 1fr}
.primary>div:first-child strong{font-size:clamp(29px,2.5vw,40px)}
.breakdown{grid-template-columns:repeat(3,minmax(0,1fr));border-block:1px solid #e9eff5;padding:16px 0;margin:16px 0 12px}
.breakdown div,.dates{display:flex;gap:6px;flex-wrap:wrap;justify-content:space-between}
.dates{justify-content:flex-start;gap:6px 20px;font-size:12px}
.dates a{margin-left:auto}
.gain{color:#c33340}.loss{color:#00805a}
p{color:#945604;background:#fff8e8;padding:10px;margin:12px 0 0}
@media(max-width:1150px){.primary,.primary.compact,.breakdown{grid-template-columns:repeat(2,minmax(0,1fr))}}
@media(max-width:680px){.pf-summary{padding:16px}.primary{gap:14px}.primary>div:first-child{grid-column:1/-1}.breakdown{grid-template-columns:1fr;gap:10px}strong{font-size:19px}}
</style>
