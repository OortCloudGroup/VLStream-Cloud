<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
-->

<template>
  <Teleport to="body">
    <div
      v-if="scanState.active"
      class="vls-cam-scan-stage"
      :class="`is-phase-${scanState.phase}`"
      :data-phase="scanState.phase"
      aria-hidden="true"
    >
      <!-- Full-viewport SVG layer: angular optical veil + volumetric emerald fan beam + leading laser ray, all anchored to exact lens center (lensX, lensY) -->
      <svg
        class="vls-cam-scan-svg"
        :viewBox="`0 0 ${vw} ${vh}`"
        preserveAspectRatio="none"
      >
        <defs>
          <!-- Optical grid pattern rendered cleanly inside the scanned wedge -->
          <pattern id="vls-scan-grid-pat" width="32" height="32" patternUnits="userSpaceOnUse">
            <path d="M 32 0 L 0 0 0 32" fill="none" stroke="#10B981" stroke-opacity="0.09" stroke-width="1" />
          </pattern>

          <!-- Pearl-mint optical veil fill centered on camera lens -->
          <radialGradient
            id="vls-scan-veil-grad"
            :cx="lensX"
            :cy="lensY"
            :r="sweepRadius * 0.85"
            gradientUnits="userSpaceOnUse"
          >
            <stop offset="0%" stop-color="#E6FAF1" stop-opacity="0.98" />
            <stop offset="48%" stop-color="#F1FBF7" stop-opacity="0.97" />
            <stop offset="100%" stop-color="#F6FCFA" stop-opacity="0.96" />
          </radialGradient>

          <!-- Volumetric emerald spotlight cone pouring straight out of the camera lens -->
          <radialGradient
            id="vls-scan-fan-grad"
            :cx="lensX"
            :cy="lensY"
            :r="sweepRadius * 0.92"
            gradientUnits="userSpaceOnUse"
          >
            <stop offset="0%" stop-color="#34D399" stop-opacity="0.62" />
            <stop offset="18%" stop-color="#10B981" stop-opacity="0.42" />
            <stop offset="56%" stop-color="#34D399" stop-opacity="0.18" />
            <stop offset="100%" stop-color="#6EE7B7" stop-opacity="0.03" />
          </radialGradient>

          <!-- Razor-sharp emerald laser edge glow -->
          <filter id="vls-scan-ray-glow" x="-20%" y="-20%" width="140%" height="140%">
            <feGaussianBlur stdDeviation="4.5" result="blur" />
            <feMerge>
              <feMergeNode in="blur" />
              <feMergeNode in="SourceGraphic" />
            </feMerge>
          </filter>

          <!-- Clip path for subtle radar distance arcs inside the scanned veil -->
          <clipPath id="vls-scan-veil-clip">
            <path v-if="veilPath" :d="veilPath" />
          </clipPath>
        </defs>

        <!-- 1. Scanned optical veil wedge (exact angular lockstep with camera laser ray) -->
        <g v-if="veilPath">
          <path :d="veilPath" fill="url(#vls-scan-veil-grad)" />
          <path :d="veilPath" fill="url(#vls-scan-grid-pat)" />

          <!-- Subtle concentric optical range arcs radiating from the camera lens -->
          <g clip-path="url(#vls-scan-veil-clip)" opacity="0.55">
            <circle :cx="lensX" :cy="lensY" :r="Math.round(vh * 0.34)" fill="none" stroke="#10B981" stroke-opacity="0.18" stroke-width="1" stroke-dasharray="4 8" />
            <circle :cx="lensX" :cy="lensY" :r="Math.round(vh * 0.68)" fill="none" stroke="#10B981" stroke-opacity="0.14" stroke-width="1" stroke-dasharray="5 10" />
            <circle :cx="lensX" :cy="lensY" :r="Math.round(vh * 1.02)" fill="none" stroke="#10B981" stroke-opacity="0.1" stroke-width="1" stroke-dasharray="6 12" />
          </g>
        </g>

        <!-- 2. Active scanning sonar pulse radiating out of lens while Workspace mounts -->
        <g v-if="scanState.phase === 'scanning'">
          <circle class="vls-lens-sonar vls-lens-sonar--a" :cx="lensX" :cy="lensY" r="46" fill="none" stroke="#10B981" stroke-width="1.8" />
          <circle class="vls-lens-sonar vls-lens-sonar--b" :cx="lensX" :cy="lensY" r="46" fill="none" stroke="#34D399" stroke-width="1.2" />
        </g>

        <!-- 3. Volumetric emerald fan-shaped spotlight cone + leading laser ray straight from camera lens -->
        <g v-if="showFanBeam" :opacity="beamOpacity">
          <path
            v-if="fanPath"
            :d="fanPath"
            fill="url(#vls-scan-fan-grad)"
          />
          <!-- Secondary inner brighter core wedge -->
          <path
            v-if="innerFanPath"
            :d="innerFanPath"
            fill="url(#vls-scan-fan-grad)"
            opacity="0.72"
          />
          <!-- Razor-bright leading laser ray radiating directly out of lens center -->
          <line
            :x1="lensX"
            :y1="lensY"
            :x2="rayEndX"
            :y2="rayEndY"
            stroke="#10B981"
            stroke-width="5"
            stroke-opacity="0.45"
            filter="url(#vls-scan-ray-glow)"
          />
          <line
            :x1="lensX"
            :y1="lensY"
            :x2="rayEndX"
            :y2="rayEndY"
            stroke="#ECFDF5"
            stroke-width="2.2"
            stroke-linecap="round"
          />
        </g>
      </svg>

      <!-- Minimal 4-corner optical viewfinder brackets -->
      <div class="vls-scan-hud">
        <span class="vls-hud-corner vls-hud-corner--tl"></span>
        <span class="vls-hud-corner vls-hud-corner--tr"></span>
        <span class="vls-hud-corner vls-hud-corner--bl"></span>
        <span class="vls-hud-corner vls-hud-corner--br"></span>
      </div>

      <!-- The articulated emerald PTZ dome camera itself — glided from Login to top-center ceiling mount -->
      <div class="vls-flying-camera" :style="cameraContainerStyle">
        <svg
          class="vls-flying-camera-svg"
          viewBox="0 0 160 138"
          fill="none"
          xmlns="http://www.w3.org/2000/svg"
        >
          <defs>
            <radialGradient id="vls-fly-halo" cx="50%" cy="48%" r="50%">
              <stop offset="0%" stop-color="#10B981" stop-opacity="0.38" />
              <stop offset="58%" stop-color="#34D399" stop-opacity="0.16" />
              <stop offset="100%" stop-color="#10B981" stop-opacity="0" />
            </radialGradient>
            <linearGradient id="vls-fly-crown" x1="46" y1="7" x2="114" y2="34" gradientUnits="userSpaceOnUse">
              <stop offset="0%" stop-color="#FFFFFF" />
              <stop offset="54%" stop-color="#EAF0FA" />
              <stop offset="100%" stop-color="#CFD9EC" />
            </linearGradient>
            <linearGradient id="vls-fly-arm" x1="20" y1="22" x2="46" y2="82" gradientUnits="userSpaceOnUse">
              <stop offset="0%" stop-color="#F1F5FC" />
              <stop offset="48%" stop-color="#DCE4F2" />
              <stop offset="100%" stop-color="#B6C4DC" />
            </linearGradient>
            <linearGradient id="vls-fly-arm-r" x1="140" y1="22" x2="114" y2="82" gradientUnits="userSpaceOnUse">
              <stop offset="0%" stop-color="#F1F5FC" />
              <stop offset="48%" stop-color="#DCE4F2" />
              <stop offset="100%" stop-color="#B6C4DC" />
            </linearGradient>
            <radialGradient id="vls-fly-ceramic" cx="36%" cy="28%" r="74%">
              <stop offset="0%" stop-color="#FFFFFF" />
              <stop offset="52%" stop-color="#F2F6FC" />
              <stop offset="82%" stop-color="#DFE7F5" />
              <stop offset="100%" stop-color="#C9D5EB" />
            </radialGradient>
            <linearGradient id="vls-fly-bezel" x1="44" y1="30" x2="116" y2="106" gradientUnits="userSpaceOnUse">
              <stop offset="0%" stop-color="#F5F8FD" />
              <stop offset="45%" stop-color="#CFD9EB" />
              <stop offset="100%" stop-color="#A6B7D4" />
            </linearGradient>
            <radialGradient id="vls-fly-cavity" cx="50%" cy="40%" r="64%">
              <stop offset="0%" stop-color="#065F46" />
              <stop offset="56%" stop-color="#064E3B" />
              <stop offset="100%" stop-color="#022C22" />
            </radialGradient>
            <radialGradient id="vls-fly-iris" cx="36%" cy="32%" r="68%">
              <stop offset="0%" stop-color="#D1FAE5" />
              <stop offset="22%" stop-color="#34D399" />
              <stop offset="52%" stop-color="#10B981" />
              <stop offset="80%" stop-color="#059669" />
              <stop offset="100%" stop-color="#064E3B" />
            </radialGradient>
            <filter id="vls-fly-shadow" x="-18%" y="-18%" width="136%" height="146%">
              <feDropShadow dx="0" dy="8" stdDeviation="7" flood-color="#065F46" flood-opacity="0.22" />
            </filter>
            <clipPath id="vls-fly-aperture-clip">
              <circle cx="80" cy="68" r="31.5" />
            </clipPath>
          </defs>

          <!-- Emerald optical halo -->
          <circle cx="80" cy="68" r="62" fill="url(#vls-fly-halo)" />

          <!-- Gimbal yoke & dual pivot ears -->
          <g :style="yokeTransformStyle">
            <path
              d="M50 22C50 12.5 59 7 80 7C101 7 110 12.5 110 22L114 31H46L50 22Z"
              fill="url(#vls-fly-crown)"
              stroke="#C6D3EA"
              stroke-width="1.2"
            />
            <rect x="61" y="13" width="38" height="3" rx="1.5" fill="#CBD7EC" />
            <path
              d="M46 25C34 31 27 46 27 68H37C37 50 42 38 50 31L46 25Z"
              fill="url(#vls-fly-arm)"
              stroke="#BCCADF"
              stroke-width="1.1"
            />
            <circle cx="27" cy="68" r="10.2" fill="url(#vls-fly-bezel)" stroke="#B5C4DC" stroke-width="1.1" />
            <circle cx="27" cy="68" r="5.6" fill="#EDF2FA" stroke="#BAC9E2" stroke-width="0.9" />
            <circle cx="27" cy="68" r="3" fill="#10B981" fill-opacity="0.92" />

            <path
              d="M114 25C126 31 133 46 133 68H123C123 50 118 38 110 31L114 25Z"
              fill="url(#vls-fly-arm-r)"
              stroke="#BCCADF"
              stroke-width="1.1"
            />
            <circle cx="133" cy="68" r="10.2" fill="url(#vls-fly-bezel)" stroke="#B5C4DC" stroke-width="1.1" />
            <circle cx="133" cy="68" r="5.6" fill="#EDF2FA" stroke="#BAC9E2" stroke-width="0.9" />
            <circle cx="133" cy="68" r="3" fill="#10B981" fill-opacity="0.92" />
          </g>

          <!-- Articulated emerald PTZ camera head physically panning with the fan beam -->
          <g class="vls-fly-head" :style="headTransformStyle">
            <g filter="url(#vls-fly-shadow)">
              <circle cx="80" cy="68" r="46" fill="url(#vls-fly-ceramic)" stroke="#CAD6EB" stroke-width="1.35" />
            </g>
            <path
              d="M44 43C53 31 65.5 25.5 80 25.5C94.5 25.5 107 31 116 43"
              stroke="#FFFFFF"
              stroke-opacity="0.8"
              stroke-width="2.1"
              stroke-linecap="round"
            />

            <g :style="cavityTransformStyle">
              <circle cx="80" cy="68" r="36.5" fill="url(#vls-fly-bezel)" stroke="#FFFFFF" stroke-opacity="0.78" stroke-width="1.2" />
              <circle cx="80" cy="68" r="34.2" fill="none" stroke="#64748B" stroke-opacity="0.28" stroke-width="1.6" stroke-dasharray="1.5 6.5" />
              <circle cx="80" cy="68" r="31.5" fill="url(#vls-fly-cavity)" />

              <g clip-path="url(#vls-fly-aperture-clip)">
                <g :style="lensTransformStyle">
                  <circle cx="80" cy="68" r="22.5" fill="#064E3B" stroke="#10B981" stroke-width="1.4" />
                  <circle
                    class="vls-fly-reticle"
                    cx="80"
                    cy="68"
                    r="19.6"
                    fill="none"
                    stroke="#6EE7B7"
                    stroke-opacity="0.9"
                    stroke-width="1.2"
                    stroke-dasharray="2.5 5"
                  />
                  <circle cx="80" cy="68" r="17.2" fill="url(#vls-fly-iris)" />
                  <circle cx="80" cy="68" r="12.4" fill="none" stroke="#A7F3D0" stroke-opacity="0.48" stroke-width="0.95" />

                  <g :style="pupilTransformStyle">
                    <circle cx="80" cy="68" r="8.2" fill="#047857" />
                    <path
                      d="M75.1 68.3L78.5 71.7L85.3 64.6"
                      fill="none"
                      stroke="#ECFDF5"
                      stroke-width="2.3"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                    />
                    <ellipse
                      cx="72.5"
                      cy="60"
                      rx="4.8"
                      ry="2.5"
                      transform="rotate(-30 72.5 60)"
                      fill="#FFFFFF"
                      fill-opacity="0.92"
                    />
                  </g>
                </g>
              </g>

              <!-- Locked emerald corner focus brackets -->
              <g opacity="0.95" transform="translate(80 68) scale(0.92) translate(-80 -68)">
                <path d="M47 46V39.5C47 38.1 48.1 37 49.5 37H56" stroke="#10B981" stroke-width="1.7" stroke-linecap="round" />
                <path d="M104 37H110.5C111.9 37 113 38.1 113 39.5V46" stroke="#10B981" stroke-width="1.7" stroke-linecap="round" />
                <path d="M47 90V96.5C47 97.9 48.1 99 49.5 99H56" stroke="#10B981" stroke-width="1.7" stroke-linecap="round" />
                <path d="M104 99H110.5C111.9 99 113 97.9 113 96.5V90" stroke="#10B981" stroke-width="1.7" stroke-linecap="round" />
              </g>

              <!-- Active emerald emitter flare right at the lens aperture when emitting fan beam -->
              <circle
                v-if="showFanBeam"
                cx="80"
                cy="68"
                r="14"
                fill="#A7F3D0"
                :fill-opacity="(0.32 * beamOpacity).toFixed(2)"
              />
            </g>

            <!-- Glowing emerald status LED -->
            <circle cx="108" cy="36" r="5.6" fill="#10B981" fill-opacity="0.28" />
            <circle cx="108" cy="36" r="3.2" fill="#10B981" stroke="#FFFFFF" stroke-width="0.9" />
          </g>
        </svg>
      </div>
    </div>
  </Teleport>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import {
  LOGIN_SCAN_COVER_MS,
  LOGIN_SCAN_EXIT_MS,
  LOGIN_SCAN_LIFT_MS,
  LOGIN_SCAN_REVEAL_MS,
  loginScanTransitionState as scanState
} from '@/utils/loginScanTransition.mjs'

