/**
 * Keeps the page's own Media Session in charge of the keyboard's media keys while a song plays
 * through the YouTube embed.
 *
 * Chrome routes the media keys to the Media Session of the top-most frame that has a playing
 * player. When only the embed plays, that is YouTube's iframe, whose session knows play and pause
 * but not Next or Previous. A silent clip playing in this document makes the page itself that
 * frame, so the handlers registered on navigator.mediaSession receive the keys, track after track.
 *
 * Desktop only: on phones, browsers give audio focus to one player at a time, and starting this
 * clip could pause the embed it is meant to stand beside.
 */

/** Chrome ignores players shorter than 5 s for media controls, so the clip runs 8 s and loops. */
const SECONDS = 8
const RATE = 8000

function silentWav(): string {
  const samples = SECONDS * RATE
  const buffer = new ArrayBuffer(44 + samples)
  const view = new DataView(buffer)
  const text = (offset: number, value: string) => [...value].forEach((c, i) => view.setUint8(offset + i, c.charCodeAt(0)))
  text(0, 'RIFF')
  view.setUint32(4, 36 + samples, true)
  text(8, 'WAVE')
  text(12, 'fmt ')
  view.setUint32(16, 16, true)
  view.setUint16(20, 1, true) // PCM
  view.setUint16(22, 1, true) // mono
  view.setUint32(24, RATE, true)
  view.setUint32(28, RATE, true) // byte rate: 8-bit mono
  view.setUint16(32, 1, true)
  view.setUint16(34, 8, true)
  text(36, 'data')
  view.setUint32(40, samples, true)
  new Uint8Array(buffer, 44).fill(128) // 8-bit PCM rests at 128
  return URL.createObjectURL(new Blob([buffer], { type: 'audio/wav' }))
}

const isDesktop = () =>
  typeof navigator !== 'undefined' && !/Android|iPhone|iPad|iPod|Mobile/i.test(navigator.userAgent)

let element: HTMLAudioElement | null = null

export function holdMediaKeys(on: boolean) {
  if (!isDesktop()) return
  if (!on) {
    element?.pause()
    return
  }
  if (!element) {
    element = new Audio(silentWav())
    element.loop = true
  }
  element.play().catch(() => undefined)
}
