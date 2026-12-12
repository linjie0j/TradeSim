import request from '../utils/request'
function query(path, params) {
  return request.get(path, { params })
}

export const findSecurities = params => query('/securities', params)
export const getSecurity = id => query('/securities/' + id)
export const getLatestDailyBar = id => query('/securities/' + id + '/daily-bars/latest')
export const getDailyBars = (id, params) => query('/securities/' + id + '/daily-bars', params)