const MIN_ANGLE_DEG = -98
const MAX_ANGLE_DEG = 98
const FAN_HALF_SPREAD_DEG = 26
const CEILING_LENS_Y = 62
const DEFAULT_CAM_W = 136
const DEFAULT_CAM_H = 118

const vw = ref(typeof window !== 'undefined' ? window.innerWidth : 1600)
const vh = ref(typeof window !== 'undefined' ? window.innerHeight : 900)

// Live animated camera coordinates (center of camera SVG box) & pan angle
const camX = ref(800)
const camY = ref(200)
const camScale = ref(1)
const camOpacity = ref(1)

// Sweep angle in degrees: -98 (far upper-left) -> 0 (straight down) -> +98 (far upper-right)
const beamAngleDeg = ref(MIN_ANGLE_DEG)
const beamOpacity = ref(0)
const veilStartDeg = ref(MIN_ANGLE_DEG)
const veilEndDeg = ref(MIN_ANGLE_DEG)
const fanStartDeg = ref(MIN_ANGLE_DEG)
const fanEndDeg = ref(MIN_ANGLE_DEG)
const gazeX = ref(0)
const gazeY = ref(0.2)

let rafId = 0
let phaseStartedAt = 0
let startCamX = 800
let startCamY = 200
let startCamScale = 1

