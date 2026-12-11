<script setup>
import { changeTone, displayPercent, displayValue } from '../../utils/marketData'

defineProps({ bars: { type: Array, required: true } })

const prices = [
  ['openPrice', '开盘'], ['highPrice', '最高'], ['lowPrice', '最低'],
  ['closePrice', '收盘'], ['preClosePrice', '前收']
]
</script>

<template>
  <el-table :data="bars" row-key="tradeDate" stripe class="daily-table">
    <el-table-column prop="tradeDate" label="交易日期" min-width="112" />
    <el-table-column v-for="[field, label] in prices" :key="field" :label="label + '（元）'" min-width="98" align="right">
      <template #default="{ row }">{{ displayValue(row[field]) }}</template>
    </el-table-column>
    <el-table-column label="涨跌幅" min-width="115" align="right">
      <template #default="{ row }">
        <span :class="changeTone(row.changePercent)">{{ displayPercent(row.changePercent) }}</span>
      </template>
    </el-table-column>
    <el-table-column label="成交量（股）" min-width="140" align="right">
      <template #default="{ row }">{{ displayValue(row.volume) }}</template>
    </el-table-column>
    <el-table-column label="成交额（元）" min-width="165" align="right">
      <template #default="{ row }">{{ displayValue(row.amount) }}</template>
    </el-table-column>
  </el-table>
</template>

<style scoped>
.daily-table { width: 100%; font-variant-numeric: tabular-nums; }
.rise { color: #b62e3a; }
.fall { color: #117550; }
</style>
