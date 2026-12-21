import {preview} from '../../frontend/node_modules/vite/dist/node/index.js'
import {createRequire} from 'node:module'
import {readFileSync,writeFileSync} from 'node:fs'
const {chromium}=createRequire(import.meta.url)(process.env.TS_PLAYWRIGHT)
const server=await preview({root:'frontend',preview:{host:'localhost',port:5173,strictPort:true,proxy:{'/api':{target:'http://127.0.0.1:11974',changeOrigin:false}}}})
const browser=await chromium.launch({channel:'chrome',headless:true})
const pass=readFileSync('src/test/java/com/tradesim/fund/FundDatabaseTestSupport.java','utf8').match(/String PASSWORD = "([^"]+)"/)[1]
const dir=process.env.P6_HOME+'/'
const rows=[],errors=[]
const stock=JSON.parse(readFileSync(dir+'reference.json','utf8')).security[0].id
try{
for(const scenario of ['cold1','cold2','cold3','mobile','slow','wide']){
 const page=await browser.newPage({viewport:scenario==='mobile'?{width:390,height:844}:{width:1440,height:900}})
 const cdp=await page.context().newCDPSession(page)
 if(scenario==='slow'){
  await cdp.send('Network.enable')
  await cdp.send('Network.emulateNetworkConditions',{offline:false,latency:100,downloadThroughput:350000,uploadThroughput:150000})
 }
 await page.addInitScript(()=>{
  window.stats={cls:0,lcp:0,block:0}
  for(const type of ['largest-contentful-paint','layout-shift','longtask'])
   new PerformanceObserver(l=>{for(const x of l.getEntries()){
    if(type==='largest-contentful-paint')stats.lcp=x.startTime
    else if(type==='layout-shift'&&!x.hadRecentInput)stats.cls+=x.value
    else if(type==='longtask')stats.block+=Math.max(0,x.duration-50)
   }}).observe({type,buffered:true})
 })
 page.on('pageerror',e=>errors.push(e.name))
 page.on('console',m=>{if(/Failed to resolve|already initialized|ResizeObserver|Can't get DOM/.test(m.text()))errors.push(m.text().slice(0,120))})
 const go=async(path,selector)=>{
  const start=Date.now()
  await page.goto('http://localhost:5173/'+path)
  await page.locator(selector).first().waitFor({timeout:35000})
  const ready=Date.now()-start
  await page.waitForLoadState('networkidle')
  rows.push([scenario,path,ready,await page.evaluate(()=>{
   const res=performance.getEntriesByType('resource')
   return {...stats,fcp:performance.getEntriesByName('first-contentful-paint')[0]?.startTime,requests:res.length,bytes:res.reduce((n,x)=>n+x.transferSize,0),api:res.filter(x=>x.name.includes('/api/')).map(x=>Math.round(x.duration)),heap:performance.memory.usedJSHeapSize,overflow:document.documentElement.scrollWidth>innerWidth}
  })])
 }
 await go('login','input')
 await page.getByPlaceholder('请输入用户名').fill(scenario==='wide'?'bench1204':'bench333')
 await page.getByPlaceholder('请输入密码').fill(pass)
 await page.locator('button[type=submit]').click()
 await page.waitForURL('**/home')
 await page.locator('.pf-summary').waitFor()
 await go('home','.pf-summary')
 await go('portfolio','.plot canvas')
 if(scenario==='wide'){await page.locator('.btn-next').first().click();await page.waitForTimeout(800);await page.screenshot({path:dir+'wide.png',fullPage:true})}
 if(scenario==='cold1'){
  for(const path of ['market','market/'+stock,'trade','funds'])await go(path,'main')
  for(let i=0;i<8;i++){
   await go('home','.pf-summary')
   const start=Date.now()
   await page.getByText('查看完整资产',{exact:false}).click()
   await page.locator('.plot canvas').first().waitFor()
   rows.push(['spa',i,Date.now()-start,await page.evaluate(()=>({heap:performance.memory.usedJSHeapSize}))])
  }
 }
 await go('portfolio','.plot canvas')
 await page.close()
}
} finally {
 writeFileSync(dir+process.argv[2]+'.json',JSON.stringify({rows,errors}))
 await browser.close();await server.close()
}
console.log(rows.length,errors)
process.exit(errors.length?1:0)