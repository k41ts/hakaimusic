import { describe, expect, it } from 'vitest'
import { activeLine, bestLyrics, looksInstrumental, parseLrc, type LyricsCandidate } from './lyrics.ts'

const sheet = (lastSecond: number) => `[00:05.00]First\n[00:${String(lastSecond).padStart(2, '0')}.50]Last`

describe('parseLrc', () => {
  it('reads repeated stamps, fraction widths and the offset', () => {
    const lines = parseLrc('[ar:Someone]\n[offset:500]\n[00:12.3]Hi\n[00:01.00][00:20.345]Again\n[00:30.00]keep [x] inside')
    expect(lines).toEqual([
      { startMs: 500, text: 'Again' },
      { startMs: 11800, text: 'Hi' },
      { startMs: 19845, text: 'Again' },
      { startMs: 29500, text: 'keep [x] inside' },
    ])
  })
})

describe('bestLyrics', () => {
  const query = { title: 'Creep', artist: 'Radiohead', durationMs: 60_000 }
  const base: LyricsCandidate = { title: 'Creep', artist: 'Radiohead', durationMs: 60_500, plain: 'First\nLast', synced: sheet(50) }

  it('takes the synced sheet for the same song', () => {
    expect(bestLyrics(query, [base])?.synced).toBe(true)
  })

  it('rejects a recording of a clearly different length', () => {
    expect(bestLyrics(query, [{ ...base, durationMs: 200_000 }])).toBeNull()
  })

  it('rejects a different song by the same artist unless the length agrees', () => {
    expect(bestLyrics(query, [{ ...base, title: 'Karma Police', durationMs: 55_000 }])).toBeNull()
  })

  it('rejects a song of the same name by someone else', () => {
    expect(bestLyrics(query, [{ ...base, artist: 'Someone Else', durationMs: 66_000 }])).toBeNull()
    expect(bestLyrics({ ...query, durationMs: null }, [{ ...base, artist: 'Someone Else' }])).toBeNull()
  })

  it('shows nothing over a recording listed as instrumental', () => {
    expect(bestLyrics(query, [{ ...base, instrumental: true, plain: null, synced: null }, base])).toBeNull()
  })

  it("keeps the words when the artist's other version is an instrumental", () => {
    const other = { ...base, title: 'Creep (Instrumental)', instrumental: true, plain: null, synced: null }
    expect(bestLyrics(query, [other, base])?.synced).toBe(true)
  })

  it('prefers a full sheet over a stub that stops early', () => {
    const stub = { ...base, synced: sheet(10), plain: null }
    const full = { ...base, title: 'Creep (Remastered)', synced: sheet(55) }
    expect(bestLyrics(query, [stub, full])?.lines.at(-1)?.startMs).toBe(55_500)
  })
})

describe('activeLine', () => {
  it('finds the line being sung', () => {
    const lines = parseLrc(sheet(50))
    expect(activeLine(lines, 1000)).toBe(-1)
    expect(activeLine(lines, 6000)).toBe(0)
    expect(activeLine(lines, 51_000)).toBe(1)
  })
})

describe('looksInstrumental', () => {
  it('reads covers and versions from the raw title, not a song with the word in it', () => {
    expect(looksInstrumental('Teh Hijau (Piano Cover)', 'Someone')).toBe(true)
    expect(looksInstrumental('Hati-Hati di Jalan - Karaoke', null)).toBe(true)
    expect(looksInstrumental('The Bygone Days', 'Relaxing Piano Music')).toBe(true)
    expect(looksInstrumental('Piano Man', 'Billy Joel')).toBe(false)
  })
})
