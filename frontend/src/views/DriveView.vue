<template>
  <main class="drive">
    <section class="scene" aria-label="三维驾驶场景">
      <canvas ref="canvas" :class="{ orbit: view.mode === 'free' }" v-on="orbitEvents"></canvas>
      <div class="tools">
        <select v-model="source" aria-label="行驶路径">
          <option value="gps" :disabled="!gps">GPS 轨迹</option>
          <option value="route" :disabled="!route">规划路线</option>
        </select>
        <button type="button" :aria-pressed="view.mode === 'follow'" @click="view.mode = 'follow'">跟车</button>
        <button type="button" :aria-pressed="view.mode === 'top'" @click="view.mode = 'top'">俯视</button>
        <button type="button" :aria-pressed="view.mode === 'free'" @click="view.mode = 'free'">自由</button>
      </div>
      <div v-if="view.mode === 'free' && path && !error" class="orbit-tools">
        <div class="orbit dial" tabindex="0" role="group" aria-label="拖动或按方向键调整视角"
          title="左右旋转，上下调整俯仰，滚轮缩放" v-on="orbitEvents"
          @keydown.left.prevent="rotate(-15, 0)" @keydown.right.prevent="rotate(15, 0)"
          @keydown.up.prevent="rotate(0, 5)" @keydown.down.prevent="rotate(0, -5)">
          <svg viewBox="0 0 64 64" aria-hidden="true" fill="currentColor">
            <path d="M26 11 32 5 38 11ZM26 53 32 59 38 53ZM11 26 5 32 11 38ZM53 26 59 32 53 38Z" />
            <circle cx="32" cy="32" r="17" fill="none" stroke="currentColor" opacity=".35" />
            <circle cx="32" cy="32" r="5" />
            <circle cx="32" cy="15" r="3" :transform="'rotate(' + view.yaw + ' 32 32)'" />
          </svg>
        </div>
        <div class="zoom">
          <button aria-label="拉近镜头" @click="zoom(.8)">+</button>
          <button aria-label="拉远镜头" @click="zoom(1.25)">−</button>
        </div>
      </div>
      <div v-if="error || !path" class="empty" role="status">
        {{ error || '请先在地图匹配中载入连续轨迹，或在路线规划中生成路线。' }}
      </div>
      <template v-else>
        <div class="readout">
          <strong>{{ playing ? speed : 0 }}</strong> km/h
          <div>剩余 {{ Math.ceil(path.length - distance) }} 米</div>
        </div>
        <div class="source">{{ status }} · © OpenStreetMap contributors</div>
      </template>
    </section>
    <footer>
      <button type="button" class="button secondary" :disabled="!path || !!error" @click="seek(0)">重新开始</button>
      <button type="button" class="button primary" :disabled="!path || !!error" @click="toggle">
        {{ playing ? '暂停' : '开始模拟' }}
      </button>
      <input aria-label="行驶进度" type="range" min="0" :max="path?.length" step="any" :value="distance"
        :disabled="!path || !!error" @input="seek($event.target.valueAsNumber)" />
      <span v-if="path">{{ Math.round(distance) }} / {{ Math.round(path.length) }} 米</span>
      <label>模拟车速
        <select v-model.number="speed">
          <option v-for="v in [15, 30, 60, 90]" :key="v" :value="v">{{ v }} km/h</option>
        </select>
      </label>
    </footer>
  </main>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { drivePath } from '../map/drivePath.js'
import { createDriveScene } from '../map/driveScene.js'

const props = defineProps({ samples: Array, path: Array, preferRoute: Boolean })
const gps = drivePath(props.samples)
const route = props.path ? drivePath(props.path) : null
const source = ref(route && (props.preferRoute || !gps) ? 'route' : 'gps')
const path = computed(() => source.value === 'route' ? route : gps)
const canvas = ref(null)
const distance = ref(0)
const speed = ref(30)
const view = reactive({ mode: 'follow', yaw: 0, pitch: 32, radius: 28 })
let drag

function rotate(dx, dy) {
  view.yaw = (view.yaw + dx) % 360
  view.pitch = Math.max(6, Math.min(88, view.pitch + dy))
}

function zoom(factor) {
  view.radius = Math.max(6, Math.min(160, view.radius * factor))
}

