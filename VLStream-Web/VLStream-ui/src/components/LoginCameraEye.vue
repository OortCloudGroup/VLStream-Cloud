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
    :data-poked="pokeCount"
    aria-hidden="true"
  >
    <div
      v-if="showScanCone && !reducedMotion"
      class="camera-scan-cone"
      :class="{
        'is-error-cone': isErrorBeam,
        'is-success-cone': isSuccess
      }"
      :style="coneStyle"
    >
      <span class="camera-scan-edge"></span>
    </div>

    <svg
      class="camera-eye-svg"
      viewBox="0 0 160 138"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      @click="handlePoke"
    >
      <defs>
        <radialGradient id="vls-cam-halo" cx="50%" cy="48%" r="50%">
          <stop offset="0%" stop-color="#4086F5" stop-opacity="0.22" />
          <stop offset="62%" stop-color="#60A5FA" stop-opacity="0.09" />
          <stop offset="100%" stop-color="#4086F5" stop-opacity="0" />
        </radialGradient>
        <radialGradient id="vls-cam-halo-error" cx="50%" cy="48%" r="50%">
          <stop offset="0%" stop-color="#EF4444" stop-opacity="0.32" />
          <stop offset="58%" stop-color="#F87171" stop-opacity="0.14" />
          <stop offset="100%" stop-color="#EF4444" stop-opacity="0" />
        </radialGradient>
        <radialGradient id="vls-cam-halo-success" cx="50%" cy="48%" r="50%">
          <stop offset="0%" stop-color="#10B981" stop-opacity="0.34" />
          <stop offset="58%" stop-color="#34D399" stop-opacity="0.16" />
          <stop offset="100%" stop-color="#10B981" stop-opacity="0" />
        </radialGradient>
        <radialGradient id="vls-cam-ground-shadow" cx="50%" cy="50%" r="50%">
          <stop offset="0%" stop-color="#1E3A8A" stop-opacity="0.24" />
          <stop offset="55%" stop-color="#1E3A8A" stop-opacity="0.08" />
          <stop offset="100%" stop-color="#1E3A8A" stop-opacity="0" />
        </radialGradient>
        <linearGradient id="vls-cam-crown" x1="46" y1="7" x2="114" y2="34" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stop-color="#FFFFFF" />
          <stop offset="54%" stop-color="#EAF0FA" />
          <stop offset="100%" stop-color="#CFD9EC" />
        </linearGradient>
        <linearGradient id="vls-cam-arm" x1="20" y1="22" x2="46" y2="82" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stop-color="#F1F5FC" />
          <stop offset="48%" stop-color="#DCE4F2" />
          <stop offset="100%" stop-color="#B6C4DC" />
        </linearGradient>
        <linearGradient id="vls-cam-arm-r" x1="140" y1="22" x2="114" y2="82" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stop-color="#F1F5FC" />
          <stop offset="48%" stop-color="#DCE4F2" />
          <stop offset="100%" stop-color="#B6C4DC" />
        </linearGradient>
        <radialGradient id="vls-cam-ceramic" cx="36%" cy="28%" r="74%">
          <stop offset="0%" stop-color="#FFFFFF" />
          <stop offset="52%" stop-color="#F2F6FC" />
          <stop offset="82%" stop-color="#DFE7F5" />
          <stop offset="100%" stop-color="#C9D5EB" />
        </radialGradient>
        <linearGradient id="vls-cam-bezel" x1="44" y1="30" x2="116" y2="106" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stop-color="#F5F8FD" />
          <stop offset="45%" stop-color="#CFD9EB" />
          <stop offset="100%" stop-color="#A6B7D4" />
        </linearGradient>
        <radialGradient id="vls-cam-cavity" cx="50%" cy="40%" r="64%">
          <stop offset="0%" stop-color="#1E3C7A" />
          <stop offset="56%" stop-color="#0D1F46" />
          <stop offset="100%" stop-color="#061028" />
        </radialGradient>
        <radialGradient id="vls-cam-iris" cx="36%" cy="32%" r="68%">
          <stop offset="0%" stop-color="#BAE6FD" />
          <stop offset="22%" stop-color="#38BDF8" />
          <stop offset="52%" stop-color="#4086F5" />
          <stop offset="80%" stop-color="#1D4ED8" />
          <stop offset="100%" stop-color="#0A1D4D" />
        </radialGradient>
        <radialGradient id="vls-cam-iris-error" cx="36%" cy="32%" r="68%">
          <stop offset="0%" stop-color="#FECACA" />
          <stop offset="22%" stop-color="#F87171" />
          <stop offset="52%" stop-color="#EF4444" />
          <stop offset="80%" stop-color="#B91C1C" />
          <stop offset="100%" stop-color="#450A0A" />
        </radialGradient>
        <radialGradient id="vls-cam-iris-success" cx="36%" cy="32%" r="68%">
          <stop offset="0%" stop-color="#D1FAE5" />
          <stop offset="22%" stop-color="#34D399" />
          <stop offset="52%" stop-color="#10B981" />
          <stop offset="80%" stop-color="#059669" />
          <stop offset="100%" stop-color="#064E3B" />
        </radialGradient>
        <radialGradient id="vls-cam-coating" cx="72%" cy="74%" r="62%">
          <stop offset="0%" stop-color="#818CF8" stop-opacity="0.42" />
          <stop offset="42%" stop-color="#38BDF8" stop-opacity="0.16" />
          <stop offset="100%" stop-color="#38BDF8" stop-opacity="0" />
        </radialGradient>
        <linearGradient id="vls-cam-shutter" x1="44" y1="33" x2="116" y2="103" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stop-color="#F8FAFF" />
          <stop offset="60%" stop-color="#E6EDF8" />
          <stop offset="100%" stop-color="#CBD7EC" />
        </linearGradient>
        <filter id="vls-cam-shadow" x="-18%" y="-18%" width="136%" height="146%">
          <feDropShadow dx="0" dy="8" stdDeviation="7" flood-color="#183E98" flood-opacity="0.18" />
        </filter>
        <clipPath id="vls-cam-aperture-clip">
          <circle cx="80" cy="68" r="31.5" />
        </clipPath>
      </defs>

      <!-- Floating ground shadow -->
      <ellipse
        class="camera-ground-shadow"
        cx="80"
        cy="128"
        rx="34"
        ry="5.5"
        fill="url(#vls-cam-ground-shadow)"
        :style="shadowTransformStyle"
      />

      <!-- Ambient optical glow (cross-faded per mood) -->
      <circle
        class="camera-halo camera-halo--blue"
        cx="80"
        cy="68"
        r="58"
        fill="url(#vls-cam-halo)"
      />
      <circle
        class="camera-halo camera-halo--error"
        cx="80"
        cy="68"
        r="60"
        fill="url(#vls-cam-halo-error)"
      />
      <circle
        class="camera-halo camera-halo--success"
        cx="80"
        cy="68"
        r="62"
        fill="url(#vls-cam-halo-success)"
      />

      <!-- Expanding verification / alert optical pulse rings -->
      <circle
        v-if="isErrorBeam && !reducedMotion"
        class="camera-ring-pulse camera-ring-pulse--error"
        cx="80"
        cy="68"
        r="48"
        fill="none"
        stroke="#EF4444"
        stroke-width="1.8"
      />
      <g v-if="isSuccess && !reducedMotion" class="camera-success-rings">
        <circle
          class="camera-ring-pulse camera-ring-pulse--success"
          cx="80"
          cy="68"
          r="48"
          fill="none"
          stroke="#10B981"
          stroke-width="2"
        />
        <circle
          class="camera-ring-pulse camera-ring-pulse--success-2"
          cx="80"
          cy="68"
          r="48"
          fill="none"
          stroke="#34D399"
          stroke-width="1.4"
        />
      </g>

      <!-- Precision gimbal yoke & dual side pivot ears (inverse 3D parallax) -->
      <g class="camera-yoke-group" :style="yokeTransformStyle">
        <!-- Top mounting crown -->
        <path
          d="M50 22C50 12.5 59 7 80 7C101 7 110 12.5 110 22L114 31H46L50 22Z"
          fill="url(#vls-cam-crown)"
          stroke="#C6D3EA"
          stroke-width="1.2"
        />
        <rect x="61" y="13" width="38" height="3" rx="1.5" fill="#CBD7EC" />
        <path
          d="M55 20.5C61 17.5 69.5 16.5 80 16.5C90.5 16.5 99 17.5 105 20.5"
          stroke="#FFFFFF"
          stroke-opacity="0.7"
          stroke-width="1.3"
          stroke-linecap="round"
        />

        <!-- Left machined gimbal arm & pivot ear -->
        <path
          d="M46 25C34 31 27 46 27 68H37C37 50 42 38 50 31L46 25Z"
          fill="url(#vls-cam-arm)"
          stroke="#BCCADF"
          stroke-width="1.1"
        />
        <circle cx="27" cy="68" r="10.2" fill="url(#vls-cam-bezel)" stroke="#B5C4DC" stroke-width="1.1" />
        <circle cx="27" cy="68" r="5.6" fill="#EDF2FA" stroke="#BAC9E2" stroke-width="0.9" />
        <circle cx="27" cy="68" r="3" :fill="earAccentColor" fill-opacity="0.88" class="camera-ear-dot" />

        <!-- Right machined gimbal arm & pivot ear -->
        <path
          d="M114 25C126 31 133 46 133 68H123C123 50 118 38 110 31L114 25Z"
          fill="url(#vls-cam-arm-r)"
          stroke="#BCCADF"
          stroke-width="1.1"
        />
        <circle cx="133" cy="68" r="10.2" fill="url(#vls-cam-bezel)" stroke="#B5C4DC" stroke-width="1.1" />
        <circle cx="133" cy="68" r="5.6" fill="#EDF2FA" stroke="#BAC9E2" stroke-width="0.9" />
        <circle cx="133" cy="68" r="3" :fill="earAccentColor" fill-opacity="0.88" class="camera-ear-dot" />
      </g>

      <!-- Articulated PTZ camera head (spring pan, tilt, breath, poke hop) -->
      <g class="camera-head-group" :style="headTransformStyle">
        <g class="camera-head-shake">
          <!-- Outer matte-white spherical dome shell -->
          <g filter="url(#vls-cam-shadow)">
            <circle
              cx="80"
              cy="68"
              r="46"
              fill="url(#vls-cam-ceramic)"
              stroke="#CAD6EB"
              stroke-width="1.35"
            />
          </g>

          <!-- Precision shell seam arcs & satin ceramic top highlight -->
          <path
            d="M44 43C53 31 65.5 25.5 80 25.5C94.5 25.5 107 31 116 43"
            stroke="#FFFFFF"
            stroke-opacity="0.78"
            stroke-width="2.1"
            stroke-linecap="round"
          />
          <path
            d="M41 85C49 99 63.5 107.5 80 107.5C96.5 107.5 111 99 119 85"
            stroke="#C2D0E8"
            stroke-opacity="0.58"
            stroke-width="1.1"
            stroke-linecap="round"
          />

          <!-- Layer 2: inner optical bezel & chamber -->
          <g class="camera-cavity-group" :style="cavityTransformStyle">
            <!-- Brushed aluminum lens bezel -->
            <circle
              cx="80"
              cy="68"
              r="36.5"
              fill="url(#vls-cam-bezel)"
              stroke="#FFFFFF"
              stroke-opacity="0.78"
              stroke-width="1.2"
            />
            <!-- Engraved degree calibration micro-ticks -->
            <circle
              cx="80"
              cy="68"
              r="34.2"
              fill="none"
              stroke="#64748B"
              stroke-opacity="0.28"
              stroke-width="1.6"
              stroke-dasharray="1.5 6.5"
            />
            <!-- Deep optical chamber -->
            <circle cx="80" cy="68" r="31.5" fill="url(#vls-cam-cavity)" />

            <!-- Clipped multi-coated optics & dual mechanical privacy shutters -->
            <g clip-path="url(#vls-cam-aperture-clip)">
              <!-- Layer 3: multi-coated sapphire lens -->
              <g class="camera-lens-group" :style="lensTransformStyle">
                <g class="camera-iris-zoom" :style="irisZoomStyle">
                  <!-- Dark anodized lens barrel -->
                  <circle
                    cx="80"
                    cy="68"
                    r="22.5"
                    :fill="barrelFillColor"
                    :stroke="barrelStrokeColor"
                    stroke-width="1.35"
                    class="camera-color-transition"
                  />
                  <circle
                    cx="80"
                    cy="68"
                    r="20.6"
                    fill="none"
                    :stroke="barrelInnerColor"
                    stroke-opacity="0.55"
                    stroke-width="0.9"
                    class="camera-color-transition"
                  />
                  <!-- Rotating autofocus calibration reticle -->
                  <circle
                    class="camera-reticle-ring camera-color-transition"
                    cx="80"
                    cy="68"
                    r="19.6"
                    fill="none"
                    :stroke="reticleColor"
                    stroke-opacity="0.86"
                    stroke-width="1.15"
                    stroke-dasharray="2.5 5"
                  />
                  <!-- Multi-coated sapphire optical glass (cross-faded per mood) -->
                  <circle class="camera-iris-layer camera-iris-layer--blue" cx="80" cy="68" r="17.2" fill="url(#vls-cam-iris)" />
                  <circle class="camera-iris-layer camera-iris-layer--error" cx="80" cy="68" r="17.2" fill="url(#vls-cam-iris-error)" />
                  <circle class="camera-iris-layer camera-iris-layer--success" cx="80" cy="68" r="17.2" fill="url(#vls-cam-iris-success)" />
                  <circle class="camera-coating-blue" cx="80" cy="68" r="17.2" fill="url(#vls-cam-coating)" />
                  <circle
                    cx="80"
                    cy="68"
                    r="15.8"
                    fill="none"
                    :stroke="reticleColor"
                    stroke-opacity="0.34"
                    stroke-width="1.1"
                    class="camera-color-transition"
                  />
                  <circle
                    cx="80"
                    cy="68"
                    r="12.4"
                    fill="none"
                    :stroke="pupilCrossColor"
                    stroke-opacity="0.38"
                    stroke-width="0.9"
                    class="camera-color-transition"
                  />

                  <!-- Layer 4: deep pupil & AI sensor core -->
                  <g class="camera-pupil-group" :style="pupilTransformStyle">
                    <circle cx="80" cy="68" r="8.2" :fill="pupilCoreFill" class="camera-color-transition" />
                    <template v-if="isSuccess">
                      <path
                        class="camera-success-check"
                        d="M75.1 68.3L78.5 71.7L85.3 64.6"
                        fill="none"
                        stroke="#ECFDF5"
                        stroke-width="2.3"
                        stroke-linecap="round"
                        stroke-linejoin="round"
                      />
                    </template>
                    <template v-else>
                      <circle
                        cx="80"
                        cy="68"
                        r="3.4"
                        fill="none"
                        :stroke="pupilStrokeColor"
                        stroke-width="1.6"
                        class="camera-color-transition"
                      />
                      <path
                        d="M80 62.6V64.1M80 71.9V73.4M74.6 68H76.1M83.9 68H85.4"
                        :stroke="pupilCrossColor"
                        stroke-opacity="0.82"
                        stroke-width="1"
                        stroke-linecap="round"
                        class="camera-color-transition"
                      />
                    </template>
                    <!-- Specular optical glass glints -->
                    <ellipse
                      cx="72.5"
                      cy="60"
                      rx="4.8"
                      ry="2.5"
                      transform="rotate(-30 72.5 60)"
                      fill="#FFFFFF"
                      fill-opacity="0.92"
                    />
                    <path
                      d="M68 68.5C68.2 65.5 69.5 63.2 71.2 61.8"
                      stroke="#FFFFFF"
                      stroke-opacity="0.45"
                      stroke-width="1.1"
                      stroke-linecap="round"
                    />
                    <circle cx="86.2" cy="74" r="1.8" :fill="pupilCrossColor" fill-opacity="0.78" class="camera-color-transition" />
                    <circle cx="89.4" cy="71" r="0.9" :fill="pupilCrossColor" fill-opacity="0.6" class="camera-color-transition" />
                  </g>
                </g>
              </g>

              <!-- Precision dual mechanical privacy shutter blades -->
              <g class="camera-shutter">
                <g class="shutter-blade shutter-blade--top">
                  <rect x="44" y="33" width="72" height="35.6" fill="url(#vls-cam-shutter)" />
                  <line x1="55" y1="53.5" x2="105" y2="53.5" stroke="#CED9EB" stroke-width="1" stroke-linecap="round" />
                  <line x1="51" y1="60.5" x2="109" y2="60.5" stroke="#BAC9E2" stroke-width="1" stroke-linecap="round" />
                  <line x1="44" y1="68" x2="116" y2="68" stroke="#8FA5C8" stroke-width="1.35" />
                </g>
                <g class="shutter-blade shutter-blade--bottom">
                  <rect x="44" y="67.4" width="72" height="35.6" fill="url(#vls-cam-shutter)" />
                  <line x1="51" y1="75.5" x2="109" y2="75.5" stroke="#BAC9E2" stroke-width="1" stroke-linecap="round" />
                  <line x1="55" y1="82.5" x2="105" y2="82.5" stroke="#CED9EB" stroke-width="1" stroke-linecap="round" />
                  <line x1="44" y1="68" x2="116" y2="68" stroke="#8FA5C8" stroke-width="1.35" />
                </g>
              </g>
            </g>

            <!-- Subtle floating AI corner focus brackets -->
            <g class="camera-ai-brackets" :class="{ 'is-visible': showBrackets, 'is-locked': isSuccess }">
              <path d="M47 46V39.5C47 38.1 48.1 37 49.5 37H56" :stroke="bracketColor" stroke-width="1.65" stroke-linecap="round" class="camera-color-transition" />
              <path d="M104 37H110.5C111.9 37 113 38.1 113 39.5V46" :stroke="bracketColor" stroke-width="1.65" stroke-linecap="round" class="camera-color-transition" />
              <path d="M47 90V96.5C47 97.9 48.1 99 49.5 99H56" :stroke="bracketColor" stroke-width="1.65" stroke-linecap="round" class="camera-color-transition" />
              <path d="M104 99H110.5C111.9 99 113 97.9 113 96.5V90" :stroke="bracketColor" stroke-width="1.65" stroke-linecap="round" class="camera-color-transition" />
            </g>

            <!-- Outer glass rim reflection -->
            <path
              d="M54 48C61.2 38.6 70.2 35.5 80 35.5C89.8 35.5 98.8 38.6 106 48"
              stroke="#FFFFFF"
              stroke-opacity="0.52"
              stroke-width="2"
              stroke-linecap="round"
            />
          </g>

          <!-- Recessed optical status LED -->
          <circle cx="108" cy="36" r="5.6" :fill="ledColor" fill-opacity="0.22" />
          <circle class="camera-led" cx="108" cy="36" r="3.2" :fill="ledColor" stroke="#FFFFFF" stroke-width="0.9" />
        </g>
      </g>
    </svg>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'

