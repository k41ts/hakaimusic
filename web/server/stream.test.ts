import { describe, expect, it, vi } from 'vitest'
import { handleStream, parseRange, pickAudio } from './stream.ts'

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

describe('handleStream with a visitor id that went bad', () => {
  it('scrapes a fresh one when the minted stream is cut short, then serves the bytes', async () => {
    const total = 3_000_000
    let scrapes = 0
    let mints = 0
    const fetchMock = vi.fn(async (input: string | URL | Request, init?: RequestInit) => {
      const url = String(input instanceof Request ? input.url : input)
      if (url === 'https://www.youtube.com') {
        scrapes += 1
        return new Response(`"INNERTUBE_API_KEY":"k","INNERTUBE_CONTEXT_CLIENT_VERSION":"2.1","visitorData":"v${scrapes}"`)
      }
      if (url.includes('/youtubei/v1/player')) {
        mints += 1
        const visitor = JSON.parse(String(init?.body)).context.client.visitorData
        return Response.json({
          playabilityStatus: { status: 'OK' },
          streamingData: { adaptiveFormats: [{ itag: 140, mimeType: 'audio/mp4', contentLength: String(total), url: `https://gv.test/a?visitor=${visitor}` }] },
        })
      }
      if (url.startsWith('https://gv.test/')) {
        // The first visitor id only ever gets the opening slice.
        const range = new Headers(init?.headers).get('range') ?? ''
        const start = Number(/bytes=(\d+)/.exec(range)?.[1] ?? 0)
        if (url.includes('visitor=v1') && start > 1_000_000) return new Response('no', { status: 403 })
        const end = Number(/-(\d+)/.exec(range)?.[1])
        return new Response(new Uint8Array(end - start + 1), { status: 206 })
      }
      throw new Error(`unexpected fetch ${url}`)
    })
    vi.stubGlobal('fetch', fetchMock)
    try {
      const response = await handleStream(new Request('http://x/api/stream?id=abcdefghijk', { headers: { range: 'bytes=-2', 'sec-fetch-site': 'same-origin' } }))
      expect(response.status).toBe(206)
      expect(scrapes).toBe(2)
      expect(mints).toBe(2)
    } finally {
      vi.unstubAllGlobals()
    }
  })
})
