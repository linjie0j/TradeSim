import { isStringId } from './apiContract.js'

export const MAX_HISTORY_DAYS = 366
const MIN_DATE = '1000-01-01'
const MAX_SECURITY_ID = '9223372036854775807'

export function isSecurityId(value) {
  if (typeof value !== 'string') return false
  const digits = value.replace(/^0+/, '')
  return isStringId(digits) && (digits.length < MAX_SECURITY_ID.length
    || (digits.length === MAX_SECURITY_ID.length && digits <= MAX_SECURITY_ID))
}

function dateTimestamp(value) {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}(?![\s\S])/.test(value)
      || value < MIN_DATE) return null
  const time = Date.parse(value + 'T00:00:00Z')
  return Number.isFinite(time) && new Date(time).toISOString().slice(0, 10) === value ? time : null
}

export function defaultHistoryRange(endDate) {
  const day = 86400000
  const start = Math.max(dateTimestamp(MIN_DATE), dateTimestamp(endDate) - (MAX_HISTORY_DAYS - 1) * day)
  return { startDate: new Date(start).toISOString().slice(0, 10), endDate }
}

export function historyRangeError(startDate, endDate) {
  if (!startDate || !endDate) return '请选择开始日期和结束日期。'
  const start = dateTimestamp(startDate)
  const end = dateTimestamp(endDate)
  if (start === null || end === null) return '请输入 1000-01-01 至 9999-12-31 的有效日期。'
  if (start > end) return '开始日期不能晚于结束日期。'
  if ((end - start) / 86400000 >= MAX_HISTORY_DAYS) return '查询范围不能超过 366 个自然日。'
  return ''
}

export const exchanges = { SSE: '上海证券交易所', SZSE: '深圳证券交易所' }
export const boards = { MAIN: '主板', STAR: '科创板', CHINEXT: '创业板' }
export const listingLabels = { LISTED: '上市', DELISTED: '退市' }
export const stLabels = { NORMAL: '非 ST', ST: 'ST', UNKNOWN: 'ST 状态未知' }

export const displayValue = value => value ?? '-'
export const displayPercent = value => value == null ? '-' : value + '%'

export function changeTone(value) {
  if (value == null || /^-?0(?:\.0+)?$/.test(value)) return 'flat'
  return value.startsWith('-') ? 'fall' : 'rise'
}
