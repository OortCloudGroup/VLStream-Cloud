/*
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 */

import { isAudioAlgorithm } from './algorithmTaxonomy.mjs'

export const AUDIO_ALGORITHM_COVERS = [
  ['#073b50','#078d91'], ['#182764','#495ad7'], ['#362676','#9062de'],
  ['#092755','#057ac2'], ['#122771','#2367f3'], ['#064665','#14baca']
].map(([base, glow], variant) => {
  const bars = Array.from({ length: 61 }, (_, index) => {
    const height = 2 + 52 * Math.sin(index * Math.PI / 60) ** 2 * Math.abs(Math.sin(index * .38 + variant) * Math.cos(index * .91 + variant))
    return `M${index * 5} ${100 - height}v${2 * height}`
  }).join(' ')
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 300 200" width="300" height="200">
    <defs><radialGradient id="tone" cx="65%" cy="35%" r="80%"><stop stop-color="${glow}"/><stop offset="1" stop-color="${base}"/></radialGradient></defs>
    <rect width="300" height="200" fill="url(#tone)"/>
    <g fill="none" stroke="#cbffff"><path opacity=".25" d="M0 100Q60 30 150 100T300 100M0 100Q75 180 150 100T300 100"/>
    <path d="${bars}" stroke-width="3" stroke-linecap="round"/></g></svg>`
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`
})

// Default algorithm covers (300x200) for algorithms without an uploaded image:
// one harmonious family of soft gradients with a faint grid and glow, so the
// catalog reads as deliberate instead of flat colour blocks.
const buildCover = (from, to, glow) => {
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="300" height="200" viewBox="0 0 300 200" preserveAspectRatio="xMidYMid slice">
<defs>
<linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="${from}"/><stop offset="1" stop-color="${to}"/></linearGradient>
<radialGradient id="r" cx="0.82" cy="0.18" r="0.7"><stop offset="0" stop-color="${glow}" stop-opacity="0.55"/><stop offset="1" stop-color="${glow}" stop-opacity="0"/></radialGradient>
<pattern id="p" width="20" height="20" patternUnits="userSpaceOnUse"><path d="M20 0H0V20" fill="none" stroke="#fff" stroke-opacity="0.07"/></pattern>
</defs>
<rect width="300" height="200" fill="url(#g)"/><rect width="300" height="200" fill="url(#p)"/><rect width="300" height="200" fill="url(#r)"/>
<circle cx="236" cy="150" r="54" fill="none" stroke="#fff" stroke-opacity="0.14" stroke-width="1.5"/>
<circle cx="236" cy="150" r="30" fill="#fff" fill-opacity="0.08"/>
<path d="M28 160h64M28 172h40" stroke="#fff" stroke-opacity="0.22" stroke-width="4" stroke-linecap="round"/>
</svg>`
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`
}

export const ALGORITHM_COVERS = [
  buildCover('#2F5BFF', '#1A2FA8', '#7FA2FF'),
  buildCover('#4F46E5', '#2A2486', '#A5A1FF'),
  buildCover('#0EA5B7', '#0B5F84', '#7EE6F0'),
  buildCover('#7C4DDB', '#3F2A8C', '#C5A8FF'),
  buildCover('#2563EB', '#0F3B8F', '#93C5FD'),
  buildCover('#3B6E9E', '#1D3352', '#9CC3E6')
]

// Older versions persisted one of their generated 300x200 SVG covers as
// imageUrl; those are shown with the current cover family instead.
const LEGACY_GENERATED_COVER_PREFIX = 'data:image/svg+xml;base64,PHN2ZyB3aWR0aD0iMzAwIiBoZWlnaHQ9IjIwMCIg'

export const isLegacyGeneratedCover = url => String(url || '').startsWith(LEGACY_GENERATED_COVER_PREFIX)

// Stable per-algorithm pick; works on Long ids that exceed Number precision.
export const defaultAlgorithmCover = (id, covers = ALGORITHM_COVERS) => {
  const digits = String(id ?? '')
  let remainder = 0
  if (/^\d+$/.test(digits)) {
    for (const digit of digits) remainder = (remainder * 10 + Number(digit)) % covers.length
  }
  return covers[remainder]
}

const BUILTIN_COVER_PREFIX = 'builtin://algorithm-covers/'
const builtinCovers = import.meta.glob('../assets/algorithm-covers/*/*.webp', {
  eager: true, import: 'default', query: '?url'
})

export const algorithmImageUrl = algorithm => {
  const url = String(algorithm?.imagePreviewUrl || algorithm?.imageUrl || '').trim()
  if (url.startsWith(BUILTIN_COVER_PREFIX)) {
    const path = url.slice(BUILTIN_COVER_PREFIX.length)
    return builtinCovers[`../assets/algorithm-covers/${path}`] || ''
  }
  return url.startsWith('minio://') ? '' : url
}

export const algorithmCoverUrl = algorithm => {
  const url = algorithmImageUrl(algorithm)
  return url && !isLegacyGeneratedCover(url) ? url : defaultAlgorithmCover(algorithm?.id, isAudioAlgorithm(algorithm) ? AUDIO_ALGORITHM_COVERS : ALGORITHM_COVERS)
}
