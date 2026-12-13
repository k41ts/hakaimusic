import { defineConfig, type Plugin } from 'vite'
import react from '@vitejs/plugin-react'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { handle } from './server/handler.ts'
import { handleStream } from './server/stream.ts'

/** Serves `/api/*` in dev with the same handlers the Vercel functions use. */
function devApi(): Plugin {
  const adapt = (handler: (request: Request) => Promise<Response>) => async (req: IncomingMessage & { originalUrl?: string }, res: ServerResponse) => {
    try {
      const headers = new Headers()
      if (req.headers.range) headers.set('range', req.headers.range)
      const url = `http://localhost${req.originalUrl ?? req.url ?? ''}`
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
