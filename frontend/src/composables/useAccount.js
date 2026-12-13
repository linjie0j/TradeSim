import { onScopeDispose, ref, watch } from 'vue'
import { getMyAccount } from '../api/account'
import { isApiTime, isStringId } from '../utils/apiContract'
import { useAuth } from './useAuth'

function isAccount(data) {
  return data
    && isStringId(data.id)
    && typeof data.accountName === 'string'
    && isApiTime(data.createTime)
    && isApiTime(data.updateTime)
    && (
      (data.status === 'ACTIVE' && data.closeTime === null)
      || (data.status === 'CLOSED' && isApiTime(data.closeTime))
    )
}

export async function queryMyAccount(assertCurrent) {
  let data
  try {
    data = await getMyAccount()
  } catch (error) {
    assertCurrent()
    if (error.businessResponse && error.status === 404 && error.code === 2002) return null
    throw error
  }

  assertCurrent()
  if (!isAccount(data)) throw new Error('服务器返回的账户信息格式异常。')
  return data
}

function describeError(error) {
  if (error.status === 409 && error.code === 4010) return '存在待处理委托，无法销户。请先撤单或等待解冻。'
  if (error.status === 409 && error.code === 2007) return '账户存在资金，无法销户。请前往资金管理处理。'
  if (error.status === 403 && error.code === 1008) return '权限或请求安全校验失败。'
  if (error.status === 400) return '参数错误。账户名称按服务端规则去除首尾空白后须为 1–30 个 UTF-16 代码单元，且不能包含 NUL 或非法 Unicode。'
  return error.message || '暂时无法处理账户请求。'
}

export function useAccount() {
  const { currentUser, identityVersion } = useAuth()

  const state = ref('loading')
  const account = ref(null)
  const queryError = ref('')
  const notice = ref(null)
  const submitting = ref(false)
  let generation = 0
  let pending = null

  function reset() {
    generation++
    pending = null
    state.value = 'loading'
    account.value = null
    queryError.value = ''
    notice.value = null
    submitting.value = false
  }

  function load() {
    if (!currentUser.value) return
    if (pending) return pending

    const version = generation
    state.value = 'loading'
    queryError.value = ''
    account.value = null

    pending = (async () => {
      try {
        const data = await queryMyAccount(() => {
          if (version !== generation) throw new Error('账户查询已过期。')
        })
        if (version !== generation) return

        account.value = data
        state.value = data ? (data.status === 'ACTIVE' ? 'active' : 'closed') : 'notOpened'
      } catch (error) {
        if (version !== generation || error.authFailure) return

        queryError.value = describeError(error)
        state.value = 'error'
      } finally {
        if (version === generation) pending = null
      }
    })()

    return pending
  }

  function reload() {
    if (!submitting.value) return load()
  }

  // 写操作只提交一次。返回 true 时可以关闭确认弹窗。
  async function submit(expectedState, operation, successMessage) {
    if (!currentUser.value || submitting.value || state.value !== expectedState) return false

    const version = generation
    notice.value = null
    submitting.value = true

    try {
      const result = await operation()
      if (version !== generation) return false
      if (result !== null) throw new Error('服务器返回的账户操作结果格式异常。')

      notice.value = { type: 'success', text: successMessage }
      await load()
      return version === generation
    } catch (error) {
      if (version !== generation || error.authFailure) return false

      const conflict = error.status === 409 && (error.code === 2001 || error.code === 2003)
      const missing = error.status === 404 && error.code === 2002
      const unconfirmed = !error.prevented && (!error.status || error.status === 408 || error.status >= 500)
      const message = describeError(error)

      if (unconfirmed) {
        const cause = error.status ? message : '连接异常或请求超时。'
        notice.value = { type: 'warning', text: '操作结果暂未确认。' + cause + ' 请核对重新查询的账户状态。' }
      } else {
        const text = missing ? '写入时未找到模拟证券账户，正在重新核对账户状态。' : message
        notice.value = { type: 'error', text }
      }

      if (conflict || missing || unconfirmed) {
        await load()
        return version === generation
      }
      return false
    } finally {
      if (version === generation) submitting.value = false
    }
  }

  watch([identityVersion, () => currentUser.value?.id], () => {
    reset()
    load()
  }, { immediate: true, flush: 'sync' })

  onScopeDispose(reset)

  return { state, account, queryError, notice, submitting, reload, submit }
}
