import { describe, expect, it } from 'vitest'
import { parseRange, pickAudio } from './stream.ts'

describe('parseRange', () => {
  const total = 3_000_000
  const MB = 1024 * 1024

  it('starts at zero and caps the chunk when there is no header', () => {
    expect(parseRange(null, total)).toEqual({ start: 0, end: MB - 1 })
  })

  it('caps open-ended ranges', () => {
    expect(parseRange('bytes=100-', total)).toEqual({ start: 100, end: 100 + MB - 1 })
  })

  it('keeps a small explicit range and clamps past the end', () => {
    expect(parseRange('bytes=0-1', total)).toEqual({ start: 0, end: 1 })
    expect(parseRange('bytes=2999990-4000000', total)).toEqual({ start: 2999990, end: 2999999 })
  })

  it('handles suffix ranges', () => {
    expect(parseRange('bytes=-500', total)).toEqual({ start: total - 500, end: total - 1 })
  })

  it('rejects unsatisfiable and malformed ranges', () => {
    expect(parseRange('bytes=3000000-', total)).toBeNull()
    expect(parseRange('bytes=10-5', total)).toBeNull()
    expect(parseRange('items=0-5', total)).toBeNull()
  })
})

describe('pickAudio', () => {
  const f = (itag: number, mimeType: string, bitrate: number, url = 'https://x') => ({ itag, mimeType, bitrate, url, contentLength: '100' })

  it('prefers AAC itag 140', () => {
    expect(pickAudio([f(251, 'audio/webm; codecs="opus"', 160000), f(140, 'audio/mp4; codecs="mp4a.40.2"', 130000)])?.itag).toBe(140)
  })

  it('falls back to the best mp4, then anything audio, and ignores video and url-less formats', () => {
    expect(pickAudio([f(139, 'audio/mp4', 48000), f(141, 'audio/mp4', 256000), f(251, 'audio/webm', 160000)])?.itag).toBe(141)
    expect(pickAudio([f(250, 'audio/webm', 70000), f(251, 'audio/webm', 160000)])?.itag).toBe(251)
    expect(pickAudio([f(18, 'video/mp4', 500000), { ...f(140, 'audio/mp4', 1), url: undefined }])).toBeNull()
  })
})
