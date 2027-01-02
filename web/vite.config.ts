import { defineConfig, type Plugin } from 'vite'
import react from '@vitejs/plugin-react'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { handle } from './server/handler.ts'
import { handleStream } from './server/stream.ts'

/** Serves `/api/*` in dev with the same handlers the Vercel functions use. */
function devApi(): Plugin {
  const adapt = (handler: (request: Request) => Promise<Response>) => async (req: IncomingMessage & { originalUrl?: string }, res: ServerResponse) => {
    try {
      // The browser's own headers, so the same-origin check sees what it sees on Vercel.
      const headers = new Headers()
      for (const name of ['range', 'sec-fetch-site', 'origin', 'referer']) {
        const value = req.headers[name]
        if (typeof value === 'string') headers.set(name, value)
      }
      const url = `http://${req.headers.host ?? 'localhost'}${req.originalUrl ?? req.url ?? ''}`
      const response = await handler(new Request(url, { method: req.method, headers }))
      res.statusCode = response.status
      response.headers.forEach((value, key) => res.setHeader(key, value))
      // Binary-safe: audio chunks must not go through a text decode.
      res.end(Buffer.from(await response.arrayBuffer()))
    } catch (error) {
      res.statusCode = 500
      res.end(String(error))
    }
  }
  return {
    name: 'hakai-dev-api',
    configureServer(server) {
      server.middlewares.use('/api/yt', adapt(handle))
      server.middlewares.use('/api/stream', adapt(handleStream))
    },
  }
}

export default defineConfig({
  plugins: [react(), devApi()],
  server: { port: 5173 },
  build: {
    rolldownOptions: {
      output: {
        // Firebase is most of the bundle and changes far less often than the app; a separate
        // chunk stays cached across deploys.
        codeSplitting: {
          groups: [
            { name: 'firebase', test: /node_modules[\\/]@?firebase/ },
            { name: 'react', test: /node_modules[\\/](react|react-dom|react-router|scheduler)/ },
          ],
        },
      },
    },
  },
})
