import request from '../utils/request'

export const previewOrder = input => request.post('/orders/preview', input)
export const submitOrder = operation => request.post('/orders', operation.input, {
  headers: {
    'Idempotency-Key': operation.key,
    'X-Expected-Account-Id': operation.accountId
  }
})
export const listOrders = params => request.get('/orders', { params })
export const getOrder = id => request.get('/orders/' + id)
export const cancelOrder = id => request.post('/orders/' + id + '/cancel')
