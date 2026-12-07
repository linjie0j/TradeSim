export function isStringId(value) {
  return typeof value === 'string' && /^[1-9][0-9]*(?![\s\S])/.test(value)
}

export function isApiTime(value) {
  const match = typeof value === 'string'
    && /^([0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2})(?:\.[0-9]{1,9})?\+08:00(?![\s\S])/.exec(value)
  if (!match) return false
  const localTime = Date.parse(match[1] + 'Z')
  return Number.isFinite(localTime) && new Date(localTime).toISOString().slice(0, 19) === match[1]
}
