<template>
  <svg ref="canvas" class="passage-overlay" :viewBox="'0 0 1000 ' + height" preserveAspectRatio="none"
       :aria-label="$tp('通行规则')" :class="{ drawing: selected && !selected.closed }"
       @pointerdown="place" @pointermove="move" @pointerleave="cursor = null"
       @pointerup="release" @pointercancel="release">
    <g v-for="zone in zones" :key="zone.id" :style="{ color: colors[zone.id] }">
      <polygon v-if="zone.closed" :points="coords(zone.points)" stroke="currentColor" fill="currentColor"
               :fill-opacity="zone === selected ? 0.27 : 0.14" :stroke-width="zone === selected ? 3 : 2"
               @pointerdown="select($event, zone)" />
      <polyline v-else :points="coords(zone.points)" stroke="currentColor" stroke-width="2.5" fill="none" />
      <text v-if="zone.closed" data-i18n-ignore v-bind="labelPosition(zone.points)">{{ zone.name }}</text>
    </g>
    <g v-if="drawing" @pointerdown="select($event, line)">
      <line v-for="style in ['outline', 'gate']" :key="style" :class="style"
            :x1="drawing.a.x" :y1="drawing.a.y" :x2="drawing.b.x" :y2="drawing.b.y" />
      <path :d="drawing.arrow" class="arrow-outline" />
      <path :d="drawing.arrow" class="arrow" />
    </g>
    <g v-if="selected" :style="{ color: colors[selected.id] }">
      <polyline v-if="!selected.closed && cursor && selected.points.length"
                :points="coords([selected.points.at(-1), cursor])" stroke="currentColor" stroke-width="2" stroke-dasharray="6 5" />
      <g v-for="(point, index) in selected.points" :key="index"
         :transform="'translate(' + point.x * 1000 + ' ' + point.y * height + ')'"
         class="handle" @pointerdown.stop="grab($event, index)">
        <circle r="12" fill="transparent" />
        <circle :r="!selected.closed && !index && selected.points.length >= 3 ? 8 : 5" fill="white" stroke="currentColor" stroke-width="2.5" />
      </g>
    </g>
  </svg>
</template>

<script setup>
import { computed, ref } from 'vue'

const props = defineProps({
  shapes: { type: Array, required: true },
  selected: Object,
  colors: { type: Object, required: true },
  aspect: { type: Number, required: true }
})
const emit = defineEmits(['select', 'add', 'move', 'checkpoint', 'finish'])
const height = computed(() => 1000 / props.aspect)
const canvas = ref(null)
const cursor = ref(null)
const zones = computed(() => props.shapes.filter(item => item.id !== 'line'))
const line = computed(() => props.shapes.find(item => item.id === 'line'))
let drag = null

function coords(points) {
  return points.map(p => [p.x * 1000, p.y * height.value].join(',')).join(' ')
}

function labelPosition(points) {
  const center = axis => points.reduce((sum, p) => sum + p[axis], 0) / points.length
  return { x: center('x') * 1000, y: center('y') * height.value }
}

function position(event) {
  const rect = canvas.value.getBoundingClientRect()
  const norm = value => Math.min(1, Math.max(0, value))
  return { x: norm((event.clientX - rect.left) / rect.width), y: norm((event.clientY - rect.top) / rect.height) }
}

function select(event, shape) {
  if (props.selected?.closed && event.button === 0) {
    event.stopPropagation()
    emit('select', shape)
  }
}

function place(event) {
  if (event.button === 0 && event.isPrimary && !props.selected?.closed) emit('add', position(event))
}

function grab(event, index) {
  if (event.button !== 0 || !event.isPrimary) return
  if (index === 0 && !props.selected.closed && props.selected.points.length >= 3) {
    emit('finish')
    return
  }
  drag = { index, id: event.pointerId, moved: false }
  canvas.value.setPointerCapture(event.pointerId)
}

function move(event) {
  cursor.value = position(event)
  if (drag?.id !== event.pointerId) return
  if (!drag.moved) emit('checkpoint')
  drag.moved = true
  emit('move', drag.index, cursor.value)
}

function release(event) {
  if (drag?.id === event.pointerId) drag = null
}

const drawing = computed(() => {
  const gate = line.value
  if (gate?.points.length !== 2) return null
  const [a, b] = gate.points.map(p => ({ x: p.x * 1000, y: p.y * height.value }))
  const dx = b.x - a.x
  const dy = b.y - a.y
  const length = Math.hypot(dx, dy)
  if (!length) return null
  const sign = gate.positiveIn ? 1 : -1
  const nx = -sign * dy / length
  const ny = sign * dx / length
  const span = Math.min(42, height.value * 0.1)
  const cx = (a.x + b.x) / 2
  const cy = (a.y + b.y) / 2
  const tip = [cx + nx * span, cy + ny * span]
  const wing = offset => [tip[0] - span * (0.38 * nx + offset * ny), tip[1] - span * (0.38 * ny - offset * nx)]
  const arrow = `M ${cx - nx * span} ${cy - ny * span} L ${tip} M ${wing(0.25)} L ${tip} L ${wing(-0.25)}`
  return { a, b, arrow }
})
</script>

<style scoped>
.passage-overlay { position: absolute; inset: 0; width: 100%; height: 100%; touch-action: none; user-select: none; }
.drawing { cursor: crosshair; }
polygon, polyline, line, path, circle { vector-effect: non-scaling-stroke; stroke-linejoin: round; }
.passage-overlay:not(.drawing) :is(polygon, line) { cursor: pointer; }
text { text-anchor: middle; dominant-baseline: middle; fill: white; font-size: 18px; font-weight: 600; stroke: #0d1928b8; stroke-width: 4px; paint-order: stroke; pointer-events: none; }
.outline, .arrow-outline { stroke: #102332; stroke-width: 5px; }
.gate { stroke: #ffcf53; stroke-width: 3px; }
.arrow, .arrow-outline { fill: none; stroke-linecap: round; }
.arrow { stroke: #ffcf53; stroke-width: 3px; }
.handle { cursor: grab; filter: drop-shadow(0 1px 2px #0008); }
.handle:active { cursor: grabbing; }
</style>
