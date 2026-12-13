import { describe, expect, it } from 'vitest'
import { pickInvidiousAudio } from './sources.ts'

describe('pickInvidiousAudio', () => {
  const f = (itag: string, type: string, bitrate: string, url: string | undefined = '/videoplayback?x') => ({ itag, type, bitrate, url })

  it('prefers AAC itag 140', () => {
    expect(pickInvidiousAudio([f('251', 'audio/webm; codecs="opus"', '160000'), f('140', 'audio/mp4; codecs="mp4a.40.2"', '130000')])?.itag).toBe('140')
  })

  it('falls back to the best mp4, then any audio, and ignores video and url-less formats', () => {
    expect(pickInvidiousAudio([f('139', 'audio/mp4', '48000'), f('141', 'audio/mp4', '256000')])?.itag).toBe('141')
    expect(pickInvidiousAudio([f('250', 'audio/webm', '70000'), f('251', 'audio/webm', '160000')])?.itag).toBe('251')
    expect(pickInvidiousAudio([f('18', 'video/mp4', '500000'), { itag: '140', type: 'audio/mp4', bitrate: '1' }])).toBeNull()
  })
})
