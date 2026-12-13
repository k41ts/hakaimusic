import { describe, expect, it } from 'vitest'
import { artistQuery, interleave, isSong, looseTitle, sameArtist } from './radio.ts'
import type { Track } from './types.ts'

const t = (id: string, title: string, artist: string | null, channelId: string | null = null): Track => ({
  id, title, artist, channelId, thumbnailUrl: null, durationMs: 200_000,
})

describe('radio', () => {
  const seed = t('a', 'Tom Petty - Love Is A Long Road', 'GTA Soundtracks', 'fan')

  it('searches for the artist named in the title, not the uploader', () => {
    expect(artistQuery(seed)).toBe('Tom Petty')
  })

  it('keeps songs by the same artist and drops the rest of the search', () => {
    expect(sameArtist(seed, t('b', 'Tom Petty - Free Fallin', 'Tom Petty'))).toBe(true)
    expect(sameArtist(seed, t('c', 'Learning to Fly', 'Tom Petty - Topic'))).toBe(true)
    expect(sameArtist(seed, t('d', 'GTA 6 Trailer 2 Song', 'GTA Soundtracks', 'fan'))).toBe(false)
  })

  it('falls back to the channel when the title names no artist', () => {
    const plain = t('e', 'Tabun', 'Yorushika', 'yoru')
    expect(sameArtist(plain, t('f', 'Say It', 'Yorushika', 'yoru'))).toBe(true)
    expect(sameArtist(plain, t('g', 'Idol', 'YOASOBI', 'yoa'))).toBe(false)
  })

  it('plays two of the artist for each related song, without repeating a song', () => {
    const own = [t('1', 'A - One', 'A'), t('2', 'A - Two', 'A'), t('4', 'A - Four', 'A')]
    const related = [t('3', 'B - Three', 'B'), t('1b', 'A - One (2021 Mastered)', 'x')]
    expect(interleave(own, related, 10).map((x) => x.id)).toEqual(['1', '2', '3', '4'])
  })

  it('leaves trailers and reaction videos out of a radio', () => {
    expect(isSong(t('x', 'Official Trailer | GTA 6', 'Rockstar'))).toBe(false)
    expect(isSong(t('y', 'Evolution of GTA Main Themes (2001-2026)', 'fan'))).toBe(false)
    expect(isSong(t('z', 'Love Is A Long Road', 'Tom Petty'))).toBe(true)
  })

  it('treats a title YouTube cut short as the same song', () => {
    expect(looseTitle(t('a', 'Flower In A Hurricane (feat. Tame Impala) [From GTAVI:...', 'Justice'))).toBe('flowerinahurricane')
  })

  it('treats remasters and full credits as the same song', () => {
    expect(looseTitle(t('a', "Free Fallin'", 'Tom Petty'))).toBe(looseTitle(t('b', "Tom Petty & The Heartbreakers - Free Fallin' (2021 Mastered)", 'x')))
  })
})
