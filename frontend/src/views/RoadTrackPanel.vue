<template>
  <header class="app-title">
    <svg aria-hidden="true" width="23" height="23" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round">
      <path d="M2 5 9 2l6 3 7-3v17l-7 3-6-3-7 3zM9 2v17m6-14v17" />
    </svg>
    <h1>MapLab</h1>
    <nav aria-label="工作模式">
      <button type="button" :aria-pressed="!planning && !driving" @click="driving = false; planning = false">地图匹配</button>
      <button type="button" :aria-pressed="planning && !driving" :disabled="modeLocked"
        :title="annotating ? '请先退出人工标注' : undefined" @click="enterPlanning">路线规划</button>
      <button type="button" :aria-pressed="driving" :disabled="modeLocked || planner.route.busy"
        @click="enterDriving">三维驾驶</button>
    </nav>
  </header>
  <div v-if="fileBusy || historyError || fileError || badRowCount || roadError" class="notices" role="status">
    <span v-if="fileBusy">读取中 · {{ fileName }} · {{ pointCount }} 点</span>
    <span v-if="historyError">{{ historyError }}</span>
    <span v-if="fileError">{{ fileError }}</span>
    <span v-if="badRowCount">跳过 {{ badRowCount }} 行，涉及行号 {{ badRows.join('、') }}{{ badRowCount > badRows.length ? '等' : '' }}。</span>
    <span v-if="roadError">{{ roadError }} <button class="link-button" type="button" @click="loadRoads">重试</button></span>
  </div>
  <DriveView v-if="driving" :samples="trackSamples" :path="planner.route.result?.path"
    :prefer-route="planning" />
  <main v-show="!driving" class="track-grid">
    <CivicMap
      ref="map"
      :route="planning ? planner.route : null"
      :roads="roadCollection"
      :evaluation-errors="report?.errors"
      :annotating="annotating"
      :marked-roads="markedRoads"
      :marked-range="markedRange"
      @route-point="planner.pick"
      @rules-imported="planner.invalidate"
      @inspect-error="pauseAndSeek"
      @mark-road="panel?.toggleRoad($event)"
      @extent="viewportChanged($event, playing && followTrack)"
      @roads-imported="roadsImported"
      @track-select="startPlayback"
    />
    <aside class="card side" :aria-label="planning ? '路线规划' : '匹配调优与候选结果'">
      <div id="road-download-slot"></div>
      <RoutePanel v-if="planning" :planner="planner" @download="map.openDownload()" />
      <AnnotationPanel v-else-if="annotating" ref="panel" :track-id="selectedTrack" :point-no="currentPoint + 1"
        :total="pointCount" :samples="trackSamples" @range="showMarkedRange" @selection="markedRoads = $event" @lock="locked = $event"
        @move="inspectPoint" @exit="exitAnnotation" />
      <template v-else>
        <form class="matching-settings" aria-labelledby="matching-settings-heading" @submit.prevent="applyMatchingSettings">
          <div class="playback-heading">
            <h2 id="matching-settings-heading">
              <svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24"
                fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <path d="M3 7h4m4 0h10M3 17h10m4 0h4M7 4h4v6H7zM13 14h4v6h-4z" />
              </svg>
              匹配调优
            </h2>
            <button type="button" class="settings-toggle" :aria-expanded="settingsOpen"
              aria-controls="settings-fields" :aria-label="settingsOpen ? '收起匹配调优' : '展开匹配调优'"
              @click="settingsOpen = !settingsOpen">
              <svg aria-hidden="true" width="18" height="18" viewBox="0 0 24 24" fill="none"
                stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="m6 9 6 6 6-6" />
              </svg>
            </button>
          </div>
          <div id="settings-fields" v-show="settingsOpen">
            <div class="matching-fields">
              <label>搜索半径（米）
                <input v-model.number="draft.radiusMeters" type="number" min="10" max="150" step="1" required />
              </label>
              <label>连续点数上限
                <input v-model.number="draft.windowSize" type="number" min="1" max="8" step="1" required />
              </label>
              <label>观测尺度 σ（米）
                <input v-model.number="draft.sigmaMeters" type="number" min="0.01" max="500" step="any" required />
                <small>越小越偏向距离近的路段</small>
              </label>
              <label>转移尺度 β（米）
                <input v-model.number="draft.betaMeters" type="number" min="0.01" max="500" step="any" required />
                <small>越大越容忍绕行</small>
              </label>
            </div>
            <button type="submit" class="button primary">
              <svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24"
                fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <path d="M20 10a8 8 0 1 0-2 8M20 4v6h-6" />
              </svg>
              应用并重算
            </button>
          </div>
        </form>
        <EvaluationPanel v-if="canPlay && selectedTrack > 0" :report="report" :progress="progress"
          :error="evaluationError" :point-no="currentPoint + 1" @clear="clearEvaluation" @run="runEvaluation" @jump="pauseAndSeek" />
        <p class="muted" v-if="matching" role="status">正在匹配当前点…</p>
        <p class="error" v-else-if="matchError" role="alert">{{ matchError }}</p>
        <p v-else-if="match?.roadId" class="match-result">
          {{ match.roadName || '未命名道路' }} · 偏移 {{ Math.round(match.offsetMeters) }} 米
        </p>
        <p v-else-if="match" class="muted">当前点未匹配到道路。</p>
        <div v-if="match?.candidates.length" class="match-candidates" :aria-busy="matching">
          <h3>候选道路 · {{ match.candidates.length }} <small>{{ matching ? '正在更新' : `依据最近 ${match.pointsUsed} 个点` }}</small></h3>
          <ul aria-label="候选道路及相对得分">
            <li v-for="candidate in match.candidates" :key="candidate.roadId"
              :class="{ 'candidate-selected': candidate.roadId === match.roadId }">
              <div class="candidate-line">
                <strong>{{ candidate.roadName || '未命名道路' }}</strong>
                <span>{{ formatCandidateProbability(candidate.probability) }}</span>
              </div>
              <progress max="1" :value="candidate.probability" :aria-label="`道路 ${candidate.roadId} 的相对得分`" />
              <small>
                #{{ candidate.roadId }} · 偏移 {{ Math.round(candidate.offsetMeters) }} 米 ·
                {{ candidate.roadId === match.roadId ? '选中' : candidate.reachable ? '候选' : '当前窗口无可达转移' }}
              </small>
            </li>
          </ul>
          <p class="muted">百分比为候选路段的相对得分，不能代表匹配准确率。</p>
        </div>
        <p v-else-if="!historyBusy && !historyError && !history.length && !fileBusy && !canPlay" class="muted">
          点击底部「导入轨迹文件」选择 TXT 文件，也可以先点击「下载示例」再导入。匹配前，请点击「图层」右侧的下载按钮获取轨迹附近的 OSM 路网。
        </p>
        <p v-else-if="!match && !matching && !matchError" class="muted">点击地图轨迹或拖动底部进度条，查看当前点的候选道路。</p>
      </template>
    </aside>
  </main>
  <footer v-if="planning && !driving" class="console route-bar" aria-live="polite">
    <template v-if="planner.route.result">
      <strong>{{ (planner.route.result.meters / 1000).toFixed(3) }} 公里</strong>
      <span>{{ planner.route.result.legs.length }} 个路段</span>
      <button type="button" class="button secondary" @click="map.fitRoute()">查看全程</button>
    </template>
    <span v-else>{{ planner.route.busy ? '正在计算路线…' : 'OSM 路网 · 依次选择起点和终点，按距离规划' }}</span>
  </footer>
  <footer v-else-if="!driving" class="console" aria-label="轨迹与回放">
    <div class="track-toolbar">
      <div class="track-picker">
        <label for="history">GPS 轨迹</label>
        <select id="history" class="map-tool-select" aria-label="GPS 轨迹" v-model="selectedTrack" :disabled="annotating || fileBusy || historyBusy"
          @change="selectHistory(selectedTrack)">
          <option v-if="selectedTrack === -1" disabled :value="-1">{{ fileName }}</option>
          <option v-if="!history.length && selectedTrack === null" disabled :value="null">
            {{ historyBusy ? '读取轨迹中…' : historyError ? '读取失败' : '暂无轨迹，请导入轨迹' }}
          </option>
          <option v-for="item in history" :key="item.id" :value="item.id">
            {{ item.name }} · {{ item.pointCount }} 点 · {{ new Date(item.importedAt).toLocaleString('zh-CN') }}
          </option>
        </select>
        <button v-if="hasMore || historyError" class="link-button" type="button" :disabled="historyBusy" @click="loadHistory">
          {{ historyError ? '重试' : '更早' }}
        </button>
      </div>
      <div class="file-tools">
        <button class="button secondary" type="button" :disabled="!canPlay" @click="map.fitTrack()">
          <svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24"
            fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 2v4m0 12v4M2 12h4m12 0h4M5 12a7 7 0 1 0 14 0 7 7 0 1 0-14 0M12 11v2" />
          </svg>
          定位轨迹
        </button>
        <button v-if="!annotating" class="button secondary" type="button" :disabled="!canPlay || !(selectedTrack > 0)"
          @click="enterAnnotation">人工标注</button>
        <button v-else class="button secondary" type="button" @click="panel.exit()">退出标注</button>
        <details v-if="!annotating" class="track-import" ref="importMenu" @keydown.esc="importMenu.open = false">
          <summary class="button secondary">
            <svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24"
              fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 16V3m-5 5 5-5 5 5M4 15v5h16v-5" />
            </svg>
            导入轨迹文件</summary>
          <div class="import-body card">
            <div class="import-heading">
              <label for="track-file">选择 TXT 文件</label>
              <div class="format-help">
                <button type="button" aria-label="轨迹文件格式" aria-describedby="track-format"
                  @click="$event.currentTarget.focus()">
                  <svg aria-hidden="true" viewBox="0 0 20 20" width="16" height="16" fill="none"
                    stroke="currentColor" stroke-width="1.6" stroke-linecap="round">
                    <circle cx="10" cy="10" r="8" />
                    <path d="M10 9.5v4M10 6.5v.1" />
                  </svg>
                </button>
                <div id="track-format" role="tooltip">
                  <strong>TXT 文件 · UTF-8 · WGS84</strong><br />
                  每行一个点，依次填写经度、纬度和可选的时间，用英文逗号分隔。<br />
                  <code>121.4731,31.2301,2026-01-01T08:00:00Z</code><br />
                  导入后自动保存文件名、有效坐标、时间和分段信息到数据库。
                </div>
              </div>
              <a class="example-download" href="/example-track.txt" download="轨迹格式示例.txt">下载示例</a>
            </div>
            <input id="track-file" type="file" :disabled="annotating || fileBusy || historyBusy"
              accept=".txt,text/plain" @change="chooseFile" />
          </div>
        </details>
      </div>
    </div>
    <PlaybackBar
      v-model:follow-track="followTrack"
      v-model:playback-rate="playbackRate"
      :can-play="canPlay"
      :playing="playing"
      :annotating="annotating"
      :locked="locked"
      :current-point="currentPoint"
      :point-count="pointCount"
      @restart="pauseAndSeek(0)"
      @toggle="togglePlayback"
      @move="moveTo"
    />
  </footer>
