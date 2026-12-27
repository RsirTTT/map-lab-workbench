import test from 'node:test'
import assert from 'node:assert/strict'
import { effectScope } from 'vue'
import Feature from 'ol/Feature.js'
import Point from 'ol/geom/Point.js'
import LineString from 'ol/geom/LineString.js'
import { useFeatureInspection } from '../src/composables/useFeatureInspection.js'

test('重叠点默认优先，Shift 优先道路，迟到的道路详情不能覆盖新选择', async t => {
  const scope = effectScope()
  t.after(() => scope.stop())
  const roadLayer = {}
  const matchLayer = {}
  const foodLayer = {}
  const model = scope.run(() => useFeatureInspection({
    roadLayer, matchLayer, extraLayers: [{ layer: foodLayer }],
  }))
  const road = new Feature(new LineString([[0, 0], [2, 0]]))
  road.setId(10)
  const poi = new Feature({ geometry: new Point([1, 0]), category: 'food', tags: { name: '餐厅' } })
  poi.setId('node/1')
  const map = {
    getSize: () => [100, 100],
    forEachFeatureAtPixel(pixel, visit) {
      visit(road, roadLayer)
      visit(road, matchLayer)
      visit(poi, foodLayer)
    },
  }
  let finish
  t.mock.method(globalThis, 'fetch', () => new Promise(resolve => { finish = resolve }))
  const event = { pixel: [75, 50], originalEvent: { shiftKey: false } }
  await model.inspectFeatures(map, event)
  assert.equal(model.choices.value.length, 2)
  assert.equal(model.info.value.title, '餐厅')
  assert.equal(model.info.value.left, true)

  event.originalEvent.shiftKey = true
  const pending = model.inspectFeatures(map, event)
  assert.equal(model.choices.value[0].key, 'roads:10')
  await model.inspectChoice(1)
  finish(Response.json({ id: 10 }))
  await pending
  assert.equal(model.info.value.title, '餐厅')
  const source = model.pickedLayer.getSource()
  assert.equal(source.getFeatures()[0].getGeometry(), poi.getGeometry())
  model.closeDetails()
  assert.equal(source.isEmpty(), true)
  assert.equal(model.info.value, null)
})