const emit = defineEmits(['poke'])

const props = defineProps({
  phase: {
    type: String,
    default: 'idle'
  },
  userTextLength: {
    type: Number,
    default: 0
  },
  errorPulse: {
    type: Number,
    default: 0
  },
  errorActive: {
    type: Boolean,
    default: false
  },
  reducedMotion: {
    type: Boolean,
    default: false
  }
})

const PATROL_POSES = [
  { x: -0.78, y: -0.22, tilt: -4.2, hold: 2800 },
  { x: 0.72, y: -0.28, tilt: 3.8, hold: 2600 },
  { x: 0.58, y: 0.54, tilt: 2.2, hold: 2900 },
  { x: -0.62, y: 0.48, tilt: -2.4, hold: 2500 },
  { x: 0, y: 0.08, tilt: 0, hold: 3200 },
  { x: 0.34, y: -0.14, tilt: 5.0, hold: 2700 }
]

const POINTER_IDLE_AFTER_MS = 2200

const stageRef = ref(null)

// Rendered spring coordinates (normalized gaze [-1, 1], head tilt deg, iris zoom, hop lift px)
const gazeX = ref(0)
const gazeY = ref(0)
const headTilt = ref(0)
const irisScale = ref(1)
const pokeLift = ref(0)
const breathY = ref(0)

