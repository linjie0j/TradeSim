<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { init, use } from 'echarts/core'
import { CandlestickChart } from 'echarts/charts'
import { DataZoomComponent, GridComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

use([CandlestickChart, DataZoomComponent, GridComponent, TooltipComponent, CanvasRenderer])

const props = defineProps({ bars: { type: Array, required: true } })
const element = ref(null)
let chart
let observer

function render() {
  const bars = props.bars
  chart?.setOption({
    animation: false,
    grid: { left: 55, right: 24, top: 28, bottom: 68 },
    tooltip: {
      trigger: 'axis',
      renderMode: 'richText',
      axisPointer: { type: 'cross' },
      confine: true,
      formatter(items) {
        const bar = bars[items[0]?.dataIndex]
        if (!bar) return ''
        return [
          bar.tradeDate, '开盘  ' + bar.openPrice, '收盘  ' + bar.closePrice,
          '最高  ' + bar.highPrice, '最低  ' + bar.lowPrice
        ].join('\n')
      }
    },
    xAxis: { type: 'category', data: bars.map(bar => bar.tradeDate), axisLabel: { hideOverlap: true } },
    yAxis: { scale: true, splitLine: { lineStyle: { color: '#edf1f5' } } },
    dataZoom: [
      { type: 'inside', zoomOnMouseWheel: 'ctrl', moveOnMouseWheel: false },
      { type: 'slider', height: 22, bottom: 16 }
    ],
    series: [{
      type: 'candlestick',
      data: bars.map(bar => [bar.openPrice, bar.closePrice, bar.lowPrice, bar.highPrice].map(Number)),
      itemStyle: {
        color: '#c63842', borderColor: '#c63842',
        color0: '#11815c', borderColor0: '#11815c', borderColorDoji: '#64748b'
      }
    }]
  }, true)
}

onMounted(() => {
  chart = init(element.value)
  render()
  observer = new ResizeObserver(() => chart.resize())
  observer.observe(element.value)
})

watch(() => props.bars, render)
onBeforeUnmount(() => {
  observer?.disconnect()
  chart?.dispose()
})
</script>

<template>
  <div ref="element" class="candle-chart" role="img" aria-label="历史日 K 线图"></div>
</template>

<style scoped>
.candle-chart { width: 100%; height: 410px; }
@media (max-width: 600px) {
  .candle-chart { height: 320px; }
}
</style>