</template>

<script setup>
import { computed, defineAsyncComponent, onMounted, ref, watch } from 'vue'
import PlaybackBar from '../components/PlaybackBar.vue'
import RoutePanel from '../components/RoutePanel.vue'
import { useRoutePlan } from '../composables/useRoutePlan.js'
import EvaluationPanel from '../components/EvaluationPanel.vue'
import { useEvaluation } from '../composables/useEvaluation.js'
import AnnotationPanel from '../components/AnnotationPanel.vue'
import CivicMap from '../components/CivicMap.vue'
import { formatCandidateProbability } from '../utils/model.js'
import { usePlayback } from '../composables/usePlayback.js'
import { useRoadViewport } from '../composables/useRoadViewport.js'
import { useTrackLibrary } from '../composables/useTrackLibrary.js'

const DriveView = defineAsyncComponent(() => import('./DriveView.vue'))
const driving = ref(false)
const modeLocked = computed(() => annotating.value || fileBusy.value || historyBusy.value || !!progress.value)
const map = ref(null)
const planning = ref(false)
const planner = useRoutePlan()
const panel = ref(null)
const annotating = ref(false)
const locked = ref(false)
const markedRoads = ref([])
const markedRange = ref(null)
const trackSamples = []
const pointCount = ref(0)
const fileBusy = ref(false)
const canPlay = computed(() => !fileBusy.value && pointCount.value > 0)