// 控制盘和画布共用拖动逻辑。指针离开控件时仍能继续调整。
const orbitEvents = {
  pointerdown(event) {
    if (view.mode !== 'free' || event.button !== 0 || !event.isPrimary) {
      return
    }
    event.currentTarget.setPointerCapture(event.pointerId)
    drag = { id: event.pointerId, x: event.clientX, y: event.clientY }
  },
  pointermove(event) {
    if (view.mode !== 'free' || drag?.id !== event.pointerId) {
      return
    }
    rotate((event.clientX - drag.x) * .6, (drag.y - event.clientY) * .45)
    drag.x = event.clientX
    drag.y = event.clientY
  },
  lostpointercapture() {
    drag = null
  },
  wheel(event) {
    if (view.mode === 'free' && !event.ctrlKey) {
      event.preventDefault()
      zoom(Math.exp(Math.max(-.4, Math.min(.4, event.deltaY * .002))))
    }
  },
}

const playing = ref(false)
const status = ref('')
const error = ref('')
let scene
let frame
let last

function pause() {
  cancelAnimationFrame(frame)
  playing.value = false
}

function seek(meters) {
  pause()
  distance.value = meters
  scene?.draw(meters, view)
}

function tick(now) {
  const elapsed = Math.min(.15, Math.max(0, now - last) / 1000)
  last = now
  distance.value = Math.min(path.value.length, distance.value + speed.value * elapsed / 3.6)
  scene.draw(distance.value, view, elapsed)
  if (distance.value >= path.value.length) {
    pause()
  } else {
    frame = requestAnimationFrame(tick)
  }
}

function toggle() {
  if (playing.value) {
    pause()
    return
  }
  if (distance.value >= path.value.length) {
    seek(0)
  }
  playing.value = true
  last = performance.now()
  frame = requestAnimationFrame(tick)
}

function initialize() {
  if (!path.value) {
    return
  }
  pause()
  scene?.dispose()
  scene = null
  error.value = ''
  try {
    scene = createDriveScene(canvas.value, path.value, source.value, message => {
      status.value = message
    })
    seek(0)
  } catch (cause) {
    console.error(cause)
    error.value = '无法启动三维场景，请检查浏览器是否支持 WebGL 2。'
  }
}

onMounted(initialize)
watch(path, initialize)
watch(view, () => scene?.draw(distance.value, view))
onBeforeUnmount(() => {
  pause()
  scene?.dispose()
})
</script>

<style scoped>
.drive {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}

.scene {
  position: relative;
  flex: 1;
  min-height: 310px;
  background: #dbe6ef;
}

canvas {
  position: absolute;
  width: 100%;
  height: 100%;
  display: block;
}

.orbit {
  touch-action: none;
  cursor: grab;
}

.orbit:active {
  cursor: grabbing;
}

.orbit-tools {
  position: absolute;
  top: 68px;
  left: 12px;
  display: flex;
  gap: 8px;
  align-items: center;
}

.dial, .zoom {
  background: #fffffff2;
  box-shadow: 0 1px 5px #15395230;
  color: var(--accent);
  user-select: none;
}

.dial {
  width: 64px;
  height: 64px;
  border-radius: 50%;
}

.dial svg {
  pointer-events: none;
}

.zoom {
  display: grid;
  border-radius: 4px;
}

.zoom button {
  width: 32px;
  height: 32px;
  color: inherit;
  background: transparent;
  border: none;
  font-size: 18px;
}

.zoom button:hover {
  background: var(--tint);
}

.tools, .readout, .source, .empty {
  position: absolute;
  background: #ffffffed;
  border-radius: 4px;
  font-size: .82rem;
}

.tools, footer, label {
  display: flex;
  align-items: center;
  gap: 8px;
}

.tools {
  top: 12px;
  left: 12px;
  padding: 5px;
  gap: 4px;
}

.tools button, select {
  border: 1px solid var(--line);
  background: white;
  color: var(--muted);
  padding: 5px 9px;
  border-radius: 3px;
  width: auto;
}

.tools button[aria-pressed=true] {
  color: white;
  background: var(--accent);
  border-color: var(--accent);
}

.readout {
  bottom: 36px;
  left: 12px;
  padding: 10px 16px;
  background: #102c43e8;
  color: white;
  font-variant-numeric: tabular-nums;
}

.readout strong {
  font-size: 1.75rem;
}

.source {
  right: 0;
  bottom: 0;
  padding: 3px 6px;
  font-size: .7rem;
}

.empty {
  left: 50%;
  top: 50%;
  transform: translate(-50%, -50%);
  padding: 18px;
  width: min(90%, 440px);
}

footer {
  padding: 12px;
  background: white;
  flex-wrap: wrap;
  font-size: .85rem;
  font-variant-numeric: tabular-nums;
}

input[type="range"] {
  flex: 1 1 160px;
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
  background: transparent;
}

@media (max-width: 760px) {
  input[type="range"] {
    order: 1;
    flex-basis: 100%;
  }

  .readout {
    bottom: 48px;
  }
}
</style>
