import { useEffect } from 'react'

/** The Android app's lime, used until a cover has been read and when one can't be. */
export const BRAND_ACCENT = '#c6f24e'

const cache = new Map<string, string>()

/**
 * The cover's most saturated common colour, lifted to a lightness that reads on black (4.5:1 or
 * better on #000 and #111). Grey covers fall back to the brand accent rather than a muddy grey.
 */
async function readHue(videoId: string): Promise<string> {
  const hit = cache.get(videoId)
  if (hit) return hit
  const img = new Image()
  img.crossOrigin = 'anonymous' // i.ytimg.com sends Access-Control-Allow-Origin: *
  img.src = `https://i.ytimg.com/vi/${videoId}/mqdefault.jpg?c=1`
  await img.decode()
  const canvas = document.createElement('canvas')
  canvas.width = 32
  canvas.height = 18
  const ctx = canvas.getContext('2d', { willReadFrequently: true })
  if (!ctx) return BRAND_ACCENT
  ctx.drawImage(img, 0, 0, 32, 18)
  const { data } = ctx.getImageData(0, 0, 32, 18)

  // 12 hue buckets, weighted by saturation, so a small vivid patch beats a large dull field.
  const buckets = Array.from({ length: 12 }, () => ({ weight: 0 }))
  for (let i = 0; i < data.length; i += 4) {
    const [h, s, l] = toHsl(data[i], data[i + 1], data[i + 2])
    if (s < 0.25 || l < 0.12 || l > 0.92) continue
    const bucket = buckets[Math.floor(h / 30) % 12]
    bucket.weight += s
  }
  let best = -1
  buckets.forEach((b, i) => {
    if (best < 0 || b.weight > buckets[best].weight) best = i
  })
  const chosen = buckets[best]
  let hue = BRAND_ACCENT
  if (chosen && chosen.weight > 6) {
    // Fixed saturation and lightness: every hue at 70% / 66% holds 6:1 or better on black.
    hue = `hsl(${best * 30 + 15} 70% 66%)`
  }
  cache.set(videoId, hue)
  return hue
}

function toHsl(r: number, g: number, b: number): [number, number, number] {
  r /= 255
  g /= 255
  b /= 255
  const max = Math.max(r, g, b)
  const min = Math.min(r, g, b)
  const l = (max + min) / 2
  if (max === min) return [0, 0, l]
  const d = max - min
  const s = l > 0.5 ? d / (2 - max - min) : d / (max + min)
  const h = max === r ? ((g - b) / d + (g < b ? 6 : 0)) * 60 : max === g ? ((b - r) / d + 2) * 60 : ((r - g) / d + 4) * 60
  return [h, s, l]
}

/** Sets --accent on the document from the playing song's cover. */
export function useCoverAccent(videoId: string | undefined) {
  useEffect(() => {
    const root = document.documentElement
    if (!videoId) {
      root.style.setProperty('--accent', BRAND_ACCENT)
      return
    }
    let live = true
    readHue(videoId).then(
      (hue) => live && root.style.setProperty('--accent', hue),
      () => live && root.style.setProperty('--accent', BRAND_ACCENT),
    )
    return () => {
      live = false
    }
  }, [videoId])
}
