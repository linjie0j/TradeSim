import test from 'node:test'
import assert from 'node:assert/strict'
import { rate } from './portfolioFormat.js'
import { historyOptions } from './portfolioChart.js'

test('Dietz boundary strings survive JSON, axis coordinates and display', () => {
  const raw = ['864000000.000000000000', '-1.100000000000', null, '0.000000000000']
  const points = JSON.parse(JSON.stringify(raw.map((cumulativeReturn, i) => ({
    valuationDate: '2026-12-' + (14 + i), cumulativeReturn
  }))))
  const chart = historyOptions(points, 'cumulativeReturn')
  assert.deepEqual(chart.series[0].data, [864000000, -1.1, null, 0])
  assert.equal(chart.series[0].connectNulls, false)
  assert.deepEqual(points.map(p => rate(p.cumulativeReturn)), ['+86,400,000,000.00%', '-110.00%', '—', '0.00%'])
})