const {
  roadCollection, roadError, viewportChanged, loadRoads, refreshRoads
} = useRoadViewport()

const {
  currentPoint, playing, followTrack, playbackRate, match, matching, matchError, matchingSettings, draft,
  inspectPoint, seek, pauseAndSeek, togglePlayback, startPlayback, applyMatchingSettings, resetPlayback,
} = usePlayback({ map, trackSamples, pointCount, canPlay })

const {
  history, historyBusy, historyError, hasMore, selectedTrack, importMenu, fileName, fileError,
  badRowCount, badRows, loadHistory, selectHistory, chooseFile,
} = useTrackLibrary({ map, trackSamples, pointCount, fileBusy, resetPlayback })

const { report, progress, error: evaluationError, clear: clearEvaluation, run: runEvaluation } =
  useEvaluation(selectedTrack, trackSamples, matchingSettings)

const settingsOpen = ref(true)
watch(report, result => {
  if (result?.total) {
    settingsOpen.value = false
  }
})

function showMarkedRange(range) {
  markedRange.value = range
  map.value.showTrackPosition(range ? range[0] - 1 : currentPoint.value)
}

function enterAnnotation() {
  clearEvaluation()
  inspectPoint(currentPoint.value)
  annotating.value = true
}

function exitAnnotation() {
  annotating.value = false
  markedRoads.value = []
  markedRange.value = null
  locked.value = false
  pauseAndSeek(currentPoint.value)
}

