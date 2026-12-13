// Vercel function: GET /api/yt?op=search|suggest|related|playlist|channel
import { handle } from '../server/handler.ts'

export function GET(request: Request): Promise<Response> {
  return handle(request)
}
