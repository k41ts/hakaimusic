/**
 * One outline set, 24-unit grid, 1.75 stroke. Transport glyphs (play, pause, next, previous) are
 * filled, as every player's are; everything else is drawn in line.
 */
const STROKE = {
  home: 'M4 10.5 12 4l8 6.5V20h-5.5v-6h-5v6H4z',
  search: 'M10.5 17a6.5 6.5 0 1 0 0-13 6.5 6.5 0 0 0 0 13ZM15.3 15.3 20 20',
  library: 'M5 4v16M9.5 4v16M14 4.6l5 15',
  shuffle: 'M4 7h3.5c4 0 5 10 9 10H20M17.5 14.5 20 17l-2.5 2.5M4 17h3.5c1.3 0 2.2-1 3-2.3M13.5 9.3C14.3 8 15.2 7 16.5 7H20M17.5 4.5 20 7l-2.5 2.5',
  repeat: 'M4 12V9.5A2.5 2.5 0 0 1 6.5 7H19m0 0-3-3m3 3-3 3M20 12v2.5a2.5 2.5 0 0 1-2.5 2.5H5m0 0 3 3m-3-3 3-3',
  more: 'M5.5 12h.01M12 12h.01M18.5 12h.01',
  plus: 'M12 5v14M5 12h14',
  queue: 'M4 6h11M4 11h11M4 16h7M16 14v6l4.5-3z',
  mic: 'M12 3.5a3 3 0 0 0-3 3V12a3 3 0 0 0 6 0V6.5a3 3 0 0 0-3-3ZM6 11.5a6 6 0 0 0 12 0M12 17.5v3',
  volume: 'M4 9.5v5h3.5L12 18V6L7.5 9.5zM15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11',
  mute: 'M4 9.5v5h3.5L12 18V6L7.5 9.5zM16 9.5l5 5M21 9.5l-5 5',
  down: 'M6 9.5 12 15.5 18 9.5',
  close: 'M6 6l12 12M18 6 6 18',
  trash: 'M4.5 7h15M9.5 7V4.5h5V7M6.5 7l1 13h9l1-13M10.5 11v5.5M13.5 11v5.5',
  user: 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8ZM4.5 20c.8-3.6 3.8-5.5 7.5-5.5s6.7 1.9 7.5 5.5',
  back: 'M14.5 5.5 8 12l6.5 6.5',
  forward: 'M9.5 5.5 16 12l-6.5 6.5',
  up: 'M6 14.5 12 8.5l6 6',
  pencil: 'M14.5 5.5l4 4M4.5 19.5l1-4.5L16 4.5l3.5 3.5L9 18.5z',
  wrapped: 'M5 20v-8M10 20V5M15 20v-6M20 20V9',
  heart: 'M12 19.5s-7.5-4.6-7.5-9.7A4.3 4.3 0 0 1 12 7.6a4.3 4.3 0 0 1 7.5 2.2c0 5.1-7.5 9.7-7.5 9.7Z',
} as const

const FILL = {
  play: 'M8 5.2v13.6a.8.8 0 0 0 1.2.7l11-6.8a.8.8 0 0 0 0-1.4l-11-6.8a.8.8 0 0 0-1.2.7Z',
  pause: 'M7 5h3.2v14H7zM13.8 5H17v14h-3.2z',
  next: 'M5 5.6v12.8a.7.7 0 0 0 1.1.6L15 12.6a.7.7 0 0 0 0-1.2L6.1 5a.7.7 0 0 0-1.1.6ZM16.5 5H19v14h-2.5z',
  prev: 'M19 5.6v12.8a.7.7 0 0 1-1.1.6L9 12.6a.7.7 0 0 1 0-1.2L17.9 5a.7.7 0 0 1 1.1.6ZM5 5h2.5v14H5z',
} as const

export type IconName = keyof typeof STROKE | keyof typeof FILL

export function Icon({ name, size = 20 }: { name: IconName; size?: number }) {
  const filled = name in FILL
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" aria-hidden="true" focusable="false">
      {filled ? (
        <path d={FILL[name as keyof typeof FILL]} fill="currentColor" />
      ) : (
        <path
          d={STROKE[name as keyof typeof STROKE]}
          fill="none"
          stroke="currentColor"
          strokeWidth={name === 'more' ? 3 : 1.75}
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      )}
    </svg>
  )
}
