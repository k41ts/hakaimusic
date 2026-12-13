// Vercel function: GET /api/stream?id=<videoId> — ranged audio bytes for the <audio> element.
import { handleStream } from '../server/stream.ts'

export function GET(request: Request): Promise<Response> {
  return handleStream(request)
}

export function HEAD(request: Request): Promise<Response> {
  return handleStream(request)
}
