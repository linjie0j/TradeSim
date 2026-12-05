import request from '../utils/request'

// 登录成功后浏览器自动管理 JSESSIONID
export function login(data) {
  return request.post('/auth/login', data)
}

// 销毁服务端 Session
export function logout() {
  return request.post('/auth/logout')
}