const clamp = (val, min, max) => Math.max(min, Math.min(max, val))
const easeOutCubic = (t) => 1 - Math.pow(1 - clamp(t, 0, 1), 3)
const easeInOutCubic = (t) => {
  const x = clamp(t, 0, 1)
  return x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2
}

const sweepRadius = computed(() => Math.ceil(Math.hypot(vw.value, vh.value) + 220))

// The SVG's lens center is at (80, 68) inside viewBox 160x138 (slight +1.1px offset from box center 80,69)
const lensX = computed(() => camX.value)
const lensY = computed(() => camY.value - 1 * camScale.value)

const toRad = (deg) => (deg * Math.PI) / 180

const pointAtAngle = (deg, r = sweepRadius.value) => {
  const rad = toRad(deg)
  return {
    x: lensX.value + Math.sin(rad) * r,
    y: lensY.value + Math.cos(rad) * r
  }
}

const buildSectorPath = (startDeg, endDeg, r = sweepRadius.value) => {
  const s = clamp(startDeg, MIN_ANGLE_DEG, MAX_ANGLE_DEG)
  const e = clamp(endDeg, MIN_ANGLE_DEG, MAX_ANGLE_DEG)
  const span = e - s
  if (span <= 0.15) return ''
  if (span >= MAX_ANGLE_DEG - MIN_ANGLE_DEG - 0.15) {
    return `M 0 0 H ${vw.value} V ${vh.value} H 0 Z`
  }
  const p1 = pointAtAngle(s, r)
  const p2 = pointAtAngle(e, r)
  const largeArc = span > 180 ? 1 : 0
  // In SVG (+x right, +y down), increasing angle from -98 (upper-left) -> 0 (down) -> +98 (upper-right) is counter-clockwise (sweep-flag = 0)
  return `M ${lensX.value.toFixed(1)} ${lensY.value.toFixed(1)} L ${p1.x.toFixed(1)} ${p1.y.toFixed(1)} A ${r} ${r} 0 ${largeArc} 0 ${p2.x.toFixed(1)} ${p2.y.toFixed(1)} Z`
}

