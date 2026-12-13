export function formatTime(seconds: number): string {
  if (!Number.isFinite(seconds) || seconds < 0) return '0:00'
  const s = Math.floor(seconds)
  const h = Math.floor(s / 3600)
  const m = Math.floor((s % 3600) / 60)
  const sec = String(s % 60).padStart(2, '0')
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${sec}` : `${m}:${sec}`
}

export const formatMs = (ms: number | null) => (ms ? formatTime(ms / 1000) : '')

/**
 * Artwork URL. Search hands back 720 px thumbnails; a 48 px row has no use for them, so small
 * slots ask the CDN for the 320 px rendition by video id instead (about a tenth of the bytes).
 */
export function art(url: string | null | undefined, id?: string, size: 'small' | 'large' = 'large'): string | undefined {
  if (size === 'small' && id && (!url || url.includes('i.ytimg.com/vi/'))) return `https://i.ytimg.com/vi/${id}/mqdefault.jpg`
  if (url) return url
  return id ? `https://i.ytimg.com/vi/${id}/mqdefault.jpg` : undefined
}
