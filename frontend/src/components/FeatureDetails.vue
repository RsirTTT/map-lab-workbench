<template>
  <section class="road-info" :class="{ left: info.left }" aria-label="地图要素详情" aria-live="polite">
    <button type="button" aria-label="关闭要素详情" @click="$emit('close')">×</button>
    <select v-if="choices.length > 1" aria-label="选择重叠要素" :value="info.index"
      @change="$emit('select', Number($event.target.value))">
      <option v-for="(item, i) in choices" :key="item.key" :value="i">{{ item.label }}</option>
    </select>
    <p v-if="info.error" role="alert">{{ info.error }}</p>
    <template v-else-if="info.rows">
      <h3>{{ info.title }}</h3>
      <dl><template v-for="([label, value], i) in info.rows" :key="i">
        <dt>{{ label }}</dt><dd>{{ value }}</dd>
      </template></dl>
    </template>
    <template v-else-if="info.detail">
      <h3>{{ info.detail.name || '未命名道路' }}</h3>
      <dl>
        <dt>OSM 编号</dt><dd>{{ info.detail.id }}</dd>
        <dt>道路类型</dt><dd>{{ roadTypes[info.detail.highway] || info.detail.highway }}</dd>
        <dt>通行方向</dt><dd>{{ directions[info.detail.oneway] || '未标注' }}</dd>
        <dt>路段全长</dt><dd>{{ info.detail.lengthMeters.toFixed(1) }} 米</dd>
        <dt>快照日期</dt><dd>{{ info.detail.snapshotAt.slice(0, 10) }}</dd>
        <dt>几何节点</dt><dd>{{ info.detail.nodeCount }} 个</dd>
      </dl>
      <small v-if="!info.tags">旧样本缺少完整标签，可下载此区域补充。</small>
    </template>
    <p v-else>正在读取道路…</p>
    <details v-if="info.tags" :key="choices[info.index].key">
      <summary>全部 OSM 标签（{{ Object.keys(info.tags).length }}）</summary>
      <dl><template v-for="(value, key) in info.tags" :key="key">
        <dt>{{ key }}</dt><dd>{{ value }}</dd>
      </template></dl>
    </details>
  </section>
</template>

<script setup>
defineProps({
  info: { type: Object, required: true },
  choices: { type: Array, required: true },
})
defineEmits(['close', 'select'])

const roadTypes = {
  trunk: '快速干道', primary: '主要道路', secondary: '次要道路', tertiary: '三级道路',
  residential: '居住区道路', service: '服务道路', unclassified: '普通道路', living_street: '生活街道',
  trunk_link: '快速干道连接线', primary_link: '主要道路连接线', secondary_link: '次要道路连接线',
  tertiary_link: '三级道路连接线',
}
const directions = { yes: '正向单行', '1': '正向单行', true: '正向单行', '-1': '反向单行', no: '双向' }
</script>

<style scoped>
.road-info {
  position: absolute;
  top: 10px;
  right: 10px;
  width: min(232px, calc(100% - 20px));
  max-height: calc(100% - 54px);
  overflow: auto;
  padding: 12px;
  background: var(--paper);
  border: 1px solid var(--line);
  border-top: 3px solid #1564cf;
  border-radius: 4px;
  box-shadow: 0 3px 14px #13294336;
  font-size: .83rem;
}

.road-info.left {
  left: 10px;
  right: auto;
}

.road-info button {
  float: right;
  background: transparent;
  border: 0;
  color: var(--muted);
  font-size: 20px;
  line-height: 1;
}

.road-info select {
  width: calc(100% - 32px);
  margin-bottom: 8px;
  font-size: .8rem;
}

.road-info h3 {
  overflow-wrap: anywhere;
}

.road-info dl {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 6px;
  margin: 10px 0 0;
}

.road-info dt {
  color: var(--muted);
}

.road-info dd {
  margin: 0;
  text-align: right;
  font-variant-numeric: tabular-nums;
}

.road-info details {
  margin-top: 10px;
  overflow-wrap: anywhere;
}

.road-info summary {
  cursor: pointer;
  color: #1564cf;
}
</style>
