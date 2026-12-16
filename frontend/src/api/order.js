import request from '../utils/request'

import { orderPath } from '../utils/orderContract'

export const previewOrder = (input, side = 'BUY') => request.post(orderPath(side) + '/preview', input)
export const submitOrder = operation => request.post(orderPath(operation.side), operation.input, {
  headers: {
    'Idempotency-Key': operation.key,
    'X-Expected-Account-Id': operation.accountId
  }
})
export const listOrders = params => request.get('/orders', { params })
export const getOrder = id => request.get('/orders/' + id)
export const cancelOrder = id => request.post('/orders/' + id + '/cancel')
