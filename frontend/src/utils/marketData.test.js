import test from 'node:test'
import assert from 'node:assert/strict'
import { changeTone, defaultHistoryRange, displayPercent, displayValue, historyRangeError, isSecurityId } from './marketData.js'

test('accepts positive signed BIGINT strings without rounding', () => {
  assert.equal(isSecurityId('9223372036854775807'), true)
  assert.equal(isSecurityId('0001'), true)
  for (const invalid of ['9223372036854775808', '0', '+1', '42\n', 42]) {
    assert.equal(isSecurityId(invalid), false)
  }
})

test('computes a UTC calendar range across leap day, year and lower DATE boundary', () => {
  assert.deepEqual(defaultHistoryRange('2026-12-09'), { startDate: '2025-12-09', endDate: '2026-12-09' })
  assert.equal(defaultHistoryRange('2024-02-29').startDate, '2023-03-01')
  assert.equal(defaultHistoryRange('1000-01-01').startDate, '1000-01-01')
})

test('validates inclusive natural days and rejects impossible or inverted dates', () => {
  assert.equal(historyRangeError('2024-01-01', '2024-12-31'), '')
  assert.equal(historyRangeError('2024-02-29', '2024-02-29'), '')
  assert.match(historyRangeError('2024-01-01', '2025-01-01'), /366/)
  assert.match(historyRangeError('2025-02-29', '2025-03-01'), /有效日期/)
  assert.match(historyRangeError('2026-02-02', '2026-02-01'), /不能晚于/)
  assert.match(historyRangeError('', '2026-02-01'), /请选择/)
})

test('preserves the exact API representation for prices, volume and percentage', () => {
  assert.equal(displayValue('9999999999999999.0123'), '9999999999999999.0123')
  assert.equal(displayValue('9007199254740993'), '9007199254740993')
  assert.equal(displayValue(null), '-')
  assert.equal(displayPercent('0.010000'), '0.010000%')
  assert.equal(changeTone('-0.000000'), 'flat')
  assert.equal(changeTone('-0.000001'), 'fall')
  assert.equal(changeTone('0.000001'), 'rise')
})