const veilPath = computed(() => {
  if (scanState.phase === 'scanning') {
    return `M 0 0 H ${vw.value} V ${vh.value} H 0 Z`
  }
  if (scanState.phase === 'cover' || scanState.phase === 'reveal') {
    return buildSectorPath(veilStartDeg.value, veilEndDeg.value)
  }
  return ''
})

const showFanBeam = computed(() => (
  (scanState.phase === 'cover' || scanState.phase === 'reveal') && beamOpacity.value > 0.01
))

const fanPath = computed(() => {
  if (!showFanBeam.value) return ''
  return buildSectorPath(fanStartDeg.value, fanEndDeg.value)
})

const innerFanPath = computed(() => {
  if (!showFanBeam.value) return ''
  const midStart = scanState.phase === 'cover'
    ? Math.max(fanStartDeg.value, beamAngleDeg.value - 9)
    : beamAngleDeg.value
  const midEnd = scanState.phase === 'cover'
    ? beamAngleDeg.value
    : Math.min(fanEndDeg.value, beamAngleDeg.value + 9)
  return buildSectorPath(midStart, midEnd)
})

const rayEnd = computed(() => pointAtAngle(beamAngleDeg.value))
const rayEndX = computed(() => rayEnd.value.x)
const rayEndY = computed(() => rayEnd.value.y)

