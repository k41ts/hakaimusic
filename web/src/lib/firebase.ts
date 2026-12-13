/**
 * The single place that knows whether Firebase exists in this build — the web twin of the Android
 * FirebaseGateway. Without config the app still searches and plays; sign-in and the library are off.
 */
import { initializeApp, type FirebaseApp } from 'firebase/app'
import { connectAuthEmulator, getAuth, type Auth } from 'firebase/auth'
import {
  connectFirestoreEmulator,
  initializeFirestore,
  persistentLocalCache,
  persistentMultipleTabManager,
  type Firestore,
} from 'firebase/firestore'

/**
 * `npm run dev:emulator` (VITE_FIREBASE_EMULATOR=1) points the app at the local Auth and Firestore
 * emulators under a `demo-` project, which never touches a real project and needs no real key.
 * Never set in a production build.
 */
const emulator = import.meta.env.DEV && import.meta.env.VITE_FIREBASE_EMULATOR === '1'

/** Env values pasted on Windows can carry a stray `\r`, which breaks the auth iframe URL. */
const env = (value: unknown) => (typeof value === 'string' ? value.trim() || undefined : undefined)

const config = emulator
  ? { apiKey: 'demo-key', authDomain: 'localhost', projectId: 'demo-hakai', appId: undefined }
  : {
      apiKey: env(import.meta.env.VITE_FIREBASE_API_KEY),
      authDomain: env(import.meta.env.VITE_FIREBASE_AUTH_DOMAIN) ?? 'hkaimsc.firebaseapp.com',
      projectId: env(import.meta.env.VITE_FIREBASE_PROJECT_ID) ?? 'hkaimsc',
      appId: env(import.meta.env.VITE_FIREBASE_APP_ID),
    }

export const firebaseConfigured = Boolean(config.apiKey)

let app: FirebaseApp | null = null
let auth: Auth | null = null
let db: Firestore | null = null

if (firebaseConfigured) {
  app = initializeApp(config)
  auth = getAuth(app)
  // IndexedDB cache: the library opens instantly from cache and edits made offline are queued,
  // which is the closest the web gets to the Android app's local-first Room.
  db = initializeFirestore(app, {
    localCache: persistentLocalCache({ tabManager: persistentMultipleTabManager() }),
  })
  if (emulator) {
    connectAuthEmulator(auth, 'http://localhost:9099', { disableWarnings: true })
    connectFirestoreEmulator(db, '127.0.0.1', 8080)
  }
}

export { auth, db }
