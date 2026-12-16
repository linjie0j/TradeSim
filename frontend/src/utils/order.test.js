import test from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { orderInput, matchesOrder, orderLabel, validOrder } from './orderContract.js'
import { clearOrder, lockOrder, readOrder, saveOrder } from './pendingOrderOperation.js'
import { isFundFlow } from './fundContract.js'

const stock = { securityId: '10001', board: 'STAR' }
const input = orderInput(stock, '25.5', '1000')
const t = '2026-12-09T10:00:00+08:00'
const op = { input, key: randomUUID(), accountId: '22' }
const order = { ...input, orderId: '101', accountId: '22', side: 'BUY', orderType: 'LIMIT',
  orderAmount: '25500.00', estimatedFee: '7.65', frozenAmount: '25507.65', requestId: op.key,
  createTime: t, updateTime: t, serverTime: t, expireTime: '2026-12-09T15:00:00+08:00',
  closeTime: null, status: 'PENDING', expiryPending: false, canCancel: true }

test('规范化限价并区分板块步长与金额上限', () => {
  assert.equal(input.orderPrice, '25.50')
  assert.equal(orderInput(stock, '1', '201').orderQuantity, 201)
  assert.equal(orderInput({ ...stock, board: 'MAIN' }, '1', '201'), null)
  assert.equal(orderInput({ ...stock, board: 'CHINEXT' }, '1', '300100'), null)
  for (const price of ['01', '10.000', '1e2', '9997000.90', '0.00', '-1']) {
    assert.equal(orderInput(stock, price, '201'), null)
  }
})

test('服务端时间与待到期标志一致，错误回执不得确认', () => {
  assert.ok(matchesOrder(order, op))
  for (const bad of [{ requestId: randomUUID() }, { accountId: '23' }, { orderQuantity: 900 },
    { estimatedFee: '5.00' }, { serverTime: order.expireTime }]) {
    assert.equal(matchesOrder({ ...order, ...bad }, op), false)
  }
  const due = { ...order, serverTime: order.expireTime, expiryPending: true, canCancel: false }
  assert.ok(validOrder(due))
  assert.equal(orderLabel(due), '已截止，等待行情确认')
})

test('已成交回执及从冻结余额结算的流水', () => {
  const filled = { ...order, closeTime: order.expireTime, status: 'FILLED', canCancel: false, serverTime: order.expireTime }
  assert.ok(validOrder(filled))
  assert.equal(orderLabel(filled), '已成交')
  const flow = { accountId: '22', orderId: '101', flowId: '3', executionId: '8', createTime: t, amount: '0.00',
    balanceBefore: '4.00', balanceAfter: '4.00', frozenBefore: '10.00', frozenAfter: '1.00',
    flowType: 'BUY_SETTLEMENT', requestId: 'BS:8', settlementAmount: '9.00' }
  assert.ok(isFundFlow(flow, '22'))
  for (const bad of [{ executionId: null }, { amount: '-9.00' }, { frozenAfter: '0.00' }, { settlementAmount: '0.00' }]) {
    assert.equal(isFundFlow({ ...flow, ...bad }, '22'), false)
  }
})

test('刷新保留原键，切换用户隔离记录，旧响应不能清除新记录', () => {
  const storage = new Map()
  globalThis.sessionStorage = { getItem: k => storage.get(k) ?? null,
    setItem: (k, v) => storage.set(k, v), removeItem: k => storage.delete(k) }
  const original = saveOrder('1', '22', input)
  assert.deepEqual(readOrder('1', '22'), original)
  assert.equal(readOrder('2', '22'), null)
  const other = saveOrder('2', '23', input)
  assert.throws(() => saveOrder('1', '22', input))
  const unlock = lockOrder('1', '22')
  assert.throws(() => lockOrder('1', '22'))
  unlock()
  clearOrder(original)
  const next = saveOrder('1', '22', input)
  assert.throws(() => clearOrder(original))
  assert.deepEqual(readOrder('1', '22'), next)
  assert.deepEqual(readOrder('2', '23'), other)
  storage.set([...storage.keys()][0], 'corrupt')
  assert.throws(() => readOrder('2', '23'))
})

test('校验两类内部流水及普通流水冻结快照', () => {
  const flow = { accountId: '22', orderId: '101', flowId: '1', createTime: t, amount: '-6.00',
    balanceBefore: '10.00', balanceAfter: '4.00', frozenBefore: '0.00', frozenAfter: '6.00',
    flowType: 'ORDER_FREEZE', requestId: 'OF:101' }
  assert.ok(isFundFlow(flow, '22'))
  assert.ok(isFundFlow({ ...flow, flowType: 'ORDER_UNFREEZE', requestId: 'OU:101',
    balanceBefore: '4.00', balanceAfter: '10.00', frozenBefore: '6.00', frozenAfter: '0.00', amount: '6.00' }, '22'))
  assert.equal(isFundFlow({ ...flow, frozenBefore: '1.00' }, '22'), false)
  assert.ok(isFundFlow({ ...flow, flowType: 'WITHDRAW', orderId: null,
    requestId: randomUUID(), frozenBefore: '6.00' }, '22'))
})

test('卖单不可确认买入请求，卖出入账不改变冻结资金', () => {
  const sell = { ...order, side: 'SELL', frozenAmount: '0.00' }
  assert.ok(validOrder(sell))
  assert.equal(matchesOrder(sell, op), false)
  assert.equal(validOrder({ ...sell, frozenAmount: '1.00' }), false)
  const flow = { accountId: '22', orderId: '101', flowId: '1', createTime: t, amount: '0.01',
    balanceBefore: '10.00', balanceAfter: '10.01', frozenBefore: '6.00', frozenAfter: '6.00',
    flowType: 'SELL_SETTLEMENT', requestId: 'SS:2', executionId: '2', settlementAmount: '0.01' }
  assert.ok(isFundFlow(flow, '22'))
  assert.equal(isFundFlow({ ...flow, frozenAfter: '0.00' }, '22'), false)
})
