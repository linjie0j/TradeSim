import { ref, readonly } from 'vue'
import { getCurrentUser } from '../api/user'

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

function handleSessionError(error) {
  let reason
  if (error.status === 401 && error.code === 1006) reason = 'required'
  if (error.status === 401 && error.code === 1007) reason = 'expired'
  if (error.status === 403 && error.code === 1005) reason = 'disabled'
  if (!reason) return false

  clearUser(reason)
  return true
}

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

      currentUser.value = user
      sessionIssue.value = ''
      return user
    } catch (error) {
      if (version !== identityVersion.value || handleSessionError(error)) return null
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
    clearUser,
    handleSessionError
  }
}
