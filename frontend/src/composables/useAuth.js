import { ref, readonly } from 'vue'
import { getCurrentUser } from '../api/user'

const currentUser = ref(null)
const sessionIssue = ref('')

let pending = null
let generation = 0

// 合并同时发起的身份验证请求
async function refreshUser() {
  if (pending) return pending

  const version = generation

  pending = (async () => {
    try {
      const user = await getCurrentUser()

      if (version !== generation) return null

      if (!user || typeof user.id !== 'string'
          || typeof user.username !== 'string') {
        throw new Error('用户信息响应格式异常')
      }

      currentUser.value = user
      sessionIssue.value = ''

      return user
    } catch (error) {
      if (version !== generation) return null

      // 账户停用
      if (error.code === 1005) {
        currentUser.value = null
        sessionIssue.value = 'disabled'
        return null
      }

      // 未登录或 Session 已失效
      if (error.status === 401
          || error.code === 1006
          || error.code === 1007) {
        currentUser.value = null
        sessionIssue.value =
          error.code === 1007 ? 'expired' : 'required'

        return null
      }

      // 网络异常不等于会话失效
      throw error
    } finally {
      if (version === generation) {
        pending = null
      }
    }
  })()

  return pending
}

// 清除前端内存中的用户信息，不直接操作 Cookie
function clearUser() {
  generation++
  pending = null
  currentUser.value = null
  sessionIssue.value = ''
}

export function useAuth() {
  return {
    currentUser: readonly(currentUser),
    sessionIssue: readonly(sessionIssue),
    refreshUser,
    clearUser
  }
}