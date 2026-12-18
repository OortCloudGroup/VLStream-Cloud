<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <div
    ref="stageRef"
    class="camera-eye-stage"
    :class="stageClasses"
    :data-phase="phase"
    aria-hidden="true"
  >
    <div v-if="isScanning && !reducedMotion" class="camera-scan-cone" :style="coneStyle">
      <span class="camera-scan-edge"></span>
    </div>

    <svg
      class="camera-eye-svg"
      viewBox="0 0 112 96"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
    >
      <defs>
        <linearGradient id="vls-cam-ceramic" x1="28" y1="16" x2="84" y2="86" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stop-color="#FFFFFF" />
          <stop offset="56%" stop-color="#EEF3FB" />
          <stop offset="100%" stop-color="#DCE6F6" />
        </linearGradient>
        <linearGradient id="vls-cam-bezel" x1="34" y1="22" x2="78" y2="78" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stop-color="#E5ECF7" />
          <stop offset="100%" stop-color="#BDC9DF" />
        </linearGradient>
        <radialGradient id="vls-cam-cavity" cx="50%" cy="42%" r="62%">
          <stop offset="0%" stop-color="#18336B" />
          <stop offset="100%" stop-color="#08142E" />
        </radialGradient>
        <radialGradient id="vls-cam-iris" cx="38%" cy="34%" r="66%">
          <stop offset="0%" stop-color="#7DD3FC" />
          <stop offset="32%" stop-color="#4086F5" />
          <stop offset="72%" stop-color="#1D4ED8" />
          <stop offset="100%" stop-color="#0A1D4D" />
        </radialGradient>
        <linearGradient id="vls-cam-shutter" x1="28" y1="24" x2="84" y2="76" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stop-color="#F7FAFF" />
          <stop offset="100%" stop-color="#DCE5F4" />
        </linearGradient>
        <filter id="vls-cam-shadow" x="-16%" y="-16%" width="132%" height="140%">
          <feDropShadow dx="0" dy="6" stdDeviation="6" flood-color="#183E98" flood-opacity="0.16" />
        </filter>
        <clipPath id="vls-cam-aperture-clip">
          <circle cx="56" cy="50" r="24" />
        </clipPath>
      </defs>

      <!-- Soft ambient blue halo -->
      <circle
        class="camera-halo"
        cx="56"
        cy="50"
        r="39"
        fill="#4086F5"
        fill-opacity="0.08"
      />

      <!-- Top gimbal ceiling mount collar -->
      <path
        d="M36 16C36 10.4772 41.8 7 56 7C70.2 7 76 10.4772 76 16L79 21H33L36 16Z"
        fill="url(#vls-cam-ceramic)"
        stroke="#CFD9EC"
        stroke-width="1.2"
      />
      <rect x="44" y="10.5" width="24" height="2.4" rx="1.2" fill="#D5E0F2" />

      <!-- Outer matte-white spherical dome housing -->
      <g filter="url(#vls-cam-shadow)">
        <circle
          cx="56"
          cy="50"
          r="35"
          fill="url(#vls-cam-ceramic)"
          stroke="#CFD9EC"
          stroke-width="1.3"
        />
      </g>

      <!-- Anodized metallic inner bevel ring -->
      <circle
        cx="56"
        cy="50"
        r="28"
        fill="url(#vls-cam-bezel)"
        stroke="#FFFFFF"
        stroke-opacity="0.7"
        stroke-width="1"
      />

      <!-- Deep optical cavity -->
      <circle cx="56" cy="50" r="24" fill="url(#vls-cam-cavity)" />

      <!-- Clipped eyeball + mechanical privacy shutter -->
      <g clip-path="url(#vls-cam-aperture-clip)">
        <g class="camera-lens-group" :style="lensTransformStyle">
          <g class="camera-iris-core">
            <!-- Lens barrel -->
            <circle
              cx="56"
              cy="50"
              r="16"
              fill="#0F2352"
              stroke="#2B4F9E"
              stroke-width="1.2"
            />
            <!-- Precision rotating calibration reticle ring -->
            <circle
              class="camera-reticle-ring"
              cx="56"
              cy="50"
              r="14.2"
              fill="none"
              stroke="#7DD3FC"
              stroke-opacity="0.58"
              stroke-width="1"
              stroke-dasharray="3 4"
            />
            <!-- Sapphire optical iris -->
            <circle cx="56" cy="50" r="12.5" fill="url(#vls-cam-iris)" />
            <circle
              cx="56"
              cy="50"
              r="9.2"
              fill="none"
              stroke="#93C5FD"
              stroke-opacity="0.35"
              stroke-width="0.9"
            />
            <!-- Optical pupil & cyan sensor core -->
            <circle cx="56" cy="50" r="5.6" fill="#071330" />
            <circle
              cx="56"
              cy="50"
              r="2.4"
              fill="none"
              stroke="#60A5FA"
              stroke-width="1.4"
            />
            <!-- Dual glass specular glints -->
            <ellipse
              cx="50.5"
              cy="44.5"
              rx="3.4"
              ry="1.9"
              transform="rotate(-28 50.5 44.5)"
              fill="#FFFFFF"
              fill-opacity="0.88"
            />
            <circle cx="60.4" cy="54.2" r="1.2" fill="#7DD3FC" fill-opacity="0.72" />
          </g>
        </g>

        <!-- Dual mechanical privacy shutter blades -->
        <g class="camera-shutter">
          <g class="shutter-blade shutter-blade--top">
            <rect x="28" y="24" width="56" height="27" fill="url(#vls-cam-shutter)" />
            <line x1="38" y1="45" x2="74" y2="45" stroke="#C8D5EA" stroke-width="1" stroke-linecap="round" />
            <line x1="28" y1="50.4" x2="84" y2="50.4" stroke="#9EB2D0" stroke-width="1.2" />
          </g>
          <g class="shutter-blade shutter-blade--bottom">
            <rect x="28" y="50" width="56" height="27" fill="url(#vls-cam-shutter)" />
            <line x1="38" y1="56" x2="74" y2="56" stroke="#C8D5EA" stroke-width="1" stroke-linecap="round" />
            <line x1="28" y1="50.6" x2="84" y2="50.6" stroke="#9EB2D0" stroke-width="1.2" />
          </g>
        </g>
      </g>

      <!-- Upper glass rim specular highlight -->
      <path
        d="M35 35C40.5 27.5 48 24.5 56 24.5C64 24.5 71.5 27.5 77 35"
        stroke="#FFFFFF"
        stroke-opacity="0.55"
        stroke-width="1.8"
        stroke-linecap="round"
      />

      <!-- Precision status LED -->
      <circle cx="77" cy="25" r="4.6" :fill="ledColor" fill-opacity="0.22" />
      <circle class="camera-led" cx="77" cy="25" r="3" :fill="ledColor" />
    </svg>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = defineProps({
  phase: {
    type: String,
    default: 'idle'
  },
  userTextLength: {
    type: Number,
    default: 0
  },
  reducedMotion: {
    type: Boolean,
    default: false
  }
})

