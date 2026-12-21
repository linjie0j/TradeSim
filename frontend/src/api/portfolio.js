import request from '../utils/request'
import { validate } from '../utils/portfolioContract'
const fields = {
  summary:[], allocation:[], history:['startDate','endDate'],
  positions:['page','pageSize','securityId'],
  'realized-pnl':['page','pageSize','securityId','startDate','endDate']
}
export async function fetchPortfolio(kind,query,signal) {
  const params=Object.fromEntries(fields[kind].filter(k=>query[k]).map(k=>[k,query[k]]))
  const data=await request.get('/portfolio/'+kind,{params,signal})
  return validate(kind,data,params)
}
