import { decimal, rate, labels, reasons } from './portfolioFormat.js'
export const metrics = {totalAssets:'总资产',totalPnl:'累计盈亏',cumulativeReturn:'累计收益率',dailyReturn:'周期收益率'}
export function coordinate(raw){
  if(typeof raw!=='string'||!/^[-]?\d+\.\d+$/.test(raw))return null
  const x=Number(raw)
  return Number.isFinite(x)?x:null
}
export function historyOptions(points,key){
  const pct=key==='cumulativeReturn'||key==='dailyReturn'
  const line=(field,name,color,dash=false)=>({
    name,type:'line',connectNulls:false,smooth:false,symbol:'circle',showSymbol:points.length<16,symbolSize:6,
    itemStyle:{color},lineStyle:{width:dash?1.6:2.5,type:dash?'dashed':'solid'},
    areaStyle:dash?undefined:{color:{type:'linear',x:0,y:0,x2:0,y2:1,colorStops:[{offset:0,color:color+'30'},{offset:1,color:color+'02'}]}},
    data:points.map(p=>p.dataGap?null:coordinate(p[field])),
    markLine:key==='totalAssets'?undefined:{symbol:'none',silent:true,label:{show:false},lineStyle:{color:'#8495ac'},data:[{yAxis:0}]}
  })
  const series=[line(key,metrics[key],'#2457d6')]
  if(key==='totalAssets')series.push(line('netCapital','净投入本金','#cd8626',true))
  return {
    animation:false,series,
    legend:{top:0,left:0,itemWidth:18,itemHeight:8,selectedMode:false},
    tooltip:{trigger:'axis',renderMode:'richText',confine:true,axisPointer:{type:'cross'},
      formatter:params=>{
        const p=points[params[0]?.dataIndex]
        if(!p)return ''
        if(p.dataGap)return p.valuationDate+'  快照缺失'
        const list=[p.valuationDate+'  '+labels[p.valuationStatus]+'  版本 '+p.revision]
        if(pct)list.push('累计收益率  '+(reasons[p.cumulativeReturnReason]||rate(p.cumulativeReturn,true,10)),
          '周期收益率  '+(reasons[p.dailyReturnReason]||rate(p.dailyReturn,true,10)),
          '起算日  '+(p.returnStartDate||'—'),p.cumulativeEstimated?'累计回报含估算':'')
        else list.push(...(key==='totalAssets'?['总资产  '+decimal(p.totalAssets,4),'净投入本金  '+decimal(p.netCapital)]:
          ['累计盈亏  '+decimal(p.totalPnl,4,true),'已实现  '+decimal(p.realizedPnl,4,true),'浮动  '+decimal(p.unrealizedPnl,4,true)]))
        return list.filter(Boolean).join('\n')
      }},
    grid:{left:6,right:18,top:44,bottom:points.length>30?42:10,containLabel:true},
    dataZoom:points.length>30?[{type:'inside',zoomOnMouseWheel:'ctrl'},{height:16,bottom:2,type:'slider',showDetail:false}]:[],
    xAxis:{type:'category',boundaryGap:false,data:points.map(p=>p.valuationDate),axisTick:{show:false},
      axisLine:{lineStyle:{color:'#dbe3ef'}},axisLabel:{color:'#61728a',hideOverlap:true,formatter:s=>s.slice(5)}},
    yAxis:{type:'value',scale:true,splitNumber:4,axisLabel:{color:'#61728a',hideOverlap:true,
      formatter:v=>pct? (v*100).toLocaleString('zh-CN',{maximumFractionDigits:6})+'%':v.toLocaleString('zh-CN',{maximumFractionDigits:4})},
      splitLine:{lineStyle:{color:'#eaf0f7',type:'dashed'}}}
  }
}
export function slices(d){
  return [{name:'现金资产',value:d.cashAssets,ratio:d.cashRatio,color:'#2457d6',status:'可用及冻结资金'},
    ...d.items.map(x=>({name:x.securityName+' '+x.securityCode,value:x.marketValue,ratio:x.ratio,
      color:'hsl('+Number(BigInt(x.securityId)*137n%360n)+',59%,47%)',status:labels[x.valuationStatus]}))]
}
export function ring(d){
  if(!d.allocationComplete)return null
  const rows=slices(d)
  return {animation:false,tooltip:{renderMode:'richText',confine:true,formatter:({dataIndex})=>{
    const r=rows[dataIndex]
    return [r.name.replace(/[{}\r\n]/g,' '),decimal(r.value,4)+' 元',rate(r.ratio,false,10),r.status].join('\n')
  }},series:[{type:'pie',radius:['66%','88%'],label:{show:false},showEmptyCircle:false,stillShowZeroSum:false,
    data:rows.map(r=>({name:r.name,value:coordinate(r.ratio),itemStyle:{color:r.color}}))}]}
}
