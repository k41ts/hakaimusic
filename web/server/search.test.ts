import { describe, expect, it } from 'vitest'
import { mergeTracks, songsQuery } from './search.ts'
import type { Track } from '../src/lib/types.ts'

const track = (id: string, title: string, artist: string | null = null, durationMs: number | null = 200_000): Track => ({
  id,
  title,
  artist,
  channelId: null,
  thumbnailUrl: null,
  durationMs,
})
const ids = (tracks: Track[]) => tracks.map((t) => t.id)

describe('mergeTracks', () => {
  it('lists a song that exists only as a video', () => {
    expect(ids(mergeTracks('right now sped up', [], [track('v1', 'Right Now (sped up)')]))).toEqual(['v1'])
  })

  it('leads with three matching songs, then alternates videos and songs, then the rest', () => {
    const songs = [track('x1', 'Fredo'), ...[1, 2, 3, 4, 5].map((n) => track(`s${n}`, `Blood ${n}`, 'Tove Lo')), track('x2', 'Sum 41')]
    const videos = [1, 2, 3].map((n) => track(`v${n}`, `video ${n}`))
    expect(ids(mergeTracks('blood tove lo', songs, videos))).toEqual(['s1', 's2', 's3', 'v1', 's4', 'v2', 's5', 'v3', 'x1', 'x2'])
  })

  it('puts songs that do not match after the videos', () => {
    expect(ids(mergeTracks('blood', [track('x', 'Fredo'), track('s', 'Blood')], [track('v', 'Blood video')]))).toEqual(['s', 'v', 'x'])
  })

  it('counts no song as matching a query without words', () => {
    expect(ids(mergeTracks('!!', [track('s', '!!')], [track('v', 'v')]))).toEqual(['v', 's'])
  })

  it('shows a duplicate id once, as the song, in the earlier place', () => {
    const song = track('a', 'Blood', 'Tove Lo')
    const merged = mergeTracks('blood', [track('x', 'Fredo'), { ...song, id: 'b', title: 'Sum' }, song], [track('a', 'Blood (lyrics)'), track('b', 'upload'), track('v', 'v')])
    expect(ids(merged)).toEqual(['a', 'b', 'v', 'x'])
    expect(merged[0]).toBe(song)
    expect(merged[1].title).toBe('Sum')
  })

  it('leaves out live streams', () => {
    expect(mergeTracks('radio', [], [track('v', 'radio live', null, null)])).toEqual([])
  })

  it('ignores accents on either side', () => {
    const songs = [track('x', 'Other'), track('s', 'Halo', 'Beyoncé')]
    expect(ids(mergeTracks('beyonce', songs, [track('v', 'v')]))).toEqual(['s', 'v', 'x'])
    expect(ids(mergeTracks('Beyoncé', [track('s', 'Halo', 'Beyonce')], [track('v', 'v')]))).toEqual(['s', 'v'])
  })
})

describe('songsQuery', () => {
  it('drops brackets and quotes, unless nothing would be left', () => {
    expect(songsQuery('Right now (sped up) “x”')).toBe('Right now sped up x')
    expect(songsQuery('()')).toBe('()')
  })
})
