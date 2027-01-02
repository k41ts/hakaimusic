import { describe, expect, it } from 'vitest'
import { fromOwnPage } from './origin.ts'

const at = (headers: Record<string, string>) => new Request('https://hakai.example/api/yt?op=explore', { headers })

describe('fromOwnPage', () => {
  it('lets the page itself through', () => {
    expect(fromOwnPage(at({ 'sec-fetch-site': 'same-origin' }))).toBe(true)
    expect(fromOwnPage(at({ referer: 'https://hakai.example/search?q=x' }))).toBe(true)
  })
  it('refuses other sites and bare scripts', () => {
    expect(fromOwnPage(at({}))).toBe(false)
    expect(fromOwnPage(at({ 'sec-fetch-site': 'cross-site' }))).toBe(false)
    expect(fromOwnPage(at({ 'sec-fetch-site': 'none' }))).toBe(false)
    expect(fromOwnPage(at({ referer: 'https://elsewhere.example/' }))).toBe(false)
    expect(fromOwnPage(at({ origin: 'not a url' }))).toBe(false)
  })
})