const PATROL_WAYPOINTS = [
  { x: -6.5, y: -2 },
  { x: 6.5, y: -1.5 },
  { x: 5, y: 5.5 },
  { x: -5, y: 5 },
  { x: 0, y: 1 }
]

const MAX_EYE_RADIUS = 8.5
const LERP_FACTOR = 0.11
const POINTER_IDLE_AFTER_MS = 2400

const stageRef = ref(null)
const eyeX = ref(0)
const eyeY = ref(0)
const coneAngle = ref(0)
const coneHeight = ref(148)
const isBlinking = ref(false)

let rafId = 0
let blinkTimer = 0
let blinkResetTimer = 0
let pointerX = 0
let pointerY = 0
let pointerMovedAt = 0
let phaseEnteredAt = typeof performance !== 'undefined' ? performance.now() : 0

const isScanning = computed(() => props.phase.startsWith('scan-'))
const isActiveIris = computed(() => isScanning.value || props.phase === 'loading' || props.phase === 'submitting')

const stageClasses = computed(() => ({
  'is-scanning': isScanning.value,
  'is-active-iris': isActiveIris.value,
  'is-shutter-closed': props.phase === 'focus-password',
  'is-shutter-peek': props.phase === 'peek-password',
  'is-blink': isBlinking.value && !props.reducedMotion,
  'is-error': props.phase === 'error',
  'is-reduced': props.reducedMotion
}))

const ledColor = computed(() => {
  if (props.phase === 'error') return '#EF4444'
  if (props.phase === 'focus-password') return '#F59E0B'
  if (isScanning.value || props.phase === 'loading' || props.phase === 'peek-password') return '#38BDF8'
  return '#4086F5'
})

const lensTransformStyle = computed(() => ({
  transform: `translate(${eyeX.value.toFixed(2)}px, ${eyeY.value.toFixed(2)}px)`
}))

const coneStyle = computed(() => ({
  '--cone-angle': `${coneAngle.value.toFixed(2)}deg`,
  '--cone-height': `${coneHeight.value.toFixed(0)}px`
}))

const clamp = (value, min, max) => Math.max(min, Math.min(max, value))

