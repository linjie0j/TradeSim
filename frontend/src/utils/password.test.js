import test from 'node:test'
import assert from 'node:assert/strict'
import { validateChange, validateNewPassword } from './password.js'

test('密码按码点计数，保留空白并限制 UTF-8 字节', () => {
  for (const password of [' a1😀😀😀😀 ', 'a1' + '汉'.repeat(23) + ' ', 'a1' + 'b'.repeat(62)]) {
    assert.equal(validateNewPassword(password, password), '')
  }
  for (const password of ['a1😀😀😀😀😀', 'a1' + '汉'.repeat(24), 'a1' + 'b'.repeat(63),
    'abcdefgh', '12345678', 'a123456\0', 'a123456\ud800', 'a123456\udfff']) {
    assert.ok(validateNewPassword(password, password))
  }
})

test('改密要求当前密码、新旧不同、两次新密码一致', () => {
  const form = { currentPassword: 'oldPwd01', newPassword: 'newPwd02', confirmation: 'newPwd02' }
  assert.equal(validateChange(form), '')
  assert.ok(validateChange({ ...form, currentPassword: '' }))
  assert.match(validateChange({ ...form, currentPassword: form.newPassword }), /相同/)
  assert.match(validateChange({ ...form, confirmation: 'newPwd02 ' }), /不一致/)
})