function moveTo(index) {
  if (annotating.value) {
    inspectPoint(index)
  } else {
    pauseAndSeek(index)
  }
}

function enterDriving() {
  if (playing.value) {
    togglePlayback()
  }
  driving.value = true
}

function enterPlanning() {
  driving.value = false
  if (playing.value) {
    togglePlayback()
  }
  planning.value = true
}

function roadsImported() {
  planner.invalidate()
  clearEvaluation()
  refreshRoads()
  if (!planning.value && !annotating.value && canPlay.value && !playing.value) {
    seek(currentPoint.value)
  }
}

onMounted(loadHistory)
</script>

<style scoped>
.track-toolbar {
  display: flex;
  gap: 18px;
  align-items: center;
  padding: 12px 18px;
  background: var(--paper);
}

.app-title {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 10px 16px;
  font-size: 1.1rem;
  letter-spacing: .04em;
  background: var(--paper);
  border-bottom: 1px solid var(--line);
}

.app-title svg {
  color: var(--accent);
}

.app-title h1 {
  font: inherit;
  font-weight: 650;
}

.app-title nav {
  display: flex;
  margin-left: 10px;
  background: #edf2f7;
  border-radius: 5px;
  padding: 3px;
}

.app-title nav button {
  font-size: .85rem;
  color: var(--muted);
  background: transparent;
  border: 0;
  border-radius: 3px;
  padding: 5px 12px;
}

.app-title nav [aria-pressed=true] {
  background: var(--accent);
  color: white;
}

.route-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: .85rem;
  padding: 10px 16px;
  min-height: 56px;
}

.route-bar strong {
  color: var(--accent);
  font-size: 1rem;
}

.route-bar button {
  margin-left: auto;
}

@media (max-width: 480px) {
  .app-title {
    padding: 8px;
    gap: 4px;
    font-size: .94rem;
    flex-wrap: wrap;
  }

  .app-title nav {
    margin-left: auto;
  }

  .app-title nav button {
    padding: 5px 4px;
  }
}

.console {
  background: var(--paper);
  border-top: 1px solid var(--line);
  z-index: 2;
}

.track-toolbar {
  padding-block: 9px;
  background: #f8fafc;
}

.track-picker, .file-tools {
  display: flex;
  align-items: center;
  gap: 10px;
  white-space: nowrap;
}

.track-picker {
  min-width: 0;
  flex: 1;
  max-width: 720px;
  margin-right: auto;
}

.track-picker select {
  text-overflow: ellipsis;
}

.track-import {
  position: relative;
}

.track-import summary {
  display: flex;
  align-items: center;
  cursor: pointer;
  list-style: none;
}

.track-import summary::-webkit-details-marker {
  display: none;
}

.track-import[open] summary {
  background: var(--tint);
}

.import-body.card {
  position: absolute;
  z-index: 5;
  bottom: calc(100% + 8px);
  right: 0;
  width: min(320px, 90vw);
  white-space: normal;
  box-shadow: 0 10px 32px #14281f25;
}

.import-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 2px;
  margin-bottom: 6px;
}

#track-file,
#track-file::file-selector-button {
  font-size: .75rem;
}

.example-download {
  font-size: .75rem;
  white-space: nowrap;
  color: var(--accent);
  text-decoration: none;
}

.example-download:hover {
  text-decoration: underline;
}

.format-help {
  margin-left: auto;
}

.format-help button {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--muted);
}

.format-help:hover button,
.format-help:focus-within button {
  color: var(--accent);
}

