import * as T from 'three'
import { mergeGeometries } from 'three/addons/utils/BufferGeometryUtils.js'
import { listMapFeatures, listRoads } from '../api/roads.js'

function clear(group) {
  group.traverse(item => {
    item.geometry?.dispose()
    item.material?.dispose()
  })
  group.clear()
}

function mesh(group, geometry, color) {
  const object = new T.Mesh(geometry, new T.MeshLambertMaterial({ color }))
  group.add(object)
  return object
}

// 同一图层的路面合并绘制，避免每个线段都单独提交给显卡。
function ribbon(group, segments, width, y, color) {
  const vertices = []
  let last
  for (const { start: [x,z], end: [u,v] } of segments) {
    const distance = Math.hypot(u-x, v-z)
    if (!distance) {
      continue
    }
    const a = (v-z) / distance * width / 2
    const b = (x-u) / distance * width / 2
    const left = [x + a, y, z + b]
    const right = [x - a, y, z - b]
    const nextLeft = [u + a, y, v + b]
    const nextRight = [u - a, y, v - b]
    if (last && last.x === x && last.z === z) {
      vertices.push(...last.left, ...left, x, y, z, ...last.right, ...right, x, y, z)
    }
    vertices.push(...left, ...right, ...nextLeft, ...nextLeft, ...right, ...nextRight)
    last = { x: u, z: v, left: nextLeft, right: nextRight }
  }
  const geometry = new T.BufferGeometry()
  geometry.setAttribute('position', new T.Float32BufferAttribute(vertices, 3))
  group.add(new T.Mesh(geometry, new T.MeshBasicMaterial({ color, side: T.DoubleSide })))
}

function vehicle() {
  const car = new T.Group()
  function part(x, y, z, w, h, d, color) {
    mesh(car, new T.BoxGeometry(w, h, d), color).position.set(x, y, z)
  }
  part(0, .75, 0, 2, .82, 4.6, 0xff6524)
  part(0, 1.34, -.18, 1.78, .65, 2.8, 0x193850)
  part(0, 1.71, -.22, 1.8, .14, 2.38, 0xff8a32)
  part(0, .52, -2.31, 1.85, .2, .1, 0x172735)
  for (const side of [-1, 1]) {
    part(.67*side, .93, -2.32, .49, .22, .06, 0xff1531)
    part(.67*side, .93, 2.32, .49, .22, .06, 0xffffff)
    part(.91*side, 1.33, 0, .08, .65, .14, 0xff6524)
    for (const axle of [-1.45, 1.45]) {
      const wheel = mesh(car, new T.CylinderGeometry(.41, .41, .29, 16), 0x142331)
      wheel.rotation.z = Math.PI/2
      wheel.position.set(.94*side, .41, axle)
    }
  }
  car.traverse(item => {
    item.castShadow = true
  })
  return car
}

function height(tags) {
  const meters = Number(String(tags.height).replace(/\s*m$/, ''))
  if (meters > 0 && meters <= 1000) {
    return meters
  }
  const levels = Number(tags['building:levels'])
  // 楼层按每层 3 米估算，缺少高度信息时仅用 12 米示意。
  return levels > 0 && levels <= 250 ? levels * 3 : 12
}

function buildings(group, features, path, center, streets) {
  const blocks = []
  for (const feature of features) {
    const ring = feature.geometry.coordinates[0].map(path.project)
    const shape = new T.Shape(ring.map(([x,z]) => new T.Vector2(x, -z)))
    blocks.push(new T.ExtrudeGeometry(shape, {
      depth: height(feature.properties.tags), bevelEnabled: false,
    }).rotateX(-Math.PI/2))
  }
  if (!features.length) {
    // 纯演示街区，不入库。预留路线周围的行车空间。
    const nearby = path.segments.concat(streets).filter(({start, end}) =>
      Math.min(start[0], end[0]) <= center.x + 400 && Math.max(start[0], end[0]) >= center.x - 400 &&
      Math.min(start[1], end[1]) <= center.z + 400 && Math.max(start[1], end[1]) >= center.z - 400)
    const line = new T.Line3()
    const point = new T.Vector3()
    const nearest = new T.Vector3()
    for (let i = -9; i <= 9; i++) {
      for (let j = -9; j <= 9; j++) {
        const x = (Math.round(center.x / 36) + i) * 36
        const z = (Math.round(center.z / 36) + j) * 36
        const seed = Math.abs(Math.sin(x * 12 + z * 3))
        point.set(x, 0, z)
        if (seed < .16 || nearby.some(({ start, end }) => {
          line.start.set(start[0], 0, start[1])
          line.end.set(end[0], 0, end[1])
          return line.closestPointToPoint(point, true, nearest).distanceTo(point) < 23
        })) {
          continue
        }
        const h = 6 + Math.floor(seed ** 6 * 14) * 3
        blocks.push(new T.BoxGeometry(16 + seed * 6, h, 20).toNonIndexed().translate(x, h/2, z))
      }
    }
  }
  if (blocks.length) {
    const city = mesh(group, mergeGeometries(blocks), 0xd3e2eb)
    // 按米生成示意窗格。屋顶保持纯色，远处淡出细节，减少移动时的闪烁。
    city.material.onBeforeCompile = shader => {
      shader.vertexShader = 'varying vec3 facade;\n' + shader.vertexShader.replace(
        '#include <begin_vertex>',
        `#include <begin_vertex>
         facade = vec3(dot(position.xz, vec2(normal.z, -normal.x)), position.y, abs(normal.y));`,
      )
      shader.fragmentShader = 'varying vec3 facade;\n' + shader.fragmentShader.replace(
        '#include <color_fragment>',
        `#include <color_fragment>
         vec2 cell = abs(fract(facade.xy / vec2(2.8, 3.2)) - 0.5);
         float windowMask = (1.0 - smoothstep(0.29, 0.36, cell.x)) * (1.0 - smoothstep(0.21, 0.28, cell.y));
         float fade = 1.0 - smoothstep(55.0, 150.0, length(vViewPosition));
         diffuseColor.rgb *= mix(vec3(1.0), vec3(0.38, 0.57, 0.71), windowMask * fade * (1.0 - facade.z));`,
      )
    }
    city.castShadow = true
    city.receiveShadow = true
    for (const block of blocks) {
      block.dispose()
    }
  }
}

