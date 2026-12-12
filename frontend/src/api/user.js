import request from '../utils/request'

export function register(data) {
  return request.post('/users', data, { publicRequest: true })
}

export function getCurrentUser() {
  return request.get('/users/me')
}
export function changePassword({ currentPassword, newPassword }) {
  return request.patch('/users/me/password', { currentPassword, newPassword })
}
