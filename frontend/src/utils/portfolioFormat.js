export const labels = { COMPLETE:'完整估值', ESTIMATED:'含停牌估算', PARTIAL:'部分估值', UNAVAILABLE:'暂不可估值' }
export const reasons = {
  PRICE_BASIS_UNKNOWN:'复权口径未确认', BAR_MISSING:'缺少日线', SYNC_INCOMPLETE:'行情同步未完成',
  CALENDAR_GAP:'交易日历缺失', STALE_LIMIT_EXCEEDED:'停牌超过 20 个交易日',
  DELISTED:'已退市', INVALID_BAR:'行情数据异常', HALTED_STALE:'停牌沿用历史收盘价',
  RETURN_OUT_OF_RANGE:'收益率超出计算范围'
}

export function decimal(raw, digits=2, signed=false, percent=false) {
  if (typeof raw !== 'string' || !/^-?\d+(\.\d+)?$/.test(raw)) return '—'
  const [whole, fraction=''] = raw.replace('-', '').split('.')
  const places = digits + (percent ? 2 : 0)
  const padded = fraction.padEnd(places+1, '0')
  const units = BigInt(whole + padded.slice(0,places)) + (padded[places] >= '5' ? 1n : 0n)
  const value = String(units).padStart(digits+1,'0')
  const head = digits ? value.slice(0,-digits) : value
  const sign = !units ? '' : raw.startsWith('-') ? '-' : signed ? '+' : ''
  return sign + head.replace(/\B(?=(\d{3})+(?!\d))/g, ',') +
    (digits ? '.'+value.slice(-digits) : '') + (percent ? '%' : '')
}

export const rate = (value,signed=true,digits=2) => decimal(value,digits,signed,true)
export const tone = display => display.startsWith('+') ? 'gain' : display.startsWith('-') ? 'loss' : ''
export const stamp = value => value?.slice(0,19).replace('T',' ') || '—'
export function period(days, now=new Date()) {
  const parts = new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(now)
  const {year,month,day} = Object.fromEntries(parts.map(x=>[x.type,x.value]))
  const endDate = [year,month,day].join('-')
  const startDate = new Date(Date.parse(endDate) - (days-1)*86400000).toISOString().slice(0,10)
  return {startDate,endDate}
}
export const date = s => typeof s==='string' && /^[1-9]\d{3}-\d\d-\d\d$/.test(s) &&
  Number.isFinite(Date.parse(s)) && new Date(s).toISOString().startsWith(s)
export const rangeOK = (a,b) => date(a) && date(b) && a<=b && Date.parse(b)-Date.parse(a)<366*86400000
