import { useEffect, useState } from 'react'

type Listener = (message: string) => void
const listeners = new Set<Listener>()

/** Fire-and-forget status line; callable from anywhere, including outside React. */
export function toast(message: string) {
  listeners.forEach((listener) => listener(message))
}

export function Toaster() {
  const [message, setMessage] = useState<{ text: string; key: number } | null>(null)

  useEffect(() => {
    const listener: Listener = (text) => setMessage({ text, key: Date.now() })
    listeners.add(listener)
    return () => {
      listeners.delete(listener)
    }
  }, [])

  useEffect(() => {
    if (!message) return
    const timer = setTimeout(() => setMessage(null), 2800)
    return () => clearTimeout(timer)
  }, [message])

  return (
    <div className="toast-region" role="status" aria-live="polite">
      {message && (
        <div className="toast" key={message.key}>
          {message.text}
        </div>
      )}
    </div>
  )
}