const cameraContainerStyle = computed(() => ({
  transform: `translate3d(${(camX.value - DEFAULT_CAM_W / 2).toFixed(1)}px, ${(camY.value - DEFAULT_CAM_H / 2).toFixed(1)}px, 0) scale(${camScale.value.toFixed(3)})`,
  opacity: camOpacity.value.toFixed(3)
}))

const headX = computed(() => gazeX.value * 4.2)
const headY = computed(() => gazeY.value * 2.8)
const headRot = computed(() => gazeX.value * 11)

const yokeTransformStyle = computed(() => ({
  transform: `translate(${(-headX.value * 0.22).toFixed(2)}px, ${(-headY.value * 0.14).toFixed(2)}px)`
}))

const headTransformStyle = computed(() => ({
  transform: `translate(${headX.value.toFixed(2)}px, ${headY.value.toFixed(2)}px) rotate(${headRot.value.toFixed(2)}deg)`
}))

const cavityTransformStyle = computed(() => ({
  transform: `translate(${(gazeX.value * 6.2).toFixed(2)}px, ${(gazeY.value * 4.4).toFixed(2)}px)`
}))

const lensTransformStyle = computed(() => ({
  transform: `translate(${(gazeX.value * 7.2).toFixed(2)}px, ${(gazeY.value * 5.6).toFixed(2)}px)`
}))

