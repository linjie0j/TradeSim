import request from '../utils/request'

export function openAccount(accountName) {
  return request.post('/accounts', { accountName })
}

export function getMyAccount() {
  return request.get('/accounts/me')
}

export function updateAccountName(accountName) {
  return request.patch('/accounts/me', { accountName })
}

export function closeAccount() {
  return request.post('/accounts/me/close')
}
