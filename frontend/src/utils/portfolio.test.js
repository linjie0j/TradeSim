import test from 'node:test'
import assert from 'node:assert/strict'
import { validatePage, latest } from './portfolio.js'

const row = { securityId: '1', positionId: '5', totalQuantity: '9007199254740993',
  availableQuantity: '9007199254740992', frozenQuantity: '0', t1LockedQuantity: '1',
  costAmount: '905.0000', averageCost: '9.0500' }
const page = { page: 1, pageSize: 20, total: 1, records: [row] }

test('position precision and empty page', () => {
  assert.equal(validatePage(page, page, false), page)
  validatePage({ ...page, total: 0, records: [] }, page, false)
  for (const broken of [{ totalQuantity: 100 }, { costAmount: 1 }, { frozenQuantity: '1' }])
    assert.throws(() => validatePage({ ...page, records: [{ ...row, ...broken }] }, page, false))
})

test('execution contract and pagination', () => {
  const fill = { securityId: '1', orderId: '3', executionId: '2', side: 'BUY',
    quantity: 100, price: '9.0000', amount: '900.00', commission: '5.00' }
  const trades = { ...page, records: [fill] }
  validatePage(trades, page, true)
  for (const broken of [null, {}, { ...trades, page: 2 }, { ...trades, total: -1 },
    { ...page, records: [{ ...fill, commission: 5 }] }])
    assert.throws(() => validatePage(broken, page, true))
})

test('late success and error after identity change or new filter are stale', () => {
  let user = 1
  const start = latest(() => user)
  const old = start()
  const current = start()
  assert.equal(old(), false)
  assert.equal(current(), true)
  user++
  assert.equal(current(), false)
})
