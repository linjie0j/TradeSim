import { ref, readonly } from 'vue'
import { getCurrentUser } from '../api/user'
import { observeAuthFailures } from '../utils/request'

const currentUser = ref(null)
const sessionIssue = ref('')
const identityVersion = ref(0)

let pending = null

// 清除前端内存中的用户信息，不直接操作 Cookie。
function clearUser(reason = '') {
  pending = null
  currentUser.value = null
  identityVersion.value++
  sessionIssue.value = reason
}

observeAuthFailures(() => identityVersion.value, reason => {
  // 浏览器也可能已删除到期 Cookie。已有身份时按过期处理。
  if (reason === 'required' && (currentUser.value || sessionIssue.value === 'expired')) {
    reason = 'expired'
  }
  if (currentUser.value || sessionIssue.value !== reason) clearUser(reason)
})

// 合并同时发起的身份验证请求。
async function refreshUser() {
  if (pending) return pending

  const version = identityVersion.value
  pending = (async () => {
    try {
      const user = await getCurrentUser()
      if (version !== identityVersion.value) return null

      if (!user || typeof user.id !== 'string' || typeof user.username !== 'string') {
        throw new Error('用户信息响应格式异常')
      }

      if (currentUser.value && currentUser.value.id !== user.id) {
        pending = null
        identityVersion.value++
      }
      currentUser.value = user
      sessionIssue.value = ''
      return user
    } catch (error) {
      if (version !== identityVersion.value || error.authFailure) return null
      throw error
    } finally {
      if (version === identityVersion.value) pending = null
    }
  })()

  return pending
}

export function useAuth() {
  return {
    currentUser: readonly(currentUser),
    sessionIssue: readonly(sessionIssue),
    identityVersion: readonly(identityVersion),
    refreshUser,
    clearUser
  }
}