const pupilTransformStyle = computed(() => ({
  transform: `translate(${(gazeX.value * 2.4).toFixed(2)}px, ${(gazeY.value * 1.9).toFixed(2)}px)`
}))

const stopLoop = () => {
  if (rafId && typeof window !== 'undefined') {
    window.cancelAnimationFrame(rafId)
    rafId = 0
  }
}

const syncViewport = () => {
  if (typeof window === 'undefined') return
  vw.value = window.innerWidth || 1600
  vh.value = window.innerHeight || 900
}

const stepFrame = (now) => {
  rafId = 0
  if (!scanState.active) return

  const elapsed = Math.max(0, now - phaseStartedAt)
  const targetX = vw.value / 2
  const targetY = CEILING_LENS_Y

  if (scanState.phase === 'lift') {
    const p = easeOutCubic(elapsed / LOGIN_SCAN_LIFT_MS)
    camX.value = startCamX + (targetX - startCamX) * p
    camY.value = startCamY + (targetY - startCamY) * p
    camScale.value = startCamScale + (0.86 - startCamScale) * p
    camOpacity.value = 1
    // Pan head smoothly toward the left start angle as it arrives at ceiling mount
    gazeX.value = -0.92 * p
    gazeY.value = 0.25 + 0.35 * p
    beamAngleDeg.value = MIN_ANGLE_DEG
    beamOpacity.value = 0
    veilStartDeg.value = MIN_ANGLE_DEG
    veilEndDeg.value = MIN_ANGLE_DEG
  } else if (scanState.phase === 'cover') {
    const p = easeInOutCubic(elapsed / LOGIN_SCAN_COVER_MS)
    camX.value = targetX
    camY.value = targetY
    camScale.value = 0.86
    camOpacity.value = 1

    const alpha = MIN_ANGLE_DEG + (MAX_ANGLE_DEG - MIN_ANGLE_DEG) * p
    beamAngleDeg.value = alpha
    beamOpacity.value = p < 0.08 ? p / 0.08 : 1

    // Scanned optical veil follows pixel-perfectly behind the left->right sweeping ray
    veilStartDeg.value = MIN_ANGLE_DEG
    veilEndDeg.value = alpha

    // Wide volumetric emerald spotlight cone trailing behind the leading laser edge
    fanStartDeg.value = Math.max(MIN_ANGLE_DEG, alpha - FAN_HALF_SPREAD_DEG)
    fanEndDeg.value = alpha

    // Physical PTZ head & sapphire lens pan in exact lockstep with beam angle
    gazeX.value = clamp(Math.sin(toRad(alpha)) * 0.96, -0.96, 0.96)
    gazeY.value = clamp(0.35 + Math.cos(toRad(alpha)) * 0.55, 0.22, 0.9)
  } else if (scanState.phase === 'scanning') {
    camX.value = targetX
    camY.value = targetY
    camScale.value = 0.86
    camOpacity.value = 1
    beamAngleDeg.value = MAX_ANGLE_DEG
    beamOpacity.value = 0
    veilStartDeg.value = MIN_ANGLE_DEG
    veilEndDeg.value = MAX_ANGLE_DEG
    // Gentle attentive pause on the right edge before sweeping back to reveal
    gazeX.value = 0.85 + Math.sin(elapsed / 140) * 0.08
    gazeY.value = 0.45
  } else if (scanState.phase === 'reveal') {
    const p = easeInOutCubic(elapsed / LOGIN_SCAN_REVEAL_MS)
    camX.value = targetX
    camY.value = targetY
    camScale.value = 0.86
    camOpacity.value = 1

    // Sweep back smoothly right (+98) -> left (-98), unveiling Workspace behind the beam!
    const alpha = MAX_ANGLE_DEG - (MAX_ANGLE_DEG - MIN_ANGLE_DEG) * p
    beamAngleDeg.value = alpha
    beamOpacity.value = p > 0.88 ? Math.max(0, (1 - p) / 0.12) : 1

    // Left wedge [-98, alpha] remains veiled; right side [alpha, +98] is freshly revealed Workspace!
    veilStartDeg.value = MIN_ANGLE_DEG
    veilEndDeg.value = alpha

    // Volumetric emerald spotlight trails on the newly revealed side behind the ray
    fanStartDeg.value = alpha
    fanEndDeg.value = Math.min(MAX_ANGLE_DEG, alpha + FAN_HALF_SPREAD_DEG)

    gazeX.value = clamp(Math.sin(toRad(alpha)) * 0.96, -0.96, 0.96)
    gazeY.value = clamp(0.35 + Math.cos(toRad(alpha)) * 0.55, 0.22, 0.9)
  } else if (scanState.phase === 'exit') {
    const p = easeOutCubic(elapsed / LOGIN_SCAN_EXIT_MS)
    camX.value = targetX
    camY.value = targetY - 96 * p
    camScale.value = 0.86 - 0.14 * p
    camOpacity.value = 1 - p
    beamOpacity.value = 0
    veilStartDeg.value = MIN_ANGLE_DEG
    veilEndDeg.value = MIN_ANGLE_DEG
    gazeX.value = -0.92 * (1 - p)
    gazeY.value = 0.3 * (1 - p)
  }

  if (typeof window !== 'undefined' && scanState.active) {
    rafId = window.requestAnimationFrame(stepFrame)
  }
}

