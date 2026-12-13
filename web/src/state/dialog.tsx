import { useEffect, useRef, useState } from 'react'

/**
 * In-app replacements for window.prompt and window.confirm, built on <dialog> so focus is trapped,
 * Escape cancels and the page behind is inert. Callable from anywhere, like toast().
 */
interface Request {
  kind: 'prompt' | 'confirm'
  title: string
  body?: string
  value?: string
  action: string
  danger?: boolean
  resolve: (value: string | boolean | null) => void
}

type Listener = (request: Request) => void
const listeners = new Set<Listener>()

function open(request: Omit<Request, 'resolve'>) {
  return new Promise<string | boolean | null>((resolve) => {
    if (listeners.size === 0) return resolve(null)
    listeners.forEach((listener) => listener({ ...request, resolve }))
  })
}

/** Asks for a line of text. Resolves to the trimmed text, or null when cancelled or left empty. */
export async function askText(title: string, options: { value?: string; action: string }) {
  const result = await open({ kind: 'prompt', title, ...options })
  return typeof result === 'string' && result.trim() ? result.trim() : null
}

/** Asks to confirm an action that can't be undone. */
export async function askConfirm(title: string, options: { body?: string; action: string }) {
  return (await open({ kind: 'confirm', title, danger: true, ...options })) === true
}

export function DialogHost() {
  const [request, setRequest] = useState<Request | null>(null)
  const [text, setText] = useState('')
  const dialog = useRef<HTMLDialogElement>(null)
  const input = useRef<HTMLInputElement>(null)

  useEffect(() => {
    const listener: Listener = (next) => {
      setRequest(next)
      setText(next.value ?? '')
    }
    listeners.add(listener)
    return () => {
      listeners.delete(listener)
    }
  }, [])

  useEffect(() => {
    if (!request) return
    dialog.current?.showModal()
    input.current?.select()
  }, [request])

  const finish = (value: string | boolean | null) => {
    request?.resolve(value)
    dialog.current?.close()
    setRequest(null)
  }

  return (
    <dialog className="dialog" ref={dialog} onCancel={(e) => (e.preventDefault(), finish(null))} aria-labelledby="dialog-title">
      {request && (
        <form
          method="dialog"
          onSubmit={(e) => {
            e.preventDefault()
            finish(request.kind === 'prompt' ? text : true)
          }}
        >
          <h2 id="dialog-title">{request.title}</h2>
          {request.body && <p>{request.body}</p>}
          {request.kind === 'prompt' && (
            <input ref={input} className="field" value={text} onChange={(e) => setText(e.target.value)} aria-label={request.title} maxLength={100} />
          )}
          <div className="dialog-actions">
            <button type="button" className="button" onClick={() => finish(null)}>
              Cancel
            </button>
            <button type="submit" className={`button ${request.danger ? 'danger' : 'primary'}`} disabled={request.kind === 'prompt' && !text.trim()}>
              {request.action}
            </button>
          </div>
        </form>
      )}
    </dialog>
  )
}