const computeTarget = (now) => {
  const elapsed = Math.max(0, now - phaseEnteredAt)
  switch (props.phase) {
    case 'loading':
      return {
        x: Math.sin(now / 420) * 7,
        y: 0,
        angle: 0,
        height: 192
      }
    case 'scan-1': {
      const progress = clamp(elapsed / 360, 0, 1)
      return {
        x: -7.5 + progress * 15,
        y: 6.5,
        angle: 18 - progress * 36,
        height: 192
      }
    }
    case 'scan-2': {
      const progress = clamp(elapsed / 360, 0, 1)
      return {
        x: 7.5 - progress * 15,
        y: 8.5,
        angle: -15 + progress * 30,
        height: 288
      }
    }
    case 'scan-3':
      return {
        x: 0,
        y: 9.5,
        angle: 0,
        height: 362
      }
    case 'focus-user':
      return {
        x: clamp(-6.5 + props.userTextLength * 0.65, -6.5, 6.5),
        y: 7.5,
        angle: 0,
        height: 148
      }
    case 'focus-password':
      return {
        x: 0,
        y: -3.5,
        angle: 0,
        height: 148
      }
    case 'peek-password':
      return {
        x: 0,
        y: 8.0,
        angle: 0,
        height: 148
      }
    case 'submitting':
      return {
        x: 0,
        y: 4.5,
        angle: 0,
        height: 148
      }
    case 'error':
      return {
        x: 0,
        y: 3.0,
        angle: 0,
        height: 148
      }
    case 'idle':
    default: {
      if (pointerMovedAt > 0 && now - pointerMovedAt < POINTER_IDLE_AFTER_MS && stageRef.value) {
        const rect = stageRef.value.getBoundingClientRect()
        const cx = rect.left + rect.width / 2
        const cy = rect.top + rect.height / 2
        const dx = pointerX - cx
        const dy = pointerY - cy
        const dist = Math.hypot(dx, dy)
        if (dist > 1) {
          const radius = Math.min(MAX_EYE_RADIUS, dist / 28)
          return {
            x: (dx / dist) * radius,
            y: (dy / dist) * radius,
            angle: 0,
            height: 148
          }
        }
      }
      const waypoint = PATROL_WAYPOINTS[Math.floor(elapsed / 2800) % PATROL_WAYPOINTS.length]
      return {
        x: waypoint.x,
        y: waypoint.y,
        angle: 0,
        height: 148
      }
    }
  }
}

const stopAnimationLoop = () => {
  if (rafId) {
    window.cancelAnimationFrame(rafId)
    rafId = 0
  }
}

const stepMotion = (now) => {
  rafId = 0
  if (props.reducedMotion || document.hidden) return

  const target = computeTarget(now)
  eyeX.value += (target.x - eyeX.value) * LERP_FACTOR
  eyeY.value += (target.y - eyeY.value) * LERP_FACTOR
  coneAngle.value += (target.angle - coneAngle.value) * 0.2
  coneHeight.value += (target.height - coneHeight.value) * 0.18

  rafId = window.requestAnimationFrame(stepMotion)
}

const ensureAnimationLoop = () => {
  if (typeof window === 'undefined' || props.reducedMotion || document.hidden) {
    stopAnimationLoop()
    return
  }
  if (!rafId) {
    rafId = window.requestAnimationFrame(stepMotion)
  }
}

const handlePointerMove = (event) => {
  if (props.reducedMotion) return
  pointerX = event.clientX
  pointerY = event.clientY
  pointerMovedAt = performance.now()
}

const handleVisibilityChange = () => {
  if (document.hidden) {
    stopAnimationLoop()
  } else {
    phaseEnteredAt = performance.now()
    ensureAnimationLoop()
  }
}

const clearBlinkTimers = () => {
  if (blinkTimer) {
    window.clearInterval(blinkTimer)
    blinkTimer = 0
  }
  if (blinkResetTimer) {
    window.clearTimeout(blinkResetTimer)
    blinkResetTimer = 0
  }
}

watch(
  () => props.phase,
  () => {
    phaseEnteredAt = typeof performance !== 'undefined' ? performance.now() : 0
    if (isScanning.value && !props.reducedMotion) {
      const target = computeTarget(phaseEnteredAt)
      coneHeight.value = target.height
    }
  }
)

watch(
  () => props.reducedMotion,
  (reduced) => {
    if (reduced) {
      stopAnimationLoop()
      eyeX.value = 0
      eyeY.value = 0
      coneAngle.value = 0
      isBlinking.value = false
    } else {
      phaseEnteredAt = performance.now()
      ensureAnimationLoop()
    }
  }
)

