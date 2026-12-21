import { createRequire } from 'node:module'
import assert from 'node:assert/strict'
import { preview } from '../frontend/node_modules/vite/dist/node/index.js'
const { chromium }=createRequire(import.meta.url)(process.env.TS_PLAYWRIGHT)
let input=''
for await (const chunk of process.stdin) input+=chunk
const {user,password}=JSON.parse(input)
const server=await preview({root:'frontend',preview:{host:'localhost',port:5173,strictPort:true,
  proxy:{'/api':{target:'http://127.0.0.1:'+process.argv[2],changeOrigin:false}}}})
let browser
try {
  browser=await chromium.launch({channel:'chrome',headless:true})
  const page=await browser.newPage({viewport:{width:1440,height:900}})
  const errors=[]
  page.on('pageerror',e=>errors.push(e.message))
  await page.clock.setFixedTime(new Date('2026-12-14T16:00:00+08:00'))
  await page.goto('http://localhost:5173/portfolio')
  await page.waitForURL(/login/)
  const received=page.waitForResponse(r=>r.ok()&&r.url().includes('/api/v1/portfolio/history?'))
  await page.getByPlaceholder('请输入用户名').fill(user)
  await page.getByPlaceholder('请输入密码').fill(password)
  await page.locator('button[type=submit]').click()
  const history=(await (await received).json()).data
  assert.equal(history.points.find(x=>x.valuationDate==='2026-12-11').cumulativeReturnReason,'RETURN_OUT_OF_RANGE')
  for(const width of [1440,390]){
    await page.setViewportSize({width,height:900})
    for(const name of ['累计收益率','周期收益率']){
      await page.getByRole('button',{name,exact:true}).click()
      await page.locator('.trend').getByText('收益率超出计算范围',{exact:false}).waitFor()
      assert(await page.locator('.trend canvas').count()>0)
      assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))
      assert.doesNotMatch(await page.locator('.trend').innerText(),/NaN|Infinity|undefined|null/)
    }
    await page.screenshot({path:process.env.P5_DIR+'/phase62-overflow-'+width+'.png',fullPage:true})
  }
  await page.reload()
  await page.getByRole('button',{name:'累计收益率',exact:true}).click()
  await page.locator('.trend').getByText('收益率超出计算范围',{exact:false}).waitFor()
  assert.deepEqual(errors,[])
  console.log('Phase 6.2 Chrome',browser.version(),'real history and reload at 1440px and 390px')
} finally {
  await browser?.close()
  await new Promise(resolve=>server.httpServer.close(resolve))
}
