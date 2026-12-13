import { isStringId, isApiTime } from './apiContract.js'
import { isFundBalance, moneyToCents, normalizeTransferAmount } from './money.js'

export function orderInput(stock, price, quantity) {
  const normalized = normalizeTransferAmount(price)
  if (!stock || !isStringId(stock.securityId) || !normalized || moneyToCents(normalized) > 999700089n
      || !/^[1-9][0-9]{0,6}(?![\s\S])/.test(quantity)) return null
  const q = Number(quantity)
  const max = { MAIN: 1000000, CHINEXT: 300000, STAR: 100000 }[stock.board]
  if (!max || q > max || (stock.board === 'STAR' ? q < 200 : q < 100 || q % 100)) return null
  return { securityId: stock.securityId, orderPrice: normalized, orderQuantity: q }
}

export function validQuote(data) {
  return data && [data.orderAmount, data.estimatedFee, data.frozenAmount].every(isFundBalance)
    && moneyToCents(data.orderAmount) + moneyToCents(data.estimatedFee) === moneyToCents(data.frozenAmount)
}

export function validOrder(row) {
  if (!validQuote(row) || ![row.orderId, row.accountId, row.securityId].every(isStringId)
      || !isFundBalance(row.orderPrice) || !Number.isSafeInteger(row.orderQuantity)
      || row.orderQuantity < 100 || row.side !== 'BUY' || row.orderType !== 'LIMIT'
      || ![row.createTime, row.updateTime, row.expireTime, row.serverTime].every(isApiTime)
      || !['PENDING', 'EXPIRED', 'CANCELED'].includes(row.status)) return false
  const pending = row.status === 'PENDING'
  const due = Date.parse(row.serverTime) >= Date.parse(row.expireTime)
  return (pending ? row.closeTime === null : isApiTime(row.closeTime))
    && row.expiryPending === (pending && due) && row.canCancel === (pending && !due)
    && moneyToCents(row.orderPrice) * BigInt(row.orderQuantity) === moneyToCents(row.orderAmount)
}

export function matchesOrder(row, op) {
  return validOrder(row) && row.accountId === op.accountId && row.requestId === op.key
    && row.securityId === op.input.securityId && row.orderPrice === op.input.orderPrice
    && row.orderQuantity === op.input.orderQuantity
}

export function orderLabel(row) {
  if (row.expiryPending) return '已到期，等待解冻'
  return { PENDING: '待处理', CANCELED: '已撤销', EXPIRED: '已过期' }[row.status]
}