onMounted(() => {
  window.addEventListener('pointermove', handlePointerMove, { passive: true })
  document.addEventListener('visibilitychange', handleVisibilityChange)
  ensureAnimationLoop()

  blinkTimer = window.setInterval(() => {
    if (props.reducedMotion || props.phase !== 'idle' || document.hidden) return
    isBlinking.value = true
    blinkResetTimer = window.setTimeout(() => {
      isBlinking.value = false
    }, 240)
  }, 6500)
})

onBeforeUnmount(() => {
  stopAnimationLoop()
  clearBlinkTimers()
  if (typeof window !== 'undefined') {
    window.removeEventListener('pointermove', handlePointerMove)
  }
  if (typeof document !== 'undefined') {
    document.removeEventListener('visibilitychange', handleVisibilityChange)
  }
})
</script>

<style scoped>
.camera-eye-stage {
  position: relative;
  display: flex;
  justify-content: center;
  align-items: center;
  width: 112px;
  height: 76px;
  margin: 0 auto 8px;
  z-index: 4;
  pointer-events: none;
  user-select: none;
}

.camera-eye-svg {
  position: relative;
  z-index: 2;
  display: block;
  width: 84px;
  height: 72px;
  overflow: visible;
}

.camera-scan-cone {
  position: absolute;
  top: 42px;
  left: 50%;
  width: 240px;
  height: var(--cone-height, 148px);
  margin-left: -120px;
  z-index: 1;
  transform-origin: top center;
  transform: rotate(var(--cone-angle, 0deg));
  clip-path: polygon(45% 0%, 55% 0%, 100% 100%, 0% 100%);
  background: linear-gradient(
    180deg,
    rgba(64, 134, 245, 0.34) 0%,
    rgba(96, 165, 250, 0.16) 52%,
    rgba(96, 165, 250, 0.02) 86%,
    transparent 100%
  );
  pointer-events: none;
  transition: opacity 0.2s ease;
}

.camera-scan-edge {
  position: absolute;
  left: 8%;
  right: 8%;
  bottom: 2px;
  height: 2px;
  border-radius: 999px;
  background: linear-gradient(90deg, transparent 0%, #60A5FA 22%, #7DD3FC 50%, #60A5FA 78%, transparent 100%);
  opacity: 0.72;
}

.camera-halo {
  transition: fill-opacity 0.28s ease;
}

.camera-eye-stage.is-active-iris .camera-halo {
  animation: camera-halo-pulse 1.5s ease-in-out infinite;
}

.camera-iris-core {
  transform-box: fill-box;
  transform-origin: center;
  transition: transform 0.14s ease-out;
}

.camera-eye-stage.is-blink .camera-iris-core {
  transform: scaleY(0.72);
}

.camera-reticle-ring {
  transform-origin: 56px 50px;
}

.camera-eye-stage.is-active-iris .camera-reticle-ring {
  animation: camera-reticle-spin 2.6s linear infinite;
}

.shutter-blade {
  transition: transform 0.24s cubic-bezier(0.22, 1, 0.36, 1);
  will-change: transform;
}

.shutter-blade--top {
  transform: translateY(-29px);
}

.shutter-blade--bottom {
  transform: translateY(29px);
}

.camera-eye-stage.is-shutter-closed .shutter-blade--top,
.camera-eye-stage.is-shutter-closed .shutter-blade--bottom {
  transform: translateY(0);
}

.camera-eye-stage.is-shutter-peek .shutter-blade--top {
  transform: translateY(-13px);
}

.camera-eye-stage.is-shutter-peek .shutter-blade--bottom {
  transform: translateY(14px);
}

.camera-led {
  transition: fill 0.2s ease, opacity 0.2s ease;
}

.camera-eye-stage.is-scanning .camera-led {
  animation: camera-led-blink 0.55s ease-in-out infinite;
}

@keyframes camera-halo-pulse {
  0%, 100% {
    fill-opacity: 0.08;
  }
  50% {
    fill-opacity: 0.18;
  }
}

@keyframes camera-reticle-spin {
  to {
    transform: rotate(360deg);
  }
}

@keyframes camera-led-blink {
  0%, 100% {
    opacity: 1;
  }
  50% {
    opacity: 0.4;
  }
}

@media (max-width: 900px) {
  .camera-eye-stage {
    height: 62px;
    margin-bottom: 6px;
  }

  .camera-eye-svg {
    width: 68px;
    height: 58px;
  }

  .camera-scan-cone {
    top: 34px;
    width: 210px;
    margin-left: -105px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .camera-eye-stage .camera-halo,
  .camera-eye-stage .camera-reticle-ring,
  .camera-eye-stage .camera-led {
    animation: none;
  }

  .shutter-blade {
    transition: none;
  }
}
</style>