.format-help [role="tooltip"] {
  display: none;
  position: absolute;
  bottom: calc(100% + 6px);
  right: 0;
  width: 100%;
  padding: 10px 12px;
  border-radius: 5px;
  background: #26384a;
  color: white;
  font-size: .78rem;
  line-height: 1.65;
  overflow-wrap: anywhere;
}

.format-help:hover [role="tooltip"],
.format-help:focus-within [role="tooltip"] {
  display: block;
}

.notices {
  background: #fff6df;
  padding: 6px 18px;
  font-size: .84rem;
  overflow-wrap: anywhere;
}

.track-grid {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr) clamp(304px, 29%, 390px);
  grid-template-rows: minmax(0, 1fr);
  gap: 8px;
  padding: 8px;
}

.side {
  display: flex;
  flex-direction: column;
  overflow-y: auto;
}

.side > p {
  margin: 10px 0;
}

.playback-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.matching-settings .button, .file-tools .button, .playback-heading h2 {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
}

.file-tools svg, .matching-settings svg {
  flex: none;
}

.playback-heading h2 svg {
  color: var(--accent);
}

.matching-fields input, .candidate-line span {
  font-family: ui-monospace, "SFMono-Regular", Consolas, monospace;
  font-variant-numeric: tabular-nums;
}

.track-picker label {
  font-weight: 600;
}

.matching-settings {
  border-bottom: 1px solid var(--line);
  padding-bottom: 8px;
}

.settings-toggle {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  padding: 0;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--muted);
}

.settings-toggle:hover,
.settings-toggle:focus-visible {
  background: #e8f1fa;
  color: var(--accent);
}

.settings-toggle[aria-expanded="true"] svg {
  transform: rotate(180deg);
}

.playback-heading h2 {
  white-space: nowrap;
}

.matching-settings .button {
  width: 100%;
}

.matching-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 12px;
  margin: 12px 0;
}

.match-result {
  color: #076449;
  font-weight: 600;
}

.match-candidates {
  flex: none;
}

.match-candidates .muted {
  margin: 8px 0 0;
  font-size: .75rem;
}

.match-candidates h3 {
  margin: 0 0 8px;
}

.match-candidates h3 small {
  font-weight: normal;
  margin-inline-start: 6px;
}

.match-candidates li {
  padding: 6px 9px;
  line-height: 1.35;
  border-bottom: 1px solid var(--line);
}

.match-candidates .candidate-selected {
  background: #e8f5ef;
  border-left: 3px solid #10815e;
  padding-left: 6px;
}

.candidate-line {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: .88rem;
}

.match-candidates progress {
  display: block;
  width: 100%;
  height: 4px;
  margin: 4px 0;
  appearance: none;
  border: 0;
  background: #dbe3e9;
  --bar: #ca4050;
}

.candidate-selected progress {
  --bar: #0b805c;
}

.match-candidates progress::-webkit-progress-bar {
  background: #dbe3e9;
}

.match-candidates progress::-webkit-progress-value {
  background: var(--bar);
}

.match-candidates progress::-moz-progress-bar {
  background: var(--bar);
}

.match-candidates li small {
  display: block;
  color: var(--muted);
  font-size: .8rem;
}

.candidate-line strong {
  overflow-wrap: anywhere;
}

.candidate-line span {
  white-space: nowrap;
}

@media (max-width: 940px) {
  .track-toolbar {
    gap: 10px;
    padding: 10px 12px;
  }

  .track-picker label {
    display: none;
  }

  .track-grid {
    gap: 6px;
    padding: 6px;
  }

  .file-tools {
    gap: 5px;
  }

  .side {
    padding: 12px;
  }
}

@media (max-width: 760px), (max-height: 490px) {
  .console {
    position: sticky;
    bottom: 0;
  }

  .track-toolbar {
    flex-wrap: wrap;
    gap: 4px;
    padding-block: 6px;
  }

  .track-picker {
    flex: 1 1 185px;
    max-width: none;
  }

  .file-tools {
    width: 100%;
    justify-content: space-between;
  }

  .track-grid {
    display: flex;
    flex-direction: column;
  }

  .side {
    overflow: visible;
  }

  .file-tools .button svg {
    display: none;
  }
}

@media (max-width: 440px) {
  .track-picker {
    flex-basis: 100%;
  }

  .track-picker label {
    display: block;
  }

  .file-tools {
    flex-wrap: wrap;
  }

  .import-body.card {
    width: 84vw;
  }
}

#road-download-slot {
  flex: none;
}
</style>
