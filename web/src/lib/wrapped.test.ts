import { describe, expect, it } from 'vitest'
import { MIN_PLAY_MS, rangeOf, wrap, type WrappedEvent } from './wrapped.ts'
import type { Track } from './types.ts'

const track = (id: string, title: string, artist: string): Track => ({
  id, title, artist, channelId: null, thumbnailUrl: null, durationMs: 200_000,
})
const at = (y: number, m: number, d: number, h = 12) => new Date(y, m - 1, d, h).getTime()
const play = (t: Track, time: number, ms = 180_000): WrappedEvent => ({ startedAt: time, playDurationMs: ms, track: t })

const monokrom = track('a', 'Monokrom', 'Tulus')
const hati = track('b', 'Hati-Hati di Jalan', 'Tulus')
const sal = track('c', 'Gala Bunga Matahari', 'Sal Priadi')
const now = at(2026, 12, 16, 20) // a Wednesday

describe('rangeOf', () => {
  it('weeks start on Monday', () => {
    const { start, end } = rangeOf('week', now)
    expect(new Date(start).getDay()).toBe(1)
    expect(new Date(start).getDate()).toBe(14)
    expect(end - start).toBe(7 * 86_400_000)
  })
  it('steps back whole periods', () => {
    expect(new Date(rangeOf('month', now, -1).start).getMonth()).toBe(10)
    expect(new Date(rangeOf('year', now, -1).start).getFullYear()).toBe(2025)
  })
})

describe('wrap', () => {
  const log = [
    play(sal, at(2026, 11, 1)), // last month: Sal Priadi is not new this week
    play(monokrom, at(2026, 12, 14, 22)),
    play(monokrom, at(2026, 12, 15, 22)),
    play(hati, at(2026, 12, 15, 23)),
    play(sal, at(2026, 12, 16, 9)),
    play(hati, at(2026, 12, 16, 9), MIN_PLAY_MS - 1), // a skip
    play(track('d', 'Someone New', 'Hindia'), at(2026, 12, 16, 10)),
  ]
  const week = wrap(log, 'week', now)

  it('counts plays, skips only as minutes', () => {
    expect(week.plays).toBe(5)
    expect(week.minutes).toBeCloseTo((5 * 180_000 + MIN_PLAY_MS - 1) / 60_000)
  })
  it('ranks songs by plays and artists by minutes', () => {
    expect(week.topSongs[0].track.title).toBe('Monokrom')
    expect(week.topSongs[0].plays).toBe(2)
    expect(week.topArtists[0].name).toBe('Tulus')
    expect(week.topArtists[0].plays).toBe(3)
  })
  it('finds the peak hour, the streak and new artists', () => {
    expect(week.peakHour).toBe(22)
    expect(week.streak).toBe(3)
    expect(week.newArtists).toEqual(['Tulus', 'Hindia'])
    expect(week.previousMinutes).toBe(0)
  })
  it('a day keeps to its own day', () => {
    const today = wrap(log, 'day', now)
    expect(today.plays).toBe(2)
    expect(today.biggestDay).toBeNull()
  })
  it('an empty range is empty', () => {
    const empty = wrap([], 'month', now)
    expect(empty.plays).toBe(0)
    expect(empty.peakHour).toBeNull()
    expect(empty.previousMinutes).toBeNull()
    expect(empty.newArtists).toBeNull()
  })

  it('keeps artists from one lyrics channel apart, and joins an artist across channels', () => {
    const lyrics = 'UCaaaaaaaaaaaaaaaaaaaaaa'
    const jojiOwn = 'UCbbbbbbbbbbbbbbbbbbbbbb'
    const upload = (id: string, title: string, channel: string, channelId: string): Track => ({
      id, title, artist: channel, channelId, thumbnailUrl: null, durationMs: 200_000,
    })
    const day = at(2026, 12, 16, 9)
    const result = wrap(
      [
        play(upload('w', 'Alan Walker - Faded (Lyrics)', '7clouds', lyrics), day, 240_000),
        play(upload('m', 'Marshmello - Alone (Lyrics)', '7clouds', lyrics), day + 1, 120_000),
        play(upload('j1', 'Glimpse of Us', 'Joji', jojiOwn), day + 2, 200_000),
        play(upload('j2', 'Joji - Slow Dancing in the Dark (Lyrics)', '7clouds', lyrics), day + 3, 200_000),
      ],
      'day',
      now,
    )
    expect(result.topArtists.map((a) => [a.name, a.plays])).toEqual([
      ['Joji', 2],
      ['Alan Walker', 1],
      ['Marshmello', 1],
    ])
    expect(new Set(result.topArtists.map((a) => a.key)).size).toBe(3)
    expect(result.artists).toBe(3)
  })
})
