import { isStringId } from './apiContract.js'

export function latest(identity) {
  let generation = 0
  return () => {
    const owner = identity()
    const ticket = ++generation
    return () => ticket === generation && owner === identity()
  }
}

const fixed = (value, scale) => typeof value === 'string' &&
  /^\d+\.\d+$/.test(value) && value.split('.')[1].length === scale

export function valid(row, trades) {
  if (!row || !isStringId(row.securityId)) return false
  if (trades) return isStringId(row.executionId) && isStringId(row.orderId) &&
    ['BUY', 'SELL'].includes(row.side) && Number.isSafeInteger(row.quantity) && row.quantity > 0 &&
    fixed(row.price, 4) && fixed(row.amount, 2) && fixed(row.commission, 2)

  const quantities = [row.totalQuantity, row.availableQuantity, row.frozenQuantity, row.t1LockedQuantity]
  if (!quantities.every(q => typeof q === 'string' && /^\d+$/.test(q))) return false
  const [total, available, frozen, locked] = quantities.map(BigInt)
  return isStringId(row.positionId) && total > 0n && total === available + frozen + locked &&
    fixed(row.costAmount, 4) && fixed(row.averageCost, 4)
}

export function validatePage(data, query, trades) {
  if (!data || data.page !== query.page || data.pageSize !== query.pageSize ||
      !Number.isSafeInteger(data.total) || data.total < 0 || !Array.isArray(data.records) ||
      data.records.length !== Math.max(0, Math.min(query.pageSize, data.total - (query.page - 1) * query.pageSize)) ||
      !data.records.every(row => valid(row, trades))) throw new Error('查询结果格式异常，请重试')
  return data
}
