import request from '../utils/request'

export function initializeFunds() {
  return request.post('/funds/me/initialize')
}

export function getMyFunds() {
  return request.get('/funds/me')
}

export function depositFunds(amount, requestId) {
  return request.post('/funds/me/deposits', { amount }, {
    headers: { 'Idempotency-Key': requestId }
  })
}

export function withdrawFunds(amount, requestId) {
  return request.post('/funds/me/withdrawals', { amount }, {
    headers: { 'Idempotency-Key': requestId }
  })
}

export function getFundFlows(page, pageSize) {
  return request.get('/funds/me/flows', { params: { page, pageSize } })
}