const coneAngle = ref(0)
const coneHeight = ref(205)

const isBlinking = ref(false)
const isShaking = ref(false)
const isErrorLed = ref(false)
const isErrorBeam = ref(false)
const isShutterAlert = ref(false)
const isPoked = ref(false)
const pokeCount = ref(0)

// 2nd-order spring states
const gazeXSpring = { p: 0, v: 0 }
const gazeYSpring = { p: 0, v: 0 }
const tiltSpring = { p: 0, v: 0 }
const irisSpring = { p: 1, v: 0 }
const liftSpring = { p: 0, v: 0 }

let rafId = 0
let lastFrameAt = 0
let pointerX = 0
let pointerY = 0
let pointerMovedAt = 0
let phaseEnteredAt = typeof performance !== 'undefined' ? performance.now() : 0
let patrolIndex = 0
let patrolSwitchAt = phaseEnteredAt + PATROL_POSES[0].hold

let blinkTimeoutId = 0
let blinkStageTimers = []
let shakeTimer = 0
let errorLedTimer = 0
let errorBeamTimer = 0
let shutterAlertTimer = 0
let pokeTimer = 0

const isScanning = computed(() => props.phase.startsWith('scan-'))
const isSuccess = computed(() => props.phase === 'success')
const isErrorMood = computed(() => !isSuccess.value && (props.phase === 'error' || props.errorActive || isErrorLed.value))
const showScanCone = computed(() => isScanning.value || isErrorBeam.value || isSuccess.value)

