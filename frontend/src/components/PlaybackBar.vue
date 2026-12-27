<template>
  <div class="playback-bar" aria-label="轨迹回放">
    <div class="track-actions">
      <button class="button secondary" type="button" :disabled="!canPlay || annotating" @click="$emit('restart')">
        <svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24"
          fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <path d="M3 4v6h6M3.5 10a9 9 0 1 1 1.2 7" />
        </svg>
        重新开始
      </button>
      <button class="button primary" type="button" :disabled="!canPlay || annotating" @click="$emit('toggle')">
        <svg aria-hidden="true" width="14" height="14" viewBox="0 0 16 16" fill="currentColor">
          <path :d="playing ? 'M3 2h4v12H3zM9 2h4v12H9z' : 'M3 1l11 7-11 7z'" />
        </svg>
        {{ playing ? '暂停' : '播放' }}
      </button>
      <button class="button secondary" type="button" :disabled="locked || !canPlay || currentPoint === 0"
        @click="$emit('move', currentPoint - 1)">
        <svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24"
          fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <path d="M5 5v14M18 5 8 12l10 7z" />
        </svg>
        上一个点
      </button>
      <button class="button secondary" type="button" :disabled="locked || !canPlay || currentPoint === pointCount - 1"
        @click="$emit('move', currentPoint + 1)">
        下一个点
        <svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24"
          fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <path d="M19 5v14M6 5l10 7-10 7z" />
        </svg>
      </button>
    </div>
    <label class="playback-progress">回放进度
      <input type="range" min="0" :max="Math.max(0, pointCount - 1)" :value="currentPoint"
        :disabled="locked || !canPlay" @input="$emit('move', $event.target.valueAsNumber)" />
    </label>
    <span class="point-count">{{ pointCount ? currentPoint + 1 : 0 }} / {{ pointCount }} 点</span>
    <label class="playback-follow">
      <input v-model="followTrack" type="checkbox" />跟随轨迹
    </label>
    <label class="playback-speed">
      <span>回放速度</span>
      <input :disabled="annotating" v-model.number="playbackRate" type="range" min="0.5" max="2" step="0.05"
        aria-label="回放速度" :aria-valuetext="`${playbackRate.toFixed(2)}倍速`" />
      <span class="playback-rate">{{ playbackRate.toFixed(2) }}×</span>
    </label>
  </div>
</template>

<script setup>
defineProps({
  canPlay: Boolean,
  playing: Boolean,
  annotating: Boolean,
  locked: Boolean,
  currentPoint: { type: Number, required: true },
  pointCount: { type: Number, required: true },
})
defineEmits(['restart', 'toggle', 'move'])

const followTrack = defineModel('followTrack', { type: Boolean, required: true })
const playbackRate = defineModel('playbackRate', { type: Number, required: true })
</script>

<style scoped>
.playback-bar {
  display: flex;
  gap: 18px;
  align-items: center;
  padding: 11px 18px;
  background: #e8f0f8;
  border-top: 1px solid var(--line);
}

.playback-bar label {
  color: #344b63;
}

.playback-bar .button {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
}

.playback-bar svg {
  flex: none;
}

.point-count, .playback-rate {
  font-family: ui-monospace, "SFMono-Regular", Consolas, monospace;
  font-variant-numeric: tabular-nums;
}

.track-actions {
  display: flex;
  gap: 6px;
  white-space: nowrap;
}

.track-actions .primary {
  order: 1;
  min-width: 76px;
}

.track-actions .button:last-child {
  order: 2;
}

.playback-progress, .playback-speed {
  display: flex;
  align-items: center;
  gap: 10px;
  white-space: nowrap;
  min-width: 0;
}

.playback-follow {
  display: flex;
  align-items: center;
  gap: 5px;
  white-space: nowrap;
  cursor: pointer;
}

.playback-progress {
  flex: 1;
}

.playback-speed {
  width: clamp(190px, 21vw, 310px);
}

.point-count {
  font-size: .86rem;
  white-space: nowrap;
}

.playback-rate {
  text-align: right;
}

.playback-progress input[type="range"], .playback-speed input[type="range"] {
  padding: 0;
  min-height: 28px;
  margin: 0;
  accent-color: var(--accent);
  background: transparent;
  border: 0;
}

@media (max-width: 1100px) {
  .playback-bar {
    gap: 10px;
  }

  .playback-bar svg, .playback-speed > span:first-child {
    display: none;
  }

  .playback-speed {
    width: 155px;
  }
}

@media (max-width: 940px) {
  .playback-bar {
    gap: 10px;
    padding: 10px 12px;
  }

  .track-actions {
    gap: 5px;
  }

  .playback-progress {
    font-size: 0;
    gap: 0;
  }
}

@media (max-width: 760px), (max-height: 490px) {
  .playback-bar {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 5px 10px;
    padding-bottom: max(10px, env(safe-area-inset-bottom));
  }

  .track-actions {
    grid-column: 1 / -1;
  }

  .playback-follow {
    grid-area: 3 / 2;
  }

  .playback-progress {
    grid-area: 1 / 1;
  }

  .point-count {
    grid-area: 1 / 2;
    text-align: right;
  }

  .playback-speed {
    width: 100%;
  }

  .playback-speed > span:first-child {
    display: none;
  }

  .track-actions .primary {
    min-width: 52px;
  }

  .playback-bar svg {
    display: none;
  }

  .track-actions .button {
    padding-inline: 6px;
    font-size: .8rem;
  }
}

@media (max-width: 520px) {
  .track-actions .button {
    flex: 1;
  }
}

@media (max-width: 440px) {
  .playback-speed {
    gap: 3px;
  }

  .point-count {
    font-size: .74rem;
  }
}
</style>
