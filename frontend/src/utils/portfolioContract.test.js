import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {decimal,rate,period,rangeOK,tone} from './portfolioFormat.js'
import {validate} from './portfolioContract.js'
import {historyOptions,coordinate,ring,slices} from './portfolioChart.js'
import {resource} from './portfolioRequest.js'
const schemas=JSON.parse(readFileSync(new URL('../../../docs/api/v0.10.0-portfolio-api.openapi.json',import.meta.url))).components.schemas
const sample=(name,i=0)=>structuredClone(schemas[name+'Result'].examples[i].data)
for(const [raw,expected] of [['1000000.00','1,000,000.00'],['-0.0049','0.00'],['-0.0050','-0.01'],['0.00','0.00'],
  ['9999999999999999999.9999','10,000,000,000,000,000,000.00'],['1e10','—'],[null,'—'],[undefined,'—'],['','—'],[Infinity,'—']])
  test('decimal '+String(raw),()=>assert.equal(decimal(raw),expected))
test('average cost',()=>assert.equal(decimal('9.12345678',8),'9.12345678'))
test('signed display and independent returns',()=>{
  assert.equal(rate('0.125000000000'),'+12.50%')
  assert.equal(rate('-0.032500000000'),'-3.25%')
  assert.equal(rate('0.000000000000'),'0.00%')
  assert.equal(rate(null),'—')
  assert.equal(tone(rate('-0.2')),'loss')
  assert.equal(tone(decimal('585',2,true)),'gain')
})
test('Shanghai midnight, inclusive maximum and leap year',()=>{
  assert.deepEqual(period(7,new Date('2026-12-31T16:00:00Z')),{startDate:'2026-12-26',endDate:'2027-01-01'})
  assert(rangeOK('2024-01-01','2024-12-31'))
  assert(!rangeOK('2024-01-01','2025-01-01'))
  assert(!rangeOK('2025-02-29','2025-03-01'))
})
test('summary complete, partial and malformed',()=>{
  for(let i=0;i<3;i++)validate('summary',sample('Summary',i))
  for(const obj of [{totalAssets:0},{dailyReturn:'0.1'},{accountId:4},{valuationStatus:'BAD'},{calculatedAt:'2026-01-01'}])
    assert.throws(()=>validate('summary',{...sample('Summary'),...obj}))
  assert.throws(()=>validate('summary',{...sample('Summary',1),totalAssets:'0.0000'}))
})
test('positions strings and server paging',()=>{
  const page={page:1,pageSize:5,total:2,items:structuredClone(schemas.Position.examples)}
  const d={valuationStatus:'PARTIAL',unpricedPositionCount:1,page}
  validate('positions',d,page)
  assert.throws(()=>validate('positions',d,{...page,page:2}))
  page.items[0].averageCost='9.0000'
  assert.throws(()=>validate('positions',d,page))
})
test('realized settlement and malformed records',()=>{
  const d=sample('RealizedPnl')
  validate('realized-pnl',d,d)
  d.items[0].allocatedSellCost=null
  assert.throws(()=>validate('realized-pnl',d,d))
})
test('empty series, gaps, revision, estimated and baseline',()=>{
  for(let i=0;i<4;i++){
    const d=sample('History',i)
    validate('history',d,d)
    for(const key of ['totalAssets','totalPnl','cumulativeReturn']){
      const series=historyOptions(d.points,key).series[0]
      assert.equal(series.connectNulls,false)
      assert.equal(series.data.length,d.points.length)
      for(const [j,x] of d.points.entries())if(x[key]===null)assert.equal(series.data[j],null)
    }
  }
  const d=sample('History')
  d.points.reverse()
  assert.throws(()=>validate('history',d,d))
})
test('Friday to Monday, single point, reset',()=>{
  const pts=['2026-12-11','2026-12-14','2026-12-15'].map((valuationDate,i)=>({valuationDate,revision:2,cumulativeReturn:i===1?null:'0.001000000000'}))
  assert.deepEqual(historyOptions(pts,'cumulativeReturn').series[0].data,[0.001,null,0.001])
  assert.equal(historyOptions(pts.slice(0,1),'totalAssets').xAxis.data.length,1)
  for(const x of [null,'',undefined,'1e6','9'.repeat(400)+'.0'])assert.equal(coordinate(x),null)
})
test('overflow distinguishes the two return series and preserves a break',()=>{
  const data=sample('History')
  const first=data.points.find(x=>x.dailyReturn!==null && x.cumulativeReturn!==null)
  const code='RETURN_OUT_OF_RANGE'
  const invalid={...first,dailyReturn:null,cumulativeReturn:null,dailyReturnReason:code,cumulativeReturnReason:code,
    dailyEstimated:false,cumulativeEstimated:false}
  const estimated={...first,cumulativeReturn:null,dailyReturnReason:null,cumulativeReturnReason:code,
    dailyEstimated:true,cumulativeEstimated:false}
  for(const p of [invalid,estimated]) validate('history',{...data,points:[p]},data)
  assert.throws(()=>validate('history',{...data,points:[{...invalid,dailyReturn:first.dailyReturn}]},data))
  assert.throws(()=>validate('history',{...data,points:[{...invalid,cumulativeReturnReason:null}]},data))
  const daily=historyOptions([first,invalid,estimated],'dailyReturn')
  assert.deepEqual(daily.series[0].data,[coordinate(first.dailyReturn),null,coordinate(estimated.dailyReturn)])
  const cumulative=historyOptions([first,invalid,estimated],'cumulativeReturn')
  assert.deepEqual(cumulative.series[0].data,[coordinate(first.cumulativeReturn),null,null])
  assert.equal(daily.series[0].connectNulls,false)
  assert.match(daily.tooltip.formatter([{dataIndex:1}]),/收益率超出计算范围/)
})
test('allocation ratios are never normalized from partial values',()=>{
  for(let i=0;i<3;i++){
    const d=sample('Allocation',i)
    validate('allocation',d)
    assert.equal(!!ring(d),i===0)
    assert.deepEqual(slices(d),slices(structuredClone(d)))
  }
  assert.throws(()=>validate('allocation',{...sample('Allocation',1),cashRatio:'1.000000000000'}))
})
for(const scenario of ['date','page','refresh','unmount','identity','late 401']){
  test('isolated request '+scenario,async()=>{
    let owner=1
    const pending=[], state={}
    const q=resource(state,()=>owner,(_,signal)=>new Promise((ok,fail)=>pending.push({ok,fail,signal})))
    const first=q.run()
    if(scenario==='unmount'){
      q.clear()
      pending[0].ok('old')
      await first
      assert.equal(state.data,null)
      assert.equal(state.loading,false)
      return
    }
    if(scenario==='identity'||scenario==='late 401')owner++
    const second=q.run()
    assert(pending[0].signal.aborted)
    if(scenario==='late 401')pending[0].fail({status:401})
    else pending[0].ok('old')
    await first
    assert.equal(state.loading,true)
    assert.equal(state.error,null)
    pending[1].ok('new')
    await second
    assert.equal(state.data,'new')
    assert.equal(state.loading,false)
  })
}
test('failure followed by retry',async()=>{
  const state={}
  const q=resource(state,()=>1,async x=>{if(!x.ok)throw Error('failed');return 'done'})
  await q.run()
  assert.equal(state.error.message,'failed')
  await q.run({ok:true})
  assert.equal(state.data,'done')
  assert.equal(state.error,null)
})
