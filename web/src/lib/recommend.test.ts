import { describe, expect, it } from 'vitest'
import { identify } from './identity.ts'
import { buildProfile, engagement, pickSeeds, rank, recentlyPlayed, type ListeningEvent } from './recommend.ts'
import type { Track } from './types.ts'

const track = (id: string, title: string, artist: string | null = 'Uploader', channelId: string | null = null): Track => ({
  id,
  title,
  artist,
  channelId,
  thumbnailUrl: null,
  durationMs: 200_000,
})

const NOW = 1_800_000_000_000
const event = (t: Track, ageDays: number, completed = true, playMs = 200_000): ListeningEvent => ({
  id: `${t.id}-${ageDays}`,
  trackId: t.id,
  startedAt: NOW - ageDays * 86_400_000,
  playDurationMs: playMs,
  completed,
  track: t,
})

describe('identify', () => {
  it('collapses decorated uploads of one song', () => {
    const a = identify(track('a', 'YOASOBI「アイドル」 Official Music Video'))
    const b = identify(track('b', 'YOASOBI - アイドル (Official Audio)'))
    expect(a.songKey).toBe(b.songKey)
    expect(a.artistKey).toBe('yoasobi')
  })

  it('strips decoration after a bar', () => {
    const id = identify(track('a', 'Rise Under Pressure - FraytasticMusic | Official Audio'))
    expect(id.cleanTitle).toBe('FraytasticMusic')
    expect(id.artistKey).toBe('rise under pressure')
  })

  it('reads a quoted title', () => {
    const id = identify(track('a', 'YOASOBI "Racing into the Night" Official Music Video'))
    expect(id.cleanTitle).toBe('Racing into the Night')
    expect(id.artistKey).toBe('yoasobi')
  })

  it('flips Title - Artist when the uploader is the right-hand credit', () => {
    const id = identify(track('a', 'BELLAKEO (Video Oficial) - Peso Pluma, Anitta', 'Peso Pluma'))
    expect(id.cleanTitle).toBe('BELLAKEO')
    expect(id.artistKey).toBe('peso pluma')
  })

  it('keeps live versions apart', () => {
    expect(identify(track('a', 'Artist - Song (Live)')).songKey).not.toBe(identify(track('b', 'Artist - Song')).songKey)
  })

  it('does not treat the uploader as the artist', () => {
    expect(identify(track('a', 'Barudak Phonk Terror', 'PHONK Club')).artistKey).toBeNull()
  })

  it('trusts Topic channels', () => {
    expect(identify(track('a', 'Tabun', 'YOASOBI - Topic')).artistKey).toBe('yoasobi')
  })

  it('does not split names that merely contain an x', () => {
    expect(identify(track('a', 'Max Ford - Song')).artistKey).toBe('max ford')
  })
})

describe('profile and ranking', () => {
  const liked = track('l1', 'Aimer - Brave Shine')
  const skipped = track('s1', 'Other - Thing')

  it('weights finished listens over skips', () => {
    expect(engagement(event(liked, 0))).toBe(1)
    expect(engagement(event(skipped, 0, false, 5_000))).toBeLessThan(0.1)
  })

  it('ranks known artists up and drops rejected tracks and duplicates', () => {
    const profile = buildProfile([event(liked, 1), event(liked, 2)], [
      { id: 'r', trackId: 'bad', artist: null, createdAt: NOW, section: 'DISCOVERY' },
    ], NOW)
    const ranked = rank(
      [
        track('x1', 'Someone - Song A'),
        track('bad', 'Someone - Song B'),
        track('x2', 'Aimer - Kataomoi'),
        track('x3', 'Aimer - Kataomoi (Lyrics)'),
      ],
      profile,
    )
    expect(ranked.map((t) => t.id)).toEqual(['x2', 'x1'])
  })

  it('caps one artist per shelf', () => {
    const profile = buildProfile([], [], NOW)
    const ranked = rank(
      [track('1', 'A - one'), track('2', 'A - two'), track('3', 'A - three'), track('4', 'B - one')],
      profile,
      { perArtist: 2 },
    )
    expect(ranked.map((t) => t.id)).toEqual(['1', '2', '4'])
  })

  it('picks at most one seed per artist', () => {
    const profile = buildProfile(
      [event(track('1', 'A - one'), 0), event(track('2', 'A - two'), 0), event(track('3', 'B - x'), 3)],
      [],
      NOW,
    )
    expect(pickSeeds(profile, 3).map((t) => t.id)).toEqual(['1', '3'])
  })

  it('lists recent songs once, newest first', () => {
    const a = track('a', 'A - one')
    const a2 = track('a2', 'A - one (Official Video)')
    const b = track('b', 'B - two')
    expect(recentlyPlayed([event(a, 3), event(b, 2), event(a2, 1)]).map((t) => t.id)).toEqual(['a2', 'b'])
  })
})
