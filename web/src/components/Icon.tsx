const PATHS = {
  home: 'M4 11 12 4l8 7v9h-5v-6H9v6H4z',
  search: 'M10.5 4a6.5 6.5 0 1 0 4 11.6l4.4 4.4 1.4-1.4-4.4-4.4A6.5 6.5 0 0 0 10.5 4Zm0 2a4.5 4.5 0 1 1 0 9 4.5 4.5 0 0 1 0-9Z',
  library: 'M4 4h2v16H4zm4 0h2v16H8zm4.2.6 1.9-.6 5 15.2-1.9.6z',
  play: 'M7 4.5v15l13-7.5z',
  pause: 'M6 4h4v16H6zm8 0h4v16h-4z',
  next: 'M5 5v14l10-7zm11 0h3v14h-3z',
  prev: 'M19 5v14L9 12zM5 5h3v14H5z',
  shuffle: 'M16 4h4v4l-1.5-1.5-3.8 3.8-1.4-1.4 3.8-3.8zM4 6.6 5.4 5.2 18.5 18.3 20 16.8V20h-4l1.5-1.5L4 6.6Zm5.3 6.7 1.4 1.4-5.3 5.3L4 18.6z',
  repeat: 'M7 7h10v3l4-4-4-4v3H5v6h2zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2z',
  more: 'M5 10.5a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3Zm7 0a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3Zm7 0a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3Z',
  plus: 'M11 4h2v7h7v2h-7v7h-2v-7H4v-2h7z',
  queue: 'M4 6h12v2H4zm0 5h12v2H4zm0 5h8v2H4zm12 0v-4l5 3-5 3z',
  volume: 'M4 9v6h4l5 4V5L8 9zm11.5 3a4 4 0 0 0-2-3.5v7a4 4 0 0 0 2-3.5Zm-2-8v2.1a6 6 0 0 1 0 11.8V20a8 8 0 0 0 0-16Z',
  mute: 'M4 9v6h4l5 4V5L8 9zm12.6 3 2.7-2.7-1.4-1.4-2.7 2.7-2.7-2.7-1.4 1.4 2.7 2.7-2.7 2.7 1.4 1.4 2.7-2.7 2.7 2.7 1.4-1.4z',
  down: 'M6.4 8.6 12 14.2l5.6-5.6L19 10l-7 7-7-7z',
  close: 'M6.4 5 12 10.6 17.6 5 19 6.4 13.4 12l5.6 5.6-1.4 1.4-5.6-5.6L6.4 19 5 17.6 10.6 12 5 6.4z',
  trash: 'M9 3h6l1 2h4v2H4V5h4zm-3 6h12l-1 12H7z',
  user: 'M12 4a4 4 0 1 1 0 8 4 4 0 0 1 0-8Zm0 10c4.4 0 8 2 8 5v1H4v-1c0-3 3.6-5 8-5Z',
  back: 'M15.6 5.4 9 12l6.6 6.6L14.2 20l-8-8 8-8z',
  up: 'M12 7l7 7-1.4 1.4L12 9.8l-5.6 5.6L5 14z',
} as const

export type IconName = keyof typeof PATHS

export function Icon({ name, size = 20 }: { name: IconName; size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      <path d={PATHS[name]} fill="currentColor" />
    </svg>
  )
}
