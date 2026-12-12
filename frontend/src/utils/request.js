import axios from 'axios'

// 前端统一请求实例
const request = axios.create({
  baseURL: '/api/v1',
  timeout: 10000,
  withCredentials: true
})

export function observeAuthFailures(getIdentityVersion, onFailure) {
  request.interceptors.request.use(config => {
    config.identityVersion = getIdentityVersion()
    return config
  })
  request.interceptors.response.use(undefined, error => {
    if (error.authFailure && !error.config?.publicRequest
        && error.config?.identityVersion === getIdentityVersion()) {
      onFailure(error.authFailure)
    }
    return Promise.reject(error)
  })
}

// 统一构建请求异常
function createError(message, status, code) {
  const error = new Error(message)
  error.status = status
  error.code = code
  return error
}

// 统一处理后端响应
request.interceptors.response.use(
  response => {
    const result = response.data

    // 检查后端统一响应结构
    if (!result || !Number.isInteger(result.code) || typeof result.message !== 'string'
        || !Object.hasOwn(result, 'data') || (result.code === 0 && result.message !== 'success')) {
      return Promise.reject(
        createError('服务器响应格式异常', response.status)
      )
    }

    // HTTP 成功不一定代表业务成功
    if (result.code !== 0) {
      return Promise.reject(
        createError(
          result.message || '业务处理失败',
          response.status,
          result.code
        )
      )
    }

    return result.data
  },

  error => {
    // 处理超时、断网和后端未启动等情况
    if (!error.response) {
      const message = error.code === 'ECONNABORTED'
        ? '请求超时，请稍后重试'
        : '无法连接服务器，请检查后端服务是否启动'

      return Promise.reject(createError(message))
    }

    const { status, data } = error.response

    const messages = {
      400: '请求参数错误',
      401: '身份认证失败',
      403: '无访问权限',
      404: '请求资源不存在',
      409: '资源发生冲突',
      429: '请求过于频繁',
      500: '服务器内部错误',
      502: '后端服务无法连接',
      503: '服务暂不可用',
      504: '后端服务响应超时'
    }

    const failure = createError(
      typeof data?.message === 'string'
        ? data.message
        : messages[status] || '请求失败',
      status,
      data?.code
    )
    // A proxy error or malformed response cannot prove that a write was rejected.
    failure.businessResponse = Number.isInteger(data?.code) && data.code !== 0
      && typeof data.message === 'string' && data.data === null
    failure.config = error.config && {
      publicRequest: error.config.publicRequest,
      identityVersion: error.config.identityVersion
    }
    if (status === 401) failure.authFailure = data?.code === 1006 ? 'required' : 'expired'
    if (status === 403 && data?.code === 1005) failure.authFailure = 'disabled'
    return Promise.reject(failure)
  }
)

export default request