watch(
  () => [scanState.active, scanState.phase],
  ([active, phase]) => {
    stopLoop()
    if (!active || phase === 'idle') {
      beamOpacity.value = 0
      veilStartDeg.value = MIN_ANGLE_DEG
      veilEndDeg.value = MIN_ANGLE_DEG
      return
    }
    syncViewport()
    phaseStartedAt = typeof performance !== 'undefined' ? performance.now() : Date.now()

    if (phase === 'lift') {
      const rect = scanState.originRect
      if (rect && rect.width > 0 && rect.height > 0) {
        startCamX = rect.left + rect.width / 2
        startCamY = rect.top + rect.height / 2
        startCamScale = clamp(rect.width / DEFAULT_CAM_W, 0.65, 1.15)
      } else {
        startCamX = vw.value * 0.72
        startCamY = vh.value * 0.28
        startCamScale = 1
      }
      camX.value = startCamX
      camY.value = startCamY
      camScale.value = startCamScale
      camOpacity.value = 1
      gazeX.value = 0
      gazeY.value = 0.18
    }

    stepFrame(phaseStartedAt)
  }
)

onBeforeUnmount(() => {
  stopLoop()
})
</script>

<style scoped>
.vls-cam-scan-stage {
  position: fixed;
  inset: 0;
  z-index: 99999;
  pointer-events: all;
  overflow: hidden;
  user-select: none;
}

