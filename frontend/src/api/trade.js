import request from '../utils/request'
export const listTrades = params => request.get('/trades', { params })
