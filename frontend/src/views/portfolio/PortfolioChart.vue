<script setup>
import { ref,onMounted,onBeforeUnmount,watch,nextTick } from 'vue'
import { init,use } from 'echarts/core'
import { LineChart,PieChart } from 'echarts/charts'
import { GridComponent,TooltipComponent,LegendComponent,DataZoomComponent,MarkLineComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
use([LineChart,PieChart,GridComponent,TooltipComponent,LegendComponent,DataZoomComponent,MarkLineComponent,CanvasRenderer])
const props=defineProps({options:Object})
const host=ref()
let chart,observer,frame
function draw(){
  if(!host.value?.clientWidth || !host.value.clientHeight)return
  if(!chart)chart=init(host.value)
  else chart.resize()
  chart.setOption(props.options,{notMerge:true})
}
function resize(){
  cancelAnimationFrame(frame)
  frame=requestAnimationFrame(draw)
}
onMounted(async()=>{
  await nextTick()
  if(!host.value)return
  observer=new ResizeObserver(resize)
  observer.observe(host.value)
  draw()
})
watch(()=>props.options,draw,{flush:'post'})
onBeforeUnmount(()=>{
  observer?.disconnect()
  cancelAnimationFrame(frame)
  chart?.dispose()
})
</script>
<template><div ref="host" class="plot" /></template>