const isActiveIris = computed(() => (
  isScanning.value ||
  props.phase === 'loading' ||
  props.phase === 'submitting' ||
  props.phase === 'focus-submit' ||
  isErrorMood.value ||
  isSuccess.value ||
  isPoked.value
))
const showBrackets = computed(() => (
  !props.reducedMotion && (
    isScanning.value ||
    props.phase === 'focus-user' ||
    props.phase === 'focus-submit' ||
    props.phase === 'submitting' ||
    isErrorMood.value ||
    isSuccess.value ||
    isPoked.value
  )
))

const stageClasses = computed(() => ({
  'is-scanning': isScanning.value,
  'is-submitting': props.phase === 'submitting',
  'is-active-iris': isActiveIris.value,
  'is-shutter-closed': props.phase === 'focus-password',
  'is-shutter-peek': props.phase === 'peek-password',
  'is-shutter-alert': isShutterAlert.value && !props.reducedMotion && props.phase !== 'focus-password' && props.phase !== 'peek-password' && !isSuccess.value,
  'is-shutter-blink': isBlinking.value && !props.reducedMotion && props.phase !== 'focus-password' && props.phase !== 'peek-password' && !isShutterAlert.value && !isSuccess.value,
  'is-shake': isShaking.value && !props.reducedMotion,
  'is-poked': isPoked.value && !props.reducedMotion,
  'is-error': isErrorMood.value,
  'is-success': isSuccess.value,
  'is-reduced': props.reducedMotion
}))

const ledColor = computed(() => {
  if (isSuccess.value) return '#10B981'
  if (isErrorMood.value) return '#EF4444'
  if (props.phase === 'focus-password') return '#F59E0B'
  if (
    isScanning.value ||
    props.phase === 'loading' ||
    props.phase === 'submitting' ||
    props.phase === 'peek-password' ||
    props.phase === 'focus-submit' ||
    isPoked.value
  ) {
    return '#38BDF8'
  }
  return '#4086F5'
})

const earAccentColor = computed(() => {
  if (isSuccess.value) return '#10B981'
  if (isErrorMood.value) return '#EF4444'
  if (props.phase === 'focus-password') return '#F59E0B'
  return '#4086F5'
})

const barrelFillColor = computed(() => {
  if (isSuccess.value) return '#064E3B'
  if (isErrorMood.value) return '#450A0A'
  return '#0D1F4A'
})

const pupilCoreFill = computed(() => {
  if (isSuccess.value) return '#047857'
  if (isErrorMood.value) return '#3B0808'
  return '#050E24'
})

const barrelStrokeColor = computed(() => {
  if (isSuccess.value) return '#10B981'
  if (isErrorMood.value) return '#DC2626'
  return '#2E54AA'
})

const barrelInnerColor = computed(() => {
  if (isSuccess.value) return '#10B981'
  if (isErrorMood.value) return '#EF4444'
  return '#1D4ED8'
})

const reticleColor = computed(() => {
  if (isSuccess.value) return '#6EE7B7'
  if (isErrorMood.value) return '#FCA5A5'
  return '#7DD3FC'
})

