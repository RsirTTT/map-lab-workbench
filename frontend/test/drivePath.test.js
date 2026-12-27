import test from 'node:test'
import assert from 'node:assert/strict'
import { drivePath } from '../src/map/drivePath.js'

test('三维驾驶按距离插值，跳过重复点和轨迹断点', () => {
  const a = { lon: 0, lat: 0 }
  assert.equal(drivePath([a, a]), null)
  const path = drivePath([a, a, { lon: .001, lat: 0 },
    { lon: 1, lat: 0, breakBefore: true }, { lon: 1, lat: .001 }])
  assert.equal(path.segments.length, 2)
  assert.ok(Math.abs(path.length - 222.64) < 1e-6)
  assert.equal(path.at(path.length / 4).lon, .0005)
  assert.equal(path.at(path.length / 2).lon, 1)
  assert.equal(path.at(path.length).lat, .001)
})
