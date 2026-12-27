import { onScopeDispose, shallowRef } from 'vue'
import Feature from 'ol/Feature.js'
import VectorLayer from 'ol/layer/Vector.js'
import VectorSource from 'ol/source/Vector.js'
import { Circle, Fill, Stroke, Style } from 'ol/style.js'
import { latestRequest } from '../api/http.js'
import { getRoad } from '../api/roads.js'
import { featureInfo, overlays } from '../map/osmFeatures.js'

export function useFeatureInspection({ roadLayer, matchLayer, extraLayers }) {
  const info = shallowRef(null)
  const roadRequest = latestRequest()
  const pickedSource = new VectorSource({ wrapX: false })
  const pickedLayer = new VectorLayer({
    source: pickedSource,
    style: [
      new Style({ stroke: new Stroke({ color: '#fff', width: 9 }) }),
      new Style({
        stroke: new Stroke({ color: '#1564cf', width: 6 }),
        fill: new Fill({ color: '#1564cf24' }),
        image: new Circle({
          radius: 9,
          stroke: new Stroke({ color: '#1564cf', width: 3 }),
          fill: new Fill({ color: '#ffffff40' }),
        }),
      }),
    ],
  })

  // 保留命中的原始要素，切换重叠项时无需重新点图。
  const choices = shallowRef([])

  function closeDetails() {
    roadRequest.cancel()
    pickedSource.clear()
    info.value = null
    choices.value = []
  }

  function inspectFeatures(map, event) {
    closeDetails()
    const hits = []
    const seen = new Set()
    map.forEachFeatureAtPixel(event.pixel, (feature, layer) => {
      const road = layer === roadLayer || layer === matchLayer
      const type = feature.getGeometry().getType()
      if (road && type !== 'LineString') {
        return
      }
      // 同一路段可能同时被路网层和匹配结果层命中，详情只展示一次。
      const key = (road ? 'roads' : feature.get('category')) + ':' + feature.getId()
      if (seen.has(key)) {
        return
      }
      seen.add(key)
      const name = road ? '道路' : overlays.find(item => item.id === feature.get('category')).name
      // 默认按点、线、面的顺序选择，按住 Shift 时道路优先。
      const preferRoad = road && event.originalEvent.shiftKey
      const priority = preferRoad ? -1 : ['Point', 'LineString', 'Polygon'].indexOf(type)
      hits.push({ feature, road, key, priority, label: name + ' · ' + feature.getId() })
    }, {
      layerFilter: layer => layer === roadLayer || layer === matchLayer || extraLayers.some(item => item.layer === layer),
      hitTolerance: 5,
    })
    if (!hits.length) {
      return
    }
    choices.value = hits.sort((a, b) => a.priority - b.priority)
    return inspectChoice(0, event.pixel[0] > map.getSize()[0] / 2)
  }

  async function inspectChoice(index, left = info.value.left) {
    const { feature, road } = choices.value[index]
    roadRequest.cancel()
    highlight([feature])
    if (!road) {
      info.value = { left, index, ...featureInfo(feature) }
      return
    }
    const signal = roadRequest.start()
    info.value = { left, index }
    try {
      const detail = await getRoad(feature.getId(), signal)
      if (!signal.aborted) {
        const tags = detail.tagsJson ? JSON.parse(detail.tagsJson) : null
        info.value = { left, index, detail, tags }
      }
    } catch (error) {
      if (!signal.aborted) {
        info.value = { left, index, error: error.message }
      }
    }
  }

  // 详情和人工标注共用高亮图层，原始要素保持在各自的数据源中。
  function highlight(features) {
    pickedSource.clear()
    for (const feature of features) {
      pickedSource.addFeature(new Feature(feature.getGeometry()))
    }
  }

  onScopeDispose(roadRequest.cancel)
  return { info, choices, pickedLayer, closeDetails, inspectFeatures, inspectChoice, highlight }
}
