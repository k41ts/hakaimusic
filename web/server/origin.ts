/**
 * Whether a request comes from the HakaiMusic page itself.
 *
 * `/api/yt` and `/api/stream` are open functions, and an open YouTube proxy gets found: in late
 * December 2026 a client outside the app (92% of all traffic, from Vercel's Cleveland edge, while
 * real use came in through Singapore) sent close to a million requests and ran the project past
 * its CDN quota. The app's own calls are all same-origin `fetch` and `<audio>` requests, so
 * anything else is answered with a 403 before any YouTube work is done.
 *
 * Browsers mark their requests with `Sec-Fetch-Site`; a page script cannot change it. Browsers too
 * old to send it still send the page as `Referer` on a same-origin request. A script outside a
 * browser can fake either header, so this stops scrapers that don't bother, not a determined
 * one: that needs a Vercel Firewall rule on top.
 */
export function fromOwnPage(request: Request): boolean {
  const site = request.headers.get('sec-fetch-site')
  if (site) return site === 'same-origin'
  const from = request.headers.get('origin') ?? request.headers.get('referer')
  if (!from) return false
  try {
    return new URL(from).host === new URL(request.url).host
  } catch {
    return false
  }
}

export function forbidden(): Response {
  return new Response('forbidden', { status: 403, headers: { 'Cache-Control': 'no-store' } })
}
