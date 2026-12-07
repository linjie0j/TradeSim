export const MAX_FUND_CENTS = 100000000000n
export const INITIAL_FUND_AMOUNT = '1000000.00'

const inputAmount = /^(0|[1-9][0-9]{0,9})(?:\.([0-9]{1,2}))?(?![\s\S])/
const balanceAmount = /^(?:0|[1-9][0-9]{0,9})\.[0-9]{2}(?![\s\S])/

// Call only with a validated, normalized two-decimal string.
export function moneyToCents(amount) {
  return BigInt(amount.replace('.', ''))
}

export function normalizeTransferAmount(rawAmount) {
  const match = typeof rawAmount === 'string' && inputAmount.exec(rawAmount)
  if (!match) return null

  const [, whole, fraction = ''] = match
  const normalized = whole + '.' + fraction.padEnd(2, '0')
  const cents = moneyToCents(normalized)
  return cents > 0n && cents <= MAX_FUND_CENTS ? normalized : null
}

export function isFundBalance(value) {
  return typeof value === 'string'
    && balanceAmount.test(value)
    && moneyToCents(value) <= MAX_FUND_CENTS
}

export function transferAmountError(flowType, amount, balances) {
  if (!amount) return '请输入 0.01 至 1,000,000,000.00 元的金额，最多两位小数。'
  const cents = moneyToCents(amount)
  if (flowType === 'WITHDRAW' && cents > moneyToCents(balances.availableBalance)) {
    return '转出金额不能超过可用资金。'
  }
  if (flowType === 'DEPOSIT' && cents + moneyToCents(balances.totalBalance) > MAX_FUND_CENTS) {
    return '转入后的总资金不能超过 1,000,000,000.00 元。'
  }
  return ''
}

export function formatMoney(value) {
  const [whole, fraction] = value.split('.')
  return whole.replace(/\B(?=(?:[0-9]{3})+(?![0-9]))/g, ',') + '.' + fraction
}
