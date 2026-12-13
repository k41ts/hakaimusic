import { useState } from 'react'
import type { Track } from '../lib/types.ts'

type Size = 'small' | 'large'

/** True when the track carries YouTube Music album art, which is square already. */
const isAlbumArt = (url: string | null | undefined): url is string => !!url && /googleusercontent\.com|ggpht\.com/.test(url)

/**
 * Square artwork for a track. Album art is used as it is, asked for at the size the slot needs.
 * Other uploads only have a video frame: hq720 (16:9) for large slots, cropped to its centre, and
 * hqdefault (4:3 with black bars top and bottom) for small ones, enlarged past the bars.
 */
export function coverUrl(track: Pick<Track, 'id' | 'thumbnailUrl'>, size: Size = 'small'): string {
  if (isAlbumArt(track.thumbnailUrl)) {
    const px = size === 'small' ? 226 : 720
    return track.thumbnailUrl.replace(/=w\d+-h\d+[^/]*$/, `=w${px}-h${px}-l90-rj`)
  }
  return `https://i.ytimg.com/vi/${track.id}/${size === 'small' ? 'hqdefault' : 'hq720'}.jpg`
}

export function Cover({ track, size = 'small', className = '', lazy = true }: { track: Pick<Track, 'id' | 'thumbnailUrl'>; size?: Size; className?: string; lazy?: boolean }) {
  // An old upload has no 720 frame; the small one always exists.
  const [failedId, setFailedId] = useState<string | null>(null)
  const fallback = failedId === track.id
  const used: Size = fallback ? 'small' : size
  const letterboxed = !isAlbumArt(track.thumbnailUrl) && used === 'small'
  return (
    <span className={`cover${className ? ` ${className}` : ''}`}>
      <img
        className={letterboxed ? 'is-letterboxed' : undefined}
        src={coverUrl(track, used)}
        alt=""
        // Google refuses some album art when the request names another site as its referrer.
        referrerPolicy="no-referrer"
        loading={lazy ? 'lazy' : undefined}
        onError={() => !fallback && size === 'large' && setFailedId(track.id)}
      />
    </span>
  )
}
