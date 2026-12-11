import request from '../utils/request'
import { useAuth } from '../composables/useAuth'

async function query(path, params) {
  try {
    return await request.get(path, { params })
  } catch (error) {
    useAuth().handleSessionError(error)
    throw error
  }
}

export const findSecurities = params => query('/securities', params)
export const getSecurity = id => query('/securities/' + id)
export const getLatestDailyBar = id => query('/securities/' + id + '/daily-bars/latest')
export const getDailyBars = (id, params) => query('/securities/' + id + '/daily-bars', params)
