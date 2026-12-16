// Run from the repository root by Phase6Test with the local Playwright module path.
import { createRequire } from 'node:module'
import { createInterface } from 'node:readline'
import assert from 'node:assert/strict'
import { createServer } from '../frontend/node_modules/vite/dist/node/index.js'

const [modulePath, port, security, user] = process.argv.slice(2)
const { chromium } = createRequire(import.meta.url)(modulePath)
const lines = createInterface({ input: process.stdin })[Symbol.asyncIterator]()
const origin = 'http://localhost:5173'
const server = await createServer({
  root: 'frontend', server: { host: 'localhost', strictPort: true, port: 5173,
    proxy: { '/api': { target: 'http://127.0.0.1:' + port, changeOrigin: false } } }
})
let browser, page
try {
  await server.listen()
  browser = await chromium.launch({ channel: 'chrome', headless: true })
  page = await browser.newPage({ viewport: { width: 1600, height: 900 } })
  page.setDefaultTimeout(12000)
  const go = path => page.goto(origin + path)
  const click = name => page.getByRole('button', { name, exact: true }).click()
  const see = text => page.getByText(text, { exact: false }).first().waitFor()
  const row = page.locator('.el-table__body tr').first()
  const values = async expected => {
    await row.waitFor()
    const cells = await row.locator('td').allTextContents()
    for (const value of expected) assert(cells.includes(value), cells.join('|'))
    console.log('ROW', cells.join('|'))
  }
  async function register(name) {
    await go('/register')
    const password = 'Test9x' + name
    for (const [i, value] of [name, password, password].entries()) await page.locator('input').nth(i).fill(value)
    await page.locator('button[type=submit]').click()
    await page.waitForURL('**/login')
    await page.getByPlaceholder('请输入用户名').fill(name)
    await page.getByPlaceholder('请输入密码').fill(password)
    await page.locator('button[type=submit]').click()
    await page.waitForURL('**/home')
    await go('/account')
    await page.getByPlaceholder('请输入账户名称').fill('专项模拟账户')
    await click('申请开户')
    await see('开户时间')
  }
  const star = process.argv[6]
  const rows = page.locator('.el-table__body tr')
  const price = page.getByPlaceholder('请输入限价', { exact: false })
  const step = async msg => {
    console.log('STEP ' + msg)
    assert.equal((await lines.next()).value, 'ok')
  }
  page.on('pageerror', e => console.log('JSERROR',e.message))
  const login = async name => {
    await page.getByPlaceholder('请输入用户名').fill(name)
    await page.getByPlaceholder('请输入密码').fill('Test9x'+name)
    await page.locator('button[type=submit]').click()
    await page.waitForURL('**/trade')
  }
  const logout = async () => {
    const cookie = (await page.context().cookies()).find(c => c.httpOnly)
    await step('TOKEN ' + JSON.parse(Buffer.from(cookie.value.split('.')[1], 'base64url')).jti)
    await click('退出登录')
    await click('确认退出')
    await page.waitForURL(/\/login/)
    await go('/trade')
    await page.waitForURL(/login.*next=trade/)
  }
  const fund = async amount => {
    await go('/funds')
    await page.locator('.balance-grid').getByText(amount,{exact:false}).first().waitFor()
  }
  const init = async () => {
    await go('/funds')
    await click('初始化模拟资金')
    await click('确认初始化')
    await page.locator('.balance-grid').getByText('1,000,000.00',{exact:false}).first().waitFor()
  }
  const holding = async expected => {
    await go('/positions')
    await row.waitFor()
    assert.deepEqual((await row.locator('td').allTextContents()).slice(2,6),expected)
    console.log('P6 SHARES',expected.join('/'))
  }
  const trade = async (dir, limit, amount) => {
    await page.locator('.reference').waitFor()
    if (amount === 'all') await click('全部可卖')
    else await page.getByPlaceholder('请输入股数').fill(String(amount))
    await price.fill(limit)
    await click('提交'+dir+'委托')
    await click('确认提交')
  }
  const success = async () => {
    await see('初始冻结')
    console.log('P6 RECEIPT', await page.locator('.el-alert--success').innerText())
  }
  const cancel = async () => {
    await go('/orders')
    await click('撤单')
    await click('确认撤单')
    await see('冻结已解除')
  }
  const writes=[]
  page.on('request', req => {
    if (req.method()==='POST' && /\/api\/v1\/orders(\/sell)?$/.test(req.url()))
      writes.push([req.url(),req.headers()['idempotency-key'],req.headers()['x-expected-account-id'],req.postData()])
  })
  let other=false
  const lost = async dir => {
    const start=writes.length
    const buy=dir==='BUY'
    const endpoint='**/api/v1/orders'+(buy?'':'/sell')
    let dropped
    await page.route(endpoint,async route=>{
      const response=await route.fetch()
      dropped=response.status()
      await route.abort('failed')
    },{times:1})
    await trade(buy?'买入':'卖出','10',100)
    await see('无法连接服务器')
    assert.equal(dropped,201)
    const original=writes[start]
    await step(dir+' '+original[1])
    await page.reload()
    await see(original[1])
    await page.locator('.switch .el-radio-button').nth(buy?1:0).click()
    await see(original[1])
    await go('/trade?securityId='+star+'&side='+(buy?'SELL':'BUY'))
    await see(original[1])
    await step('EXPIRE')
    const denied = page.waitForResponse(r => r.url().includes('/api/v1/') && r.status() === 401)
    await go('/trade')
    await denied
    await page.waitForURL(/login.*next=trade/)
    assert.equal(writes.length,start+1)
    await login(user)
    await see(original[1])
    assert.equal(writes.length,start+1)
    console.log('EXPIRED JWT 401 + login without resubmit',dir)
    await logout()
    if(!other){
      await register(user+'b')
      await init()
      other=true
    } else await login(user+'b')
    await go('/trade?securityId='+security)
    await price.waitFor()
    assert.equal(await page.locator('.pending').count(),0)
    await go('/orders')
    await see('暂无符合条件的委托')
    await go('/positions')
    await see('暂无证券持仓')
    await go('/trades')
    await see('暂无成交记录')
    await fund('1,000,000.00')
    await rows.filter({hasText:'初始资金'}).first().waitFor()
    assert.equal(await rows.count(),1)
    await logout()
    await login(user)
    await see(original[1])
    assert.equal(writes.length,start+1)
    const replay = page.waitForResponse(r => r.url() === original[0] && r.request().method() === 'POST')
    await click('使用原键重试')
    await click('确认提交')
    await success()
    assert.equal((await replay).status(),200)
    assert.equal(writes.length,start+2)
    assert.deepEqual(writes[start+1],original)
    await step(dir+' '+original[1])
    console.log('P6 RECOVER',dir,original[1],dropped)
  }
  await go('/trade')
  await page.waitForURL(/login.*next=trade/)
  await register(user)
  await init()
  await go('/market')
  await page.getByRole('link',{name:'order_fixture'}).first().waitFor()
  await page.locator('.el-table__body tr').filter({hasNotText:'688976'}).first().getByRole('link',{name:'order_fixture'}).click()
  await click('模拟买入')
  await trade('买入','10',100)
  await success()
  await fund('1,005.00')
  await cancel()
  await fund('1,000,000.00')
  await go('/trade?securityId='+security)
  await lost('BUY')
  await step('BUY_FILL')
  await fund('999,095.00')
  await go('/trades')
  await values(['905.00'].map(x=>'支出 '+x))
  await holding(['100','0','0','100'])
  assert.ok(await page.getByRole('button',{name:'卖出',exact:true}).isDisabled())
  await step('UNLOCK')
  await page.reload()
  await click('卖出')
  await trade('卖出','10','all')
  await success()
  await holding(['100','0','100','0'])
  await cancel()
  await holding(['100','100','0','0'])
  await click('卖出')
  await trade('卖出','10',100)
  await success()
  await step('CUTOFF')
  await go('/orders')
  await see('已截止，等待撮合或结算')
  assert.equal(await page.getByRole('button',{name:'撤单',exact:true}).count(),0)
  await step('MISS')
  await page.reload()
  await see('已到期未成交')
  await holding(['100','100','0','0'])
  await click('卖出')
  await lost('SELL')
  await fund('999,095.00')
  await holding(['100','0','100','0'])
  await step('SELL_FILL')
  await go('/orders')
  await see('已成交')
  assert.equal(await page.getByRole('button',{name:'撤单',exact:true}).count(),0)
  await go('/positions')
  await see('暂无证券持仓')
  await go('/trades')
  await page.reload()
  await values(['净收入 1195.00'])
  assert.equal(await rows.count(),2)
  await fund('1,000,290.00')
  await see('买入结算')
  await see('卖出结算')
  for(const [type,amount] of [['买入结算','905.00'],['卖出结算','1,195.00'],['委托解冻','100.00']])
    await rows.filter({hasText:type}).getByText(amount,{exact:true}).first().waitFor()
  await click('模拟转出')
  await click('全部转出')
  await click('确认提交')
  await see('已确认资金流水')
  await go('/account')
  await click('申请销户')
  await click('确认销户')
  await see('已销户（CLOSED）')
  for(const side of ['SELL','BUY']){
    await go('/trade?securityId='+security+'&side='+side)
    await see('账户已销户')
    assert.equal(await price.count(),0)
  }
  await go('/trades')
  await row.waitFor()
  assert.equal(await rows.count(),2)
  await logout()
  await login(user+'b')
  await go('/trade?securityId='+star)
  await trade('买入','10',201)
  await success()
  await step('STAR_BUY')
  await holding(['201','201','0','0'])
  await click('卖出')
  await trade('卖出','10',200)
  await success()
  await step('STAR_SELL')
  await holding(['1','1','0','0'])
  await values(['9.0249'])
  assert.deepEqual((await row.locator('td').allTextContents()).slice(6,8),['9.0249','9.0249'])
  await click('卖出')
  await click('全部可卖')
  for(const [p,net] of [['4.99','-0.01'],['5.00','0.00']]){
    await price.fill(p)
    await page.locator('.trade dl dd').last().filter({hasText:net+' 元'}).waitFor()
    await see('卖出净收入必须大于零')
    assert.ok((await page.locator('.trade dl').innerText()).includes(net+' 元'))
    assert.ok(await page.getByRole('button',{name:'提交卖出委托'}).isDisabled())
  }
  await trade('卖出','5.01','all')
  await success()
  await step('TAIL')
  await go('/positions')
  await see('暂无证券持仓')
  await go('/trades')
  await values(['净收入 0.01'])
  console.log('CHROME6 PASS',browser.version())
} catch (e) {
  console.error('FAIL6', e.stack.slice(0, 650), await page?.locator('body').innerText().catch(() => ''))
  process.exitCode = 1
} finally {
  await browser?.close()
  await server.close()
  process.stdin.destroy()
}
