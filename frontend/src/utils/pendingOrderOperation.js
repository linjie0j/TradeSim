import { isStringId } from './apiContract.js'
import { normalizeTransferAmount } from './money.js'

const storageError = '无法核对本标签页待确认委托，请先查询委托记录。'
const slots = new Set()

function slot(userId, accountId) {
  if (!isStringId(userId) || !isStringId(accountId)) throw new Error(storageError)
  return 'tradesim:order:pending:v1:' + userId + ':' + accountId
}

export function readOrder(userId, accountId) {
  try {
    const raw = sessionStorage.getItem(slot(userId, accountId))
    if (raw === null) return null
    const op = JSON.parse(raw)
    const input = op.input
    const legacy = op.version === 1 && !Object.hasOwn(op, 'side')
    if (legacy) op.side = 'BUY'
    if ((!legacy && op.version !== 2) || Object.keys(op).length !== 7
      || !['BUY', 'SELL'].includes(op.side) || typeof op.createdAt !== 'string'
      || new Date(op.createdAt).toISOString() !== op.createdAt
      || op.userId !== userId || op.accountId !== accountId
      || typeof op.key !== 'string' || !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(op.key)
      || !isStringId(input.securityId) || Object.keys(input).length !== 3
      || !input.orderPrice || normalizeTransferAmount(input.orderPrice) !== input.orderPrice
      || !Number.isInteger(input.orderQuantity) || input.orderQuantity < (op.side === 'SELL' ? 1 : 100) || input.orderQuantity > 1000000
      || BigInt(input.orderPrice.replace('.', '')) > 999700089n
      || [input.securityId, userId, accountId].some(id => BigInt(id) > 9223372036854775807n)) throw new Error()
    return op
  } catch { throw new Error(storageError) }
}

export function lockOrder(userId, accountId) {
  const name = slot(userId, accountId)
  if (slots.has(name)) throw new Error('原委托仍在提交中。')
  slots.add(name)
  return () => slots.delete(name)
}

export function saveOrder(userId, accountId, input, side = 'BUY') {
  if (!['BUY', 'SELL'].includes(side)) throw new Error(storageError)
  if (readOrder(userId, accountId)) throw new Error('请先核对原委托。')
  const op = { userId, accountId, version: 2, side, input: { ...input }, key: crypto.randomUUID(), createdAt: new Date().toISOString() }
  try {
    sessionStorage.setItem(slot(userId, accountId), JSON.stringify(op))
    if (!sameOrder(op)) throw new Error()
    return op
  } catch { throw new Error(storageError) }
}

export function sameOrder(op) {
  return JSON.stringify(readOrder(op.userId, op.accountId)) === JSON.stringify(op)
}

export function clearOrder(op) {
  if (!sameOrder(op)) throw new Error(storageError)
  sessionStorage.removeItem(slot(op.userId, op.accountId))
  if (readOrder(op.userId, op.accountId)) throw new Error(storageError)
}
