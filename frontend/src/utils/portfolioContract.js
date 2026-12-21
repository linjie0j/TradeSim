import { date, labels, reasons } from './portfolioFormat.js'
import { isStringId } from './apiContract.js'

const optional = test => x => x===null || test(x)
const fixed = n => x => typeof x==='string' && /^-?\d+\.\d+$/.test(x) && x.split('.')[1].length===n
const cash=fixed(2), amount=fixed(4), ratio=optional(fixed(12))
const time = s => typeof s==='string' && /T\d\d:\d\d:\d\d(\.\d+)?(Z|[+-]\d\d:\d\d)$/.test(s) && Number.isFinite(Date.parse(s))
const count = x => Number.isSafeInteger(x) && x>=0
const qty = x => typeof x==='string' && /^\d+$/.test(x)
const stock = x => isStringId(x?.securityId) && typeof x.securityCode==='string' && typeof x.securityName==='string'
const status = x => Object.hasOwn(labels,x)
const all = (d,keys,test) => keys.split(' ').every(k=>test(d[k]))
const unavailable = s => ['PARTIAL','UNAVAILABLE'].includes(s)
const empty = x => x===null
// Responses from older servers can omit these additive fields.
const returnReason = x => x===undefined || x===null || x==='RETURN_OUT_OF_RANGE'
const noReason = x => x===undefined || x===null

function amounts(d) {
  const missing=unavailable(d.valuationStatus)
  return status(d.valuationStatus) && all(d,'cashAssets netCapital',cash) &&
    all(d,'remainingCost realizedPnl',amount) &&
    all(d,'totalMarketValue totalAssets unrealizedPnl totalPnl',missing?empty:amount) &&
    all(d,'dailyReturn cumulativeReturn',missing?empty:ratio) &&
    returnReason(d.dailyReturnReason) && returnReason(d.cumulativeReturnReason) &&
    (!d.dailyReturnReason || (!missing && d.dailyReturn===null &&
      d.cumulativeReturnReason==='RETURN_OUT_OF_RANGE')) &&
    (!d.cumulativeReturnReason || (!missing && d.cumulativeReturn===null &&
      (d.dailyReturn!==null || d.dailyReturnReason==='RETURN_OUT_OF_RANGE'))) &&
    optional(date)(d.returnStartDate)
}
function mark(d) {
  return stock(d) && ['COMPLETE','ESTIMATED','UNAVAILABLE'].includes(d.valuationStatus) &&
    (d.valuationStatus==='COMPLETE'?d.valuationReason===null:Object.hasOwn(reasons,d.valuationReason)) &&
    (unavailable(d.valuationStatus)? d.marketValue===null && d.priceDate===null : amount(d.marketValue) && date(d.priceDate))
}
function position(d) {
  return mark(d) && isStringId(d.positionId) && all(d,'totalQuantity sellableQuantity frozenQuantity lockedQuantity',qty) &&
    amount(d.remainingCost) && fixed(8)(d.averageCost) && ratio(d.unrealizedPnlRate) &&
    all(d,'valuationPrice unrealizedPnl',unavailable(d.valuationStatus)?empty:amount)
}
function sale(d) {
  return stock(d) && isStringId(d.executionId) && isStringId(d.orderId) && date(d.marketTradeDate) &&
    time(d.confirmedAt) && optional(time)(d.accountingEventAt) && qty(d.executionQuantity) &&
    all(d,'executionPrice allocatedSellCost realizedPnl',amount) && all(d,'executionAmount commission sellNetAmount',cash) &&
    ['LEGACY_REPLAY','PERSISTED'].includes(d.allocationSource)
}
function page(d,q,test) {
  return d?.page===q.page && d.pageSize===q.pageSize && count(d.total) && Array.isArray(d.items) &&
    d.items.length===Math.max(0,Math.min(q.pageSize,d.total-(q.page-1)*q.pageSize)) && d.items.every(test)
}
const checks = {
  summary: d => amounts(d) && isStringId(d.accountId) && ['ACTIVE','CLOSED'].includes(d.accountStatus) &&
    time(d.calculatedAt) && optional(date)(d.valuationDate) && optional(date)(d.returnValuationDate) &&
    all(d,'availableBalance frozenBalance',cash) && amount(d.knownMarketValue) && count(d.unpricedPositionCount),
  positions: (d,q) => status(d.valuationStatus) && count(d.unpricedPositionCount) && page(d.page,q,position),
  'realized-pnl': (d,q) => page(d,q,sale),
  history: (d,q) => d.startDate===q.startDate && d.endDate===q.endDate && Array.isArray(d.points) &&
    d.points.every((x,i,a)=>date(x.valuationDate) && x.valuationDate>=q.startDate && x.valuationDate<=q.endDate &&
      (!i || a[i-1].valuationDate<x.valuationDate) && typeof x.dailyEstimated==='boolean' && typeof x.cumulativeEstimated==='boolean' &&
      (x.dataGap===true ? all(x,'revision valuationStatus cashAssets totalMarketValue totalAssets totalPnl remainingCost netCapital realizedPnl unrealizedPnl dailyReturn cumulativeReturn',empty) &&
        noReason(x.dailyReturnReason) && noReason(x.cumulativeReturnReason) && x.returnStartDate===null
        : x.dataGap===false && count(x.revision) && x.revision>0 && amounts(x) &&
          (!x.dailyEstimated || x.dailyReturn!==null) && (!x.cumulativeEstimated || x.cumulativeReturn!==null))),
  allocation: d => status(d.valuationStatus) && optional(date)(d.valuationDate) && cash(d.cashAssets) &&
    count(d.unpricedPositionCount) && (unavailable(d.valuationStatus)?empty:amount)(d.totalAssets) &&
    d.allocationComplete===(!unavailable(d.valuationStatus) && /[1-9]/.test(d.totalAssets)) &&
    (d.allocationComplete?fixed(12):empty)(d.cashRatio) && Array.isArray(d.items) &&
    d.items.every(x=>mark(x) && (d.allocationComplete?fixed(12):empty)(x.ratio))
}
export function validate(kind,data,params={}) {
  if(!data || !checks[kind]?.(data,params)) throw new Error('资产数据格式异常，请重试')
  return data
}
