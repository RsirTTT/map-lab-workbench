import { onScopeDispose, shallowReactive, shallowReadonly } from 'vue'
import { latestRequest } from '../api/http.js'
import { planRoute } from '../api/roads.js'

export function useRoutePlan() {
  // 规划结果和端点总是整体替换，不需要逐个代理路径坐标。
  const route = shallowReactive({
    start: null,
    end: null,
    picking: 'start',
    algorithm: 'DIJKSTRA',
    maxRoutes: 3,
    strategy: 'PENALTY',
    busy: false,
    error: '',
    options: [],
    selected: 0,
    get result() {
      return this.options.length ? this.options[this.selected] : null
    },
  })
  const request = latestRequest()

  function invalidate() {
    request.cancel()
    route.busy = false
    route.options = []
    route.selected = 0
    route.error = ''
  }

  function togglePicking(key) {
    route.picking = route.picking === key ? null : key
  }

  function configure({ algorithm = route.algorithm, maxRoutes = route.maxRoutes, strategy = route.strategy }) {
    invalidate()
    route.algorithm = algorithm
    route.maxRoutes = maxRoutes
    route.strategy = strategy
  }

  function selectOption(index) {
    route.selected = index
  }

  function pick(point) {
    if (!route.picking) {
      return
    }
    invalidate()
    route[route.picking] = point
    if (!route.start) {
      route.picking = 'start'
    } else if (!route.end) {
      route.picking = 'end'
    } else {
      route.picking = null
    }
  }

  function swap() {
    invalidate()
    const start = route.start
    route.start = route.end
    route.end = start
    route.picking = null
  }

  function clear() {
    invalidate()
    route.start = null
    route.end = null
    route.picking = 'start'
  }

  async function plan() {
    if (!route.start || !route.end || route.busy) {
      return
    }
    invalidate()
    const signal = request.start()
    route.busy = true
    route.picking = null
    try {
      const { alternatives, ...best } = await planRoute(route, signal)
      if (!signal.aborted) {
        // 备选方案复用主路线的公共信息，以各自的路径和里程覆盖对应字段。
        const otherRoutes = alternatives.map(option => ({ ...best, ...option }))
        route.options = [best, ...otherRoutes]
      }
    } catch (error) {
      if (!signal.aborted) {
        route.error = error.message
      }
    } finally {
      if (!signal.aborted) {
        route.busy = false
      }
    }
  }

  onScopeDispose(request.cancel)
  return {
    route: shallowReadonly(route),
    togglePicking, pick, swap, clear, configure, selectOption, plan, invalidate,
  }
}
