#!/usr/bin/env node
import fs from 'node:fs'
import path from 'node:path'
import crypto from 'node:crypto'

const API = 'https://gitee.com/api/v5/repos/BI1GHP/wuxiandianbaibaoxiang/releases/latest'
const DIR = '/opt/hma-web/web/download'
const APK = path.join(DIR, 'latest.apk')
const META = path.join(DIR, 'latest.json')
const UA = 'ham-app-sync/1.0'

// 与 APP 端 UpdateManager.parseVersionCode 保持一致：
// 三段式 主×1000 + 次×100 + 修订（V3.6.0 → 3600）
function parseVersionCode(tag) {
  const nums = String(tag || '').match(/\d+/g)?.map(Number) || []
  if (nums.length === 0) return 0
  if (nums.length >= 3) return nums[0] * 1000 + nums[1] * 100 + Math.min(nums[2], 99)
  if (nums.length === 2) return nums[0] * 100 + Math.min(nums[1], 99)
  return nums[0]
}

async function main() {
  fs.mkdirSync(DIR, { recursive: true })
  const res = await fetch(API, { headers: { 'User-Agent': UA, Accept: 'application/json' } })
  if (!res.ok) throw new Error('release api ' + res.status)
  const rel = await res.json()
  const tag = String(rel.tag_name || '').trim()
  if (!tag) throw new Error('no tag in latest release')
  const assets = Array.isArray(rel.assets) ? rel.assets : []
  const apk = assets.find((a) => /\.apk$/i.test(a.name || '')) ||
    assets.find((a) => /\.apk$/i.test(a.browser_download_url || ''))
  if (!apk || !apk.browser_download_url) throw new Error('no apk asset in release ' + tag)

  let prev = null
  try { prev = JSON.parse(fs.readFileSync(META, 'utf8')) } catch {}
  const remoteCode = parseVersionCode(tag)
  const localCode = parseVersionCode(prev?.tag || prev?.version)

  if (prev && prev.tag === tag && fs.existsSync(APK) && fs.statSync(APK).size > 1024 * 1024) {
    return
  }
  // 本地清单比 Gitee 最新 Release 更新时（例如已手动/通过其他源发布新版），
  // 绝不用旧 Release 降级覆盖 latest.apk / latest.json。
  if (prev && localCode > remoteCode && fs.existsSync(APK) && fs.statSync(APK).size > 1024 * 1024) {
    console.log(new Date().toISOString(), 'keep newer local', prev.tag, '(' + localCode + ') over remote', tag, '(' + remoteCode + ')')
    return
  }

  const tmp = APK + '.tmp'
  const dl = await fetch(apk.browser_download_url, { headers: { 'User-Agent': UA }, redirect: 'follow' })
  if (!dl.ok) throw new Error('download ' + dl.status)
  const buf = Buffer.from(await dl.arrayBuffer())
  if (buf.length < 1024 * 1024) throw new Error('apk too small: ' + buf.length)
  fs.writeFileSync(tmp, buf)
  fs.renameSync(tmp, APK)

  const sha256 = crypto.createHash('sha256').update(buf).digest('hex')
  const title = String(rel.name || tag).trim()
  const m = title.match(/V\d+(?:\.\d+)+/i)
  const version = (m ? m[0] : tag).replace(/^v/i, 'V')
  const meta = {
    tag,
    version,
    title,
    file: apk.name,
    size: buf.length,
    sha256,
    updatedAt: Date.now(),
    updatedAtText: new Date().toISOString(),
    url: '/download/latest.apk',
    notes: String(rel.body || '').slice(0, 500)
  }
  fs.writeFileSync(META + '.tmp', JSON.stringify(meta, null, 2))
  fs.renameSync(META + '.tmp', META)
  console.log(new Date().toISOString(), 'synced', tag, version, buf.length, sha256)
}

main().catch((e) => {
  console.error(new Date().toISOString(), 'sync failed:', e.message)
  process.exit(1)
})
