// Run from the repository root by PortfolioLifecycleIT with the local Playwright module path.
import { createRequire } from 'node:module'
import { createInterface } from 'node:readline'
import assert from 'node:assert/strict'
import { preview } from '../../frontend/node_modules/vite/dist/node/index.js'

const [modulePath, port, security, user] = process.argv.slice(2)
const { chromium } = createRequire(import.meta.url)(modulePath)
const lines = createInterface({ input: process.stdin })[Symbol.asyncIterator]()
const origin = 'http://localhost:5173'
const server = await preview({
  root: 'frontend', preview: { host: 'localhost', strictPort: true, port: 5173,
    proxy: { '/api': { target: 'http://127.0.0.1:' + port, changeOrigin: false } } }
})
let browser, page
try {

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
  const errors=[]
  page.on('pageerror',e=>errors.push(e.name))
  await page.clock.setFixedTime(new Date('2026-12-18T17:00:00+08:00'))
  await register(user)
  await init()
  await step('OPEN')
  await go('/market/'+security)
  await click('加入自选')
  await see('已加入自选')
  await click('模拟买入')
  await trade('买入','10',200)
  await success()
  await fund('997,995.00')
  await step('BUY')
  await holding(['200','0','0','200'])
  await step('RELEASE')
  await go('/portfolio')
  await page.locator('.plot canvas').first().waitFor()
  await go('/positions')
  await click('卖出')
  await trade('卖出','10',100)
  await success()
  await step('PARTIAL')
  await holding(['100','100','0','0'])
  await go('/portfolio?tab=realized')
  await page.locator('[data-key=allocatedSellCost]').waitFor()
  await click('累计收益率')
  await page.locator('.trend canvas').waitFor()
  await page.screenshot({path:process.env.P5_DIR+'/partial-sale.png',fullPage:true})
  await go('/positions')
  await click('卖出')
  await trade('卖出','10','all')
  await success()
  await step('EXIT')
  await fund('1,000,585.00')
  await click('模拟转出')
  await click('全部转出')
  await click('确认提交')
  await see('已确认资金流水')
  await go('/account')
  await click('申请销户')
  await click('确认销户')
  await see('已销户（CLOSED）')
  await go('/portfolio?tab=realized')
  await see('历史只读')
  await page.locator('[data-key=allocatedSellCost]').first().waitFor()
  assert.equal(await page.locator('.records tbody tr').count(),2)
  await page.screenshot({path:process.env.P5_DIR+'/life-closed.png',fullPage:true})
  await logout()
  assert.deepEqual(errors,[])
  console.log('LIFECYCLE PASS')
} catch(e){
 console.log('FAIL',e.stack)
 process.exitCode=1
} finally {
 await browser?.close()
 await server.close()
 process.exit(process.exitCode||0)
}
