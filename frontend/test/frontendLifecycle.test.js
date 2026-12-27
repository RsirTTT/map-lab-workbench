import test from 'node:test'
import assert from 'node:assert/strict'
import { createRenderer, effectScope, h, ref } from 'vue'
import { useTrackLibrary } from '../src/composables/useTrackLibrary.js'
import { useBasemap } from '../src/composables/useBasemap.js'

function setupLibrary(t) {
  const scope = effectScope()
  t.after(() => scope.stop())
  const trackSamples = []
  const pointCount = ref(0)
  const drawn = []
  const map = ref({
    clearTrack() { drawn.length = 0 },
    appendTrack(batch) { drawn.push(...batch) },
    fitTrack() {},
  })
  const library = scope.run(() => useTrackLibrary({
    map, trackSamples, pointCount, fileBusy: ref(false), resetPlayback() {},
  }))
  library.importMenu.value = { open: true }

  const previousFrame = globalThis.requestAnimationFrame
  globalThis.requestAnimationFrame = queueMicrotask
  t.after(() => {
    if (previousFrame === undefined) {
      delete globalThis.requestAnimationFrame
    } else {
      globalThis.requestAnimationFrame = previousFrame
    }
  })

  function load(count) {
    const file = new File(['121.47,31.22\n'.repeat(count)], 'sample.txt')
    return library.chooseFile({ target: { files: [file] } })
  }
  return { library, trackSamples, pointCount, drawn, load, scope }
}

test('轨迹超限后撤销所有预览点，不能回放或提交残缺轨迹', async t => {
  const { library, trackSamples, pointCount, drawn, load } = setupLibrary(t)
  const save = t.mock.method(globalThis, 'fetch', async () => Response.json({ id: 1 }))
  await load(20001)
  assert.match(library.fileError.value, /20,000/)
  assert.equal(pointCount.value, 0)
  assert.equal(trackSamples.length, 0)
  assert.equal(drawn.length, 0)
  assert.equal(save.mock.callCount(), 0)
})

test('完整轨迹仅保存失败时，保留预览和回放', async t => {
  const { library, trackSamples, pointCount, drawn, load } = setupLibrary(t)
  t.mock.method(globalThis, 'fetch', async () => { throw new Error('保存失败') })
  await load(101)
  assert.match(library.fileError.value, /可回放/)
  assert.equal(pointCount.value, 101)
  assert.equal(trackSamples.length, 101)
  assert.equal(drawn.length, 101)
})

test('卸载后收到轨迹列表，不再自动打开第一条轨迹', async t => {
  const { library, scope } = setupLibrary(t)
  const request = t.mock.method(globalThis, 'fetch', async () => Response.json([{ id: 1, name: '轨迹' }]))
  const pending = library.loadHistory()
  scope.stop()
  await pending
  assert.equal(request.mock.callCount(), 1)
  assert.equal(library.history.value.length, 0)
})

test('底图组件卸载后请求失败，不再访问已销毁的弹窗', async t => {
  const renderer = createRenderer({
    createElement: () => ({}),
    insert() {}, remove() {}, parentNode() {}, nextSibling() {},
  })
  let model
  const app = renderer.createApp({
    setup() {
      model = useBasemap({
        roadLayer: { setVisible() {} }, roadNames: { setVisible() {} }, showRoads: ref(true),
      })
      return () => h('div')
    },
  })
  app.mount({})
  t.mock.method(globalThis, 'fetch', async () => { throw new Error('模拟断网') })
  const pending = model.updateKey('GET')
  app.unmount()
  await assert.doesNotReject(pending)
  assert.equal(model.keyError.value, '')
})