export function createDriveScene(canvas, path, source, notify) {
  const renderer = new T.WebGLRenderer({ canvas, antialias: true })
  renderer.setPixelRatio(Math.min(devicePixelRatio, 2))
  renderer.shadowMap.enabled = true
  const scene = new T.Scene()
  const camera = new T.PerspectiveCamera(52, 1, .3, 850)
  scene.background = new T.Color(0xcbdfea)
  scene.fog = new T.Fog(0xcbdfea, 60, 330)
  const sun = new T.DirectionalLight(0xfff4df, 2.2)
  sun.castShadow = true
  sun.shadow.mapSize.set(1024, 1024)
  Object.assign(sun.shadow.camera, { left: -85, right: 85, top: 85, bottom: -85 })
  sun.shadow.normalBias = .1
  const ground = mesh(scene, new T.PlaneGeometry(1400, 1400), 0xb7cdc8)
  ground.rotation.x = -Math.PI/2
  ground.receiveShadow = true
  const car = vehicle()
  const context = new T.Group()
  scene.add(new T.HemisphereLight(0xffffff, 0x90a9cc, 1.65), sun, sun.target, car, context)
  if (source === 'route') {
    ribbon(scene, path.segments, 8, .08, 0x506578)
    ribbon(scene, path.segments, 3.6, .12, 0xe8faff)
  }
  ribbon(scene, path.segments, source === 'gps' ? 1.2 : 2.9, .16, 0x0879ed)

  let request
  let center
  let heading
  function render() {
    renderer.render(scene, camera)
  }
  async function load(pos) {
    center = pos
    request?.abort()
    request = new AbortController()
    const { signal } = request
    const dx = 380 / path.scale
    const dy = 380 / 111320
    const bounds = [pos.lon-dx, pos.lat-dy, pos.lon+dx, pos.lat+dy]
    notify('读取周边数据…')
    try {
      const [city, roads] = await Promise.all([
        listMapFeatures('building', bounds, signal), listRoads(bounds.join(','), null, signal),
      ])
      if (signal.aborted) {
        return
      }
      clear(context)
      const lines = []
      for (const road of roads.features) {
        const points = road.geometry.coordinates.map(path.project)
        for (let i = 1; i < points.length; i++) {
          lines.push({ start: points[i-1], end: points[i] })
        }
      }
      ribbon(context, lines, 6, .04, 0x8598a6)
      buildings(context, city.features, path, pos, lines)
      const label = city.features.length ? 'OSM 建筑 · 部分高度为估算' : '模拟街区 · 周边暂无建筑数据'
      notify(city.truncated || roads.nextCursor !== null ? label + ' · 仅显示部分数据' : label)
      render()
    } catch (error) {
      if (!signal.aborted) {
        clear(context)
        notify('周边数据加载失败 · ' + error.message)
        render()
      }
    }
  }
  function draw(distance, view, elapsed) {
    const pos = path.at(distance)
    const { x, z } = pos
    if (!center || Math.hypot(x-center.x, z-center.z) > 155) {
      load(pos)
    }
    car.position.set(x, .18, z)
    car.rotation.y = pos.heading
    // 沿最短角度缓动，避免朝向跨过正负 180 度时镜头绕圈。
    if (!elapsed) {
      heading = pos.heading
    } else {
      const delta = pos.heading - heading
      heading += Math.atan2(Math.sin(delta), Math.cos(delta)) * (1 - Math.exp(-elapsed * 5))
    }
    const dx = Math.sin(heading)
    const dz = Math.cos(heading)
    ground.position.set(x, 0, z)
    sun.position.set(x + 60, 110, z + 40)
    sun.target.position.set(x, 0, z)
    if (view.mode === 'free') {
      // 相机绕车辆旋转，方位相对世界坐标固定，转弯时不抢回用户的视角。
      const yaw = T.MathUtils.degToRad(view.yaw)
      const pitch = T.MathUtils.degToRad(view.pitch)
      const horizontal = view.radius * Math.cos(pitch)
      camera.position.set(x - horizontal * Math.sin(yaw), 1 + view.radius * Math.sin(pitch),
        z + horizontal * Math.cos(yaw))
      camera.lookAt(x, 1, z)
    } else if (view.mode === 'top') {
      camera.position.set(x, 160, z + 45)
      camera.lookAt(x, 0, z)
    } else {
      camera.position.set(x - dx*17, 10, z - dz*17)
      camera.lookAt(x + dx*8, .5, z + dz*8)
    }
    render()
  }
  const observer = new ResizeObserver(() => {
    if (canvas.clientWidth && canvas.clientHeight) {
      camera.aspect = canvas.clientWidth / canvas.clientHeight
      camera.updateProjectionMatrix()
      renderer.setSize(canvas.clientWidth, canvas.clientHeight, false)
      render()
    }
  })
  observer.observe(canvas)
  return {
    draw,
    dispose() {
      observer.disconnect()
      request?.abort()
      clear(scene)
      sun.shadow.dispose()
      renderer.dispose()
    },
  }
}
