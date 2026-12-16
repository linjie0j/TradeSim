import { isStringId, isApiTime } from './apiContract.js'
import { isFundBalance, moneyToCents, normalizeTransferAmount } from './money.js'

export function orderInput(stock, price, quantity, side = 'BUY', position) {
  if (!['BUY', 'SELL'].includes(side) || typeof quantity !== 'string') return null
  const normalized = normalizeTransferAmount(price)
  if (!stock || !isStringId(stock.securityId) || !normalized || moneyToCents(normalized) > 999700089n
      || !/^[1-9][0-9]{0,6}(?![\s\S])/.test(quantity)) return null
  const q = Number(quantity)
  const max = { MAIN: 1000000, CHINEXT: 300000, STAR: 100000 }[stock.board]
  if (!max || q > max) return null
  const below = q < (stock.board === 'STAR' ? 200 : 100)
  if (below) {
    if (side !== 'SELL' || position?.securityId !== stock.securityId ||
        position.totalQuantity !== quantity || position.availableQuantity !== quantity ||
        position.frozenQuantity !== '0' || position.t1LockedQuantity !== '0') return null
  } else if (stock.board !== 'STAR' && q % 100) return null
  return { securityId: stock.securityId, orderPrice: normalized, orderQuantity: q }
}

export function validQuote(data) {
  return data && [data.orderAmount, data.estimatedFee, data.frozenAmount].every(isFundBalance)
    && moneyToCents(data.orderAmount) + moneyToCents(data.estimatedFee) === moneyToCents(data.frozenAmount)
}

export function validOrder(row) {
  const sell = row?.side === 'SELL'
  const validCash = sell
    ? row.frozenAmount === '0.00' && [row.orderAmount, row.estimatedFee].every(
      value => typeof value === 'string' && /^(0|[1-9][0-9]{0,15})[.][0-9]{2}$/.test(value))
    : validQuote(row)
  if (!validCash || ![row.orderId, row.accountId, row.securityId].every(isStringId)
      || !isFundBalance(row.orderPrice) || !Number.isSafeInteger(row.orderQuantity)
      || row.orderQuantity < (sell ? 1 : 100) || row.orderQuantity > 1000000 || (!sell && row.side !== 'BUY') || row.orderType !== 'LIMIT'
      || ![row.createTime, row.updateTime, row.expireTime, row.serverTime].every(isApiTime)
      || !['PENDING', 'FILLED', 'EXPIRED', 'CANCELED'].includes(row.status)) return false
  const pending = row.status === 'PENDING'
  const due = Date.parse(row.serverTime) >= Date.parse(row.expireTime)
  return (pending ? row.closeTime === null : isApiTime(row.closeTime))
    && row.expiryPending === (pending && due) && row.canCancel === (pending && !due)
    && moneyToCents(row.orderPrice) * BigInt(row.orderQuantity) === moneyToCents(row.orderAmount)
}

export function matchesOrder(row, op) {
  return validOrder(row) && row.side === (op.side ?? 'BUY') && row.accountId === op.accountId && row.requestId === op.key
    && row.securityId === op.input.securityId && row.orderPrice === op.input.orderPrice
    && row.orderQuantity === op.input.orderQuantity
}

export function orderLabel(row) {
  if (row.expiryPending) return '已截止，等待行情确认'
  return { PENDING: '待处理', FILLED: '已成交', CANCELED: '已撤销', EXPIRED: '已过期' }[row.status]
}

export function orderPath(side) {
  if (side === 'SELL') return '/orders/sell'
  if (side === 'BUY') return '/orders'
  throw new Error('委托方向异常')
}

export function settlement(row) {
  const net = moneyToCents(row.amount) + (row.side === 'SELL' ? -1n : 1n) * moneyToCents(row.commission)
  const digits = (net < 0n ? -net : net).toString().padStart(3, '0')
  return (net < 0n ? '-' : '') + digits.slice(0, -2) + '.' + digits.slice(-2)
}

export function validSellQuote(data, input) {
  if (!data || typeof data.canSubmit !== 'boolean' || data.securityId !== input.securityId ||
      data.orderPrice !== input.orderPrice || data.orderQuantity !== input.orderQuantity ||
      data.estimatedFrozenQuantity !== input.orderQuantity ||
      ![data.orderAmount, data.estimatedCommission].every(x => typeof x === 'string' && /^\d+\.\d{2}$/.test(x)) ||
      ![data.totalQuantity, data.availableQuantity, data.frozenQuantity, data.t1LockedQuantity]
        .every(x => typeof x === 'string' && /^\d+$/.test(x))) return false
  const amount = moneyToCents(data.orderAmount)
  return amount === moneyToCents(input.orderPrice) * BigInt(input.orderQuantity) &&
    data.estimatedNetProceeds === settlement({ amount: data.orderAmount, commission: data.estimatedCommission, side: 'SELL' }) &&
    BigInt(data.totalQuantity) === BigInt(data.availableQuantity) + BigInt(data.frozenQuantity) + BigInt(data.t1LockedQuantity) &&
    (!data.canSubmit || (amount > moneyToCents(data.estimatedCommission) && BigInt(data.availableQuantity) >= BigInt(input.orderQuantity)))
}

export const statusText = row => row.expiryPending ? '已截止，等待撮合或结算' :
  row.status === 'EXPIRED' ? '已到期未成交' : orderLabel(row)

export const resource = row => row.side === 'SELL' ? row.orderQuantity + ' 股' : row.frozenAmount + ' 元'
