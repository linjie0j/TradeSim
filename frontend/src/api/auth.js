import request from '../utils/request'

// 登录成功后浏览器自动管理 HttpOnly JWT Cookie
export function login(data) {
  return request.post('/auth/login', data, { publicRequest: true })
}

// 后端撤销 JWT 后清理 Cookie
export function logout() {
  return request.post('/auth/logout', null, { publicRequest: true })
}