const pupilStrokeColor = computed(() => {
  if (isSuccess.value) return '#34D399'
  if (isErrorMood.value) return '#F87171'
  return '#60A5FA'
})

const pupilCrossColor = computed(() => {
  if (isSuccess.value) return '#A7F3D0'
  if (isErrorMood.value) return '#FCA5A5'
  return '#7DD3FC'
})

const bracketColor = computed(() => {
  if (isSuccess.value) return '#10B981'
  if (isErrorMood.value) return '#EF4444'
  return '#38BDF8'
})

// 3-layer 3D head-turn parallax transforms
const headX = computed(() => gazeX.value * 4.2)
const headY = computed(() => gazeY.value * 2.8)
const headRot = computed(() => gazeX.value * 4.2 + headTilt.value)

const yokeTransformStyle = computed(() => ({
  transform: `translate(${(-headX.value * 0.24).toFixed(2)}px, ${(breathY.value * 0.35 - headY.value * 0.14).toFixed(2)}px)`
}))

const headTransformStyle = computed(() => {
  const scale = isPoked.value ? 1.03 : 1
  return {
    transform: `translate(${headX.value.toFixed(2)}px, ${(headY.value + breathY.value - pokeLift.value).toFixed(2)}px) rotate(${headRot.value.toFixed(2)}deg) scale(${scale})`
  }
})

const cavityTransformStyle = computed(() => ({
  transform: `translate(${(gazeX.value * 5.8).toFixed(2)}px, ${(gazeY.value * 4.4).toFixed(2)}px)`
}))

const lensTransformStyle = computed(() => ({
  transform: `translate(${(gazeX.value * 6.8).toFixed(2)}px, ${(gazeY.value * 5.8).toFixed(2)}px)`
}))

const pupilTransformStyle = computed(() => ({
  transform: `translate(${(gazeX.value * 2.3).toFixed(2)}px, ${(gazeY.value * 1.9).toFixed(2)}px)`
}))

const irisZoomStyle = computed(() => ({
  transform: `scale(${irisScale.value.toFixed(3)})`
}))

const shadowTransformStyle = computed(() => {
  const scale = clamp(1 - (breathY.value * -0.02 + pokeLift.value * 0.015), 0.72, 1.08)
  return {
    transform: `translateX(${(headX.value * 0.7).toFixed(2)}px) scale(${scale.toFixed(3)})`
  }
})

const coneStyle = computed(() => ({
  '--cone-angle': `${coneAngle.value.toFixed(2)}deg`,
  '--cone-height': `${coneHeight.value.toFixed(0)}px`
}))

const clamp = (value, min, max) => Math.max(min, Math.min(max, value))

const stepSpring = (state, target, stiffness, damping, dt) => {
  const accel = (target - state.p) * stiffness - state.v * damping
  state.v += accel * dt
  state.p += state.v * dt
  return state.p
}

const computeTarget = (now) => {
  const elapsed = Math.max(0, now - phaseEnteredAt)
  if (isErrorBeam.value && props.phase !== 'success') {
    return {
      gx: Math.sin(now / 70) * 0.16,
      gy: 0.78,
      tilt: -3.2,
      iris: 1.05,
      angle: Math.sin(now / 85) * 6,
      height: 295
    }
  }
  switch (props.phase) {
    case 'success':
      return {
        gx: 0,
        gy: 0.18,
        tilt: 0,
        iris: 1.12,
        angle: 0,
        height: 360
      }
    case 'loading':
      return {
        gx: Math.sin(now / 420) * 0.85,
        gy: 0,
        tilt: Math.sin(now / 420) * 3.5,
        iris: 1.04,
        angle: 0,
        height: 205
      }
    case 'scan-1': {
      const p = clamp(elapsed / 360, 0, 1)
      return {
        gx: -0.9 + p * 1.8,
        gy: 0.65,
        tilt: -3 + p * 6,
        iris: 1.07,
        angle: 17 - p * 34,
        height: 205
      }
    }
    case 'scan-2': {
      const p = clamp(elapsed / 360, 0, 1)
      return {
        gx: 0.9 - p * 1.8,
        gy: 0.82,
        tilt: 2.8 - p * 5.6,
        iris: 1.07,
        angle: -14 + p * 28,
        height: 300
      }
    }
    case 'scan-3':
      return {
        gx: 0,
        gy: 0.92,
        tilt: 0,
        iris: 1.08,
        angle: 0,
        height: 378
      }
    case 'focus-user': {
      const gx = clamp(-0.78 + props.userTextLength * 0.085, -0.78, 0.78)
      return {
        gx,
        gy: 0.72,
        tilt: gx * 2.2,
        iris: 1.07,
        angle: 0,
        height: 205
      }
    }
    case 'focus-password':
      return {
        gx: -0.25,
        gy: -0.35,
        tilt: -7.5,
        iris: 0.96,
        angle: 0,
        height: 205
      }
    case 'peek-password':
      return {
        gx: 0.14,
        gy: 0.78,
        tilt: 4.5,
        iris: 1.05,
        angle: 0,
        height: 205
      }
    case 'focus-submit':
      return {
        gx: 0,
        gy: 0.9,
        tilt: 0,
        iris: 1.08,
        angle: 0,
        height: 205
      }
    case 'submitting':
      return {
        gx: Math.sin(now / 360) * 0.18,
        gy: 0.42,
        tilt: 0,
        iris: 1.06,
        angle: 0,
        height: 205
      }
    case 'error':
      return {
        gx: 0,
        gy: 0.2,
        tilt: -3.0,
        iris: 0.98,
        angle: 0,
        height: 205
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
        if (dist > 2) {
          const mag = clamp(dist / 260, 0, 1)
          return {
            gx: (dx / dist) * mag,
            gy: (dy / dist) * mag,
            tilt: (dx / dist) * mag * 3.0,
            iris: 1 + mag * 0.04,
            angle: 0,
            height: 205
          }
        }
      }
      if (now >= patrolSwitchAt) {
        patrolIndex = (patrolIndex + 1) % PATROL_POSES.length
        patrolSwitchAt = now + PATROL_POSES[patrolIndex].hold
      }
      const pose = PATROL_POSES[patrolIndex]
      return {
        gx: pose.x,
        gy: pose.y,
        tilt: pose.tilt,
        iris: 1.0,
        angle: 0,
        height: 205
      }
    }
  }
}

