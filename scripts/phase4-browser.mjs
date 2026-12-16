// Run from the repository root by Phase4Test with the local Playwright module path.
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
  await register(user)
  await go('/funds')
  await click('初始化模拟资金')
  await click('确认初始化')
  await see('可用资金')
  await go('/trade?securityId=' + security)
  await page.getByPlaceholder('请输入限价', { exact: false }).fill('10')
  await click('提交买入委托')
  await click('确认提交')
  await see('初始冻结')
  const cookie = (await page.context().cookies()).find(c => c.httpOnly)
  console.log('MATCH ' + JSON.parse(Buffer.from(cookie.value.split('.')[1], 'base64url')).jti)
  const order = (await lines.next()).value
  await go('/positions')
  await values(['100', '0', '905.0000', '9.0500'])
  assert.deepEqual((await row.locator('td').allTextContents()).slice(2, 6), ['100', '0', '0', '100'])
  await go('/trades')
  await values([order, '100', '9.0000', '900.00', '5.00'])
  await page.getByPlaceholder('证券 ID').fill('9223372036854775807')
  await click('查询')
  await see('暂无成交记录')
  await page.getByPlaceholder('证券 ID').fill(security)
  await click('查询')
  await values([order])
  await page.locator('.el-pagination .el-select').click()
  await page.locator('.el-select-dropdown__item:visible').first().click()
  await values([order])
  await go('/positions')
  await values(['905.0000'])
  console.log('RELEASE')
  await lines.next()
  await page.reload()
  await values(['100', '905.0000'])
  assert.deepEqual((await row.locator('td').allTextContents()).slice(2, 6), ['100', '100', '0', '0'])
  await click('退出登录')
  await click('确认退出')
  await page.waitForURL(/\/login/)
  await register(user + 'b')
  await go('/positions')
  await see('暂无证券持仓')
  await go('/trades')
  await see('暂无成交记录')
  console.log('CHROME PASS', browser.version())
} catch (e) {
  console.error(e.message.slice(0, 350), await page?.locator('body').innerText().catch(() => ''))
  process.exitCode = 1
} finally {
  await browser?.close()
  await server.close()
  process.stdin.destroy()
}
