import test from 'node:test'
import assert from 'node:assert/strict'
import { orderInput, orderPath, resource, settlement, statusText, validSellQuote } from './orderContract.js'
import { saveOrder, readOrder, sameOrder, clearOrder } from './pendingOrderOperation.js'
import { latest } from './portfolio.js'

const securityId = '9223372036854775807'
const stock = { securityId, board: 'STAR' }
const held = n => ({ securityId, totalQuantity: n, availableQuantity: n, frozenQuantity: '0', t1LockedQuantity: '0' })
const sell = n => orderInput(stock,'5.01',n,'SELL',held(n))

test('方向仅选择端点，保持三字段和大整数 ID', () => {
  assert.equal(orderPath('BUY'),'/orders')
  assert.equal(orderPath('SELL'),'/orders/sell')
  assert.throws(() => orderPath(''))
  assert.deepEqual(sell('1'), { securityId, orderPrice: '5.01', orderQuantity: 1 })
  for (const n of ['1e2','1.0','0','-1','100001','01']) assert.equal(sell(n),null)
})
for (const n of ['1','100','199']) test('科创板清仓 '+n, () => {
  assert.equal(sell(n).orderQuantity,Number(n))
  assert.equal(orderInput(stock,'10',n),null)
  for (const change of [{totalQuantity:'201'},{availableQuantity:'0'},{frozenQuantity:'1'},
    {t1LockedQuantity:'1'},{securityId:'9'}])
    assert.equal(orderInput(stock,'10',n,'SELL',{...held(n),...change}),null)
})
test('常规步长和上限不能被全选绕过', () => {
  for (const board of ['MAIN','CHINEXT']) {
    const input = n => orderInput({...stock,board},'10',n,'SELL',held(n))
    assert.equal(input('37').orderQuantity,37)
    assert.equal(input('101'),null)
    assert.equal(input('1000100'),null)
  }
})
test('以整数分结算买入支出和卖出净额', () => {
  assert.equal(settlement({side:'BUY',amount:'99999999999999.99',commission:'5.01'}),'100000000000005.00')
  assert.equal(settlement({side:'SELL',amount:'1200.00',commission:'5.00'}),'1195.00')
})
test('非正预估只可展示，复核方向和金额', () => {
  for (const [price, net] of [['4.99','-0.01'],['5.00','0.00'],['5.01','0.01']]) {
    const input = {...sell('1'),orderPrice:price}
    const quote = {...input,...held('1'),estimatedFrozenQuantity:1,estimatedCommission:'5.00',
      estimatedNetProceeds:net,orderAmount:price,canSubmit:price==='5.01'}
    assert.ok(validSellQuote(quote,input))
    assert.equal(validSellQuote({...quote,canSubmit:true},input),price==='5.01')
    assert.equal(validSellQuote({...quote,securityId:'2'},input),false)
  }
})
test('同键不能更改方向或跨账户清理，旧版仅识别完整买入', () => {
  const storage = new Map()
  globalThis.sessionStorage = { getItem:k=>storage.get(k)??null,setItem:(k,v)=>storage.set(k,v),removeItem:k=>storage.delete(k) }
  const op = saveOrder('1','2',sell('1'),'SELL')
  assert.deepEqual(readOrder('1','2'),op)
  assert.equal(readOrder('2','2'),null)
  assert.equal(readOrder('1','3'),null)
  assert.equal(sameOrder({...op,side:'BUY'}),false)
  assert.throws(()=>clearOrder({...op,side:'BUY'}))
  assert.throws(()=>saveOrder('1','2',sell('201'),'BUY'))
  const slot = [...storage.keys()][0]
  const {side,...legacy} = op
  for(const invalid of [legacy,{...legacy,version:1},{...op,version:1},{...op,userId:'9'}]){
    storage.set(slot,JSON.stringify(invalid))
    assert.throws(()=>readOrder('1','2'))
  }
  storage.set(slot,JSON.stringify({...legacy,version:1,input:sell('201')}))
  const recovered=readOrder('1','2')
  assert.equal(recovered.side,'BUY')
  assert.equal(recovered.key,op.key)
  clearOrder(recovered)
})
test('切换方向、改价、换证券和身份变化淘汰旧预估', () => {
  let identity=1
  const request=latest(()=>identity)
  for(const change of ['side','price','securityId']){
    const previous=request()
    const current=request()
    assert.ok(!previous() && current(),change)
  }
  const stale=request()
  identity++
  assert.equal(stale(),false)
})
test('截止待处理不误报到期，冻结快照按方向标注', () => {
  assert.equal(statusText({expiryPending:true,status:'PENDING'}),'已截止，等待撮合或结算')
  assert.equal(statusText({status:'EXPIRED'}),'已到期未成交')
  assert.equal(resource({side:'BUY',frozenAmount:'1005.00'}),'1005.00 元')
  assert.equal(resource({side:'SELL',orderQuantity:1}),'1 股')
})

test('旧请求 401 不退出新身份，新身份 401 正常处理', async () => {
  const { default: request, observeAuthFailures } = await import('./request.js')
  let version = 1
  const failures = []
  observeAuthFailures(() => version, reason => failures.push(reason))
  let release
  const delayed = new Promise(resolve => { release = resolve })
  let started
  const dispatched = new Promise(resolve => { started = resolve })
  const adapter = async config => {
    started()
    await delayed
    throw Object.assign(new Error('expired'), {
      config, response: { status: 401, data: { code: 1006, message: 'required', data: null } }
    })
  }
  const stale = request.get('/orders', { adapter })
  await dispatched
  version++
  release()
  await assert.rejects(stale)
  assert.deepEqual(failures, [])
  await assert.rejects(request.get('/orders', { adapter }))
  assert.deepEqual(failures, ['required'])
})
