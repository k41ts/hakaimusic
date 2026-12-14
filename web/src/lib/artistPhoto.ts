import { api } from './api.ts'

const CHANNEL_ID = /^UC[A-Za-z0-9_-]{22}$/
const cache = new Map<string, Promise<string | null>>()

const looseName = (name: string) => name.toLowerCase().normalize('NFKC').replace(/\s*-\s*topic$/, '').replace(/[^\p{L}\p{N}]+/gu, '')

/**
 * The artist's own photo from their YouTube Music page, as the YouTube Music app shows it: by the
 * artist page the song credits, or by name when it credits none. Null when there is no such page.
 */
export function artistPhoto(name: string, channelId: string | null): Promise<string | null> {
  const id = channelId && CHANNEL_ID.test(channelId) ? channelId : null
  const key = id ?? `name:${looseName(name)}`
  let found = cache.get(key)
  if (!found) {
    found = api.artist(id, name).then((artist) => artist.photoUrl, () => null)
    cache.set(key, found)
  }
  return found
}
