import { api } from './api.ts'

const CHANNEL_ID = /^UC[A-Za-z0-9_-]{22}$/
const cache = new Map<string, Promise<string | null>>()

const looseName = (name: string) => name.toLowerCase().normalize('NFKC').replace(/\s*-\s*topic$/, '').replace(/[^\p{L}\p{N}]+/gu, '')

/**
 * The artist's own picture: the avatar of the artist page the song credits, or, when the song
 * carries no artist page, the channel a search for the name finds. Null when neither has one.
 */
export function artistPhoto(name: string, channelId: string | null): Promise<string | null> {
  const key = channelId && CHANNEL_ID.test(channelId) ? channelId : `name:${looseName(name)}`
  let found = cache.get(key)
  if (!found) {
    found = lookup(name, channelId).catch(() => null)
    cache.set(key, found)
  }
  return found
}

async function lookup(name: string, channelId: string | null): Promise<string | null> {
  if (channelId && CHANNEL_ID.test(channelId)) {
    const page = await api.channel(channelId).catch(() => null)
    if (page?.thumbnailUrl) return page.thumbnailUrl
  }
  const { results } = await api.search(name, 'channels')
  const channels = results.flatMap((r) => (r.kind === 'channel' ? [r.channel] : []))
  const wanted = looseName(name)
  const match = channels.find((c) => looseName(c.name) === wanted)
  return match?.avatarUrl ?? null
}