.vls-cam-scan-stage.is-phase-reveal,
.vls-cam-scan-stage.is-phase-exit {
  pointer-events: none;
}

.vls-cam-scan-svg {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  display: block;
  pointer-events: none;
}

.vls-flying-camera {
  position: absolute;
  top: 0;
  left: 0;
  width: 136px;
  height: 118px;
  transform-origin: center center;
  will-change: transform, opacity;
  pointer-events: none;
  z-index: 3;
}

.vls-flying-camera-svg {
  display: block;
  width: 100%;
  height: 100%;
  overflow: visible;
}

.vls-fly-head {
  transform-origin: 80px 68px;
}

.vls-fly-reticle {
  transform-origin: 80px 68px;
  animation: vls-fly-reticle-spin 1.4s linear infinite;
}

.vls-lens-sonar {
  transform-box: fill-box;
  transform-origin: center;
  animation: vls-lens-sonar-ping 0.72s cubic-bezier(0.16, 1, 0.3, 1) infinite;
}

.vls-lens-sonar--b {
  animation-delay: 0.24s;
}

/* Minimal emerald corner viewfinder marks */
.vls-scan-hud {
  position: absolute;
  inset: 0;
  pointer-events: none;
  z-index: 2;
  opacity: 0;
  transition: opacity 0.2s ease;
}

.vls-cam-scan-stage.is-phase-cover .vls-scan-hud,
.vls-cam-scan-stage.is-phase-scanning .vls-scan-hud {
  opacity: 1;
}

.vls-cam-scan-stage.is-phase-reveal .vls-scan-hud {
  opacity: 0.85;
}

.vls-cam-scan-stage.is-phase-exit .vls-scan-hud {
  opacity: 0;
}

.vls-hud-corner {
  position: absolute;
  width: 26px;
  height: 26px;
  border-color: rgba(16, 185, 129, 0.72);
  border-style: solid;
  border-width: 0;
  filter: drop-shadow(0 0 6px rgba(16, 185, 129, 0.32));
}

.vls-hud-corner--tl {
  top: 18px;
  left: 18px;
  border-top-width: 2px;
  border-left-width: 2px;
  border-top-left-radius: 5px;
}

.vls-hud-corner--tr {
  top: 18px;
  right: 18px;
  border-top-width: 2px;
  border-right-width: 2px;
  border-top-right-radius: 5px;
}

.vls-hud-corner--bl {
  bottom: 18px;
  left: 18px;
  border-bottom-width: 2px;
  border-left-width: 2px;
  border-bottom-left-radius: 5px;
}

.vls-hud-corner--br {
  bottom: 18px;
  right: 18px;
  border-bottom-width: 2px;
  border-right-width: 2px;
  border-bottom-right-radius: 5px;
}

@keyframes vls-fly-reticle-spin {
  to {
    transform: rotate(360deg);
  }
}

@keyframes vls-lens-sonar-ping {
  0% {
    transform: scale(0.9);
    opacity: 0.72;
  }
  100% {
    transform: scale(2.8);
    opacity: 0;
  }
}
</style>
