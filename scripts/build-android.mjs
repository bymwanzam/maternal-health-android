// Builds the Android app.
//
//   npm run android              signed release APK for the live website  → release/maternal-health-<version>.apk
//   npm run android -- --debug --server=http://10.0.2.2:8787
//                                test APK for the emulator, using the PHP server on this computer
//
// Needs Android Studio (its Java and the Android SDK). The signing key is outside the project: see README.md.

import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { execSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const args = process.argv.slice(2)
const debug = args.includes('--debug')
const serverUrl = args.find(a => a.startsWith('--server='))?.slice(9)
const win = process.platform === 'win32'

const first = list => list.find(p => p && fs.existsSync(p))
const javaHome = first([process.env.MHRA_JAVA_HOME, 'C:/Program Files/Android/Android Studio/jbr', '/Applications/Android Studio.app/Contents/jbr/Contents/Home', '/opt/android-studio/jbr', process.env.JAVA_HOME])
const sdk = first([process.env.ANDROID_HOME, path.join(process.env.LOCALAPPDATA || '', 'Android', 'Sdk'), path.join(os.homedir(), 'Library/Android/sdk'), path.join(os.homedir(), 'Android/Sdk')])
if (!javaHome || !sdk) throw new Error('Install Android Studio first (it brings Java and the Android SDK).')

const keys = process.env.MHRA_KEYSTORE_PROPERTIES || path.join(os.homedir(), 'Documents', 'mhra-android-signing', 'keystore.properties')
if (!debug && !fs.existsSync(keys)) throw new Error(`No signing key: ${keys} not found. See "The signing key" in README.md.`)

const env = { ...process.env, JAVA_HOME: javaHome, ANDROID_HOME: sdk }
const run = (cmd, cwd = ROOT) => execSync(cmd, { cwd, env, stdio: 'inherit' })

run('npx vite build --mode android')
run('npx cap sync android')
const gradle = process.env.MHRA_GRADLE || (win ? '.\\gradlew.bat' : './gradlew')
run(`${gradle} ${debug ? 'assembleDebug' : 'assembleRelease'}${serverUrl ? ` -PserverUrl=${serverUrl}` : ''}`, path.join(ROOT, 'android'))

const kind = debug ? 'debug' : 'release'
const version = fs.readFileSync(path.join(ROOT, 'android/app/build.gradle'), 'utf8').match(/versionName "([^"]+)"/)[1]
const out = path.join(ROOT, 'release', `maternal-health-${version}${debug ? '-debug' : ''}.apk`)
fs.mkdirSync(path.dirname(out), { recursive: true })
fs.copyFileSync(path.join(ROOT, `android/app/build/outputs/apk/${kind}/app-${kind}.apk`), out)
console.log(`\nAndroid app ready: ${path.relative(ROOT, out)} (${(fs.statSync(out).size / 1024 / 1024).toFixed(1)} MB), server ${serverUrl || 'https://anc.rhduer.online'}`)
