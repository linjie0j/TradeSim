import { isApiTime, isStringId } from './apiContract.js'
import { MAX_FUND_CENTS, INITIAL_FUND_AMOUNT, isFundBalance, moneyToCents, normalizeTransferAmount } from './money.js'

export function isRequestId(value) {
  return typeof value === 'string'
    && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}(?![\s\S])/.test(value)
}

export function isTransferType(value) {
  return value === 'DEPOSIT' || value === 'WITHDRAW'
}

export function isFundAccount(value) {
  return isStringId(value?.accountId)
    && isFundBalance(value.availableBalance)
    && isFundBalance(value.frozenBalance)
    && isFundBalance(value.totalBalance)
    && moneyToCents(value.availableBalance) + moneyToCents(value.frozenBalance) === moneyToCents(value.totalBalance)
}

export function isFundFlow(value, accountId) {
  if (!isStringId(value?.flowId) || value.accountId !== accountId
      || !isFundBalance(value.balanceBefore) || !isFundBalance(value.balanceAfter)
      || !isApiTime(value.createTime) || value.createTime.length !== 25 || typeof value.amount !== 'string') return false

  if (!isFundBalance(value.frozenBefore) || !isFundBalance(value.frozenAfter)) return false
  if (value.flowType === 'SELL_SETTLEMENT') {
    return isStringId(value.orderId) && isStringId(value.executionId) && value.requestId === 'SS:' + value.executionId
      && isFundBalance(value.amount) && value.amount === value.settlementAmount && moneyToCents(value.amount) > 0n
      && value.frozenBefore === value.frozenAfter
      && moneyToCents(value.balanceBefore) + moneyToCents(value.amount) === moneyToCents(value.balanceAfter)
      && moneyToCents(value.balanceAfter) + moneyToCents(value.frozenAfter) <= MAX_FUND_CENTS
  }
  if (value.flowType === 'BUY_SETTLEMENT') {
    return isStringId(value.orderId) && isStringId(value.executionId) && value.requestId === 'BS:' + value.executionId
      && value.amount === '0.00' && value.balanceBefore === value.balanceAfter
      && isFundBalance(value.settlementAmount) && moneyToCents(value.settlementAmount) > 0n
      && moneyToCents(value.frozenBefore) - moneyToCents(value.frozenAfter) === moneyToCents(value.settlementAmount)
      && moneyToCents(value.balanceBefore) + moneyToCents(value.frozenBefore) <= MAX_FUND_CENTS
  }
  if (value.executionId != null || (value.settlementAmount != null && value.settlementAmount !== '0.00')) return false
  const freeze = value.flowType === 'ORDER_FREEZE'
  const reserve = freeze || value.flowType === 'ORDER_UNFREEZE'
  const negative = freeze || value.flowType === 'WITHDRAW'
  const unsigned = negative ? value.amount.slice(1) : value.amount
  if (normalizeTransferAmount(unsigned) !== unsigned || (negative && value.amount[0] !== '-')) return false
  if (reserve) {
    if (!isStringId(value.orderId) || value.requestId !== (freeze ? 'OF:' : 'OU:') + value.orderId) return false
  } else if (value.orderId !== null) return false
  else if (value.flowType === 'INIT') {
    if (value.requestId !== 'INIT' || value.balanceBefore !== '0.00' || value.amount !== INITIAL_FUND_AMOUNT
        || value.frozenBefore !== '0.00') return false
  } else if (!isTransferType(value.flowType) || !isRequestId(value.requestId)) return false

  const delta = moneyToCents(value.amount)
  return moneyToCents(value.balanceBefore) + delta === moneyToCents(value.balanceAfter)
    && moneyToCents(value.frozenBefore) - (reserve ? delta : 0n) === moneyToCents(value.frozenAfter)
    && moneyToCents(value.balanceBefore) + moneyToCents(value.frozenBefore) <= MAX_FUND_CENTS
    && moneyToCents(value.balanceAfter) + moneyToCents(value.frozenAfter) <= MAX_FUND_CENTS
}

export function matchesTransfer(value, operation) {
  const amount = operation.flowType === 'WITHDRAW' ? '-' + operation.amount : operation.amount
  return isFundFlow(value, operation.accountId)
    && value.requestId === operation.requestId && value.flowType === operation.flowType && value.amount === amount
}

export function isFlowPage(value, accountId, page, pageSize) {
  if (!Number.isSafeInteger(value?.total) || value.total < 0
      || value.page !== page || value.pageSize !== pageSize || !Array.isArray(value.records)) return false

  const expected = Math.min(pageSize, Math.max(0, value.total - (page - 1) * pageSize))
  return value.records.length === expected
    && value.records.every(record => isFundFlow(record, accountId))
    && new Set(value.records.map(record => record.flowId)).size === value.records.length
}
