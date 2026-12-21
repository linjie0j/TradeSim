import { createRequire } from 'node:module'
import { createInterface } from 'node:readline'
import assert from 'node:assert/strict'
import { preview } from '../frontend/node_modules/vite/dist/node/index.js'
import { writeFileSync } from 'node:fs'
const {chromium}=createRequire(import.meta.url)(process.env.TS_PLAYWRIGHT)
const input=createInterface({input:process.stdin})[Symbol.asyncIterator]()
const {users,password,sql}=JSON.parse((await input.next()).value)
const step=async name=>{console.log(name);assert.equal((await input.next()).value,'ok')}
const dir=process.env.P5_DIR+'/'
const base='http://localhost:5173'
const server=await preview({root:'frontend',preview:{host:'localhost',port:5173,strictPort:true,
  proxy:{'/api':{target:'http://127.0.0.1:'+process.argv[2],changeOrigin:false}}}})
const browser=await chromium.launch({channel:'chrome',headless:true})
const page=await browser.newPage({viewport:{width:1440,height:900}})
page.setDefaultTimeout(6500)
const $=x=>page.locator(x)
const click=name=>page.getByRole('button',{name,exact:true}).first().click()
const see=async text=>page.getByText(text,{exact:false}).first().waitFor()
const go=url=>page.goto(base+url)
const errors=[]
page.on('pageerror',e=>errors.push(e.message))
page.on('console',m=>{if(/already initialized|ResizeObserver|Can't get DOM/.test(m.text()))errors.push(m.text())})
const wait=async()=>{
  await $('.pf').waitFor()
  await page.waitForFunction(()=>!document.querySelector('.pf button.is-loading'))
  await page.waitForTimeout(180)
}
const shot=async(name,sel)=>{
  await page.waitForTimeout(180)
  if(!sel)await page.evaluate(()=>window.scrollTo(0,0))
  await $('.el-message').first().waitFor({state:'hidden'})
  const path=dir+name+'.png'
  if(sel)await $(sel).first().screenshot({path})
  else await page.screenshot({path,fullPage:true})
  console.log('CHECKPOINT '+name)
}
const login=async i=>{
  await page.getByPlaceholder('请输入用户名').fill(users[i])
  await page.getByPlaceholder('请输入密码').fill(password)
  await page.locator('button[type=submit]').click()
  await page.waitForURL(/\/(portfolio|home)(\?|$)/)
}
const logout=async()=>{
  const cookie=(await page.context().cookies()).find(c=>c.httpOnly)
  await click('退出登录')
  await click('确认退出')
  await page.waitForURL(/login/)
  console.log('TOKEN '+JSON.parse(Buffer.from(cookie.value.split('.')[1],'base64url')).jti)
  assert.equal(await $('.pf-summary').count(),0)
}
const switchTo=async i=>{await logout();await go('/portfolio');await login(i);await wait()}
const responses={}
page.on('response',async r=>{
  if(r.ok()&&r.url().includes('/portfolio/')){
    try{responses[r.url().split('/portfolio/')[1].split('?')[0]]=(await r.json()).data}catch{}
  }
})
const key=k=>'[data-key="'+k+'"]'
const read=k=>$(key(k)).first().innerText()
const hover=async sel=>{
  const box=await $(sel).boundingBox()
  await page.mouse.move(box.x+box.width-42,box.y+box.height*.45)
  await page.waitForTimeout(350)
}
await page.addInitScript(()=>{
  const proto=CanvasRenderingContext2D.prototype
  const paint=proto.fillText
  window.chartText=[]
  proto.fillText=function(...args){
    if(this.canvas.closest('.pf'))window.chartText.push(String(args[0]))
    return paint.apply(this,args)
  }
})
try{
  console.log('CHECKPOINT Chrome',browser.version())
  await page.clock.setFixedTime(new Date('2026-12-18T17:00:00+08:00'))
  await go('/portfolio')
  await page.waitForURL(/login.*next=portfolio/)
  await login(0)
  await wait()
  await page.waitForTimeout(3400)
  await shot('desktop')
  await shot('summary','.pf-summary')
  await shot('positions','.records')
  await shot('allocation','.allocation')
  await shot('assets','.trend')
  await hover('.trend .plot')
  await shot('tooltip','.trend')
  console.log('CHECKPOINT tooltip',await page.evaluate(()=>window.chartText.slice(-7).join(' | ')))
  const ringBox=await $('.ring .plot').boundingBox()
  await page.mouse.move(ringBox.x+ringBox.width/2+70,ringBox.y+90)
  await shot('ringtip','.allocation')
  assert(await page.evaluate(()=>window.chartText.some(x=>x.includes('43.2544473850%'))))
  await page.mouse.move(0,0)
  const fmt=(v,n=2,signed=false)=>v.toLocaleString('en-US',{minimumFractionDigits:n,maximumFractionDigits:n,signDisplay:signed?'exceptZero':'auto'})
  const s=responses.summary
  const expected={...sql,totalPnl:sql.realizedPnl+sql.unrealizedPnl}
  const evidence=[]
  for(const k of ['totalAssets','cashAssets','frozenBalance','totalMarketValue','remainingCost','realizedPnl','unrealizedPnl','totalPnl','netCapital','dailyReturn','cumulativeReturn']){
    const value=expected[k]
    const shown=await read(k)
    assert(Math.abs(value-Number(s[k]))<1e-8,k)
    assert.equal(shown,k.endsWith('Return')?fmt(value*100,2,true)+'%':fmt(value,2,k.endsWith('Pnl')),k)
    evidence.push([k,value,s[k],shown])
  }
  assert(+s.frozenBalance>0 && +s.cumulativeReturn>0)
  assert(responses.positions.page.items.some(x=>+x.lockedQuantity>0 && +x.frozenQuantity>0))
  assert.equal(await read('valuationPrice'),fmt(sql.valuationPrice,4))
  assert.equal(+responses.positions.page.items[0].valuationPrice,sql.valuationPrice)
  evidence.push(['valuationPrice',sql.valuationPrice,responses.positions.page.items[0].valuationPrice,await read('valuationPrice')])
  const share=sql.cashAssets/sql.totalAssets
  assert(Math.abs(share-Number(responses.allocation.cashRatio))<1e-11)
  const visible=await $('.legend div:first-child span:last-child').innerText()
  assert.equal(visible,fmt(share*100)+'%')
  evidence.push(['cashRatio',share,responses.allocation.cashRatio,visible])
  assert(await page.evaluate(v=>window.chartText.some(t=>t.includes(v)),fmt(sql.point,4)))
  const point=responses.history.points.at(-1)
  assert.equal(+point.totalAssets,sql.point)
  evidence.push(['point',sql.point,point.totalAssets,fmt(sql.point,4)])
  await click('累计盈亏')
  await shot('pnl','.trend')
  await click('累计收益率')
  await shot('returns','.trend')
  await click('总资产')
  await click('近7日');await wait();await see('2026-12-12 至')
  await click('近90日');await wait();await see('2026-09-20 至')
  await click('近一年');await wait()
  assert(responses.history.points.length>=90)
  await shot('year','.trend')
  await $('.controls summary').click()
  const fill=async(label,value)=>page.getByLabel(label,{exact:true}).fill(value)
  await fill('开始日期','2024-01-01')
  await click('应用');await see('最多 366')
  await fill('开始日期','2026-12-09')
  await click('应用');await wait()
  await $('.controls summary').click()
  await see('2026-12-09 至')
  await click('近30日');await wait()
  const first=responses.positions.page.items[0]
  await $('.btn-next').click();await wait()
  assert.equal(responses.positions.page.page,2)
  await page.getByPlaceholder('证券 ID').fill(first.securityId)
  await click('筛选');await wait()
  assert.equal(responses.positions.page.total,1)
  await click('重置');await wait()
  await click('已实现盈亏');await wait()
  await shot('realized','.records')
  assert.equal(await read('allocatedSellCost'),fmt(sql.allocatedSellCost,4))
  assert.equal(+responses['realized-pnl'].items[0].allocatedSellCost,sql.allocatedSellCost)
  evidence.push(['allocatedSellCost',sql.allocatedSellCost,responses['realized-pnl'].items[0].allocatedSellCost,await read('allocatedSellCost')])
  writeFileSync(dir+'comparison.json',JSON.stringify(evidence))
  await $('.btn-next').click();await wait()
  assert.equal(responses['realized-pnl'].page,2)
  await fill('成交起日','2026-12-16')
  await click('筛选');await wait();await see('暂无符合条件的卖出成交')
  await click('持仓盈亏');await wait()
  for(const [width,height] of [[1920,1080],[1366,768],[1024,768],[768,1024],[390,844],[1440,900]]){
    await page.setViewportSize({width,height})
    await shot('screen-'+width)
    assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),'overflow '+width)
  }
  await click('收起菜单');await shot('collapse')
  await click('展开菜单')
  assert.equal(await page.evaluate(()=>{window.oldCharts=[...document.querySelectorAll('.plot')];return window.oldCharts.length}),2)
  await $('.records a[href^="/market/"]').first().click()
  await page.waitForURL('**/market/*')
  await page.waitForFunction(()=>window.oldCharts.every(el=>!el.isConnected && !el.getAttribute('_echarts_instance_')))
  await page.goBack();await wait()
  await $('.records a[href^="/trade?"]').first().click()
  await page.waitForURL(/trade.*SELL/)
  await page.goBack();await wait()
  await page.goForward();await page.waitForURL(/trade.*SELL/)
  await page.goBack();await wait()
  await go('/home')
  await see('查看完整资产')
  await shot('home')
  await page.getByText('查看完整资产',{exact:false}).click();await wait()
  await page.reload();await wait()
  for(const ep of ['history','allocation','summary']){
    await page.route('**/portfolio/'+ep+'*',r=>r.fulfill({status:500,json:{code:1099,data:null,message:'测试服务暂不可用'}}),{times:1})
    await click('刷新资产');await wait();await see('测试服务暂不可用')
    assert.equal(await $('.records tbody tr').count(),5)
    await click('重试');await wait()
    assert.equal(await $('.pf [role=alert]').count(),0)
  }
  await page.route('**/portfolio/history*',async r=>{
    const response=await r.fetch()
    await new Promise(done=>setTimeout(done,800))
    await r.fulfill({response}).catch(()=>{})
  },{times:1})
  await click('近7日');await page.waitForTimeout(130);await click('近90日');await wait()
  await page.waitForTimeout(900)
  await see('2026-09-20 至')
  await step('REVISE')
  await click('刷新资产');await wait()
  assert(responses.history.points.some(x=>x.revision>1))
  console.log('CHECKPOINT navigation and failures')
  await switchTo(1)
  await see('部分估值')
  await see('存在快照缺口')
  await shot('partial'); assert(responses.history.points.some(x=>x.dataGap && x.totalAssets===null))
  assert.equal(await read('totalAssets'),'—')
  await step('UNKNOWN');await click('刷新资产');await wait();await see('暂不可估值')
  await step('HALT');await click('刷新资产');await wait();await see('含停牌估算')
  await shot('estimated')
  await step('ALL');await click('刷新资产');await wait()
  assert.equal(responses.allocation.cashRatio,'0.000000000000')
  await shot('securities')
  await switchTo(2);await see('100.00%');await shot('cash')
  await switchTo(3);await see('历史只读')
  assert.equal(await read('totalAssets'),'0.00')
  assert(+responses.summary.totalPnl>0 && +responses.summary.cumulativeReturn<0)
  await click('已实现盈亏');await wait();assert.equal(await $('.records tbody tr').count(),2)
  await shot('closed')
  await switchTo(4)
  assert(responses.history.points.some(x=>x.returnStartDate===x.valuationDate&&x.dailyReturn===null))
  await switchTo(5);await see('所选期间尚无已发布快照');await shot('empty')
  await switchTo(6);await see('尚未开户')
  await switchTo(7);await see('资金未初始化')
  await page.context().clearCookies()
  await click('刷新资产')
  await page.waitForURL(/login/)
  assert.equal(await $('.pf').count(),0)
  assert.deepEqual(errors,[])
  console.log('CHROME PASS')
}catch(e){
  console.log('CHECKPOINT failure',page.url().split('?')[0],errors,e.stack)
  if(!page.url().includes('login'))await shot('failure')
  process.exitCode=1
}finally{
  await browser.close()
  await server.close()
  process.exit(process.exitCode || 0)
}
