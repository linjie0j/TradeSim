import { computed, onScopeDispose, ref, watch } from 'vue'
import { depositFunds, getFundFlows, getMyFunds, initializeFunds, withdrawFunds } from '../api/fund'
import { isStringId } from '../utils/apiContract'
import { isFlowPage, isFundAccount, isTransferType, matchesTransfer } from '../utils/fundContract'
import { normalizeTransferAmount, transferAmountError } from '../utils/money'
import {
  clearPendingFundOperation, lockFundOperation, markPendingFundConflict, pendingFundStatus,
  readPendingFundOperation, savePendingFundOperation
} from '../utils/pendingFundOperation'
import { queryMyAccount } from './useAccount'
import { useAuth } from './useAuth'

const PAGE_SIZE = 20
const stale = Symbol('stale fund context')
const emptyPending = { busy: false, operation: null, error: '' }

function businessError(error, status, code) {
  return error.businessResponse && error.status === status && error.code === code
}

function definiteRejection(error) {
  return error.businessResponse && (
    (error.status === 400 && [1001, 1002].includes(error.code))
    || (error.status === 409 && [2003, 2004, 2005, 2008].includes(error.code))
  )
}

function errorText(error) {
  if (error.status === 403 && error.code === 1008) return '权限或请求安全校验失败。'
  return error.message || '暂时无法处理资金请求。'
}

async function queryFundState(assertCurrent) {
  for (let attempt = 0; attempt < 2; attempt++) {
    const before = await queryMyAccount(assertCurrent)
    let balances = null
    let missing = false
    if (before) {
      try {
        balances = await getMyFunds()
        assertCurrent()
        if (!isFundAccount(balances)) throw new Error('服务器返回的资金账户格式异常。')
      } catch (error) {
        assertCurrent()
        missing = businessError(error, 404, 2002)
        if (!missing && !businessError(error, 409, 2004)) throw error
      }
    }

    // A002 and F002 are separate reads. Recheck ownership and lifecycle around F002.
    const account = await queryMyAccount(assertCurrent)
    if (before?.id !== account?.id || before?.status !== account?.status || missing) continue
    if (!account) return { account, balances, state: 'notOpened' }
    if (balances && balances.accountId !== account.id) continue

    if (account.status === 'CLOSED') {
      if (balances && (balances.availableBalance !== '0.00' || balances.frozenBalance !== '0.00')) continue
      return { account, balances, state: balances ? 'closed' : 'closedUninitialized' }
    }

    return { account, balances, state: balances ? 'active' : 'uninitialized' }
  }

  throw new Error('证券账户和资金状态暂不一致，请重新查询。')
}

function prevented(message) {
  return Object.assign(new Error(message), { prevented: true })
}

