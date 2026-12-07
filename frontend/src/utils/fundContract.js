import { isApiTime, isStringId } from './apiContract'
import { INITIAL_FUND_AMOUNT, isFundBalance, moneyToCents, normalizeTransferAmount } from './money'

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

  const unsigned = value.flowType === 'WITHDRAW' ? value.amount.slice(1) : value.amount
  if (normalizeTransferAmount(unsigned) !== unsigned
      || (value.flowType === 'WITHDRAW' && value.amount[0] !== '-')) return false

  if (value.flowType === 'INIT') {
    if (value.requestId !== 'INIT' || value.balanceBefore !== '0.00' || value.amount !== INITIAL_FUND_AMOUNT) return false
  } else if (!isTransferType(value.flowType) || !isRequestId(value.requestId)) {
    return false
  }

  return moneyToCents(value.balanceBefore) + moneyToCents(value.amount) === moneyToCents(value.balanceAfter)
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
