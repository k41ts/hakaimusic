/**
 * A small web port of the Android TrackIdentity idea: separate the song from the upload, so
 * `Tabun`, `Tabun (Official Audio)` and `Tabun (Lyrics)` are one song, and so an uploader channel is
 * never mistaken for the artist when the title names someone else.
 */
import type { Track } from './types.ts'

const DECORATION =
  /[([【]\s*(official\s*(music\s*)?(video|audio|mv|lyric\s*video|visualizer)|v[ií]deo\s*oficial|clipe\s*oficial|music\s*video|lyrics?(\s*video)?|audio|mv|m\/v|hd|4k|hq|visualizer|color\s*coded[^)\]】]*|eng?\s*sub[^)\]】]*|full\s*version)\s*[)\]】]/gi
const VARIANT = /\b(live|acoustic|remix|sped\s*up|slowed|nightcore|instrumental|cover|karaoke|8d)\b/i
const TOPIC_SUFFIX = / - Topic$/

function fold(value: string): string {
  return value
    .normalize('NFKC')
    .toLowerCase()
    .replace(/[\s　]+/g, ' ')
    .replace(/[^\p{L}\p{N} ]/gu, '')
    .trim()
}

export interface Identity {
  /** Lowercase artist key when the title or a Topic channel names one; null when unknown. */
  artistKey: string | null
  displayArtist: string | null
  cleanTitle: string
  /** `artist::title[::variant]`, or `?::title` when the artist is unknown. */
  songKey: string
}

export function identify(track: Pick<Track, 'title' | 'artist'>): Identity {
  let title = track.title
    .replace(DECORATION, ' ')
    // `Song | Official Audio`, `Song // Lyrics` — decoration after a bar rather than in brackets.
    .replace(/\s*(?:[|｜]|\/\/)\s*(official|lyrics?|audio|mv|music video|visualizer)\b.*$/i, '')
    .replace(/\s{2,}/g, ' ')
    .trim()
  let artist: string | null = null

  // `YOASOBI「アイドル」` — Japanese uploads put the song in corner brackets after the artist.
  const bracket = /^(.+?)\s*[「『](.+?)[」』]/.exec(title)
  // `Artist - Title`, `Artist – Title`, `Artist | Title`
  const dash = /^(.+?)\s+[-–—|]\s+(.+)$/.exec(title)
  // `YOASOBI "Racing into the Night" Official Music Video`
  const quoted = /^([^"“]+?)\s+["“](.+?)["”]/.exec(title)
  if (quoted && !dash) {
    artist = quoted[1].trim()
    title = quoted[2].trim()
  } else if (bracket) {
    artist = bracket[1].trim()
    title = bracket[2].trim()
  } else if (dash) {
    artist = dash[1].trim()
    title = dash[2].trim()
    // `Title - Artist` is common too. When the uploader is the right-hand credit and not the left,
    // the order is reversed.
    const uploader = track.artist ? fold(track.artist.replace(TOPIC_SUFFIX, '')) : ''
    const firstCredit = (side: string) => fold(side.split(/\s*[,&]\s*|\s+(?:x|×|feat\.?|ft\.?)\s+/i)[0])
    if (uploader && firstCredit(title) === uploader && firstCredit(artist) !== uploader) {
      ;[artist, title] = [title, artist]
    }
  } else if (track.artist && TOPIC_SUFFIX.test(track.artist)) {
    // Auto-generated "Artist - Topic" channels are the one uploader that is reliably the artist.
    artist = track.artist.replace(TOPIC_SUFFIX, '').trim()
  }

  // Featured credits belong to the artist field, not the song key.
  title = title.replace(/\s*[([]?\s*(feat\.?|ft\.?|featuring)\s+[^)\]]+[)\]]?/i, '').trim()
  const variant = VARIANT.exec(track.title)?.[1]?.toLowerCase().replace(/\s+/g, ' ') ?? null
  const artistKey = artist ? fold(artist.split(/\s*[,&]\s*|\s+(?:x|×|feat\.?|ft\.?|with)\s+/i)[0]) || null : null
  const titleKey = fold(title) || fold(track.title)
  return {
    artistKey,
    displayArtist: artist,
    cleanTitle: title || track.title,
    songKey: `${artistKey ?? '?'}::${titleKey}${variant ? `::${variant}` : ''}`,
  }
}

/** The artist to show under a title: the parsed artist when there is one, else the uploader. */
export function displayArtist(track: Track): string {
  return identify(track).displayArtist ?? track.artist?.replace(TOPIC_SUFFIX, '') ?? 'Unknown'
}

const looseName = (name: string) => name.toLowerCase().normalize('NFKC').replace(/[^\p{L}\p{N}]+/gu, '')
const CHANNEL_ID = /^UC[\w-]{22}$/
const CHANNEL_DECORATION = /\s*(?:-\s*topic|vevo|official(?:\s+(?:channel|music))?)$/i

/**
 * The song's channel when that channel is the artist's own: their Topic channel, or a channel
 * named after them ("JojiVEVO", "Tulus Official"). A lyrics, label or fan channel that uploads
 * many artists is not, and must not stand for any one of them. Null otherwise.
 */
export function artistChannel(track: Track, artist: string): string | null {
  if (!track.channelId || !CHANNEL_ID.test(track.channelId) || !track.artist) return null
  if (TOPIC_SUFFIX.test(track.artist)) return track.channelId
  const channel = looseName(track.artist.replace(CHANNEL_DECORATION, ''))
  return channel !== '' && channel === looseName(artist) ? track.channelId : null
}