const stopAnimationLoop = () => {
  if (rafId) {
    window.cancelAnimationFrame(rafId)
    rafId = 0
  }
  lastFrameAt = 0
}

const stepMotion = (now) => {
  rafId = 0
  if (props.reducedMotion || document.hidden) return

  const dt = lastFrameAt ? clamp((now - lastFrameAt) / 1000, 0.001, 0.032) : 0.016
  lastFrameAt = now

  const target = computeTarget(now)
  const trackingFast = isScanning.value || props.phase === 'focus-submit'
  const stiffness = trackingFast ? 210 : 128
  const damping = trackingFast ? 20 : 14

  gazeX.value = stepSpring(gazeXSpring, target.gx, stiffness, damping, dt)
  gazeY.value = stepSpring(gazeYSpring, target.gy, stiffness, damping, dt)
  headTilt.value = stepSpring(tiltSpring, target.tilt, 115, 13, dt)
  irisScale.value = stepSpring(irisSpring, target.iris, 160, 14, dt)
  pokeLift.value = stepSpring(liftSpring, 0, 210, 13, dt)

  breathY.value = Math.sin(now / 1150) * 2.4

  coneAngle.value += (target.angle - coneAngle.value) * 0.24
  coneHeight.value += (target.height - coneHeight.value) * 0.2

  rafId = window.requestAnimationFrame(stepMotion)
}

const ensureAnimationLoop = () => {
  if (typeof window === 'undefined' || props.reducedMotion || document.hidden) {
    stopAnimationLoop()
    return
  }
  if (!rafId) {
    lastFrameAt = 0
    rafId = window.requestAnimationFrame(stepMotion)
  }
}

const clearBlinkTimers = () => {
  if (blinkTimeoutId) {
    window.clearTimeout(blinkTimeoutId)
    blinkTimeoutId = 0
  }
  blinkStageTimers.forEach((id) => window.clearTimeout(id))
  blinkStageTimers = []
}

const triggerBlink = (forceDouble = false) => {
  if (props.reducedMotion || document.hidden) return
  if (props.phase === 'focus-password' || props.phase === 'peek-password') return

  blinkStageTimers.forEach((id) => window.clearTimeout(id))
  blinkStageTimers = []
  isBlinking.value = true

  const doDouble = forceDouble || Math.random() < 0.35
  blinkStageTimers.push(window.setTimeout(() => {
    isBlinking.value = false
    if (doDouble && !props.reducedMotion) {
      blinkStageTimers.push(window.setTimeout(() => {
        if (props.phase === 'focus-password' || props.phase === 'peek-password') return
        isBlinking.value = true
        blinkStageTimers.push(window.setTimeout(() => {
          isBlinking.value = false
        }, 125))
      }, 110))
    }
  }, 130))
}

const scheduleNextBlink = () => {
  if (blinkTimeoutId) {
    window.clearTimeout(blinkTimeoutId)
    blinkTimeoutId = 0
  }
  if (props.reducedMotion) return
  const delay = 3800 + Math.random() * 2400
  blinkTimeoutId = window.setTimeout(() => {
    blinkTimeoutId = 0
    if (props.phase === 'idle' || props.phase === 'focus-user') {
      triggerBlink(false)
    }
    scheduleNextBlink()
  }, delay)
}

const handlePoke = () => {
  if (props.reducedMotion || isSuccess.value) return
  pokeCount.value += 1
  isPoked.value = true
  liftSpring.v = 115
  irisSpring.v = 2.0
  tiltSpring.v += (pokeCount.value % 2 === 0 ? 1 : -1) * 95
  triggerBlink(true)
  emit('poke', pokeCount.value)
  if (pokeTimer) window.clearTimeout(pokeTimer)
  pokeTimer = window.setTimeout(() => {
    isPoked.value = false
    pokeTimer = 0
  }, 520)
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
    patrolSwitchAt = phaseEnteredAt + PATROL_POSES[patrolIndex].hold
    ensureAnimationLoop()
  }
}

watch(
  () => props.phase,
  (nextPhase) => {
    phaseEnteredAt = typeof performance !== 'undefined' ? performance.now() : 0
    if (isScanning.value && !props.reducedMotion) {
      const target = computeTarget(phaseEnteredAt)
      coneHeight.value = target.height
    }
    if (nextPhase === 'success') {
      isBlinking.value = false
      isShaking.value = false
      isErrorLed.value = false
      isErrorBeam.value = false
      isShutterAlert.value = false
      if (!props.reducedMotion) {
        // Crisp confirmation nod & buoyant emerald focus zoom
        liftSpring.v = -92
        irisSpring.v = 2.4
        coneAngle.value = 0
        coneHeight.value = 340
      }
      return
    }
    if (nextPhase === 'focus-password' || nextPhase === 'peek-password') {
      isBlinking.value = false
    }
    if (nextPhase === 'idle') {
      patrolSwitchAt = phaseEnteredAt + PATROL_POSES[patrolIndex].hold
    }
  }
)

watch(
  () => props.userTextLength,
  () => {
    if (props.reducedMotion || props.phase !== 'focus-user') return
    gazeYSpring.v += 2.2
    irisSpring.v += 1.4
  }
)

watch(
  () => props.errorPulse,
  (val) => {
    if (!val) return
    isErrorLed.value = true
    if (errorLedTimer) window.clearTimeout(errorLedTimer)
    errorLedTimer = window.setTimeout(() => {
      isErrorLed.value = false
      errorLedTimer = 0
    }, 1450)
    if (props.reducedMotion) return

    isShaking.value = false
    isErrorBeam.value = true
    isShutterAlert.value = true
    coneAngle.value = 0
    coneHeight.value = 295
    irisSpring.v = 1.8
    window.requestAnimationFrame(() => {
      isShaking.value = true
    })
    if (shakeTimer) window.clearTimeout(shakeTimer)
    shakeTimer = window.setTimeout(() => {
      isShaking.value = false
      shakeTimer = 0
    }, 520)
    if (shutterAlertTimer) window.clearTimeout(shutterAlertTimer)
    shutterAlertTimer = window.setTimeout(() => {
      isShutterAlert.value = false
      shutterAlertTimer = 0
    }, 460)
    if (errorBeamTimer) window.clearTimeout(errorBeamTimer)
    errorBeamTimer = window.setTimeout(() => {
      isErrorBeam.value = false
      errorBeamTimer = 0
    }, 920)
  }
)