export function useFund({ includeFlows = true, trackPending = true } = {}) {
  const { currentUser, identityVersion, refreshUser, handleSessionError } = useAuth()
  const state = ref('loading')
  const account = ref(null)
  const balances = ref(null)
  const queryError = ref('')
  const notice = ref(null)
  const confirmedFlow = ref(null)
  const submitting = ref(false)
  const flowPage = ref(null)
  const flowLoading = ref(false)
  const flowError = ref('')
  const requestedPage = ref(1)
  const requestedSize = ref(PAGE_SIZE)
  let disposed = false
  let generation = 0
  let querySequence = 0
  let flowSequence = 0

  const pending = computed(() => {
    const userId = currentUser.value?.id
    return trackPending && isStringId(userId) && account.value
      ? pendingFundStatus(userId, account.value.id) : emptyPending
  })

  function capture(accountId = null) {
    return { userId: currentUser.value?.id, identity: identityVersion.value, generation, accountId }
  }

  function isCurrent(context) {
    return !disposed && context.generation === generation && context.identity === identityVersion.value
      && context.userId === currentUser.value?.id
      && (context.accountId === null || context.accountId === account.value?.id)
  }

  function assertCurrent(context) {
    if (!isCurrent(context)) throw stale
  }

  async function verifyIdentity(context, check = () => assertCurrent(context)) {
    const user = await refreshUser()
    check()
    if (user?.id !== context.userId) throw stale
  }

  function clearFlows() {
    flowSequence++
    flowPage.value = null
    flowLoading.value = false
    flowError.value = ''
  }

  async function loadFlows(page, pageSize) {
    if (!includeFlows || !account.value || !balances.value) return
    const context = capture(account.value.id)
    const sequence = ++flowSequence
    const current = () => isCurrent(context) && sequence === flowSequence
    requestedPage.value = page
    requestedSize.value = pageSize
    flowLoading.value = true
    flowError.value = ''
    try {
      const result = await getFundFlows(page, pageSize)
      if (!current()) return
      if (!isFlowPage(result, context.accountId, page, pageSize)) {
        throw new Error('服务器返回的资金流水分页格式异常。')
      }
      flowPage.value = result
    } catch (error) {
      if (current() && !handleSessionError(error)) flowError.value = errorText(error)
    } finally {
      if (current()) flowLoading.value = false
    }
  }

  async function load({ firstPage = false } = {}) {
    const context = capture()
    if (disposed || !isStringId(context.userId)) return
    const sequence = ++querySequence
    const check = () => {
      assertCurrent(context)
      if (sequence !== querySequence) throw stale
    }
    clearFlows()
    state.value = 'loading'
    account.value = null
    balances.value = null
    queryError.value = ''
    if (firstPage) requestedPage.value = 1

    try {
      const snapshot = await queryFundState(check)
      await verifyIdentity(context, check)
      account.value = snapshot.account
      balances.value = snapshot.balances
      state.value = snapshot.state
      await loadFlows(requestedPage.value, requestedSize.value)
    } catch (error) {
      if (error !== stale && isCurrent(context) && sequence === querySequence && !handleSessionError(error)) {
        state.value = 'error'
        queryError.value = errorText(error)
      }
    }
  }

  async function verifyOperation(context) {
    const check = () => assertCurrent(context)
    await verifyIdentity(context, check)
    const snapshot = await queryFundState(check)
    await verifyIdentity(context, check)
    if (snapshot.account?.id !== context.accountId) throw prevented('证券账户已变化，请重新查询。')
    return snapshot
  }

  function setNotice(type, text) {
    notice.value = { type, text }
  }

  async function runWrite(operation) {
    if (!account.value || submitting.value) return false
    const context = capture(account.value.id)
    if (disposed || !isStringId(context.userId)) return false
    const unlock = lockFundOperation(context.userId, context.accountId)
    if (!unlock) return false

    submitting.value = true
    notice.value = null
    confirmedFlow.value = null
    try {
      await operation(context)
    } catch (error) {
      if (error !== stale && isCurrent(context) && !handleSessionError(error)) {
        setNotice('error', errorText(error))
        if (error.prevented) await load({ firstPage: true })
      }
    } finally {
      unlock()
      if (context.generation === generation) submitting.value = false
    }
    return true
  }

  function initialize() {
    if (state.value !== 'uninitialized') return false
    return runWrite(async context => {
      const snapshot = await verifyOperation(context)
      if (snapshot.state !== 'uninitialized' || readPendingFundOperation(context.userId, context.accountId)) {
        throw prevented('当前账户无法初始化，请重新核对资金状态及待确认请求。')
      }

      try {
        const result = await initializeFunds()
        assertCurrent(context)
        if (result !== null) throw new Error('服务器返回的初始化结果格式异常。')
        setNotice('success', '模拟资金已初始化。')
      } catch (error) {
        assertCurrent(context)
        if (handleSessionError(error)) return
        setNotice('warning', '正在重新查询实际资金状态。' + errorText(error))
      }

      await load({ firstPage: true })
    })
  }

  function submitTransfer(flowType, rawAmount, retryId = null) {
    if (!isTransferType(flowType) || (!retryId && state.value !== 'active')) return false
    return runWrite(async context => {
      const snapshot = await verifyOperation(context)
      let pendingOperation = readPendingFundOperation(context.userId, context.accountId)
      if (retryId) {
        if (pendingOperation?.requestId !== retryId || pendingOperation.flowType !== flowType
            || pendingOperation.amount !== rawAmount) throw new Error('待确认请求已变化，请重新核对。')
      } else {
        if (pendingOperation) throw new Error('请先确认原资金请求。')
        if (snapshot.state !== 'active') throw prevented('当前账户无法新办资金业务，请重新查询。')
        const amount = normalizeTransferAmount(rawAmount)
        const validation = transferAmountError(flowType, amount, snapshot.balances)
        if (validation) throw prevented(validation)
        pendingOperation = savePendingFundOperation(context.userId, context.accountId, flowType, amount)
      }

      const send = flowType === 'DEPOSIT' ? depositFunds : withdrawFunds
      let flow
      try {
        flow = await send(pendingOperation.amount, pendingOperation.requestId)
        assertCurrent(context)
        if (!matchesTransfer(flow, pendingOperation)) throw new Error('服务器流水与原资金请求不匹配。')
      } catch (error) {
        assertCurrent(context)
        if (handleSessionError(error)) return
        if (businessError(error, 409, 2006)) {
          const marked = markPendingFundConflict(pendingOperation)
          setNotice('error', '原资金请求存在幂等冲突，请人工核对。'
            + (marked ? '' : ' 本地冲突标记保存失败。'))
        } else if (!retryId && definiteRejection(error)) {
          const cleared = clearPendingFundOperation(pendingOperation)
          setNotice('error', errorText(error) + (cleared ? '' : ' 本地待确认记录清理失败，请人工核对。'))
          await load({ firstPage: true })
        } else {
          setNotice('warning', '资金请求结果仍待确认。' + errorText(error) + ' 请使用原请求重试或人工核对。')
        }
        return
      }

      confirmedFlow.value = flow
      const cleared = clearPendingFundOperation(pendingOperation)
      setNotice(cleared ? 'success' : 'warning', cleared
        ? '资金请求已确认成功。'
        : '资金请求已成功，但本地待确认记录清理失败。请核对原记录。')
      await load({ firstPage: true })
    })
  }

  async function closeWithFundCheck(accountId, close) {
    const context = capture(accountId)
    if (!isCurrent(context) || !isStringId(context.userId)) throw prevented('请先查询当前账户的资金状态。')
    const unlock = lockFundOperation(context.userId, accountId)
    if (!unlock) throw prevented('请先确认正在执行的资金请求。')
    try {
      const snapshot = await verifyOperation(context)
      if (readPendingFundOperation(context.userId, accountId)) throw prevented('请先确认原资金请求。')
      if (!['active', 'uninitialized'].includes(snapshot.state)) throw prevented('账户状态已变化，请重新查询。')
      if (snapshot.balances && (snapshot.balances.availableBalance !== '0.00'
          || snapshot.balances.frozenBalance !== '0.00')) throw prevented('账户存在可用或冻结资金，请先处理资金。')
      const result = await close()
      assertCurrent(context)
      return result
    } catch (error) {
      if (error === stale || !isCurrent(context)) throw prevented('身份或账户已变化，请重新查询。')
      throw error
    } finally {
      unlock()
    }
  }

  function reset() {
    generation++
    querySequence++
    clearFlows()
    account.value = null
    balances.value = null
    state.value = 'loading'
    queryError.value = ''
    notice.value = null
    confirmedFlow.value = null
    submitting.value = false
    requestedPage.value = 1
    requestedSize.value = PAGE_SIZE
  }

  watch([identityVersion, () => currentUser.value?.id], () => {
    reset()
    load()
  }, { immediate: true, flush: 'sync' })
  onScopeDispose(() => {
    disposed = true
    reset()
  })

  return {
    state, account, balances, queryError, notice, confirmedFlow, submitting, pending,
    flowPage, flowLoading, flowError, requestedPage, requestedSize, load, loadFlows,
    initialize, submitTransfer, closeWithFundCheck
  }
}
