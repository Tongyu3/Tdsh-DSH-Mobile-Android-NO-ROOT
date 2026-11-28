// state.js —— 插件状态的持久化
//
// 落在 $DSH_HOME（容器内、root-only、随容器持久化），**绝不写 /sdcard**
//（共享存储任何 App 都能读，App 的代码注释里专门记过这件事）。
import fs from 'node:fs'
import path from 'node:path'
import os from 'node:os'
import crypto from 'node:crypto'

export function dshHome() {
  return process.env.DSH_HOME || path.join(os.homedir(), '.dsh')
}
export function statePath() {
  return path.join(dshHome(), 'dsh-link.json')
}

export function loadState() {
  try {
    const raw = fs.readFileSync(statePath(), 'utf8')
    const parsed = JSON.parse(raw)
    return parsed && typeof parsed === 'object' ? parsed : {}
  } catch { return {} }
}

export function saveState(patch) {
  const next = { ...loadState(), ...patch, updatedAt: new Date().toISOString() }
  const p = statePath()
  try {
    fs.mkdirSync(path.dirname(p), { recursive: true })
    fs.writeFileSync(p, JSON.stringify(next, null, 2), { mode: 0o600 })
    try { fs.chmodSync(p, 0o600) } catch {}
  } catch { /* 写不了状态不该让插件失效 */ }
  return next
}

/** 生成一次性配对码，形如 ABCD-EFGH（去掉了易混字符）。 */
export function generateCode() {
  const A = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'
  const pick = (n) => Array.from({ length: n }, () => A[crypto.randomInt(A.length)]).join('')
  return `${pick(4)}-${pick(4)}`
}