watch(
  () => props.reducedMotion,
  (reduced) => {
    if (reduced) {
      stopAnimationLoop()
      clearBlinkTimers()
      gazeXSpring.p = gazeXSpring.v = 0
      gazeYSpring.p = gazeYSpring.v = 0
      tiltSpring.p = tiltSpring.v = 0
      irisSpring.p = 1
      irisSpring.v = 0
      liftSpring.p = liftSpring.v = 0
      gazeX.value = 0
      gazeY.value = 0
      headTilt.value = 0
      irisScale.value = 1
      pokeLift.value = 0
      breathY.value = 0
      coneAngle.value = 0
      isBlinking.value = false
      isShaking.value = false
      isShutterAlert.value = false
      isErrorBeam.value = false
      isPoked.value = false
      isErrorLed.value = false
    } else {
      phaseEnteredAt = performance.now()
      ensureAnimationLoop()
      scheduleNextBlink()
    }
  }
)

onMounted(() => {
  window.addEventListener('pointermove', handlePointerMove, { passive: true })
  document.addEventListener('visibilitychange', handleVisibilityChange)
  ensureAnimationLoop()
  scheduleNextBlink()
})

onBeforeUnmount(() => {
  stopAnimationLoop()
  clearBlinkTimers()
  if (shakeTimer) window.clearTimeout(shakeTimer)
  if (errorLedTimer) window.clearTimeout(errorLedTimer)
  if (errorBeamTimer) window.clearTimeout(errorBeamTimer)
  if (shutterAlertTimer) window.clearTimeout(shutterAlertTimer)
  if (pokeTimer) window.clearTimeout(pokeTimer)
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
  width: 156px;
  height: 118px;
  margin: 0 auto 6px;
  z-index: 4;
  pointer-events: none;
  user-select: none;
}

.camera-eye-svg {
  position: relative;
  z-index: 2;
  display: block;
  width: 136px;
  height: 118px;
  overflow: visible;
  pointer-events: auto;
  cursor: pointer;
}

.camera-scan-cone {
  position: absolute;
  top: 58px;
  left: 50%;
  width: 280px;
  height: var(--cone-height, 205px);
  margin-left: -140px;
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
  opacity: 0.78;
}

.camera-scan-cone.is-error-cone {
  background: linear-gradient(
    180deg,
    rgba(239, 68, 68, 0.34) 0%,
    rgba(248, 113, 113, 0.16) 52%,
    rgba(248, 113, 113, 0.02) 86%,
    transparent 100%
  );
  animation: camera-error-cone-flash 0.9s ease-out both;
}

.camera-scan-cone.is-error-cone .camera-scan-edge {
  background: linear-gradient(90deg, transparent 0%, #F87171 22%, #FCA5A5 50%, #F87171 78%, transparent 100%);
  box-shadow: 0 0 12px rgba(239, 68, 68, 0.65);
}

.camera-scan-cone.is-success-cone {
  background: linear-gradient(
    180deg,
    rgba(16, 185, 129, 0.36) 0%,
    rgba(52, 211, 153, 0.18) 54%,
    rgba(110, 231, 183, 0.04) 88%,
    transparent 100%
  );
  animation: camera-success-cone-bloom 0.36s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.camera-scan-cone.is-success-cone .camera-scan-edge {
  background: linear-gradient(90deg, transparent 0%, #34D399 20%, #D1FAE5 50%, #34D399 80%, transparent 100%);
  box-shadow: 0 0 14px rgba(16, 185, 129, 0.8);
}

.camera-ear-dot,
.camera-color-transition {
  transition: fill 0.08s ease, stroke 0.08s ease;
}

.camera-ground-shadow,
.camera-yoke-group,
.camera-head-group,
.camera-cavity-group,
.camera-lens-group,
.camera-pupil-group {
  will-change: transform;
}

.camera-ground-shadow {
  transform-origin: 80px 128px;
}

.camera-head-group {
  transform-origin: 80px 68px;
}

.camera-head-shake {
  transform-origin: 80px 68px;
}

.camera-eye-stage.is-shake .camera-head-shake {
  animation: camera-head-shake 0.5s cubic-bezier(0.36, 0.07, 0.19, 0.97) both;
}

.camera-iris-zoom {
  transform-origin: 80px 68px;
}

.camera-halo {
  transition: opacity 0.12s ease;
}

.camera-halo--blue {
  opacity: 0.65;
}

.camera-halo--error,
.camera-halo--success {
  opacity: 0;
}

.camera-eye-stage.is-error .camera-halo--blue,
.camera-eye-stage.is-success .camera-halo--blue {
  opacity: 0;
}

.camera-eye-stage.is-error .camera-halo--error {
  opacity: 0.92;
  animation: camera-halo-pulse 0.9s ease-in-out infinite;
}

.camera-eye-stage.is-success .camera-halo--success {
  opacity: 1;
  animation: camera-halo-pulse 1.1s ease-in-out infinite;
}

.camera-eye-stage.is-active-iris:not(.is-error):not(.is-success) .camera-halo--blue {
  animation: camera-halo-pulse 1.4s ease-in-out infinite;
}

.camera-iris-layer,
.camera-coating-blue {
  transition: opacity 0.08s ease;
}

.camera-iris-layer--blue,
.camera-coating-blue {
  opacity: 1;
}

.camera-iris-layer--error,
.camera-iris-layer--success {
  opacity: 0;
}

.camera-eye-stage.is-error .camera-iris-layer--blue,
.camera-eye-stage.is-error .camera-coating-blue,
.camera-eye-stage.is-success .camera-iris-layer--blue,
.camera-eye-stage.is-success .camera-coating-blue {
  opacity: 0;
}

.camera-eye-stage.is-error .camera-iris-layer--error {
  opacity: 1;
}

.camera-eye-stage.is-success .camera-iris-layer--success {
  opacity: 1;
}

.camera-ring-pulse {
  transform-origin: 80px 68px;
  pointer-events: none;
}

.camera-ring-pulse--error {
  animation: camera-ring-expand 0.56s cubic-bezier(0.16, 1, 0.3, 1) forwards;
}

.camera-ring-pulse--success {
  animation: camera-ring-expand 0.52s cubic-bezier(0.16, 1, 0.3, 1) forwards;
}

.camera-ring-pulse--success-2 {
  animation: camera-ring-expand 0.58s cubic-bezier(0.16, 1, 0.3, 1) 0.08s forwards;
  opacity: 0;
}

.camera-success-check {
  transform-origin: 80px 68px;
  animation: camera-check-pop 0.2s cubic-bezier(0.22, 1.25, 0.36, 1) forwards;
}

.camera-reticle-ring {
  transform-origin: 80px 68px;
}

.camera-eye-stage.is-active-iris .camera-reticle-ring {
  animation: camera-reticle-spin 2.4s linear infinite;
}

.camera-eye-stage.is-submitting .camera-reticle-ring {
  animation-duration: 1.05s;
}

.camera-eye-stage.is-success .camera-reticle-ring {
  animation: none;
}

.camera-eye-stage.is-poked .camera-reticle-ring {
  animation-duration: 0.9s;
}

.camera-ai-brackets {
  transform-origin: 80px 68px;
  opacity: 0;
  transform: scale(1.04);
  transition: opacity 0.22s ease, transform 0.24s cubic-bezier(0.22, 1, 0.36, 1);
}

.camera-ai-brackets.is-visible {
  opacity: 0.82;
  transform: scale(1);
}

.camera-ai-brackets.is-locked {
  opacity: 1;
  transform: scale(0.92);
}

.shutter-blade {
  transition: transform 0.26s cubic-bezier(0.22, 1.18, 0.36, 1);
  will-change: transform;
}

.camera-eye-stage.is-success .shutter-blade {
  transition: transform 0.13s cubic-bezier(0.22, 1, 0.36, 1);
}

.shutter-blade--top {
  transform: translateY(-37px);
}

.shutter-blade--bottom {
  transform: translateY(37px);
}

.camera-eye-stage.is-shutter-blink .shutter-blade {
  transition: transform 0.08s ease-in-out;
}

.camera-eye-stage.is-shutter-blink .shutter-blade--top {
  transform: translateY(-2px);
}

.camera-eye-stage.is-shutter-blink .shutter-blade--bottom {
  transform: translateY(2px);
}

.camera-eye-stage.is-shutter-alert .shutter-blade {
  transition: transform 0.14s cubic-bezier(0.22, 1, 0.36, 1);
}

.camera-eye-stage.is-shutter-alert .shutter-blade--top {
  transform: translateY(-22px);
}

.camera-eye-stage.is-shutter-alert .shutter-blade--bottom {
  transform: translateY(22px);
}

.camera-eye-stage.is-shutter-closed .shutter-blade--top,
.camera-eye-stage.is-shutter-closed .shutter-blade--bottom {
  transform: translateY(0);
}

.camera-eye-stage.is-shutter-peek .shutter-blade--top {
  transform: translateY(-15px);
}

.camera-eye-stage.is-shutter-peek .shutter-blade--bottom {
  transform: translateY(17px);
}

.camera-led {
  transition: fill 0.2s ease, opacity 0.2s ease;
}

.camera-eye-stage.is-scanning .camera-led,
.camera-eye-stage.is-shake .camera-led {
  animation: camera-led-blink 0.5s ease-in-out infinite;
}

@keyframes camera-head-shake {
  0%, 100% {
    transform: rotate(0deg);
  }
  16% {
    transform: rotate(-8.5deg);
  }
  34% {
    transform: rotate(8.5deg);
  }
  52% {
    transform: rotate(-5.5deg);
  }
  70% {
    transform: rotate(4deg);
  }
  86% {
    transform: rotate(-1.8deg);
  }
}

@keyframes camera-ring-expand {
  0% {
    transform: scale(0.86);
    opacity: 0.85;
  }
  100% {
    transform: scale(1.42);
    opacity: 0;
  }
}

@keyframes camera-check-pop {
  0% {
    opacity: 0.7;
    transform: scale(0.68);
  }
  100% {
    opacity: 1;
    transform: scale(1);
  }
}

@keyframes camera-error-cone-flash {
  0% {
    opacity: 0;
    transform: rotate(var(--cone-angle, 0deg)) scaleY(0.35);
  }
  22% {
    opacity: 1;
    transform: rotate(var(--cone-angle, 0deg)) scaleY(1);
  }
  75% {
    opacity: 0.78;
    transform: rotate(var(--cone-angle, 0deg)) scaleY(1);
  }
  100% {
    opacity: 0;
    transform: rotate(var(--cone-angle, 0deg)) scaleY(1.04);
  }
}

@keyframes camera-success-cone-bloom {
  0% {
    opacity: 0;
    transform: rotate(0deg) scaleY(0.28);
  }
  65% {
    opacity: 0.92;
    transform: rotate(0deg) scaleY(1.02);
  }
  100% {
    opacity: 0.84;
    transform: rotate(0deg) scaleY(1);
  }
}

@keyframes camera-halo-pulse {
  0%, 100% {
    opacity: 0.6;
  }
  50% {
    opacity: 1;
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
    opacity: 0.35;
  }
}

@media (max-height: 780px) and (min-width: 901px) {
  .camera-eye-stage {
    width: 140px;
    height: 102px;
    margin-bottom: 4px;
  }

  .camera-eye-svg {
    width: 118px;
    height: 102px;
  }

  .camera-scan-cone {
    top: 50px;
  }
}

@media (max-width: 900px) {
  .camera-eye-stage {
    width: 116px;
    height: 82px;
    margin-bottom: 4px;
  }

  .camera-eye-svg {
    width: 94px;
    height: 80px;
  }

  .camera-scan-cone {
    top: 40px;
    width: 220px;
    margin-left: -110px;
  }
}

.camera-eye-stage.is-reduced .camera-success-check {
  animation: none !important;
  stroke-dashoffset: 0;
}

@media (prefers-reduced-motion: reduce) {
  .camera-eye-stage .camera-halo,
  .camera-eye-stage .camera-reticle-ring,
  .camera-eye-stage .camera-led,
  .camera-eye-stage .camera-head-shake,
  .camera-eye-stage .camera-ring-pulse,
  .camera-eye-stage .camera-success-check {
    animation: none !important;
  }

  .camera-eye-stage .camera-success-check {
    stroke-dashoffset: 0;
  }

  .camera-eye-svg {
    cursor: default;
  }

  .shutter-blade {
    transition: none;
  }
}
</style>
