import { reactive, ref } from 'vue'
import { isStringId } from './apiContract'
import { isRequestId, isTransferType } from './fundContract'
import { normalizeTransferAmount } from './money'

const inFlight = reactive(new Set())
const storageRevision = ref(0)
const failedCleanup = new Set()
const storageError = '无法核对本标签页的待确认资金记录。请人工核对后再办理资金业务。'

function keyFor(userId, accountId) {
  if (!isStringId(userId) || !isStringId(accountId)) throw new Error(storageError)
  return 'tradesim:fund:pending:v1:' + userId + ':' + accountId
}

function read(key, userId, accountId) {
  // 让同一标签页上的其他页面在存储修改后重新读取。
  void storageRevision.value
  try {
    const stored = sessionStorage.getItem(key)
    if (stored === null) {
      if (failedCleanup.has(key)) throw new Error(storageError)
      return null
    }
    const operation = JSON.parse(stored)
    const valid = operation?.version === 1 && operation.userId === userId
      && operation.accountId === accountId && operation.state === 'unconfirmed'
      && (operation.conflict === undefined || operation.conflict === true)
      && isTransferType(operation.flowType) && isRequestId(operation.requestId)
      && typeof operation.amount === 'string' && normalizeTransferAmount(operation.amount) === operation.amount
      && typeof operation.createdAt === 'string' && new Date(operation.createdAt).toISOString() === operation.createdAt
    if (!valid) throw new Error(storageError)
    return operation
  } catch {
    throw new Error(storageError)
  }
}

function sameOperation(first, second) {
  return first?.requestId === second.requestId && first.amount === second.amount
    && first.flowType === second.flowType && first.createdAt === second.createdAt
}

export function readPendingFundOperation(userId, accountId) {
  return read(keyFor(userId, accountId), userId, accountId)
}

export function pendingFundStatus(userId, accountId) {
  const key = keyFor(userId, accountId)
  const busy = inFlight.has(key)
  try {
    return { busy, operation: read(key, userId, accountId), error: '' }
  } catch (error) {
    return { busy, operation: null, error: error.message }
  }
}

export function lockFundOperation(userId, accountId) {
  const key = keyFor(userId, accountId)
  if (inFlight.has(key)) return null
  inFlight.add(key)
  return () => inFlight.delete(key)
}

export function savePendingFundOperation(userId, accountId, flowType, amount) {
  const key = keyFor(userId, accountId)
  if (read(key, userId, accountId)) throw new Error('请先确认原资金请求。')

  const requestId = globalThis.crypto?.randomUUID?.()
  if (!isRequestId(requestId)) throw new Error('浏览器无法生成资金请求标识。')

  const operation = {
    version: 1, userId, accountId, flowType, amount, requestId,
    createdAt: new Date().toISOString(), state: 'unconfirmed'
  }
  try {
    sessionStorage.setItem(key, JSON.stringify(operation))
    if (!sameOperation(read(key, userId, accountId), operation)) throw new Error(storageError)
  } catch {
    throw new Error('待确认资金记录保存或读回校验失败。请人工核对后重试。')
  } finally {
    storageRevision.value++
  }

  return operation
}

export function markPendingFundConflict(operation) {
  const { userId, accountId } = operation
  const key = keyFor(userId, accountId)
  try {
    if (!sameOperation(read(key, userId, accountId), operation)) return false
    sessionStorage.setItem(key, JSON.stringify({ ...operation, conflict: true }))
    const retained = read(key, userId, accountId)
    return sameOperation(retained, operation) && retained.conflict === true
  } catch {
    return false
  } finally {
    storageRevision.value++
  }
}

export function clearPendingFundOperation(operation) {
  const { userId, accountId } = operation
  const key = keyFor(userId, accountId)
  let cleared = false
  let original = null
  try {
    const stored = read(key, userId, accountId)
    if (!sameOperation(stored, operation)) return false
    original = stored
    sessionStorage.removeItem(key)
    cleared = sessionStorage.getItem(key) === null
    return cleared
  } catch {
    if (original) {
      try {
        if (sessionStorage.getItem(key) === null) sessionStorage.setItem(key, JSON.stringify(original))
      } catch {
        // The in-memory cleanup failure also blocks new writes while storage is unavailable.
      }
    }
    return false
  } finally {
    if (cleared) failedCleanup.delete(key)
    else failedCleanup.add(key)
    storageRevision.value++
  }
}
