import request from '../utils/request'

export function register(data) {
  return request.post('/users', data)
}

export function getCurrentUser() {
  return request.get('/users/me')
}