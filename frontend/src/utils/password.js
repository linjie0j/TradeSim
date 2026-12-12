export function validateNewPassword(password, confirmation) {
  const length = Array.from(password).length
  if (length < 8 || length > 64) return '密码须为8至64个字符'
  if (!/[a-zA-Z]/.test(password) || !/[0-9]/.test(password)) {
    return '密码至少包含一个英文字母和一个数字'
  }
  if (/[\0\uD800-\uDFFF]/u.test(password)) return '密码包含非法字符'
  if (new TextEncoder().encode(password).length > 72) {
    return '密码的UTF-8编码长度不得超过72字节'
  }
  if (password !== confirmation) return '两次输入的密码不一致'
  return ''
}

export function validateChange({ currentPassword, newPassword, confirmation }) {
  if (!currentPassword) return '请输入当前密码'
  if (currentPassword === newPassword) return '新密码不能与当前密码相同'
  return validateNewPassword(newPassword, confirmation)
}
