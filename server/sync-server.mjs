/**
 * CW练考通 · 进度同步服务
 *
 * 零依赖 Node 服务：用「同步码」在 App 与网页之间搬运备份 JSON。
 * 启动：node server/sync-server.mjs        （默认端口 8787）
 *      PORT=9000 node server/sync-server.mjs
 *
 * 接口：
 *   GET  /api/sync?code=ABC123   读取
 *   POST /api/sync               { code, payload } 覆盖写入
 *   POST /api/account/register   { username, password } 注册并返回 token
 *   POST /api/account/login      { username, password } 登录并返回 token
 *   POST /api/account/push       { payload } 上传（需 x-account-token）
 *   GET  /api/account/pull       下载（需 x-account-token）
 *   GET  /api/member/config      会员功能开关（公开，App / 网页读取）
 *   GET  /api/member/status      当前账号会员状态（需 x-account-token）
 *   POST /api/member/checkout    下单入口（功能关闭时 403；支付未接入时 501）
 *   POST /api/member/redeem      兑换码开通 / 续期（需 x-account-token）
 *   POST /api/admin/login        { password } 管理员登录，返回 admin token
 *   GET  /api/admin/member       读取会员开关（需 x-admin-token）
 *   POST /api/admin/member       { enabled, password } 开启 / 关闭（关闭需密码）
 *   POST /api/admin/grant        { username, days } 给账号开通 / 取消会员
 *   POST /api/admin/codes        { days, count } 批量生成兑换码
 *   GET  /api/admin/codes        兑换码列表与使用情况
 *   GET  /api/admin/accounts     注册用户统计 + 列表（需 x-admin-token，q / page / size / sort）
 *   POST /api/admin/accounts/action  { action: 'setMember'|'resetPassword'|'disable'|'enable'|'delete', id }
 *   GET  /api/notices            站点公告（网站公告公开；会员公告需会员 Bearer）
 *   GET  /api/updates            更新公告弹窗内容（公开，返回最新已发布一条）
 *   GET  /api/logs               会员通联日志云端备份（需会员身份，x-account-token/Bearer）
 *   POST /api/logs/sync          会员日志增量合并（records + deletedIds，按 updatedAt 合并）
 *   GET  /api/admin/notices      全部公告（需 x-admin-token）
 *   POST /api/admin/notices      { action: 'save'|'toggle'|'delete', id, text, scope, level, startAt, endAt }
 *   GET  /api/admin/updates      全部更新公告（需 x-admin-token）
 *   POST /api/admin/updates      { action: 'save'|'publish'|'unpublish'|'delete', id, title, content, version }
 *   POST /api/inbox/send         { name, contact, subject, content } 站长信箱来信，返回编号
 *   GET  /api/inbox/thread?id=INXXXXXX  凭编号查看回信
 *   GET  /api/admin/inbox        全部来信（需 x-admin-token）
 *   POST /api/admin/inbox        { action: 'read'|'reply'|'close'|'reopen'|'delete', id, text }
 *   GET  /health                健康检查
 *   GET  /                      网页同步页
 *   GET  /admin.html            管理后台
 *
 * 数据落在 server/data/<code>.json；同步码即密钥，请勿公开传播。
 * 账号数据落在 server/data/accounts/<id>.json，密码只存 scrypt 哈希。
 * 会员开关落在 server/data/member.json，默认关闭；管理员密码默认 Hz@18601044023，
 * 可用环境变量 ADMIN_PASSWORD 覆盖。兑换码落在 server/data/codes.json。
 */
import http from 'node:http'
import net from 'node:net'
import { createHash, randomBytes, randomInt, scryptSync, timingSafeEqual, createCipheriv, createDecipheriv } from 'node:crypto'
import { mkdir, readdir, readFile, unlink, writeFile, stat, appendFile } from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const DATA_DIR = path.join(HERE, 'data')
const ACCOUNTS_DIR = path.join(DATA_DIR, 'accounts')
const PUBLIC_DIR = path.join(HERE, 'public')
const PORT = Number(process.env.PORT || 8787)
/** 监听地址；反向代理后建议设为 127.0.0.1，避免端口直接暴露 */
const HOST = process.env.HOST || '0.0.0.0'
const MAX_BODY = 512 * 1024
const CODE_RE = /^[A-Z0-9]{4,12}$/

/** 同步数据保留天数，0 表示永不过期 */
const TTL_DAYS = Number(process.env.SYNC_TTL_DAYS ?? 180)
const TTL_MS = TTL_DAYS > 0 ? TTL_DAYS * 86_400_000 : 0

/** 可选全局访问口令；设置后 App / 网页都需带上 x-sync-token */
const SYNC_TOKEN = process.env.SYNC_TOKEN || ''

/** 可选教练口令；设置后教练看板需带 x-coach-token，避免公网被随意汇总 */
const COACH_TOKEN = process.env.COACH_TOKEN || ''

/** 会员功能开关文件；默认关闭，需管理后台手动开启 */
const MEMBER_FILE = path.join(DATA_DIR, 'member.json')
const DEFAULT_MEMBER = { enabled: false, price: 18, updatedAt: 0 }

/** 兑换码（卡密）：支付渠道接入前的开通方式 */
const CODES_FILE = path.join(DATA_DIR, 'codes.json')

/** APP 下载记录（每行一条 JSON），供管理后台的访问统计读取 */
const ANALYTICS_DIR = path.join(DATA_DIR, 'analytics')
const DOWNLOADS_FILE = path.join(ANALYTICS_DIR, 'downloads.jsonl')

/** 取真实客户端 IP：反代后 req.socket 是 127.0.0.1，优先用 X-Real-IP / X-Forwarded-For */
function clientIp(req) {
  const real = String(req.headers['x-real-ip'] || '').trim()
  if (real) return real
  const fwd = String(req.headers['x-forwarded-for'] || '').split(',')[0].trim()
  if (fwd) return fwd
  return req.socket?.remoteAddress || 'unknown'
}

/** 追加一条下载记录（失败不影响下载本身） */
function noteDownload(rec) {
  const line = JSON.stringify(rec) + '\n'
  mkdir(ANALYTICS_DIR, { recursive: true })
    .then(() => appendFile(DOWNLOADS_FILE, line, { encoding: 'utf8', mode: 0o600 }))
    .catch(() => {})
}

/** 读取一段时间内的下载记录 */async function readDownloads(sinceMs) {
  let text = ''
  try {
    text = await readFile(DOWNLOADS_FILE, 'utf8')
  } catch {
    return []
  }
  const list = []
  for (const line of text.split('\n')) {
    if (!line.trim()) continue
    let rec
    try {
      rec = JSON.parse(line)
    } catch {
      continue
    }
    if (!rec) continue
    // 兼容旧版字段名 ts（V3.1.x 时期的下载记录）
    const t = Number(rec.t ?? rec.ts) || 0
    if (t < sinceMs) continue
    rec.t = t
    list.push(rec)
  }
  return list
}

/** 追加一条 APP 埋点（按天分文件）。早期版本叫 telemetry-YYYY-MM-DD.jsonl，保持兼容 */
function noteTelemetry(rec) {
  const file = path.join(ANALYTICS_DIR, 'telemetry-' + dayKey(rec.t) + '.jsonl')
  const line = JSON.stringify(rec) + '\n'
  mkdir(ANALYTICS_DIR, { recursive: true })
    .then(() => appendFile(file, line, { encoding: 'utf8', mode: 0o600 }))
    .catch(() => {})
}

/** 读取全部埋点记录（含历史 telemetry-*.jsonl） */
async function readTelemetry() {
  let names = []
  try {
    names = await readdir(ANALYTICS_DIR)
  } catch {
    return []
  }
  const out = []
  for (const name of names) {
    if (!name.startsWith('telemetry-') || !name.endsWith('.jsonl')) continue
    let text = ''
    try {
      text = await readFile(path.join(ANALYTICS_DIR, name), 'utf8')
    } catch {
      continue
    }
    for (const line of text.split('\n')) {
      if (!line.trim()) continue
      try {
        const rec = JSON.parse(line)
        if (!rec){
          continue
        }
        rec.t = Number(rec.t ?? rec.ts) || 0
        out.push(rec)
      } catch {
        // 跳过坏行
      }
    }
  }
  return out
}

/** 功能目录：用于完整覆盖度分析与"零使用功能"缺口提示 */
const FEATURE_CATALOG = [
  { key: 'copy', label: '听抄练习', surfaces: ['app', 'web'] },
  { key: 'learn', label: '背码训练', surfaces: ['app', 'web'] },
  { key: 'contest', label: '赛事听抄/赛事日志', surfaces: ['app', 'web'] },
  { key: 'accent', label: '口音适应', surfaces: ['app', 'web'] },
  { key: 'coach', label: 'AI 教练', surfaces: ['app', 'web'] },
  { key: 'translator', label: 'CW 解码器', surfaces: ['app', 'web'] },
  { key: 'handbook', label: '通联手册', surfaces: ['app'] },
  { key: 'exam', label: '模拟考试', surfaces: ['app', 'web'] },
  { key: 'log', label: '通联电子日志', surfaces: ['web'] },
  { key: 'qsl', label: 'QSL 电子卡片', surfaces: ['web'] },
  { key: 'member', label: '会员中心', surfaces: ['web'] },
  { key: 'account', label: '个人中心', surfaces: ['web'] },
  { key: 'settings', label: '设置', surfaces: ['app', 'web'] },
  { key: 'callsign', label: '呼号查询', surfaces: ['app'] },
  { key: 'aprs', label: 'APRS 追踪', surfaces: ['app'] },
  { key: 'satellite', label: '卫星通联', surfaces: ['app'] },
  { key: 'solar', label: '太阳预报', surfaces: ['app'] },
  { key: 'propagation', label: '传播预测', surfaces: ['app'] }
]

/**
 * 汇总运营分析：下载/新增/更新/DAU、版本渠道、
 * 功能打开与停留/有效时长、会话时长、每日有效时长。
 * 数据来源：downloads.jsonl + telemetry-*.jsonl（APP 与网页匿名埋点）。
 */
async function collectAnalytics(days) {
  const now = Date.now()
  const since = now - (days - 1) * 86_400_000 - 8 * 3_600_000
  const records = await readDownloads(since)
  const allRecords = await readDownloads(0)

  const daily = new Map()
  for (let i = days - 1; i >= 0; i--) {
    const key = dayKey(now - i * 86_400_000)
    daily.set(key, { date: key, downloads: 0, installs: 0, updates: 0, dau: 0, activeMs: 0, sessions: 0 })
  }
  const ips = new Set()
  const channels = new Map()
  for (const rec of records) {
    const bucket = daily.get(dayKey(rec.t))
    if (bucket) bucket.downloads += 1
    const cip = String(rec.ip || '')
    if (cip && cip !== 'unknown') ips.add(cip)
    const ch = String(rec.channel || '直接') || '直接'
    channels.set(ch, (channels.get(ch) || 0) + 1)
  }

  const tele = await readTelemetry()
  const firstSeen = new Map()
  for (const r of tele) {
    const id = String(r.installId || r.vid || '')
    if (!id) continue
    const t = Number(r.t) || 0
    const prev = firstSeen.get(id)
    if (prev == null || t < prev) firstSeen.set(id, t)
  }

  const active = new Set()
  const dayIds = new Map()
  const versions = new Map()
  const platforms = { app: new Set(), web: new Set() }
  let updates = 0

  const feat = new Map()
  const ensureFeat = (name) => {
    let s = feat.get(name)
    if (!s) {
      s = {
        name, opens: 0, closes: 0, users: new Set(),
        appOpens: 0, webOpens: 0,
        dwell: 0, dwellN: 0, active: 0, activeN: 0
      }
      feat.set(name, s)
    }
    return s
  }

  let sessions = 0
  let sessionDur = 0
  let sessionActive = 0
  let sessionActiveN = 0

  for (const r of tele) {
    const t = Number(r.t) || 0
    if (t < since) continue
    const id = String(r.installId || r.vid || '')
    const ev = String(r.event || '')
    const dk = dayKey(t)
    const platform = r.platform === 'web' ? 'web' : 'app'

    if (ev === 'update_downloaded') updates += 1
    if (id) {
      active.add(id)
      platforms[platform].add(id)
      if (!dayIds.has(dk)) dayIds.set(dk, new Set())
      dayIds.get(dk).add(id)
    }
    if (ev === 'app_start') {
      const v = String(r.versionName || '未知') || '未知'
      versions.set(v, (versions.get(v) || 0) + 1)
      if (firstSeen.get(id) === t) {
        const bucket = daily.get(dk)
        if (bucket) bucket.installs += 1
      }
    }
    if (ev === 'feature_open' || ev === 'feature_close') {
      const name = String(r.feature || '').slice(0, 40)
      if (name && name !== '未知') {
        const s = ensureFeat(name)
        if (id) s.users.add(id)
        if (ev === 'feature_open') {
          s.opens += 1
          if (platform === 'web') s.webOpens += 1; else s.appOpens += 1
        } else {
          s.closes += 1
          const dwell = Math.max(0, Number(r.durationMs) || 0)
          const act = Math.max(0, Number(r.activeMs) || 0)
          if (dwell > 0) { s.dwell += dwell; s.dwellN += 1 }
          if (act > 0) { s.active += act; s.activeN += 1 }
        }
      }
    }
    if (ev === 'session_end') {
      sessions += 1
      const dur = Math.max(0, Number(r.durationMs) || 0)
      const act = Math.max(0, Number(r.activeMs) || 0)
      sessionDur += dur
      if (act > 0) { sessionActive += act; sessionActiveN += 1 }
      const bucket = daily.get(dk)
      if (bucket) {
        bucket.sessions += 1
        bucket.activeMs += act || dur
      }
    }
  }

  for (const [dk, set] of dayIds) {
    const bucket = daily.get(dk)
    if (bucket) bucket.dau = set.size
  }

  let newInstalls = 0
  for (const t0 of firstSeen.values()) {
    if (t0 >= since) newInstalls += 1
  }

  const featureStats = [...feat.values()]
    .map((s) => ({
      name: s.name,
      opens: s.opens,
      closes: s.closes,
      users: s.users.size,
      appOpens: s.appOpens,
      webOpens: s.webOpens,
      dwellTotalMs: s.dwell,
      dwellAvgMs: s.dwellN ? Math.round(s.dwell / s.dwellN) : 0,
      activeTotalMs: s.active,
      activeAvgMs: s.activeN ? Math.round(s.active / s.activeN) : 0
    }))
    .sort((a, b) => b.opens - a.opens)

  const catalog = FEATURE_CATALOG.map((c) => {
    const hit = featureStats.find((f) => f.name === c.key)
    return {
      key: c.key,
      label: c.label,
      surfaces: c.surfaces,
      opens: hit ? hit.opens : 0,
      users: hit ? hit.users : 0
    }
  })

  return {
    ok: true,
    days,
    generatedAt: now,
    totals: {
      downloads: records.length,
      downloadsAll: allRecords.length,
      downloadIps: ips.size,
      newInstalls,
      updates,
      activeUsers: active.size,
      appUsers: platforms.app.size,
      webUsers: platforms.web.size
    },
    daily: [...daily.values()],
    sessions: {
      count: sessions,
      totalMs: sessionDur,
      avgMs: sessions ? Math.round(sessionDur / sessions) : 0,
      activeTotalMs: sessionActive,
      avgActiveMs: sessionActiveN ? Math.round(sessionActive / sessionActiveN) : 0,
      activeSampleN: sessionActiveN
    },
    features: featureStats.map((f) => ({ name: f.name, count: f.opens })),
    featureStats,
    catalog,
    versions: [...versions.entries()]
      .map(([name, count]) => ({ name, count }))
      .sort((a, b) => b.count - a.count),
    channels: [...channels.entries()]
      .map(([name, count]) => ({ name, count }))
      .sort((a, b) => b.count - a.count),
    regions: []
  }
}

/** 生成供 AI 分析的中文 Markdown 报告（规则化线索 + 原始数据，AI 可直接基于全文给改进方案） */
function buildAnalyticsMarkdown(d) {
  const fmtDur = (ms) => {
    const s = Math.round((Number(ms) || 0) / 1000)
    if (s < 60) return s + ' 秒'
    const m = Math.floor(s / 60)
    if (m < 60) return m + ' 分 ' + (s % 60) + ' 秒'
    return Math.floor(m / 60) + ' 时 ' + (m % 60) + ' 分'
  }
  const lines = []
  lines.push('# 蛤蟆HAM宝典 · 用户使用分析报告')
  lines.push('')
  lines.push(`- 统计窗口：最近 ${d.days} 天`)
  lines.push(`- 生成时间：${new Date(d.generatedAt + 8 * 3600_000).toISOString().slice(0, 19).replace('T', ' ')}（北京时间）`)
  lines.push('- 数据口径：APP 匿名安装 ID + 网页匿名访客 ID；无账号身份关联；有效时长 = 前台且 30 秒内有交互的累计时间，停留时长 = 进入功能到离开的页面跨度。')
  lines.push('')
  lines.push('## 一、核心指标')
  lines.push('')
  lines.push('| 指标 | 数值 |')
  lines.push('| --- | ---: |')
  lines.push(`| 下载量（窗口内） | ${d.totals.downloads} |`)
  lines.push(`| 新增安装 | ${d.totals.newInstalls} |`)
  lines.push(`| 版本更新次数 | ${d.totals.updates} |`)
  lines.push(`| 活跃用户（去重） | ${d.totals.activeUsers}（APP ${d.totals.appUsers} / 网页 ${d.totals.webUsers}） |`)
  lines.push(`| 会话数 | ${d.sessions.count} |`)
  lines.push(`| 平均会话时长 | ${fmtDur(d.sessions.avgMs)} |`)
  lines.push(`| 平均有效时长 | ${fmtDur(d.sessions.avgActiveMs)}（样本 ${d.sessions.activeSampleN}） |`)
  lines.push(`| 独立下载 IP | ${d.totals.downloadIps} |`)
  lines.push('')

  lines.push('## 二、每日趋势')
  lines.push('')
  lines.push('| 日期 | 下载 | 新增 | DAU | 会话 | 有效时长 |')
  lines.push('| --- | ---: | ---: | ---: | ---: | ---: |')
  for (const b of d.daily) {
    lines.push(`| ${b.date} | ${b.downloads} | ${b.installs} | ${b.dau} | ${b.sessions} | ${fmtDur(b.activeMs)} |`)
  }
  lines.push('')

  lines.push('## 三、功能使用分析（按打开次数排序）')
  lines.push('')
  if (!d.featureStats.length) {
    lines.push('窗口内暂无功能埋点数据（旧版 APP 可能未上报功能事件）。')
  } else {
    lines.push('| 功能 | 打开 | 独立用户 | APP | 网页 | 平均停留 | 平均有效时长 |')
    lines.push('| --- | ---: | ---: | ---: | ---: | ---: | ---: |')
    for (const f of d.featureStats) {
      const label = FEATURE_CATALOG.find((c) => c.key === f.name)?.label || f.name
      lines.push(`| ${label}（${f.name}） | ${f.opens} | ${f.users} | ${f.appOpens} | ${f.webOpens} | ${fmtDur(f.dwellAvgMs)} | ${fmtDur(f.activeAvgMs)} |`)
    }
  }
  lines.push('')

  lines.push('## 四、功能覆盖与缺口（页面布局优化参考）')
  lines.push('')
  const unused = d.catalog.filter((c) => c.opens === 0)
  const low = d.catalog.filter((c) => c.opens > 0 && c.users <= 2)
  if (!unused.length && !low.length) {
    lines.push('窗口内目录中所有功能均有使用记录。')
  }
  if (unused.length) {
    lines.push('**窗口内零使用功能**（重点检查入口可见性/布局/命名，或评估是否下线）：')
    for (const c of unused) lines.push(`- ${c.label}（${c.key}，支持端：${c.surfaces.join('/')}）`)
    lines.push('')
  }
  if (low.length) {
    lines.push('**低渗透功能（独立用户 ≤ 2，建议关注引导与首屏布局）**：')
    for (const c of low) lines.push(`- ${c.label}（${c.key}）：打开 ${c.opens} / 用户 ${c.users}`)
    lines.push('')
  }
  const byDwell = [...d.featureStats].filter((f) => f.dwellAvgMs > 60_000).sort((a, b) => b.dwellAvgMs - a.dwellAvgMs).slice(0, 5)
  if (byDwell.length) {
    lines.push('**停留较久的功能（≥1 分钟，可能是高价值深度功能，也可能存在操作卡顿/找不到出口）**：')
    for (const f of byDwell) {
      const label = FEATURE_CATALOG.find((c) => c.key === f.name)?.label || f.name
      lines.push(`- ${label}：平均停留 ${fmtDur(f.dwellAvgMs)}，平均有效 ${fmtDur(f.activeAvgMs)}`)
    }
    lines.push('')
  }

  lines.push('## 五、版本与渠道')
  lines.push('')
  lines.push('版本分布：')
  for (const v of d.versions.slice(0, 10)) lines.push(`- ${v.name}：${v.count}`)
  if (!d.versions.length) lines.push('- 暂无数据')
  lines.push('')
  lines.push('下载渠道：')
  for (const c of d.channels.slice(0, 10)) lines.push(`- ${c.name}：${c.count}`)
  if (!d.channels.length) lines.push('- 暂无数据')
  lines.push('')

  lines.push('## 六、数据质量与口径说明')
  lines.push('')
  lines.push('- 埋点来自 APP 原生（installId）与网页（vid），匿名聚合，不含账号与训练内容。')
  lines.push('- 旧版 APP 仅上报 app_start/session_end，功能维度可能缺失；功能停留/有效时长需 V3.6.3 及以上版本。')
  lines.push('- 有效时长依赖前台交互采样，音频/纯观看场景可能低估，属正常口径偏差。')
  lines.push('')
  lines.push('## 七、给 AI 的分析提示')
  lines.push('')
  lines.push('请基于以上数据：1）指出用户最常用与最少用的功能并结合页面布局（入口层级、首屏位置、命名）解释可能原因；')
  lines.push('2）对比停留时长与有效时长，识别"挂着但未使用"或流程受阻的功能；3）给出可执行的信息架构/引导/交互改进清单（按影响面×实现成本排序）；')
  lines.push('4）结合版本分布判断旧版本占比与升级策略；5）如数据样本不足，请明确标注不确定性并建议补充采集的事件。')
  lines.push('')
  lines.push('> 本报告由系统按规则生成线索，结论需结合产品与真实用户反馈复核。')
  return lines.join('\n')
}

/** 网页版左下角「在线 / 累计访客」统计（按浏览器 vid 去重） */
const WEB_STATS_FILE = path.join(DATA_DIR, 'web-visitors.json')
/** 90 秒内有心跳视为在线（前端每 25 秒 ping 一次） */
const WEB_ONLINE_MS = 90_000
let webStats = { total: 0, visitors: {} }
try {
  const savedWeb = JSON.parse(await readFile(WEB_STATS_FILE, 'utf8'))
  if (savedWeb && typeof savedWeb === 'object') {
    webStats.total = Math.max(0, Number(savedWeb.total) || 0)
    if (savedWeb.visitors && typeof savedWeb.visitors === 'object' && !Array.isArray(savedWeb.visitors)) {
      webStats.visitors = savedWeb.visitors
    }
  }
} catch {
  // 首次运行无统计文件
}
let webStatsTimer = null
function saveWebStatsSoon() {
  if (webStatsTimer) return
  webStatsTimer = setTimeout(() => {
    webStatsTimer = null
    writeFile(WEB_STATS_FILE, JSON.stringify(webStats), { encoding: 'utf8', mode: 0o600 }).catch(() => {})
  }, 800)
  if (webStatsTimer.unref) webStatsTimer.unref()
}
function webStatsSnapshot(now = Date.now()) {
  let online = 0
  for (const seen of Object.values(webStats.visitors)) {
    if (now - Number(seen || 0) <= WEB_ONLINE_MS) online += 1
  }
  return { online, total: Math.max(0, Number(webStats.total) || 0) }
}

/** 彩云天气图层：凭证仅保存在服务端，默认关闭，由管理员用管理密码开启 */
const WEATHER_FILE = path.join(DATA_DIR, 'weather.json')
let weatherCfg = { caiyun: { enabled: false, appKey: '', appSecret: '', updatedAt: 0 } }
try {
  const savedWeather = JSON.parse(await readFile(WEATHER_FILE, 'utf8'))
  if (savedWeather && savedWeather.caiyun) {
    weatherCfg.caiyun = { ...weatherCfg.caiyun, ...savedWeather.caiyun }
  }
} catch {
  // 首次运行无配置文件
}
if (!weatherCfg.caiyun.appKey && process.env.CAIYUN_APP_KEY) weatherCfg.caiyun.appKey = process.env.CAIYUN_APP_KEY
if (!weatherCfg.caiyun.appSecret && process.env.CAIYUN_APP_SECRET) weatherCfg.caiyun.appSecret = process.env.CAIYUN_APP_SECRET

async function saveWeatherCfg() {
  await writeFile(WEATHER_FILE, JSON.stringify(weatherCfg), { encoding: 'utf8', mode: 0o600 })
}

/** 管理后台密码：默认 Hz@18601044023，可用 ADMIN_PASSWORD 覆盖 */
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || 'Hz@18601044023'

/** 账号鉴权模式：legacy（仅旧账号）| hybrid（旧账号 + HMA，默认）| hma（仅 HMA） */
const AUTH_MODE = (process.env.AUTH_MODE || 'hybrid').toLowerCase()
/** HMA 研习社账号服务地址（本机） */
const HMA_BASE = (process.env.HMA_BASE || 'http://127.0.0.1:8787').replace(/\/+$/, '')
/** 调用 HMA 内部接口的共享令牌 */
const CW_INTERNAL_TOKEN = process.env.CW_INTERNAL_TOKEN || ''
/** Bearer 校验结果缓存，减少对 HMA 的重复请求 */
const HMA_CACHE_TTL_MS = 60_000
const hmaCache = new Map()

/** admin token 有效期 2 小时，仅存内存（进程重启失效） */
const ADMIN_TTL_MS = 2 * 3600_000
const adminTokens = new Map()

// 目录仅服务账号可读写（Linux 生效，Windows 忽略）
await mkdir(DATA_DIR, { recursive: true, mode: 0o700 })
await mkdir(ACCOUNTS_DIR, { recursive: true, mode: 0o700 })

/** 删除超过保留期的同步记录，返回删除条数 */
async function cleanupExpired() {
  if (!TTL_MS) return 0
  const now = Date.now()
  let removed = 0
  const files = await readdir(DATA_DIR).catch(() => [])
  for (const name of files) {
    if (!name.endsWith('.json')) continue
    // 会员开关、兑换码、天气图层配置、网页访客统计不是同步记录，不参与过期清理
    if (name === 'member.json' || name === 'codes.json' || name === 'weather.json' || name === 'web-visitors.json') continue
    const file = path.join(DATA_DIR, name)
    try {
      const record = JSON.parse(await readFile(file, 'utf8'))
      if (now - Number(record.updatedAt || 0) > TTL_MS) {
        await unlink(file)
        removed += 1
      }
    } catch {
      // 损坏或无法解析的文件同样视为过期垃圾
      await unlink(file).catch(() => {})
      removed += 1
    }
  }
  return removed
}

/** 简单限流：每 IP 每分钟 60 次 */
const hits = new Map()
function rateLimited(ip) {
  const now = Date.now()
  const list = (hits.get(ip) || []).filter((t) => now - t < 60_000)
  list.push(now)
  hits.set(ip, list)
  return list.length > 60
}

const CORS = {
  'access-control-allow-origin': '*',
  'access-control-allow-methods': 'GET,POST,OPTIONS',
  'access-control-allow-headers': 'content-type,x-sync-token,x-coach-token,x-account-token,x-admin-token,authorization'
}

/**
 * 未命中计数：防止用短同步码暴力枚举。
 * 同一 IP 10 分钟内 15 次 404 → 封禁 10 分钟。
 */
const misses = new Map()

function blocked(ip) {
  const item = misses.get(ip)
  if (!item) return false
  if (item.until && Date.now() < item.until) return true
  if (item.until && Date.now() >= item.until) {
    misses.delete(ip)
  }
  return false
}

function noteMiss(ip) {
  const now = Date.now()
  const item = misses.get(ip) || { count: 0, since: now, until: 0 }
  if (now - item.since > 10 * 60_000) {
    item.count = 0
    item.since = now
  }
  item.count += 1
  if (item.count >= 15) item.until = now + 10 * 60_000
  misses.set(ip, item)
}

function noteHit(ip) {
  misses.delete(ip)
}

function tokenAllowed(req) {
  if (!SYNC_TOKEN) return true
  return req.headers['x-sync-token'] === SYNC_TOKEN
}

function coachAllowed(req) {
  if (!COACH_TOKEN) return true
  return req.headers['x-coach-token'] === COACH_TOKEN
}

// —— 账号云同步：用户名 + 密码，密码只存 scrypt 哈希，token 登录后签发 ——

const USER_RE = /^[A-Za-z0-9_]{3,20}$/
const PASS_MIN = 6
const PASS_MAX = 64

/** 用户名 → 固定长度的文件 ID，避免中文/大小写/路径注入问题 */
function accountId(username) {
  return createHash('sha256')
    .update('cw:' + username.toLowerCase())
    .digest('hex')
    .slice(0, 24)
}

function hashPassword(password, salt) {
  return scryptSync(password, salt, 64).toString('hex')
}

function hashToken(token) {
  return createHash('sha256').update(token).digest('hex')
}

function sameHash(a, b) {
  const x = Buffer.from(String(a), 'hex')
  const y = Buffer.from(String(b), 'hex')
  return x.length === y.length && timingSafeEqual(x, y)
}

function accountFile(id) {
  return path.join(ACCOUNTS_DIR, `${id}.json`)
}

async function readAccount(id) {
  try {
    return JSON.parse(await readFile(accountFile(id), 'utf8'))
  } catch {
    return null
  }
}

async function writeAccount(record) {
  await writeFile(accountFile(record.id), JSON.stringify(record), {
    encoding: 'utf8',
    mode: 0o600
  })
}

/** 解析 x-account-token（id.secret），命中返回账号记录，否则 null */
async function accountFromRequest(req) {
  const raw = String(req.headers['x-account-token'] || '').trim()
  const dot = raw.indexOf('.')
  if (dot <= 0) return null
  const id = raw.slice(0, dot)
  if (!/^[a-f0-9]{24}$/.test(id)) return null
  const record = await readAccount(id)
  if (!record || !Array.isArray(record.tokens)) return null
  const want = hashToken(raw)
  if (!record.tokens.some((t) => sameHash(t, want))) return null
  return record
}

/** 注册 / 登录成功后签发 token：id.secret，只存 secret 的哈希 */
function issueToken(record) {
  const token = `${record.id}.${randomBytes(32).toString('hex')}`
  record.tokens = [hashToken(token), ...(record.tokens || [])].slice(0, 5)
  return token
}

/** 校验备份结构，账号与同步码共用 */
function validPayload(payload) {
  return Boolean(payload && typeof payload === 'object' && payload.prefs)
}

// —— HMA 研习社账号：由 HMA 校验 Bearer，CW 只托管备份 ——

function bearerOf(req) {
  const header = String(req.headers.authorization || '')
  return header.startsWith('Bearer ') ? header.slice(7).trim() : ''
}

/** 调用 HMA 接口，返回 { status, data }；网络异常向上抛出 */
async function hmaFetch(pathname, { token = '', internal = false, method = 'GET', body } = {}) {
  const headers = {}
  if (token) headers.authorization = `Bearer ${token}`
  if (internal) headers['x-internal-token'] = CW_INTERNAL_TOKEN
  if (body !== undefined) headers['content-type'] = 'application/json'
  const resp = await fetch(`${HMA_BASE}${pathname}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(5000)
  })
  let data = null
  try {
    data = await resp.json()
  } catch {
    data = null
  }
  return { status: resp.status, data }
}

/** 用 Bearer 向 HMA 换取用户（成功缓存 60 秒，失败缓存 10 秒） */
async function hmaUserFromRequest(req) {
  const token = bearerOf(req)
  if (!token) return null
  const key = hashToken(token)
  const cached = hmaCache.get(key)
  if (cached && cached.expiresAt > Date.now()) return cached.user

  let user = null
  try {
    const { status, data } = await hmaFetch('/api/me', { token })
    if (status === 200 && data?.code === 0 && data?.data?.id) {
      user = {
        id: String(data.data.id),
        username: String(data.data.username || ''),
        memberUntil: Number(data.data.memberUntil || 0)
      }
    }
  } catch {
    user = null
  }
  hmaCache.set(key, {
    expiresAt: Date.now() + (user ? HMA_CACHE_TTL_MS : 10_000),
    user
  })
  if (hmaCache.size > 5000) {
    const now = Date.now()
    for (const [k, v] of hmaCache) if (v.expiresAt <= now) hmaCache.delete(k)
  }
  return user
}

/** 统一身份：优先 Bearer（HMA），其次旧版 x-account-token */
async function identityFromRequest(req) {
  const hma = await hmaUserFromRequest(req)
  if (hma) {
    return { kind: 'hma', id: hma.id, username: hma.username, memberUntil: hma.memberUntil }
  }
  const record = await accountFromRequest(req)
  if (record) {
    return {
      kind: 'legacy',
      id: record.id,
      username: record.username,
      memberUntil: Number(record.memberUntil || 0),
      record
    }
  }
  return null
}

/** HMA 账号备份：文件名即 HMA 用户 UUID */
async function readHmaAccount(id) {
  try {
    return JSON.parse(await readFile(accountFile(id), 'utf8'))
  } catch {
    return null
  }
}

async function writeHmaAccount(id, username, payload) {
  const updatedAt = Date.now()
  await writeFile(accountFile(id), JSON.stringify({ id, username, payload, updatedAt }), {
    encoding: 'utf8',
    mode: 0o600
  })
  return updatedAt
}

// —— 会员开关与管理后台 ——

async function readMemberConfig() {
  try {
    const cfg = JSON.parse(await readFile(MEMBER_FILE, 'utf8'))
    return {
      enabled: Boolean(cfg.enabled),
      price: Number(cfg.price) || DEFAULT_MEMBER.price,
      updatedAt: Number(cfg.updatedAt || 0)
    }
  } catch {
    return { ...DEFAULT_MEMBER }
  }
}

async function writeMemberConfig(cfg) {
  await writeFile(MEMBER_FILE, JSON.stringify(cfg), { encoding: 'utf8', mode: 0o600 })
}

/**
 * 会员功能统一门控。
 * - 总开关关闭（会员功能未正式开放）：登录用户全部免费；
 * - 总开关开启：需有效会员。非会员在缓存未命中时向 HMA 实时复核一次，
 *   避免兑换码开通后被 60s 身份缓存误拦；HMA 故障时沿用缓存结果。
 * 返回 { blocked, cfg, identity, active, until }；blocked 时已写出响应。
 */
async function memberGate(req, res) {
  const cfg = await readMemberConfig()
  const identity = await identityFromRequest(req)
  if (!identity) {
    send(res, 401, { ok: false, code: 'unauthorized', error: '登录已失效，请重新登录' })
    return { blocked: true, cfg, identity: null, active: false, until: 0 }
  }
  let until = Number(identity.memberUntil) || 0
  let active = until > Date.now()
  if (cfg.enabled && !active && identity.kind === 'hma') {
    try {
      const live = await hmaFetch('/api/member/status', { token: bearerOf(req) })
      if (live.status === 200 && live.data?.code === 0) {
        until = Number(live.data.data?.until) || 0
        active = until > Date.now()
      }
    } catch {
      // 实时复核失败时沿用 /api/me 缓存中的会员到期时间
    }
  }
  if (cfg.enabled && !active) {
    send(res, 403, {
      ok: false,
      code: 'member_required',
      error: '该功能为会员功能，开通会员后即可使用'
    })
    return { blocked: true, cfg, identity, active: false, until }
  }
  return { blocked: false, cfg, identity, active, until }
}

/** 常量时间字符串比较，避免时序侧信道 */
function sameText(a, b) {
  const x = createHash('sha256').update(String(a)).digest()
  const y = createHash('sha256').update(String(b)).digest()
  return timingSafeEqual(x, y)
}

function adminAuthed(req) {
  const token = String(req.headers['x-admin-token'] || '').trim()
  const until = adminTokens.get(token)
  if (!until) return false
  if (Date.now() > until) {
    adminTokens.delete(token)
    return false
  }
  return true
}

/** 给账号续期（days=0 表示取消），返回新的到期时间 */
function grantMember(record, days) {
  if (days <= 0) {
    record.memberUntil = 0
    return 0
  }
  const base = Math.max(Date.now(), Number(record.memberUntil) || 0)
  record.memberUntil = base + days * 86_400_000
  return record.memberUntil
}

// —— 兑换码（卡密）：支付接入前的权益开通方式 ——

const CODE_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'

async function readCodes() {
  try {
    const obj = JSON.parse(await readFile(CODES_FILE, 'utf8'))
    return obj && typeof obj === 'object' ? obj : {}
  } catch {
    return {}
  }
}

async function writeCodes(codes) {
  await writeFile(CODES_FILE, JSON.stringify(codes), { encoding: 'utf8', mode: 0o600 })
}

function newRedeemCode() {
  let out = ''
  for (let i = 0; i < 12; i++) out += CODE_ALPHABET[randomInt(CODE_ALPHABET.length)]
  return out
}

/** 用户输入容错：去掉空格、横线与大小写差异 */
function normalizeCode(raw) {
  return String(raw || '').toUpperCase().replace(/[^A-Z0-9]/g, '')
}

// —— 站点公告：网站公告（公开） / 会员公告（仅登录会员可见） ——

const NOTICE_FILE = path.join(DATA_DIR, 'notices.json')
const NOTICE_SCOPES = new Set(['site', 'member'])
const NOTICE_LEVELS = new Set(['info', 'important', 'warning'])

async function readNotices() {
  try {
    const raw = JSON.parse(await readFile(NOTICE_FILE, 'utf8'))
    return Array.isArray(raw?.items) ? raw.items : []
  } catch {
    return []
  }
}

async function writeNotices(items) {
  await writeFile(NOTICE_FILE, JSON.stringify({ items, updatedAt: Date.now() }), {
    encoding: 'utf8',
    mode: 0o600
  })
}

/** 是否在展示期内：启用 + 已到开始时间 + 未过结束时间（0 表示不限） */
function noticeActive(item, stamp) {
  if (!item || !item.enabled) return false
  const start = Number(item.startAt) || 0
  const end = Number(item.endAt) || 0
  if (start && start > stamp) return false
  if (end && end <= stamp) return false
  return true
}

function publicNotice(item) {
  return {
    id: String(item.id || ''),
    scope: item.scope === 'member' ? 'member' : 'site',
    level: NOTICE_LEVELS.has(item.level) ? item.level : 'info',
    text: String(item.text || ''),
    createdAt: Number(item.createdAt) || 0,
    startAt: Number(item.startAt) || 0,
    endAt: Number(item.endAt) || 0
  }
}

// —— 更新公告弹窗：后台编写发布，前端按 id 仅弹一次 ——

const UPDATES_FILE = path.join(DATA_DIR, 'updates.json')
const UPDATE_TITLE_MAX = 100
const UPDATE_CONTENT_MAX = 3000
const UPDATE_VERSION_MAX = 30

async function readUpdates() {
  try {
    const raw = JSON.parse(await readFile(UPDATES_FILE, 'utf8'))
    return Array.isArray(raw?.items) ? raw.items : []
  } catch {
    return []
  }
}

async function writeUpdates(items) {
  await writeFile(UPDATES_FILE, JSON.stringify({ items, updatedAt: Date.now() }), {
    encoding: 'utf8',
    mode: 0o600
  })
}

function publicUpdate(item) {
  return {
    id: String(item.id || ''),
    title: String(item.title || ''),
    content: String(item.content || ''),
    version: String(item.version || ''),
    publishedAt: Number(item.publishedAt) || Number(item.createdAt) || 0
  }
}

/** 最新一条已发布公告（发布时旧公告自动停用，保证全局唯一） */
function latestPublishedUpdate(items) {
  return items
    .filter((item) => item && item.enabled)
    .sort((a, b) => (Number(b.publishedAt) || 0) - (Number(a.publishedAt) || 0))[0] || null
}

function sortUpdates(items) {
  return items.sort((a, b) =>
    (Number(b.publishedAt) || Number(b.createdAt) || 0) -
    (Number(a.publishedAt) || Number(a.createdAt) || 0))
}

// —— 通联电子日志：会员云端备份（按账号隔离，按记录 updatedAt 合并） ——

const LOGS_DIR = path.join(DATA_DIR, 'logs')
const LOG_SYNC_BODY_MAX = 2 * 1024 * 1024
const LOG_MAX_RECORDS = 5000
const LOG_FIELD_MAX = 3000
const LOG_TOMBSTONE_TTL = 30 * 24 * 3600 * 1000

const LOG_STRING_FIELDS = [
  'date', 'time', 'call', 'freq', 'mode', 'rstSent', 'rstRcvd',
  'pwrSent', 'pwrRcvd', 'qth', 'rig', 'ant', 'wx', 'remark'
]

async function readLogBook(accountId) {
  const file = path.join(LOGS_DIR, `${accountId}.json`)
  try {
    const raw = JSON.parse(await readFile(file, 'utf8'))
    return {
      items: Array.isArray(raw?.items) ? raw.items : [],
      tombstones: Array.isArray(raw?.tombstones) ? raw.tombstones : [],
      updatedAt: Number(raw?.updatedAt) || 0
    }
  } catch {
    return { items: [], tombstones: [], updatedAt: 0 }
  }
}

async function writeLogBook(accountId, book) {
  await mkdir(LOGS_DIR, { recursive: true })
  await writeFile(
    path.join(LOGS_DIR, `${accountId}.json`),
    JSON.stringify({
      items: book.items,
      tombstones: book.tombstones,
      updatedAt: Date.now()
    }),
    { encoding: 'utf8', mode: 0o600 }
  )
}

/** 清洗单条日志；非法 id 或呼号缺失返回 null */
function sanitizeLogRecord(raw) {
  if (!raw || typeof raw !== 'object') return null
  const id = String(raw.id || '').trim()
  if (!/^[A-Za-z0-9_-]{4,64}$/.test(id)) return null
  const record = { id, updatedAt: Number(raw.updatedAt) || 0 }
  for (const field of LOG_STRING_FIELDS) {
    record[field] = String(raw[field] ?? '').slice(0, LOG_FIELD_MAX)
  }
  if (!record.call) return null
  record.qslSent = Boolean(raw.qslSent)
  record.qslRcvd = Boolean(raw.qslRcvd)
  record.deleted = Boolean(raw.deleted)
  return record
}

/** 墓碑仅保留 30 天 */
function pruneTombstones(tombstones) {
  const cutoff = Date.now() - LOG_TOMBSTONE_TTL
  return tombstones.filter((t) => Number(t?.updatedAt) > cutoff)
}

// —— 电子 QSL 卡片交换（资料 / 卡面 / 交换单 / 公开确认 / QRZ BYOK）——
// 数据全部落在 data/qsl/ 子目录，不参与顶层 *.json 的过期清理。

const QSL_DIR = path.join(DATA_DIR, 'qsl')
const QSL_PROFILES_DIR = path.join(QSL_DIR, 'profiles')
const QSL_EX_DIR = path.join(QSL_DIR, 'exchanges')
const QSL_INBOX_DIR = path.join(QSL_DIR, 'inbox')
const QSL_CARDS_DIR = path.join(QSL_DIR, 'cards')
const QSL_MEDIA_DIR = path.join(QSL_DIR, 'media')
const QSL_KEYS_DIR = path.join(QSL_DIR, 'keys')
const QSL_LICENSE_DIR = path.join(QSL_DIR, 'licenses')
const QSL_SECRET_FILE = path.join(QSL_DIR, 'secret.key')
const QSL_TOKENS_FILE = path.join(QSL_DIR, 'tokens.json')
const QSL_QRZ_CACHE_FILE = path.join(QSL_DIR, 'qrz-cache.json')
const QSL_QSO_INDEX_FILE = path.join(QSL_DIR, 'qso-index.json')

const QSL_CALL_RE = /^[A-Z0-9]{3,10}$/
const QSL_GRID_RE = /^[A-Z0-9]{0,6}$/
const QSL_TEMPLATE_IDS = new Set(['frog', 'classic', 'dark', 'minimal'])
const QSL_CARD_MAX = 2 * 1024 * 1024
const QSL_USER_QUOTA = 20 * 1024 * 1024
const QSL_SEND_DAILY = 30
const QSL_TOKEN_TTL_MS = 90 * 86_400_000
const QSL_QRZ_CACHE_TTL = 24 * 3600_000

for (const dir of [
  QSL_DIR, QSL_PROFILES_DIR, QSL_EX_DIR, QSL_INBOX_DIR, QSL_CARDS_DIR,
  QSL_MEDIA_DIR, QSL_KEYS_DIR, QSL_LICENSE_DIR
]) {
  await mkdir(dir, { recursive: true, mode: 0o700 }).catch(() => {})
}

function qslNormCall(raw) {
  return String(raw || '').toUpperCase().trim().split('/')[0].replace(/[^A-Z0-9]/g, '')
}
function qslId(prefix) {
  return prefix + randomBytes(12).toString('hex')
}

async function qslReadJson(file, fallback) {
  try {
    return JSON.parse(await readFile(file, 'utf8'))
  } catch {
    return fallback
  }
}
async function qslWriteJson(file, obj) {
  await writeFile(file, JSON.stringify(obj), { encoding: 'utf8', mode: 0o600 })
}

function qslStr(value, max) {
  return String(value ?? '').trim().slice(0, max)
}

/** 清洗并校验卡片资料；非法呼号返回 null */
function sanitizeQslProfile(body, prev = null) {
  prev = prev || {}
  const callsign = qslNormCall(body?.callsign ?? prev.callsign)
  if (!QSL_CALL_RE.test(callsign)) return null
  const templateId = QSL_TEMPLATE_IDS.has(body?.templateId)
    ? body.templateId
    : (QSL_TEMPLATE_IDS.has(prev.templateId) ? prev.templateId : 'frog')
  const cardId = /^qcard_[a-f0-9]{24}$/.test(String(body?.cardId || '')) ? body.cardId : ''
  return {
    callsign,
    name: qslStr(body?.name ?? prev.name, 60),
    qth: qslStr(body?.qth ?? prev.qth, 80),
    grid: qslStr(body?.grid ?? prev.grid, 8).toUpperCase(),
    rig: qslStr(body?.rig ?? prev.rig, 60),
    antenna: qslStr(body?.antenna ?? prev.antenna, 60),
    slogan: qslStr(body?.slogan ?? prev.slogan, 120),
    publicCard: Boolean(body?.publicCard ?? prev.publicCard),
    templateId,
    cardId,
    // 认证徽章只能由审核流写入，用户资料编辑不可篡改
    verified: Boolean(prev.verified),
    verifiedType: prev.verified ? (prev.verifiedType || '') : '',
    verifiedAt: Number(prev.verifiedAt) || 0,
    updatedAt: Date.now()
  }
}

async function readQslProfile(uid) {
  if (!uid) return null
  return qslReadJson(path.join(QSL_PROFILES_DIR, `${uid}.json`), null)
}
async function writeQslProfile(uid, profile) {
  await qslWriteJson(path.join(QSL_PROFILES_DIR, `${uid}.json`), profile)
}

/** 按呼号找资料（用于站内投递 / 公开主页） */
async function findQslProfileByCall(call) {
  const target = qslNormCall(call)
  if (!target) return null
  let names = []
  try {
    names = await readdir(QSL_PROFILES_DIR)
  } catch {
    return null
  }
  for (const name of names) {
    if (!name.endsWith('.json')) continue
    const p = await qslReadJson(path.join(QSL_PROFILES_DIR, name), null)
    if (p && qslNormCall(p.callsign) === target) return { uid: name.slice(0, -5), ...p }
  }
  return null
}

/** 公开资料字段（不暴露任何隐私字段） */
function qslPublicProfile(p) {
  if (!p) return null
  return {
    callsign: p.callsign,
    name: p.name,
    qth: p.qth,
    grid: p.grid,
    rig: p.rig,
    antenna: p.antenna,
    slogan: p.slogan,
    templateId: p.templateId,
    verified: Boolean(p.verified),
    verifiedType: p.verified ? (p.verifiedType || '') : ''
  }
}

async function readQslCard(cardId) {
  if (!/^qcard_[a-f0-9]{24}$/.test(String(cardId || ''))) return null
  return qslReadJson(path.join(QSL_CARDS_DIR, `${cardId}.json`), null)
}

/** 用户媒体目录总字节数 */
async function qslUserMediaSize(uid) {
  const dir = path.join(QSL_MEDIA_DIR, uid)
  let total = 0
  let names = []
  try {
    names = await readdir(dir)
  } catch {
    return { total: 0, count: 0 }
  }
  for (const name of names) {
    try {
      const st = await stat(path.join(dir, name))
      if (st.isFile()) total += st.size
    } catch {}
  }
  return { total, count: names.length }
}

function sniffImage(buf) {
  if (!Buffer.isBuffer(buf) || buf.length < 12) return ''
  if (buf[0] === 0xff && buf[1] === 0xd8 && buf[2] === 0xff) return 'image/jpeg'
  if (buf.subarray(0, 8).equals(Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]))) return 'image/png'
  if (buf.subarray(0, 4).toString('ascii') === 'RIFF' && buf.subarray(8, 12).toString('ascii') === 'WEBP') return 'image/webp'
  return ''
}

function readRawBody(req, maxBytes) {
  return new Promise((resolve, reject) => {
    let size = 0
    const chunks = []
    req.on('data', (chunk) => {
      size += chunk.length
      if (size > maxBytes) {
        reject(new Error('图片过大'))
        req.destroy()
        return
      }
      chunks.push(chunk)
    })
    req.on('end', () => resolve(Buffer.concat(chunks)))
    req.on('error', reject)
  })
}

// —— 交换单 ——
async function readExchange(id) {
  if (!/^qex_[a-f0-9]{24}$/.test(String(id || ''))) return null
  return qslReadJson(path.join(QSL_EX_DIR, `${id}.json`), null)
}
async function writeExchange(ex) {
  await qslWriteJson(path.join(QSL_EX_DIR, `${ex.id}.json`), ex)
}

async function readInboxIndex(uid) {
  return qslReadJson(path.join(QSL_INBOX_DIR, `${uid}.json`), { incoming: [], outgoing: [] })
}
async function writeInboxIndex(uid, idx) {
  await qslWriteJson(path.join(QSL_INBOX_DIR, `${uid}.json`), idx)
}

async function readTokenIndex() {
  return qslReadJson(QSL_TOKENS_FILE, {})
}
async function writeTokenIndex(idx) {
  await qslWriteJson(QSL_TOKENS_FILE, idx)
}

async function readQsoIndex() {
  return qslReadJson(QSL_QSO_INDEX_FILE, {})
}
async function writeQsoIndex(idx) {
  await qslWriteJson(QSL_QSO_INDEX_FILE, idx)
}

function qslSanitizeQso(body) {
  const b = body && typeof body === 'object' ? body : {}
  return {
    toCall: qslNormCall(b.toCall),
    date: qslStr(b.date, 12),
    time: qslStr(b.time, 8),
    freq: qslStr(b.freq, 16),
    band: qslStr(b.band, 12),
    mode: qslStr(b.mode, 20),
    rstSent: qslStr(b.rstSent, 8),
    rstRcvd: qslStr(b.rstRcvd, 8),
    qth: qslStr(b.qth, 80),
    country: qslStr(b.country, 60)
  }
}

/** 交换单对外摘要 */
function exchangeSummary(ex) {
  if (!ex) return null
  return {
    id: ex.id,
    qsoId: ex.qsoId || '',
    fromCall: ex.fromCall,
    toCall: ex.toCall,
    toUserId: ex.toUserId || '',
    channel: ex.channel,
    status: ex.status,
    cardId: ex.cardId,
    qso: ex.qso,
    recipient: ex.recipient || null,
    hasToken: Boolean(ex.tokenHash),
    createdAt: ex.createdAt,
    confirmedAt: ex.confirmedAt || 0,
    declinedAt: ex.declinedAt || 0,
    incomingReadAt: ex.incomingReadAt || 0
  }
}

/** 收件箱列表（含未读数） */
async function listForUser(uid) {
  const idx = await readInboxIndex(uid)
  const ids = [...(idx.incoming || []), ...(idx.outgoing || [])]
  const seen = new Set()
  const items = []
  for (const id of ids) {
    if (seen.has(id)) continue
    seen.add(id)
    const ex = await readExchange(id)
    if (!ex) continue
    items.push(exchangeSummary(ex))
  }
  items.sort((a, b) => b.createdAt - a.createdAt)
  const unread = items.filter((e) => e.status === 'sent' && !e.incomingReadAt && e.toUserId === uid).length
  return { items: items.slice(0, 200), unread }
}

/** 仅当云端日志簿已存在时联动 QSL 标志（不替非会员创建云端日志） */
async function touchLogQsl(uid, qsoId, field, value) {
  if (!uid || !qsoId) return
  const file = path.join(LOGS_DIR, `${uid}.json`)
  let book
  try {
    book = JSON.parse(await readFile(file, 'utf8'))
  } catch {
    return
  }
  if (!Array.isArray(book.items)) return
  let changed = false
  for (const r of book.items) {
    if (r.id === qsoId && r[field] !== value) {
      r[field] = value
      r.updatedAt = Math.max(Number(r.updatedAt) || 0, Date.now())
      changed = true
    }
  }
  if (changed) await writeLogBook(uid, book)
}

// —— QRZ BYOK：AES-256-GCM 加密存储用户自己的凭据 ——
let qslSecretCache = null
async function qslSecret() {
  if (qslSecretCache) return qslSecretCache
  try {
    const raw = await readFile(QSL_SECRET_FILE)
    qslSecretCache = Buffer.from(raw.toString('hex'), 'hex')
  } catch {
    const key = randomBytes(32)
    await writeFile(QSL_SECRET_FILE, key.toString('hex'), { encoding: 'utf8', mode: 0o600 })
    qslSecretCache = key
  }
  return qslSecretCache
}
function qslEncrypt(obj, key) {
  const iv = randomBytes(12)
  const cipher = createCipheriv('aes-256-gcm', key, iv)
  const data = Buffer.concat([cipher.update(JSON.stringify(obj), 'utf8'), cipher.final()])
  return `${iv.toString('base64')}.${cipher.getAuthTag().toString('base64')}.${data.toString('base64')}`
}
function qslDecrypt(text, key) {
  const [ivB64, tagB64, dataB64] = String(text).split('.')
  const decipher = createDecipheriv('aes-256-gcm', key, Buffer.from(ivB64, 'base64'))
  decipher.setAuthTag(Buffer.from(tagB64, 'base64'))
  return JSON.parse(Buffer.concat([decipher.update(Buffer.from(dataB64, 'base64')), decipher.final()]).toString('utf8'))
}
async function readQrzKey(uid) {
  const rec = await qslReadJson(path.join(QSL_KEYS_DIR, `${uid}.json`), null)
  if (!rec?.enc) return null
  try {
    return qslDecrypt(rec.enc, await qslSecret())
  } catch {
    return null
  }
}

function xmlTag(xml, tag) {
  const m = xml.match(new RegExp(`<${tag}[^>]*>([^<]*)</${tag}>`))
  return m ? m[1].trim() : ''
}

/** 调用 QRZ.com XML API（用户自己的订阅凭据），成功结果缓存 24h */
async function qrzComLookup(username, password, call) {
  const cache = await qslReadJson(QSL_QRZ_CACHE_FILE, {})
  const cached = cache[call]
  if (cached && Date.now() - Number(cached.at) < QSL_QRZ_CACHE_TTL) return cached.data
  const url = `https://xmldata.qrz.com/xml/current/?username=${encodeURIComponent(username)}&password=${encodeURIComponent(password)}&agent=HAMTOOL`
  const resp = await fetch(url, { signal: AbortSignal.timeout(8000) })
  const xml = await resp.text()
  const valid = xmlTag(xml, 'Valid')
  if (valid !== 'true') {
    const error = xmlTag(xml, 'Error') || 'QRZ 查询失败，请检查账号订阅状态'
    return { error }
  }
  const data = {
    call: qslNormCall(xmlTag(xml, 'call') || call),
    country: xmlTag(xml, 'country'),
    lat: xmlTag(xml, 'lat'),
    lon: xmlTag(xml, 'lon'),
    grid: xmlTag(xml, 'grid'),
    fname: xmlTag(xml, 'fname'),
    name: xmlTag(xml, 'name'),
    addr1: xmlTag(xml, 'addr1'),
    addr2: xmlTag(xml, 'addr2'),
    zip: xmlTag(xml, 'zip'),
    email: xmlTag(xml, 'email'),
    qsl: xmlTag(xml, 'qsl')
  }
  cache[call] = { at: Date.now(), data }
  await qslWriteJson(QSL_QRZ_CACHE_FILE, cache).catch(() => {})
  return data
}

// —— 执照认证（人工审核状态机；后端强制门禁，前端隐藏入口无效）——
const QSL_LICENSE_RE = /^[A-Z0-9]{4,24}$/
const QSL_LICENSE_STATUS = new Set(['pending', 'approved', 'rejected', 'needs_more', 'withdrawn'])
/** 审核完成后原图保留 30 天再删；待审核图片 7 天未提交清理 */
const QSL_LICENSE_IMAGE_KEEP_MS = 30 * 86_400_000
const QSL_LICENSE_TMP_TTL_MS = 7 * 86_400_000
const QSL_LICENSE_TYPES = new Set(['A', 'B', 'C', 'M', 'other'])

function qslLicenseFile(uid) {
  return path.join(QSL_LICENSE_DIR, `${uid}.json`)
}
async function readLicense(uid) {
  if (!uid) return null
  return qslReadJson(qslLicenseFile(uid), null)
}
async function writeLicense(rec) {
  await qslWriteJson(qslLicenseFile(rec.uid), rec)
}
/** 管理员按申请 ID 查找（记录按 uid 一文件，数据量小可扫描） */
async function findLicenseById(id) {
  if (!/^qlic_[a-f0-9]{24}$/.test(String(id || ''))) return null
  let names = []
  try {
    names = await readdir(QSL_LICENSE_DIR)
  } catch {
    return null
  }
  for (const name of names) {
    if (!name.endsWith('.json')) continue
    const rec = await qslReadJson(path.join(QSL_LICENSE_DIR, name), null)
    if (rec?.id === id) return rec
  }
  return null
}

/** 证号归一化用于唯一性比对（去空格/连字符，大写） */
function qslLicenseNoKey(raw) {
  return String(raw || '').toUpperCase().replace(/[^A-Z0-9]/g, '')
}

/** 按证号查找其他用户的有效申请（pending/approved/needs_more），防止一证多号 */
async function findLicenseByNo(licenseNo, exceptUid = '') {
  const key = qslLicenseNoKey(licenseNo)
  if (!key) return null
  let names = []
  try {
    names = await readdir(QSL_LICENSE_DIR)
  } catch {
    return null
  }
  for (const name of names) {
    if (!name.endsWith('.json')) continue
    const rec = await qslReadJson(path.join(QSL_LICENSE_DIR, name), null)
    if (!rec || rec.uid === exceptUid) continue
    if (!['pending', 'approved', 'needs_more'].includes(rec.status)) continue
    if (qslLicenseNoKey(rec.licenseNo) === key) return rec
  }
  return null
}

function licenseMimeOf(file) {
  const ext = path.extname(String(file || '')).toLowerCase()
  if (ext === '.png') return 'image/png'
  if (ext === '.webp') return 'image/webp'
  return 'image/jpeg'
}

function qslLicenseView(rec, { includeImageMeta = false, includeUid = false } = {}) {
  if (!rec) return null
  const out = {
    id: rec.id,
    callsign: rec.callsign,
    name: rec.name,
    licenseNo: rec.licenseNo,
    licenseType: rec.licenseType,
    issuedBy: rec.issuedBy,
    status: rec.status,
    note: rec.note || '',
    submittedAt: rec.submittedAt,
    reviewedAt: rec.reviewedAt || 0,
    reviewedByName: rec.reviewedByName || '',
    imageDeleted: Boolean(rec.imageDeleted),
    hasImage: Boolean(rec.image) && !rec.imageDeleted,
    history: rec.history || []
  }
  if (includeImageMeta) out.image = rec.image
  if (includeUid) out.uid = rec.uid
  return out
}

function appendLicenseAudit(entry) {
  const line = JSON.stringify({ at: Date.now(), ...entry })
  return appendFile(path.join(QSL_DIR, 'license-audit.log'), line + '\n', { mode: 0o600 }).catch(() => {})
}

/** 读取审计日志最后 N 行（管理员查询；日志只追加，读尾部即可） */
async function readLicenseAudit(limit = 200) {
  let raw
  try {
    raw = await readFile(path.join(QSL_DIR, 'license-audit.log'), 'utf8')
  } catch {
    return []
  }
  const lines = raw.split('\n').filter(Boolean).slice(-limit)
  return lines.map((line) => {
    try {
      return JSON.parse(line)
    } catch {
      return { raw: line }
    }
  }).reverse()
}

/** 审核结论 → 资料认证徽章（后端唯一门禁点） */
async function applyLicenseVerdict(uid, approved, licenseType) {
  const profile = await readQslProfile(uid)
  if (!profile) return
  profile.verified = approved
  profile.verifiedType = approved ? (QSL_LICENSE_TYPES.has(licenseType) ? licenseType : '') : ''
  profile.verifiedAt = approved ? Date.now() : 0
  await writeQslProfile(uid, profile)
}

/** 清理到期执照原图与孤儿临时图；元数据保留（imageDeleted=true） */
async function sweepLicenseImages() {
  let files = []
  try {
    files = await readdir(QSL_LICENSE_DIR)
  } catch {
    return
  }
  const now = Date.now()
  for (const name of files) {
    if (!name.endsWith('.json')) continue
    const rec = await qslReadJson(path.join(QSL_LICENSE_DIR, name), null)
    if (!rec) continue
    if (rec.image && !rec.imageDeleted && rec.imageDeleteAt && Number(rec.imageDeleteAt) < now) {
      await unlink(path.join(QSL_LICENSE_DIR, rec.image)).catch(() => {})
      rec.imageDeleted = true
      rec.image = ''
      rec.history.push({ at: now, action: 'image_purged' })
      await writeLicense(rec)
    }
  }
  // 孤儿临时图（未提交的上传）
  for (const name of files) {
    if (!/\.(jpe?g|png|webp)$/i.test(name)) continue
    const st = await stat(path.join(QSL_LICENSE_DIR, name)).catch(() => null)
    if (st && now - st.mtimeMs > QSL_LICENSE_TMP_TTL_MS) {
      await unlink(path.join(QSL_LICENSE_DIR, name)).catch(() => {})
    }
  }
}
setInterval(() => { sweepLicenseImages().catch(() => {}) }, 6 * 3600_000).unref()
sweepLicenseImages().catch(() => {})

// —— 站长信箱：用户来信 + 后台回信 ——

const INBOX_FILE = path.join(DATA_DIR, 'inbox.json')
const INBOX_MAX = 1000

async function readInbox() {
  try {
    const raw = JSON.parse(await readFile(INBOX_FILE, 'utf8'))
    return Array.isArray(raw?.items) ? raw.items : []
  } catch {
    return []
  }
}

async function writeInbox(items) {
  await writeFile(INBOX_FILE, JSON.stringify({ items, updatedAt: Date.now() }), {
    encoding: 'utf8',
    mode: 0o600
  })
}

/** 来信编号：IN + 6 位易读字符，用户凭编号查回信 */
function newInboxId(items) {
  const used = new Set(items.map((item) => String(item.id || '').toUpperCase()))
  for (let i = 0; i < 80; i++) {
    let id = 'IN'
    for (let n = 0; n < 6; n++) id += CODE_ALPHABET[randomInt(CODE_ALPHABET.length)]
    if (!used.has(id)) return id
  }
  return 'IN' + Date.now().toString(36).toUpperCase().slice(-6)
}

function publicInbox(item) {
  return {
    id: String(item.id || ''),
    name: String(item.name || ''),
    subject: String(item.subject || ''),
    content: String(item.content || ''),
    createdAt: Number(item.createdAt) || 0,
    status: String(item.status || 'new'),
    replies: (Array.isArray(item.replies) ? item.replies : []).map((reply) => ({
      text: String(reply.text || ''),
      at: Number(reply.at) || 0
    }))
  }
}

// —— 教练看板：从备份 JSON 中抽取进度摘要（不落盘、不返回完整备份） ——

/** 备份里每个值带类型包装 { t, v }，这里统一取值 */
function prefValue(prefs, group, key) {
  const item = prefs?.[group]?.[key]
  return item && typeof item === 'object' ? item.v : undefined
}

function prefString(prefs, group, key) {
  const v = prefValue(prefs, group, key)
  return v == null ? '' : String(v)
}

function prefNumber(prefs, group, key) {
  const n = Number(prefValue(prefs, group, key))
  return Number.isFinite(n) ? n : 0
}

function parseJsonText(text, fallback) {
  if (typeof text !== 'string' || !text.trim()) return fallback
  try {
    return JSON.parse(text)
  } catch {
    return fallback
  }
}

function dayKey(ts) {
  const d = new Date(ts)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

function dayTotal(d) {
  return Number(d?.learnCount || 0) + Number(d?.copyCount || 0) +
    Number(d?.contestCount || 0) + Number(d?.accentCount || 0)
}

/** 把一份备份摘要成看板所需字段 */
function summarizeMember(code, record) {
  const payload = record.payload || {}
  const prefs = payload.prefs || {}
  const history = parseJsonText(prefString(prefs, 'wc_stats', 'history'), [])
  const byDate = new Map()
  if (Array.isArray(history)) {
    for (const d of history) if (d && d.date) byDate.set(String(d.date), d)
  }

  const days = []
  let weekTotal = 0
  for (let i = 6; i >= 0; i--) {
    const date = dayKey(Date.now() - i * 86_400_000)
    const total = dayTotal(byDate.get(date))
    weekTotal += total
    days.push({ date, total })
  }

  // 连续天数：今天还没练则从昨天往前算
  let streak = 0
  for (let i = 0; i <= 365; i++) {
    const total = dayTotal(byDate.get(dayKey(Date.now() - i * 86_400_000)))
    if (total > 0) {
      streak += 1
    } else if (i > 0) {
      break
    }
  }

  const charStats = parseJsonText(prefString(prefs, 'wc_stats', 'charStats'), {})
  const weak = Object.entries(charStats)
    .map(([ch, arr]) => ({ ch, miss: Number(arr?.[1] || 0) - Number(arr?.[0] || 0) }))
    .filter((x) => x.miss > 0)
    .sort((a, b) => b.miss - a.miss)
    .slice(0, 3)

  const contestTotal = prefNumber(prefs, 'wc_stats', 'contestTotal')
  const contestCorrect = prefNumber(prefs, 'wc_stats', 'contestCorrect')

  return {
    code,
    found: true,
    updatedAt: Number(record.updatedAt || 0),
    callsign: prefString(prefs, 'wc_trainer', 'callsign') || '未设置',
    opClass: prefString(prefs, 'wc_trainer', 'opClass') || '',
    version: String(payload.version || ''),
    learnTotal: prefNumber(prefs, 'wc_stats', 'learnTotal'),
    learnCorrect: prefNumber(prefs, 'wc_stats', 'learnCorrect'),
    copyBest: prefNumber(prefs, 'wc_stats', 'copyBest'),
    contestBest: prefNumber(prefs, 'wc_stats', 'contestBest'),
    contestRate: contestTotal > 0 ? contestCorrect / contestTotal : null,
    streak,
    weekTotal,
    days,
    weak
  }
}

function send(res, status, body) {
  res.writeHead(status, {
    'content-type': 'application/json; charset=utf-8',
    ...CORS
  })
  res.end(typeof body === 'string' ? body : JSON.stringify(body))
}

function readBody(req, maxBytes = MAX_BODY) {
  return new Promise((resolve, reject) => {
    let size = 0
    const chunks = []
    req.on('data', (chunk) => {
      size += chunk.length
      if (size > maxBytes) {
        reject(new Error('请求体过大'))
        req.destroy()
        return
      }
      chunks.push(chunk)
    })
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')))
    req.on('error', reject)
  })
}

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.wasm': 'application/wasm',
  '.onnx': 'application/octet-stream',
  '.md': 'text/markdown; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.ico': 'image/x-icon',
  '.mp3': 'audio/mpeg',
  '.wav': 'audio/wav'
}

async function serveStatic(res, pathname) {
  const rel = pathname === '/' ? 'index.html' : pathname.replace(/^\/+/, '')
  // 备份/隐藏文件（*.bak、.bak-*、.DS_Store 等）一律不通过 HTTP 提供，避免暴露历史配置与服务器地址
  const baseName = path.basename(rel)
  if (baseName.startsWith('.') || /\.bak(\.|$|-|_)/i.test(baseName)) {
    return send(res, 404, { ok: false, error: 'not found' })
  }
  const file = path.join(PUBLIC_DIR, rel)
  if (!file.startsWith(PUBLIC_DIR)) return send(res, 403, { ok: false, error: 'forbidden' })
  try {
    const data = await readFile(file)
    // DeepCW 模型/WASM 等固定大文件可长缓存（文件名随引擎版本整体替换）
    const isDeepcw = rel.startsWith('deepcw/')
    res.writeHead(200, {
      'content-type': MIME[path.extname(file).toLowerCase()] || 'application/octet-stream',
      'cache-control': isDeepcw ? 'public, max-age=86400' : 'no-cache'
    })
    res.end(data)
  } catch {
    send(res, 404, { ok: false, error: 'not found' })
  }
}

// ---------- WebSocket 桥接：rtl_tcp / rigctld ----------
// 浏览器无法直接建 TCP 连接，这里做最小 WebSocket 代理：
//   /ws/iq?host=192.168.1.20&port=1234   → rtl_tcp（二进制透传）
//   /ws/rig?host=192.168.1.20&port=4532  → hamlib rigctld（文本透传）
// 仅允许私网 IPv4 / localhost，避免被当成任意 TCP 代理。

const WS_GUID = '258EAFA5-E914-47DA-95CA-C5AB0DC85B11'

function wsFrame(payload, opcode = 2) {
  const data = Buffer.isBuffer(payload) ? payload : Buffer.from(String(payload))
  const len = data.length
  let head
  if (len < 126) {
    head = Buffer.from([0x80 | opcode, len])
  } else if (len < 65536) {
    head = Buffer.alloc(4)
    head[0] = 0x80 | opcode
    head[1] = 126
    head.writeUInt16BE(len, 2)
  } else {
    head = Buffer.alloc(10)
    head[0] = 0x80 | opcode
    head[1] = 127
    head.writeUInt32BE(0, 2)
    head.writeUInt32BE(len, 6)
  }
  return Buffer.concat([head, data])
}

function wsParser(onText, onBinary, onPing, onClose) {
  let buf = Buffer.alloc(0)
  return (chunk) => {
    buf = Buffer.concat([buf, chunk])
    while (buf.length >= 2) {
      const b0 = buf[0]
      const b1 = buf[1]
      const op = b0 & 0x0f
      const masked = (b1 & 0x80) !== 0
      let len = b1 & 0x7f
      let off = 2
      if (len === 126) {
        if (buf.length < 4) return
        len = buf.readUInt16BE(2)
        off = 4
      } else if (len === 127) {
        if (buf.length < 10) return
        len = Number(buf.readBigUInt64BE(2))
        off = 10
      }
      const maskLen = masked ? 4 : 0
      if (buf.length < off + maskLen + len) return
      let payload = buf.subarray(off + maskLen, off + maskLen + len)
      if (masked) {
        const mask = buf.subarray(off, off + 4)
        payload = Buffer.from(payload)
        for (let i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3]
      }
      buf = buf.subarray(off + maskLen + len)
      if (op === 0x8) {
        onClose()
        return
      }
      if (op === 0x9) {
        onPing(payload)
        continue
      }
      if (op === 0xa) continue
      if (op === 0x1) onText(payload.toString('utf8'))
      else if (op === 0x2) onBinary(payload)
    }
  }
}

function isPrivateHost(host) {
  if (host === 'localhost') return true
  if (!/^\d{1,3}(\.\d{1,3}){3}$/.test(host)) return false
  const p = host.split('.').map(Number)
  if (p.some((n) => n < 0 || n > 255)) return false
  return (
    p[0] === 10 ||
    p[0] === 127 ||
    (p[0] === 192 && p[1] === 168) ||
    (p[0] === 172 && p[1] >= 16 && p[1] <= 31)
  )
}

function handleWsUpgrade(req, socket, head) {
  const url = new URL(req.url || '/', 'http://localhost')
  if (url.pathname !== '/ws/iq' && url.pathname !== '/ws/rig') {
    socket.end('HTTP/1.1 404 Not Found\r\n\r\n')
    return
  }
  const host = String(url.searchParams.get('host') || '').trim()
  const port = Number(url.searchParams.get('port'))
  if (!isPrivateHost(host) || !Number.isInteger(port) || port < 1 || port > 65535) {
    socket.end('HTTP/1.1 400 Bad Request\r\n\r\n')
    return
  }
  const key = req.headers['sec-websocket-key']
  if (!key) {
    socket.destroy()
    return
  }
  const accept = createHash('sha1').update(key + WS_GUID).digest('base64')
  socket.write(
    'HTTP/1.1 101 Switching Protocols\r\n' +
      'Upgrade: websocket\r\n' +
      'Connection: Upgrade\r\n' +
      `Sec-WebSocket-Accept: ${accept}\r\n\r\n`
  )

  const tcp = net.createConnection({ host, port })
  tcp.setNoDelay(true)
  let closed = false
  const send = (payload, opcode = 2) => {
    if (!socket.destroyed) {
      try {
        socket.write(wsFrame(payload, opcode))
      } catch {}
    }
  }
  const closeAll = () => {
    if (closed) return
    closed = true
    try {
      tcp.destroy()
    } catch {}
    try {
      socket.destroy()
    } catch {}
  }
  const parse = wsParser(
    (t) => {
      if (!tcp.destroyed) tcp.write(t)
    },
    (b) => {
      if (!tcp.destroyed) tcp.write(b)
    },
    (p) => send(p, 0xa),
    closeAll
  )

  socket.on('data', parse)
  socket.on('close', closeAll)
  socket.on('error', closeAll)
  tcp.on('data', (d) => send(d, 2))
  tcp.on('error', (e) => {
    send(JSON.stringify({ type: 'error', message: e.message || 'TCP 连接失败' }), 1)
    closeAll()
  })
  tcp.on('close', () => {
    try {
      socket.write(wsFrame(Buffer.alloc(0), 0x8))
    } catch {}
    closeAll()
  })
  if (head && head.length) parse(head)
}

// —— 卫星 TLE（Celestrak 代理 + 本地缓存） ——

const SAT_TLE_SETS = {
  amateur: {
    file: path.join(DATA_DIR, 'sat-tle.txt'),
    url: 'https://celestrak.org/NORAD/elements/gp.php?GROUP=amateur&FORMAT=tle',
    ttl: 60 * 60 * 1000
  },
  stations: {
    file: path.join(DATA_DIR, 'sat-stations.txt'),
    url: 'https://celestrak.org/NORAD/elements/gp.php?GROUP=stations&FORMAT=tle',
    ttl: 6 * 60 * 60 * 1000
  }
}

async function fetchSatTle(group = 'amateur') {
  const set = SAT_TLE_SETS[group] || SAT_TLE_SETS.amateur
  try {
    const st = await stat(set.file)
    if (Date.now() - st.mtimeMs < set.ttl) {
      return await readFile(set.file, 'utf8')
    }
  } catch {}
  try {
    const resp = await fetch(set.url, { signal: AbortSignal.timeout(10000) })
    if (resp.ok) {
      const text = await resp.text()
      if (text.includes('1 ') && text.length > 200) {
        await writeFile(set.file, text, { mode: 0o644 }).catch(() => {})
        return text
      }
    }
  } catch {}
  try {
    return await readFile(set.file, 'utf8')
  } catch {
    return null
  }
}

// —— APRS-IS 实时数据：只读连接，滚动保存 24 小时供前端按时间筛选 ——

const APRS_HOSTS = (process.env.APRS_HOSTS || process.env.APRS_HOST ||
  'asia.aprs2.net,rotate.aprs2.net,china.aprs2.net,noam.aprs2.net,euro.aprs2.net')
  .split(',')
  .map((s) => s.trim())
  .filter(Boolean)
let aprsTryIndex = 0
let aprsRanked = []
let aprsRankAt = 0
let aprsRanking = null
const APRS_PORT = Number(process.env.APRS_PORT || 14580)
const APRS_CALLSIGN = (process.env.APRS_CALLSIGN || 'N0CALL').toUpperCase()
/** APRS-IS 上传口令（IGATE 写包需要已验证的 passcode；未配置时只读接收） */
const APRS_PASSCODE = String(process.env.APRS_PASSCODE || '').trim()
/** 默认收东亚 4500 km 范围；可用 APRS_FILTER 覆盖 APRS-IS 过滤表达式 */
const APRS_FILTER = process.env.APRS_FILTER || 'r/35/105/4500'
const APRS_DISABLED = process.env.APRS_DISABLE === '1'
const APRS_KEEP_MS = 72 * 3600_000
const APRS_MAX_TRACK = 600
const aprsStore = new Map()
const aprsState = { connected: false, since: 0, lastLineAt: 0, error: '', host: '' }
let aprsSocket = null
let aprsRetryTimer = null

function aprsBase91(s) {
  let n = 0
  for (let i = 0; i < 4; i++) n = n * 91 + (s.charCodeAt(i) - 33)
  return n
}

/** 解析 APRS 位置包（未压缩 / 压缩两种格式） */
function parseAprsPayload(payload) {
  const ind = payload.charAt(0)
  if (ind !== '!' && ind !== '=' && ind !== '@' && ind !== '/') return null
  let rest = payload.slice(1)
  if (ind === '@' || ind === '/') rest = rest.slice(7)
  let lat = null
  let lon = null
  let tail = ''
  let table = '/'
  const pos = rest.match(/^(\d{2})(\d{2}\.\d{2})([NS])(.)(\d{3})(\d{2}\.\d{2})([EW])/)
  if (pos) {
    lat = Number(pos[1]) + Number(pos[2]) / 60
    if (pos[3] === 'S') lat = -lat
    lon = Number(pos[5]) + Number(pos[6]) / 60
    if (pos[7] === 'W') lon = -lon
    table = pos[4]
    tail = rest.slice(pos[0].length)
  } else if (rest.length >= 9 && /^[\x21-\x7b]{8}$/.test(rest.slice(1, 9))) {
    lat = 90 - aprsBase91(rest.slice(1, 5)) / 380926
    lon = -180 + aprsBase91(rest.slice(5, 9)) / 190463
    table = rest.charAt(0)
    tail = rest.slice(9)
  } else {
    return null
  }
  if (!Number.isFinite(lat) || !Number.isFinite(lon)) return null
  if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return null
  const sym = tail.charAt(0)
  let body = tail.slice(1)
  let course = null
  let speed = null
  let alt = null
  const cs = body.match(/^(\d{3})\/(\d{3})/)
  if (cs) {
    course = Number(cs[1])
    speed = Number(cs[2]) * 1.852
    body = body.slice(cs[0].length)
  }
  const altMatch = body.match(/\/A=(-?\d{5,6})/)
  if (altMatch) alt = Number(altMatch[1]) * 0.3048
  let comment = body.replace(/\/A=-?\d{5,6}/, '').replace(/[|~].*$/, '').trim()
  if (comment.length > 160) comment = comment.slice(0, 160)
  return { lat, lon, table, sym, course, speed, alt, comment }
}

function aprsIngest(line, opts = {}) {
  line = String(line || '').trim()
  const gt = line.indexOf('>')
  const colon = line.indexOf(':')
  if (gt <= 0 || colon <= gt) return false
  const src = line.slice(0, gt).toUpperCase()
  if (!/^[A-Z0-9]{2,9}(-[0-9]{1,2})?$/.test(src)) return false
  // APRS-IS 收到的自身呼号包跳过；APP 本地上传允许自身呼号（如手台发出的自身位置）
  if (!opts.allowSelf && src === APRS_CALLSIGN) return false
  // 解析目的地址与中继路径：SRC>DEST,DIGI1,DIGI2*:info
  const header = line.slice(gt + 1, colon)
  const parts = header.split(',')
  const dest = String(parts.shift() || '').trim().toUpperCase()
  const path = parts.map((x) => String(x).trim().toUpperCase()).filter(Boolean)
  const p = parseAprsPayload(line.slice(colon + 1))
  if (!p) return false
  aprsIngestStation(src, p, undefined, {
    dest,
    path,
    raw: line,
    via: opts.via || 'APRS-IS'
  })
  return true
}

/** 写入/更新台站记录与轨迹点（来源：APRS-IS / APP 蓝牙 / 音频解码） */
function aprsIngestStation(call, p, time, meta) {
  const src = String(call || '').toUpperCase()
  if (!/^[A-Z0-9]{2,9}(-[0-9]{1,2})?$/.test(src)) return false
  if (!Number.isFinite(p.lat) || !Number.isFinite(p.lon)) return false
  if (p.lat < -90 || p.lat > 90 || p.lon < -180 || p.lon > 180) return false
  const now = Number.isFinite(time) && time > 0 ? time : Date.now()
  const rec = aprsStore.get(src) || { call: src, track: [] }
  rec.lat = p.lat
  rec.lon = p.lon
  rec.time = now
  rec.table = p.table || '/'
  rec.sym = p.sym || '>'
  rec.speed = p.speed
  rec.course = p.course
  rec.alt = p.alt
  rec.comment = p.comment || ''
  if (meta) {
    if (meta.dest) rec.dest = meta.dest
    if (Array.isArray(meta.path) && meta.path.length) rec.path = meta.path
    if (meta.raw) rec.raw = meta.raw
    if (meta.via) rec.via = meta.via
  }
  if (p.dest) rec.dest = p.dest
  if (Array.isArray(p.path) && p.path.length) rec.path = p.path
  if (p.via) rec.via = p.via
  const last = rec.track[rec.track.length - 1]
  if (last && now - last.t < 30000 && Math.abs(last.lat - p.lat) < 1e-5 && Math.abs(last.lon - p.lon) < 1e-5) {
    last.t = now
  } else {
    rec.track.push({ t: now, lat: p.lat, lon: p.lon })
    if (rec.track.length > APRS_MAX_TRACK) rec.track = rec.track.slice(-APRS_MAX_TRACK)
  }
  aprsStore.set(src, rec)
  if (!aprsState.lastLineAt || now > aprsState.lastLineAt) aprsState.lastLineAt = now
  return true
}

/** 计算呼号对应的 APRS-IS 标准验证码（忽略 SSID 后缀） */
function aprsPasscodeFor(call) {
  const base = String(call || '').trim().toUpperCase().split('-')[0]
  if (!base) return 0
  let hash = 0x73e2
  for (let i = 0; i < base.length; i += 2) {
    hash ^= base.charCodeAt(i) << 8
    if (i + 1 < base.length) hash ^= base.charCodeAt(i + 1)
  }
  return hash & 0x7fff
}

/** 由结构化位置生成标准 APRS 位置包（供 APP 手机定位上传后转发 APRS-IS） */
function aprsBuildPositionPacket(call, s) {
  const src = String(call || '').trim().toUpperCase()
  const lat = Number(s.lat)
  const lon = Number(s.lon)
  if (!src || !Number.isFinite(lat) || !Number.isFinite(lon)) return ''
  const aLat = Math.abs(lat)
  const aLon = Math.abs(lon)
  const latDeg = Math.floor(aLat)
  const lonDeg = Math.floor(aLon)
  const latMin = (aLat - latDeg) * 60
  const lonMin = (aLon - lonDeg) * 60
  const latStr = String(latDeg).padStart(2, '0') + latMin.toFixed(2).padStart(5, '0') + (lat >= 0 ? 'N' : 'S')
  const lonStr = String(lonDeg).padStart(3, '0') + lonMin.toFixed(2).padStart(5, '0') + (lon >= 0 ? 'E' : 'W')
  const table = String(s.table || '/').charAt(0) || '/'
  const sym = String(s.symbol || s.sym || '>').charAt(0) || '>'
  let body = '!' + latStr + table + lonStr + sym
  const course = Number(s.course)
  const speedKmh = Number(s.speed)
  if (Number.isFinite(course) || Number.isFinite(speedKmh)) {
    const c = Number.isFinite(course) ? Math.max(0, Math.min(360, Math.round(course))) : 0
    const knots = Number.isFinite(speedKmh) ? Math.max(0, Math.min(999, Math.round(speedKmh / 1.852))) : 0
    body += String(c).padStart(3, '0') + '/' + String(knots).padStart(3, '0')
  }
  if (Number.isFinite(Number(s.alt))) body += '/A=' + String(Math.round(Number(s.alt) / 0.3048)).padStart(6, '0')
  const comment = String(s.comment || '').replace(/[|\r\n]/g, ' ').trim().slice(0, 80)
  if (comment) body += comment
  return src + '>APRS,TCPIP*:' + body
}

/** 用用户自己的呼号和 APRS-IS 验证码建立短连接上传（不依赖服务端环境变量） */
function aprsSendViaIs(call, passcode, packets) {
  return new Promise((resolve) => {
    const src = String(call || '').trim().toUpperCase()
    const pass = String(passcode || '').trim()
    if (!src || !pass) return resolve({ ok: false, forwarded: 0, reason: '缺少呼号或 APRS-IS 验证码' })
    if (Number(pass) !== aprsPasscodeFor(src)) {
      return resolve({ ok: false, forwarded: 0, reason: 'APRS-IS 验证码与呼号不匹配' })
    }
    const host = (aprsState.host || APRS_HOSTS[0] || 'asia.aprs2.net').split(':')[0]
    const sock = net.createConnection({ host, port: APRS_PORT })
    let done = false
    let loggedIn = false
    let forwarded = 0
    const finish = (res) => {
      if (done) return
      done = true
      try { sock.destroy() } catch { /* ignore */ }
      resolve(res)
    }
    const timer = setTimeout(() => {
      finish({ ok: false, forwarded, reason: loggedIn ? 'APRS-IS 响应超时' : 'APRS-IS 连接超时' })
    }, 8000)
    sock.setEncoding('utf8')
    sock.on('connect', () => {
      sock.write(`user ${src} pass ${pass} vers cw-sync 1.0\r\n`)
    })
    sock.on('data', (chunk) => {
      const text = String(chunk)
      if (loggedIn) return
      if (/logresp/i.test(text)) {
        if (/verified/i.test(text) && !/unverified/i.test(text)) {
          loggedIn = true
          for (const raw of packets) {
            const line = String(raw || '').trim()
            if (!line || line.indexOf('>') <= 0 || line.indexOf(':') <= 0 || /[\r\n]/.test(line)) continue
            try { sock.write(line + '\r\n'); forwarded++ } catch { /* ignore */ }
          }
          setTimeout(() => {
            clearTimeout(timer)
            finish({ ok: true, forwarded, reason: '' })
          }, 900)
        } else {
          clearTimeout(timer)
          finish({ ok: false, forwarded: 0, reason: 'APRS-IS 登录未验证，请检查呼号与验证码' })
        }
      }
    })
    sock.on('error', (err) => {
      clearTimeout(timer)
      finish({ ok: false, forwarded, reason: String(err && err.message || err) })
    })
    sock.on('close', () => {
      if (!done) {
        clearTimeout(timer)
        finish({ ok: forwarded > 0, forwarded, reason: loggedIn ? '' : 'APRS-IS 连接已关闭' })
      }
    })
  })
}

/** 通过已登录的 APRS-IS 连接上传原始 APRS 包（IGATE 写包，需要 APRS_PASSCODE） */
function aprsIgateForward(rawPackets) {
  if (!APRS_PASSCODE) return { ok: false, forwarded: 0, reason: '未配置 APRS_PASSCODE，IGATE 上传未开启' }
  if (!aprsSocket || !aprsState.connected) return { ok: false, forwarded: 0, reason: 'APRS-IS 未连接' }
  let forwarded = 0
  for (const raw of rawPackets) {
    const line = String(raw || '').trim()
    if (!line || line.indexOf('>') <= 0 || line.indexOf(':') <= 0) continue
    if (/[\r\n]/.test(line)) continue
    try {
      aprsSocket.write(line + '\r\n')
      forwarded++
    } catch { /* ignore */ }
  }
  return { ok: true, forwarded }
}

function aprsSummary(rec) {
  return {
    call: rec.call,
    lat: Number(rec.lat.toFixed(5)),
    lon: Number(rec.lon.toFixed(5)),
    time: rec.time,
    table: rec.table || '/',
    symbol: rec.sym || '',
    speed: rec.speed,
    course: rec.course,
    alt: rec.alt,
    comment: rec.comment || '',
    path: Array.isArray(rec.path) ? rec.path : [],
    dest: rec.dest || '',
    via: rec.via || 'APRS-IS'
  }
}

function aprsPrune() {
  const cutoff = Date.now() - APRS_KEEP_MS
  for (const [call, rec] of aprsStore) {
    if (rec.time < cutoff) {
      aprsStore.delete(call)
      continue
    }
    rec.track = rec.track.filter((p) => p.t >= cutoff)
  }
}

/** 探测单个 APRS-IS 节点的 TCP 建连延迟 */
function probeAprsHost(host, timeout = 3000) {
  return new Promise((resolve) => {
    const t0 = Date.now()
    const sock = net.createConnection({ host, port: APRS_PORT })
    let done = false
    const finish = (ok) => {
      if (done) return
      done = true
      try { sock.destroy() } catch { /* ignore */ }
      resolve({ host, ms: ok ? Date.now() - t0 : Infinity })
    }
    sock.setTimeout(timeout)
    sock.on('connect', () => finish(true))
    sock.on('timeout', () => finish(false))
    sock.on('error', () => finish(false))
  })
}

/** 并行测速并按延迟排序，结果缓存 30 分钟；全部失败时退回原始列表 */
async function rankAprsHosts() {
  if (aprsRanking) return aprsRanking
  if (aprsRanked.length && Date.now() - aprsRankAt < 30 * 60_000) return aprsRanked
  aprsRanking = (async () => {
    const results = await Promise.all(APRS_HOSTS.map((h) => probeAprsHost(h)))
    const usable = results.filter((r) => Number.isFinite(r.ms)).sort((a, b) => a.ms - b.ms)
    const failed = results.filter((r) => !Number.isFinite(r.ms))
    aprsRanked = usable.length
      ? usable.concat(failed)
      : APRS_HOSTS.map((host) => ({ host, ms: Infinity }))
    aprsRankAt = Date.now()
    console.log('[aprs] 节点延迟 ' + aprsRanked.map((r) =>
      r.host + '=' + (Number.isFinite(r.ms) ? r.ms + 'ms' : '超时')).join(', '))
    return aprsRanked
  })().finally(() => { aprsRanking = null })
  return aprsRanking
}

async function aprsConnect() {
  if (APRS_DISABLED || aprsSocket) return
  const ranked = await rankAprsHosts()
  if (APRS_DISABLED || aprsSocket || !ranked.length) return
  if (aprsTryIndex >= ranked.length) aprsTryIndex = 0
  const chosen = ranked[aprsTryIndex % ranked.length]
  const host = chosen.host
  const sock = net.createConnection({ host, port: APRS_PORT })
  console.log(`[aprs] 连接 ${host}（${Number.isFinite(chosen.ms) ? chosen.ms + 'ms' : '延迟未知'}）`)
  aprsSocket = sock
  let buffer = ''
  sock.setEncoding('utf8')
  sock.on('connect', () => {
    aprsState.connected = true
    aprsState.since = Date.now()
    aprsState.error = ''
    aprsState.host = host
    aprsTryIndex = 0
    sock.write(`user ${APRS_CALLSIGN} pass ${APRS_PASSCODE || '-1'} vers cw-sync 1.0 filter ${APRS_FILTER}\r\n`)
  })
  sock.on('data', (chunk) => {
    buffer += chunk
    let idx
    while ((idx = buffer.indexOf('\n')) >= 0) {
      const line = buffer.slice(0, idx).replace(/\r$/, '')
      buffer = buffer.slice(idx + 1)
      if (line.startsWith('# Login by user not allowed') || line.startsWith('# Login failed')) {
        aprsState.error = line.slice(1).trim()
        try { sock.destroy() } catch { /* ignore */ }
        return
      }
      if (!line || line.charAt(0) === '#') continue
      try { aprsIngest(line) } catch { /* 单包异常忽略 */ }
    }
    if (buffer.length > 65536) buffer = ''
  })
  const retry = (err) => {
    aprsState.connected = false
    if (err) aprsState.error = String(err.message || err)
    if (aprsSocket === sock) aprsSocket = null
    try { sock.destroy() } catch { /* ignore */ }
    aprsTryIndex += 1
    if (aprsTryIndex >= ranked.length) {
      // 所有节点都失败，下一轮重新测速
      aprsTryIndex = 0
      aprsRanked = []
      aprsRankAt = 0
    }
    const delay = aprsRanked.length ? 1500 : 30000
    if (!aprsRetryTimer && !APRS_DISABLED) {
      aprsRetryTimer = setTimeout(() => {
        aprsRetryTimer = null
        aprsConnect()
      }, delay)
    }
  }
  sock.on('error', retry)
  sock.on('close', () => retry(null))
}

if (!APRS_DISABLED) {
  aprsConnect()
  setInterval(aprsPrune, 10 * 60_000).unref()
  // 数据静默超过 3 分钟视为假死连接，主动断开并重连
  setInterval(() => {
    if (!aprsSocket) return
    const last = aprsState.lastLineAt || aprsState.since
    if (last && Date.now() - last > 180_000) {
      const sock = aprsSocket
      aprsSocket = null
      try { sock.destroy() } catch { /* ignore */ }
    }
  }, 60_000).unref()
}

/* =========================================================================
 * IP 归属地（城市级），供网页“我的位置”自动定位；HTTP 页面无法用 GPS 时兜底
 * ========================================================================= */
const geoCache = new Map()

async function ipGeo(ip) {
  const key = String(ip || '').replace(/^::ffff:/, '')
  if (!/^\d{1,3}(\.\d{1,3}){3}$/.test(key)) return null
  if (/^(10\.|127\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(key)) return null
  const hit = geoCache.get(key)
  if (hit && Date.now() - hit.at < 6 * 3600_000) return hit.data
  try {
    const resp = await fetch(
      'http://ip-api.com/json/' + key + '?fields=status,country,regionName,city,lat,lon&lang=zh-CN',
      { signal: AbortSignal.timeout(4000) }
    )
    const j = await resp.json()
    const data = j.status === 'success'
      ? {
          ok: true,
          lat: j.lat,
          lon: j.lon,
          city: j.city || '',
          region: j.regionName || '',
          country: j.country || '',
          source: 'ip'
        }
      : { ok: false }
    geoCache.set(key, { at: Date.now(), data })
    if (geoCache.size > 2000) geoCache.delete(geoCache.keys().next().value)
    return data
  } catch {
    return { ok: false }
  }
}

/* =========================================================================
 * 风云卫星红外云图（国家卫星气象中心 NSMC 全球拼图），服务端取最新时次并代理图片
 * 播放列表 XML 有防盗链，需带 Referer / User-Agent；图片经本服务转发，
 * 前端同源加载后可重投影到墨卡托，避免跨域与 WMS 占位黑图问题。
 * ========================================================================= */
const CLOUD_XML = 'https://img.nsmc.org.cn/PORTAL/NSMC/XML/GEOS/GEOS_MOS_IRX.xml'
const CLOUD_REFERER = 'http://www.nsmc.org.cn/nsmc/cn/image/iframehtml/GEOS_MOS_IRX.html'
const CLOUD_UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36'
const CLOUD_BOUNDS = [-180, -75, 180, 75]
let cloudCache = { at: 0, time: '', remote: '', data: null }
let cloudImgCache = { key: '', at: 0, buf: null, type: 'image/jpeg' }

async function latestCloud() {
  if (cloudCache.data && Date.now() - cloudCache.at < 10 * 60_000) return cloudCache.data
  let time = ''
  let remote = ''
  try {
    const resp = await fetch(CLOUD_XML, {
      headers: { referer: CLOUD_REFERER, 'user-agent': CLOUD_UA },
      signal: AbortSignal.timeout(9000)
    })
    const xml = await resp.text()
    const list = [...xml.matchAll(/<image\s+time="([^"]+)"[^>]*?url="([^"]+)"/g)]
    if (list.length) {
      time = list[0][1]
      remote = list[0][2]
    }
  } catch {
    // 网络异常时沿用上一次成功的时次
  }
  if (!remote) {
    if (cloudCache.data && cloudCache.remote) return cloudCache.data
    return { ok: false, reason: 'cloud' }
  }
  if (remote.startsWith('//')) remote = 'https:' + remote
  const url = '/cw-sync/api/cloud/img'
  const data = { ok: true, time, bounds: CLOUD_BOUNDS, cropTop: 78, url, source: 'NSMC' }
  cloudCache = { at: Date.now(), time, remote, data }
  return data
}

/** 取最新云图图片（内存缓存，避免每次访问都回源） */
async function cloudImage() {
  const meta = await latestCloud()
  if (!meta.ok) throw new Error('cloud meta')
  const key = cloudCache.remote
  if (cloudImgCache.buf && cloudImgCache.key === key && Date.now() - cloudImgCache.at < 10 * 60_000) {
    return cloudImgCache
  }
  const resp = await fetch(key, {
    headers: { referer: CLOUD_REFERER, 'user-agent': CLOUD_UA },
    signal: AbortSignal.timeout(15_000)
  })
  if (!resp.ok) throw new Error('cloud ' + resp.status)
  const buf = Buffer.from(await resp.arrayBuffer())
  cloudImgCache = {
    key,
    at: Date.now(),
    buf,
    type: resp.headers.get('content-type') || 'image/jpeg'
  }
  return cloudImgCache
}

/* =========================================================================
 * 全球风场（Open-Meteo），服务端取数并缓存，避免国内网络直连失败
 * ========================================================================= */
const windCache = { at: 0, data: null }

async function windGrid() {
  if (windCache.data && Date.now() - windCache.at < 10 * 60_000) return windCache.data
  const lats = []
  const lons = []
  for (let lat = -60; lat <= 70; lat += 15) {
    for (let lon = -180; lon < 180; lon += 20) {
      lats.push(lat)
      lons.push(lon)
    }
  }
  const url = 'https://api.open-meteo.com/v1/forecast?latitude=' + lats.join(',') +
    '&longitude=' + lons.join(',') +
    '&current=wind_speed_10m,wind_direction_10m,temperature_2m'
  let list = null
  let lastErr = null
  // 偶发网络抖动时重试一次，避免前端直接落入失败态
  for (let attempt = 0; attempt < 2 && !list; attempt++) {
    try {
      const resp = await fetch(url, {
        headers: { 'user-agent': 'cw-sync/1.0' },
        signal: AbortSignal.timeout(15_000)
      })
      if (!resp.ok) throw new Error('wind ' + resp.status)
      const j = await resp.json()
      if (!Array.isArray(j)) throw new Error('wind data')
      list = j
    } catch (err) {
      lastErr = err
    }
  }
  if (!list) throw lastErr || new Error('wind data')
  const points = []
  for (const w of list) {
    const cur = w && w.current
    if (!cur || !Number.isFinite(w.latitude) || !Number.isFinite(w.longitude)) continue
    points.push([
      w.longitude,
      w.latitude,
      Number(cur.wind_speed_10m) || 0,
      Number(cur.wind_direction_10m) || 0,
      Number(cur.temperature_2m)
    ])
  }
  const data = { ok: true, at: Date.now(), points }
  windCache.data = data
  windCache.at = Date.now()
  return data
}

/* =========================================================================
 * 彩云天气 v2.6 分钟级降水（点数据，需管理员开启；凭证不下发前端）
 * ========================================================================= */
const caiyunCache = new Map()

/** 查询指定坐标的彩云实时天气 + 未来 2 小时分钟级降水 */
async function caiyunWeather(lon, lat) {
  const cfg = weatherCfg.caiyun
  if (!cfg.enabled) return { ok: false, reason: 'disabled' }
  if (!cfg.appKey) return { ok: false, reason: '未配置彩云凭证' }
  const lng = Math.round(lon * 100) / 100
  const lati = Math.round(lat * 100) / 100
  const key = lng + ',' + lati
  const now = Date.now()
  const hit = caiyunCache.get(key)
  if (hit && now - hit.at < 120_000) return hit.data
  let data = { ok: false, reason: 'api' }
  // 兼容不同控制台签发的凭证：先 AppKey，再尝试 AppSecret 作为 token
  const tokens = [cfg.appKey, cfg.appSecret].filter(Boolean)
  for (const token of tokens) {
    try {
      const url = `https://api.caiyunapp.com/v2.6/${token}/${lng.toFixed(2)},${lati.toFixed(2)}/weather?alert=false&unit=metric:v2`
      const resp = await fetch(url, { signal: AbortSignal.timeout(8000) })
      const j = await resp.json()
      if (!j || j.status !== 'ok' || !j.result) {
        data = { ok: false, reason: (j && (j.error || j.status)) || 'api' }
        if (!/invalid/i.test(String(data.reason))) break
        continue
      }
      const r = j.result
      const rt = r.realtime || {}
      const local = (rt.precipitation && rt.precipitation.local) || {}
      let minutely = (r.minutely && r.minutely.precipitation_2h) || []
      // 综合天气接口未带分钟级时，单独补一次分钟级预报
      if (!minutely.length) {
        try {
          const mr = await fetch(
            `https://api.caiyunapp.com/v2.6/${token}/${lng.toFixed(2)},${lati.toFixed(2)}/minutely?alert=false&unit=metric:v2`,
            { signal: AbortSignal.timeout(8000) }
          )
          const mj = await mr.json()
          if (mj && mj.status === 'ok' && mj.result && mj.result.minutely) {
            minutely = mj.result.minutely.precipitation_2h || []
          }
        } catch {
          // 分钟级失败不影响实时降水
        }
      }
      const minutelyArr = minutely.slice(0, 120).map((v) => Number(v) || 0)
      // hourly.precipitation 为 [{ datetime, value, probability }]，兼容纯数值
      const hourlyArr = (r.hourly && Array.isArray(r.hourly.precipitation))
        ? r.hourly.precipitation.slice(0, 12).map((it) => {
          const v = it && typeof it === 'object' ? it.value : it
          return Number(v) || 0
        })
        : []
      data = {
        ok: true,
        lon: lng,
        lat: lati,
        unit: j.unit || '',
        intensity: Number(local.intensity) || 0,
        datasource: local.datasource || (r.minutely && r.minutely.datasource) || '',
        temperature: Number(rt.temperature),
        skycon: rt.skycon || '',
        snow: /SNOW/i.test(rt.skycon || ''),
        minutely: minutelyArr,
        hourly: hourlyArr,
        hourlyDesc: (r.hourly && r.hourly.description) || '',
        updatedAt: now
      }
      break
    } catch {
      data = { ok: false, reason: '网络异常' }
      break
    }
  }
  caiyunCache.set(key, { at: now, data })
  if (caiyunCache.size > 800) {
    for (const k of caiyunCache.keys()) {
      caiyunCache.delete(k)
      if (caiyunCache.size <= 400) break
    }
  }
  return data
}

/* =========================================================================
 * 全球航班 / 航线（adsb.fi + adsb.lol 实时状态 + adsbdb 航线资料）
 * ========================================================================= */
const flightBboxCache = new Map()
const flightPointCache = new Map()
const routeCache = new Map()

const FLIGHT_CACHE_MS = 12_000
const FLIGHT_BBOX_CACHE_MS = 12_000
const FLIGHT_MAX_DIST_NM = 250
const FLIGHT_GAP_MS = 1100

// 航空枢纽采样点：大范围视野和全球视图按枢纽拉取 250 海里内实时航班
const GLOBAL_HUBS = [
  [39.9, 116.4], [31.2, 121.5], [23.1, 113.3], [30.6, 104.1],
  [35.7, 139.7], [1.36, 103.8], [25.2, 55.3], [51.5, -0.45],
  [50.1, 8.68], [-26.2, 28.0], [40.7, -74.0], [34.05, -118.4],
  [-23.5, -46.6], [-33.9, 151.2]
]

const flightSourceState = {
  'adsb.fi': { blockedUntil: 0 },
  'adsb.lol': { blockedUntil: 0 }
}

let flightGate = Promise.resolve()
let flightLastStart = 0

// 两个免费接口都限制请求频率，串行排队并保持约 1 秒间隔，避免 429
function flightThrottle(task) {
  const run = flightGate.then(async () => {
    const wait = flightLastStart + FLIGHT_GAP_MS - Date.now()
    if (wait > 0) await new Promise((r) => setTimeout(r, wait))
    flightLastStart = Date.now()
    return task()
  })
  flightGate = run.catch(() => {})
  return run
}

function compactAdsb(aircraft) {
  const list = []
  const seen = new Set()
  for (const a of aircraft || []) {
    if (!a) continue
    const hex = String(a.hex || '').toLowerCase()
    const lat = Number(a.lat)
    const lon = Number(a.lon)
    if (!hex || !Number.isFinite(lat) || !Number.isFinite(lon)) continue
    if (seen.has(hex)) continue
    seen.add(hex)
    const call = String(a.flight || '').trim().toUpperCase() || hex.toUpperCase()
    const altFt = Number(a.alt_baro)
    const altGeom = Number(a.alt_geom)
    const alt = Number.isFinite(altFt) ? Math.round(altFt * 0.3048)
      : (Number.isFinite(altGeom) ? Math.round(altGeom * 0.3048) : 0)
    const speed = Number.isFinite(Number(a.gs)) ? Math.round(Number(a.gs) * 1.852) : 0
    const track = Number.isFinite(Number(a.track)) ? Math.round(Number(a.track)) : 0
    list.push([
      hex, call, Number(lat.toFixed(3)), Number(lon.toFixed(3)),
      alt, speed, track, String(a.r || a.t || ''), String(a.squawk || '')
    ])
  }
  return list
}

async function fetchAdsbFiPoint(lat, lon, distNm) {
  const u = 'https://opendata.adsb.fi/api/v2/lat/' + lat.toFixed(3) +
    '/lon/' + lon.toFixed(3) + '/dist/' + Math.round(distNm)
  const resp = await fetch(u, {
    signal: AbortSignal.timeout(9000),
    headers: { 'user-agent': 'cw-sync/1.0' }
  })
  if (!resp.ok) throw new Error('adsb.fi HTTP ' + resp.status)
  const j = await resp.json()
  return compactAdsb(j.aircraft)
}

async function fetchAdsbLolPoint(lat, lon, distNm) {
  const u = 'https://api.adsb.lol/v2/point/' + lat.toFixed(3) +
    '/' + lon.toFixed(3) + '/' + Math.round(distNm)
  const resp = await fetch(u, {
    signal: AbortSignal.timeout(10_000),
    headers: { 'user-agent': 'cw-sync/1.0' }
  })
  if (!resp.ok) throw new Error('adsb.lol HTTP ' + resp.status)
  const j = await resp.json()
  return compactAdsb(j.ac)
}

async function fetchPointFlights(lat, lon, distNm) {
  const d = Math.max(10, Math.min(FLIGHT_MAX_DIST_NM, Math.round(distNm)))
  const key = lat.toFixed(2) + ',' + lon.toFixed(2) + ',' + d
  const hit = flightPointCache.get(key)
  const now = Date.now()
  if (hit && hit.data && now - hit.at < FLIGHT_CACHE_MS) return hit.data
  if (hit && hit.pending) return hit.pending
  const task = (async () => {
    const order = ['adsb.fi', 'adsb.lol'].sort((a, b) => {
      const ba = flightSourceState[a].blockedUntil > Date.now() ? 1 : 0
      const bb = flightSourceState[b].blockedUntil > Date.now() ? 1 : 0
      return ba - bb
    })
    let lastErr = null
    for (const name of order) {
      try {
        const list = await flightThrottle(() => (
          name === 'adsb.fi' ? fetchAdsbFiPoint(lat, lon, d) : fetchAdsbLolPoint(lat, lon, d)
        ))
        return { ok: true, list, source: name }
      } catch (err) {
        lastErr = err
        const msg = String(err && err.message || err)
        flightSourceState[name].blockedUntil = Date.now() + (/429|too many/i.test(msg) ? 30_000 : 5_000)
      }
    }
    throw lastErr || new Error('航班接口暂不可用')
  })()
  flightPointCache.set(key, { at: 0, data: null, pending: task })
  try {
    const res = await task
    flightPointCache.set(key, { at: Date.now(), data: res, pending: null })
    if (flightPointCache.size > 120) flightPointCache.delete(flightPointCache.keys().next().value)
    return res
  } catch (err) {
    flightPointCache.delete(key)
    throw err
  }
}

async function fetchMultiPoints(points) {
  const results = await Promise.allSettled(
    points.map((p) => fetchPointFlights(p[0], p[1], p[2]))
  )
  const map = new Map()
  let okCount = 0
  let source = ''
  for (const r of results) {
    if (r.status !== 'fulfilled' || !r.value || !r.value.ok) continue
    okCount++
    if (!source) source = r.value.source
    for (const f of r.value.list) {
      if (!map.has(f[0])) map.set(f[0], f)
    }
  }
  if (!okCount) throw new Error('航班数据源暂不可用')
  return { list: Array.from(map.values()), source }
}

function bboxPoints(bbox) {
  const [lamin, lomin, lamax, lomax] = bbox
  const latSpan = lamax - lamin
  const lonSpan = lomax - lomin
  const cLat = (lamin + lamax) / 2
  const cLon = (lomin + lomax) / 2
  const latKm = latSpan * 111.32
  const lonKm = lonSpan * 111.32 * Math.max(0.15, Math.cos(cLat * Math.PI / 180))
  const halfDiagNm = Math.sqrt(latKm * latKm + lonKm * lonKm) / 2 / 1.852
  if (halfDiagNm + 20 <= FLIGHT_MAX_DIST_NM) {
    return { single: [cLat, cLon, Math.max(20, halfDiagNm + 20)] }
  }
  // 大范围视野：取视野内的航空枢纽点（最多 9 个），每个覆盖 250 海里
  const inside = GLOBAL_HUBS
    .filter((h) => h[0] >= lamin && h[0] <= lamax && h[1] >= lomin && h[1] <= lomax)
    .sort((a, b) => (
      ((a[0] - cLat) * (a[0] - cLat) + (a[1] - cLon) * (a[1] - cLon)) -
      ((b[0] - cLat) * (b[0] - cLat) + (b[1] - cLon) * (b[1] - cLon))
    ))
    .slice(0, 4)
  if (inside.length) return { points: inside.map((h) => [h[0], h[1], FLIGHT_MAX_DIST_NM]) }
  const pts = []
  for (let i = 0; i < 2; i++) {
    const lat = lamin + latSpan * (i + 0.5) / 2
    for (let j = 0; j < 2; j++) {
      const lon = lomin + lonSpan * (j + 0.5) / 2
      pts.push([lat, lon, FLIGHT_MAX_DIST_NM])
    }
  }
  return { points: pts }
}

let flightGlobal = {
  at: 0,
  data: null,
  loading: false,
  error: '',
  hubs: new Map()
}
let flightGlobalCycle = null

function rebuildGlobalData() {
  const map = new Map()
  let latest = 0
  for (const rec of flightGlobal.hubs.values()) {
    if (rec.at > latest) latest = rec.at
    for (const f of rec.list) {
      if (!map.has(f[0])) map.set(f[0], f)
    }
  }
  const list = Array.from(map.values())
  flightGlobal.data = {
    ok: true,
    updatedAt: latest || Date.now(),
    count: list.length,
    source: 'adsb.fi / adsb.lol',
    f: list
  }
  flightGlobal.at = Date.now()
}

function startGlobalCycle() {
  if (flightGlobalCycle) return flightGlobalCycle
  flightGlobal.loading = true
  flightGlobalCycle = (async () => {
    try {
      for (const hub of GLOBAL_HUBS) {
        const key = hub[0].toFixed(1) + ',' + hub[1].toFixed(1)
        try {
          const res = await fetchPointFlights(hub[0], hub[1], FLIGHT_MAX_DIST_NM)
          flightGlobal.hubs.set(key, { list: res.list, at: Date.now() })
          rebuildGlobalData()
        } catch { /* 单个枢纽失败不影响其它 */ }
      }
      flightGlobal.error = ''
    } catch (err) {
      flightGlobal.error = String(err && err.message || err)
    } finally {
      flightGlobal.loading = false
      flightGlobalCycle = null
    }
  })()
  return flightGlobalCycle
}

async function fetchFlights(bbox) {
  if (bbox) {
    const key = bbox.join(',')
    const hit = flightBboxCache.get(key)
    const now = Date.now()
    if (hit && hit.data && now - hit.at < FLIGHT_BBOX_CACHE_MS) return hit.data
    if (hit && hit.pending) return hit.pending
    const task = (async () => {
      try {
        const plan = bboxPoints(bbox)
        let res
        if (plan.single) {
          const one = await fetchPointFlights(plan.single[0], plan.single[1], plan.single[2])
          res = { list: one.list, source: one.source }
        } else {
          res = await fetchMultiPoints(plan.points)
        }
        return {
          ok: true,
          updatedAt: Date.now(),
          count: res.list.length,
          source: res.source,
          f: res.list
        }
      } catch (err) {
        const msg = String(err && err.message || err)
        if (hit && hit.data) return { ...hit.data, stale: true, error: msg }
        return { ok: false, error: msg }
      }
    })()
    flightBboxCache.set(key, { at: 0, data: hit ? hit.data : null, pending: task })
    const data = await task
    if (data && data.ok) {
      flightBboxCache.set(key, { at: Date.now(), data, pending: null })
      if (flightBboxCache.size > 60) flightBboxCache.delete(flightBboxCache.keys().next().value)
    } else {
      flightBboxCache.delete(key)
    }
    return data
  }
  // 全球视图：按枢纽增量刷新，已返回的数据随每个枢纽更新
  const now = Date.now()
  if (!flightGlobal.data) {
    const cycle = startGlobalCycle()
    await Promise.race([
      cycle,
      (async () => {
        for (let i = 0; i < 40; i++) {
          await new Promise((r) => setTimeout(r, 250))
          if (flightGlobal.hubs.size >= 3) break
        }
      })()
    ])
    if (flightGlobal.data) return { ...flightGlobal.data, loading: flightGlobal.loading }
    return { ok: true, loading: true, count: 0, f: [], error: flightGlobal.error || '' }
  }
  if (!flightGlobal.loading && now - flightGlobal.at > 25_000) startGlobalCycle()
  return { ...flightGlobal.data, stale: false, loading: flightGlobal.loading }
}

function routeAirport(a) {
  if (!a) return null
  return {
    iata: a.iata_code || '',
    icao: a.icao_code || '',
    name: a.name || '',
    city: a.municipality || '',
    country: a.country_name || '',
    lat: Number(a.latitude),
    lon: Number(a.longitude)
  }
}

async function fetchRoute(call) {
  const key = String(call || '').toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 10)
  if (!key) return { ok: false, error: 'invalid callsign' }
  const hit = routeCache.get(key)
  if (hit && Date.now() - hit.at < 86400_000) return hit.data
  try {
    const resp = await fetch('https://api.adsbdb.com/v0/callsign/' + encodeURIComponent(key), {
      signal: AbortSignal.timeout(12_000),
      headers: { 'user-agent': 'cw-sync/1.0' }
    })
    if (!resp.ok) throw new Error('adsbdb HTTP ' + resp.status)
    const j = await resp.json()
    const fr = j && j.response && j.response.flightroute
    if (!fr) throw new Error('no route data')
    const data = {
      ok: true,
      call: key,
      airline: (fr.airline && fr.airline.name) || '',
      origin: routeAirport(fr.origin),
      destination: routeAirport(fr.destination)
    }
    routeCache.set(key, { at: Date.now(), data })
    if (routeCache.size > 500) routeCache.delete(routeCache.keys().next().value)
    return data
  } catch (err) {
    const data = { ok: false, call: key, error: String(err && err.message || err) }
    routeCache.set(key, { at: Date.now(), data })
    return data
  }
}

/* 实际飞行航迹（OpenSky /tracks/all），按 icao24 缓存 30 秒 */
const trackCache = new Map()

async function fetchTrack(icao) {
  const key = String(icao || '').toLowerCase().replace(/[^a-f0-9]/g, '').slice(0, 6)
  if (key.length !== 6) return { ok: false, error: 'invalid icao24' }
  const hit = trackCache.get(key)
  if (hit && Date.now() - hit.at < 30_000) return hit.data
  try {
    const resp = await fetch(
      'https://opensky-network.org/api/tracks/all?icao24=' + key + '&time=0',
      { signal: AbortSignal.timeout(12_000), headers: { 'user-agent': 'cw-sync/1.0' } }
    )
    if (resp.status === 404) throw new Error('暂无航迹')
    if (!resp.ok) throw new Error('OpenSky HTTP ' + resp.status)
    const j = await resp.json()
    const path = (j.path || [])
      .filter((p) => Array.isArray(p) && Number.isFinite(p[1]) && Number.isFinite(p[2]))
      .map((p) => [Number(p[0]), Number(p[1]), Number(p[2]),
        Math.round(Number(p[3]) || 0), Math.round(Number(p[4]) || 0)])
    const data = {
      ok: path.length > 0,
      icao24: key,
      call: String(j.callsign || '').trim(),
      startTime: j.startTime || 0,
      endTime: j.endTime || 0,
      path
    }
    trackCache.set(key, { at: Date.now(), data })
    if (trackCache.size > 800) trackCache.delete(trackCache.keys().next().value)
    return data
  } catch (err) {
    const data = { ok: false, icao24: key, error: String(err && err.message || err) }
    trackCache.set(key, { at: Date.now(), data })
    return data
  }
}

const server = http.createServer(async (req, res) => {
  const ip = req.socket.remoteAddress || 'unknown'
  if (req.method === 'OPTIONS') {
    res.writeHead(204, CORS)
    res.end()
    return
  }

  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`)
  const pathname = url.pathname

  try {
    if (pathname === '/health') {
      return send(res, 200, { ok: true, service: 'cw-sync', time: Date.now() })
    }

    // ---------- APP 官网更新清单：读取下载站 latest.json，映射为 UpdateManager 约定字段 ----------
    if (pathname === '/api/app/latest' && req.method === 'GET') {
      const candidates = [
        process.env.LATEST_JSON,
        '/opt/hma-web/web/download/latest.json',
        path.join(HERE, '..', 'hma-web', 'web', 'download', 'latest.json')
      ].filter(Boolean)
      let raw = null
      for (const file of candidates) {
        try { raw = await readFile(file, 'utf8'); break } catch { /* 尝试下一个路径 */ }
      }
      if (raw === null) return send(res, 404, { ok: false, error: 'latest.json 不存在' })
      let meta
      try { meta = JSON.parse(raw) } catch { return send(res, 500, { ok: false, error: 'latest.json 解析失败' }) }
      const tag = String(meta.tag || meta.version || '').trim()
      if (!tag) return send(res, 500, { ok: false, error: 'latest.json 缺少版本号' })
      const nums = (tag.match(/\d+/g) || []).map(Number)
      const versionCode = nums.length >= 3
        ? nums[0] * 1000 + nums[1] * 100 + Math.min(nums[2], 99)
        : nums.length === 2 ? nums[0] * 100 + Math.min(nums[1], 99) : (nums[0] || 0)
      const host = req.headers.host || '82.156.226.104'
      const apkPath = String(meta.url || '/download/latest.apk')
      const apkUrl = /^https?:\/\//i.test(apkPath) ? apkPath : `http://${host}${apkPath}`
      return send(res, 200, {
        ok: true,
        versionName: tag,
        versionCode,
        apkUrl,
        size: Number(meta.size) || 0,
        sha256: String(meta.sha256 || ''),
        notes: String(meta.notes || ''),
        title: String(meta.title || ''),
        updatedAt: meta.updatedAtText || '',
        htmlUrl: `http://${host}/download/`
      })
    }

    // ---------- APP 下载入口：先记一条下载记录，再 302 到真实 APK ----------
    if (pathname === '/download/latest' && (req.method === 'GET' || req.method === 'HEAD')) {
      const ver = String(url.searchParams.get('v') || '').slice(0, 24)
      const channel = (String(url.searchParams.get('src') || url.searchParams.get('channel') || '直接').slice(0, 24) || '直接')
      noteDownload({
        t: Date.now(),
        ip: clientIp(req),
        ua: String(req.headers['user-agent'] || '').slice(0, 180),
        version: ver,
        channel
      })
      const target = ver ? '/download/latest.apk?v=' + encodeURIComponent(ver) : '/download/latest.apk'
      res.writeHead(302, { location: target, 'cache-control': 'no-store', ...CORS })
      return res.end()
    }

    // ---------- APP 埋点：首启安装 / 版本更新 / 使用时长 ----------
    if (pathname === '/api/telemetry' && req.method === 'POST') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁' })
      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }
      const installId = String(body?.installId || body?.vid || '').slice(0, 64)
      const event = String(body?.event || '').slice(0, 32)
      if (!installId || !event) return send(res, 400, { ok: false, error: '缺少 installId / event' })
      const platform = body?.platform === 'web' ? 'web' : 'app'
      noteTelemetry({
        t: Number(body?.ts) || Date.now(),
        installId,
        event,
        platform,
        vid: String(body?.vid || (platform === 'web' ? installId : '')).slice(0, 80),
        feature: String(body?.feature || '').slice(0, 40),
        versionCode: Number(body?.versionCode) || 0,
        versionName: String(body?.versionName || '').slice(0, 24),
        model: String(body?.model || '').slice(0, 48),
        os: String(body?.os || '').slice(0, 48),
        durationMs: Math.max(0, Number(body?.durationMs) || 0),
        activeMs: Math.max(0, Number(body?.activeMs) || 0),
        toVersion: String(body?.toVersion || '').slice(0, 24),
        ip: clientIp(req)
      })
      return send(res, 200, { ok: true })
    }

    // ---------- 卫星 TLE（?group=stations 返回载人航天器） ----------
    if (pathname === '/api/sat/tle' && req.method === 'GET') {
      const group = url.searchParams.get('group') === 'stations' ? 'stations' : 'amateur'
      const tle = await fetchSatTle(group)
      if (!tle) return send(res, 503, { ok: false, error: 'TLE 数据暂不可用' })
      res.writeHead(200, { 'content-type': 'text/plain; charset=utf-8', 'cache-control': 'no-cache', ...CORS })
      return res.end(tle)
    }

    // APRS 实时台站 / 单台站轨迹（数据来自 APRS-IS 只读连接）
    if (pathname === '/api/aprs' && req.method === 'GET') {
      const now = Date.now()
      const call = String(url.searchParams.get('call') || '').toUpperCase()
        .replace(/[^A-Z0-9-]/g, '').slice(0, 12)
      if (call) {
        const rec = aprsStore.get(call)
        const hours = Math.min(72, Math.max(1, Number(url.searchParams.get('hours')) || 24))
        const since = now - hours * 3600_000
        return send(res, 200, {
          ok: true,
          call,
          connected: aprsState.connected,
          server: aprsState.host || '',
          since: aprsState.since || 0,
          lastLineAt: aprsState.lastLineAt || 0,
          error: aprsState.error || '',
          station: rec ? aprsSummary(rec) : null,
          track: rec ? rec.track.filter((p) => p.t >= since) : [],
          time: now
        })
      }
      const winRaw = String(url.searchParams.get('window') || '').trim().toLowerCase()
      let win
      let since
      if (winRaw === 'today' || winRaw === 'day') {
        // 当日：按北京时间（UTC+8）当日 00:00 至次日 00:00
        const bjNow = new Date(now + 8 * 3600_000)
        since = Date.UTC(bjNow.getUTCFullYear(), bjNow.getUTCMonth(), bjNow.getUTCDate()) - 8 * 3600_000
        win = 'today'
      } else {
        win = Math.min(4320, Math.max(1, Number(winRaw) || 10))
        since = now - win * 60_000
      }
      const stations = []
      for (const rec of aprsStore.values()) {
        if (rec.time >= since) stations.push(aprsSummary(rec))
      }
      stations.sort((a, b) => b.time - a.time)
      return send(res, 200, {
        ok: true,
        window: win,
        connected: aprsState.connected,
        server: aprsState.host || '',
        since: aprsState.since || 0,
        lastLineAt: aprsState.lastLineAt || 0,
        error: aprsState.error || '',
        updatedAt: aprsState.lastLineAt || 0,
        count: stations.length,
        stations,
        source: 'APRS-IS'
      })
    }

    // APRS 信标上传：APP 蓝牙手台 / 音频解码 / 手动录入
    // 支持 JSON: { packets: ["RAW APRS 包"], station: { call, lat, lon, speed, course, alt, comment, table, symbol, time }, igate: true }
    // 或 text/plain：每行一条原始 APRS 包
    if (pathname === '/api/aprs/ingest' && req.method === 'POST') {
      let body = {}
      const ctype = String(req.headers['content-type'] || '')
      try {
        const raw = await readBody(req)
        if (ctype.includes('application/json') || raw.trim().startsWith('{')) {
          body = JSON.parse(raw || '{}')
        } else {
          body = { packets: raw.split(/\r?\n/).filter(Boolean) }
        }
      } catch {
        return send(res, 400, { ok: false, error: '请求体格式错误' })
      }
      const source = String(body.source || 'app').slice(0, 24)
      const packets = []
      if (Array.isArray(body.packets)) {
        for (const p of body.packets) packets.push(String(p || ''))
      }
      if (body.raw) packets.push(String(body.raw))
      let accepted = 0
      const errors = []
      for (const pkt of packets) {
        const line = pkt.trim()
        if (!line) continue
        if (aprsIngest(line, { allowSelf: true, via: source })) accepted++
        else errors.push('无效 APRS 包')
      }
      let stationAccepted = 0
      if (body.station && typeof body.station === 'object') {
        const s = body.station
        const call = String(s.call || '').toUpperCase()
        const lat = Number(s.lat)
        const lon = Number(s.lon)
        const p = {
          lat,
          lon,
          table: s.table || '/',
          sym: s.symbol || s.sym || '>',
          speed: Number.isFinite(Number(s.speed)) ? Number(s.speed) : null,
          course: Number.isFinite(Number(s.course)) ? Number(s.course) : null,
          alt: Number.isFinite(Number(s.alt)) ? Number(s.alt) : null,
          comment: String(s.comment || '').slice(0, 160),
          dest: String(s.dest || 'APRS').toUpperCase().slice(0, 12),
          path: Array.isArray(s.path) ? s.path.map((x) => String(x).toUpperCase().slice(0, 16)).slice(0, 8) : ['TCPIP*'],
          via: source
        }
        if (aprsIngestStation(call, p, Number(s.time) || Date.now())) stationAccepted++
        else errors.push('台站字段无效')
      }
      if (!accepted && !stationAccepted) {
        return send(res, 400, { ok: false, error: errors[0] || '没有可用的 APRS 数据' })
      }
      let igate = null
      if (body.igate) {
        const passcode = String(body.passcode || '').trim()
        const uploadPackets = packets.slice()
        const stObj = body.station && typeof body.station === 'object' ? body.station : null
        const stationCall = stObj ? String(stObj.call || '').toUpperCase() : ''
        if (!uploadPackets.length && stObj) {
          const pkt = aprsBuildPositionPacket(stationCall, stObj)
          if (pkt) uploadPackets.push(pkt)
        }
        const callForIs = stationCall ||
          (uploadPackets[0] ? String(uploadPackets[0]).split('>')[0].trim().toUpperCase() : '')
        igate = passcode
          ? await aprsSendViaIs(callForIs, passcode, uploadPackets)
          : aprsIgateForward(uploadPackets)
      }
      return send(res, 200, {
        ok: true,
        source,
        accepted,
        stationAccepted,
        igate,
        time: Date.now()
      })
    }

    // 航班实时状态（adsb.fi / adsb.lol；小范围按视野查询，大范围按枢纽采样）
    if (pathname === '/api/flights' && req.method === 'GET') {
      const vals = ['lamin', 'lomin', 'lamax', 'lomax'].map((k) => Number(url.searchParams.get(k)))
      let bbox = null
      if (vals.every((v) => Number.isFinite(v))) {
        const latSpan = vals[2] - vals[0]
        const lonSpan = vals[3] - vals[1]
        if (latSpan > 0 && lonSpan > 0 && latSpan <= 80 && lonSpan <= 120) bbox = vals
      }
      const data = await fetchFlights(bbox)
      return send(res, data.ok ? 200 : 503, data)
    }

    // 航班航线资料（adsbdb，按呼号缓存 1 天）
    if (pathname === '/api/route' && req.method === 'GET') {
      const data = await fetchRoute(url.searchParams.get('call') || '')
      return send(res, data.ok ? 200 : 404, data)
    }

    // 天气图层配置（公开，仅返回开关状态）
    if (pathname === '/api/weather/config' && req.method === 'GET') {
      return send(res, 200, { ok: true, caiyun: { enabled: !!weatherCfg.caiyun.enabled } })
    }

    // 彩云分钟级降水（点数据，需管理员开启）
    if (pathname === '/api/weather/precip' && req.method === 'GET') {
      const lon = Number(url.searchParams.get('lon'))
      const lat = Number(url.searchParams.get('lat'))
      if (!Number.isFinite(lon) || !Number.isFinite(lat) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
        return send(res, 400, { ok: false, error: '坐标无效' })
      }
      return send(res, 200, await caiyunWeather(lon, lat))
    }

    // 管理员开启 / 关闭彩云雷达图层
    if (pathname === '/api/admin/weather' && req.method === 'POST') {
      let body = {}
      try {
        body = JSON.parse((await readBody(req)) || '{}')
      } catch {
        body = {}
      }
      if (String((body && body.password) || '') !== ADMIN_PASSWORD) {
        return send(res, 403, { ok: false, error: '密码错误' })
      }
      const c = weatherCfg.caiyun
      if (typeof body.enabled === 'boolean') {
        if (body.enabled && !c.appKey) {
          return send(res, 400, { ok: false, error: '未配置彩云凭证' })
        }
        c.enabled = body.enabled
      }
      c.updatedAt = Date.now()
      await saveWeatherCfg()
      caiyunCache.clear()
      return send(res, 200, { ok: true, enabled: c.enabled })
    }

    // 风云卫星云图（国内数据，最新时次）
    if (pathname === '/api/cloud' && req.method === 'GET') {
      return send(res, 200, await latestCloud())
    }

    // 风云卫星云图图片（同源代理，避免防盗链与画布跨域）
    if (pathname === '/api/cloud/img' && req.method === 'GET') {
      const img = await cloudImage()
      res.writeHead(200, {
        'content-type': img.type,
        'content-length': img.buf.length,
        'cache-control': 'public, max-age=300',
        ...CORS
      })
      return res.end(img.buf)
    }

    // 全球风场（服务端代理 Open-Meteo，10 分钟缓存）
    if (pathname === '/api/wind' && req.method === 'GET') {
      try {
        return send(res, 200, await windGrid())
      } catch (err) {
        return send(res, 503, { ok: false, error: String(err && err.message || err) })
      }
    }

    // 访问者 IP 归属地（网页自动定位兜底）
    if (pathname === '/api/geo' && req.method === 'GET') {
      const fwd = String(req.headers['x-forwarded-for'] || '').split(',')[0].trim()
      const ip = fwd || req.socket.remoteAddress || ''
      const data = await ipGeo(ip)
      return send(res, 200, data || { ok: false })
    }

    // 实际飞行航迹（OpenSky tracks，按 icao24 缓存 30 秒）
    if (pathname === '/api/track' && req.method === 'GET') {
      const data = await fetchTrack(url.searchParams.get('icao24') || '')
      return send(res, data.ok ? 200 : 404, data)
    }

    // ---------- 网页版在线人数 / 累计访客 ----------
    if (pathname === '/api/web/ping' && req.method === 'POST') {
      let body
      try {
        body = JSON.parse(await readBody(req))
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }
      let vid = String(body?.vid || '').trim()
      if (!/^[A-Za-z0-9_-]{6,80}$/.test(vid)) {
        // 无有效 vid 时退回按 IP 去重，保证统计仍可用
        vid = 'ip-' + createHash('sha256').update(String(ip)).digest('hex').slice(0, 20)
      }
      const now = Date.now()
      if (!Object.prototype.hasOwnProperty.call(webStats.visitors, vid)) {
        webStats.total = Math.max(0, Number(webStats.total) || 0) + 1
      }
      webStats.visitors[vid] = now
      saveWebStatsSoon()
      return send(res, 200, { ok: true, ...webStatsSnapshot(now) })
    }

    if (pathname === '/api/web/stats' && req.method === 'GET') {
      return send(res, 200, { ok: true, ...webStatsSnapshot() })
    }

    if (pathname === '/api/sync' && req.method === 'POST') {
      if (!tokenAllowed(req)) {
        return send(res, 401, { ok: false, error: '访问口令不正确' })
      }
      if (blocked(ip)) {
        return send(res, 429, { ok: false, error: '尝试次数过多，请 10 分钟后再试' })
      }
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })

      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }

      const code = String(body?.code || '').toUpperCase()
      if (!CODE_RE.test(code)) {
        return send(res, 400, { ok: false, error: '同步码需为 4–12 位字母或数字' })
      }
      const payload = body?.payload
      if (!payload || typeof payload !== 'object' || !payload.prefs) {
        return send(res, 400, { ok: false, error: '缺少有效的备份数据' })
      }

      const record = {
        code,
        updatedAt: Date.now(),
        payload
      }
      await writeFile(
        path.join(DATA_DIR, `${code}.json`),
        JSON.stringify(record),
        { encoding: 'utf8', mode: 0o600 }
      )
      return send(res, 200, { ok: true, code, updatedAt: record.updatedAt })
    }

    if (pathname === '/api/sync' && req.method === 'GET') {
      if (!tokenAllowed(req)) {
        return send(res, 401, { ok: false, error: '访问口令不正确' })
      }
      if (blocked(ip)) {
        return send(res, 429, { ok: false, error: '尝试次数过多，请 10 分钟后再试' })
      }
      const code = String(url.searchParams.get('code') || '').toUpperCase()
      if (!CODE_RE.test(code)) {
        return send(res, 400, { ok: false, error: '同步码格式不正确' })
      }
      try {
        const file = path.join(DATA_DIR, `${code}.json`)
        const record = JSON.parse(await readFile(file, 'utf8'))
        if (TTL_MS && Date.now() - Number(record.updatedAt || 0) > TTL_MS) {
          await unlink(file).catch(() => {})
          return send(res, 404, {
            ok: false,
            error: `该同步码已超过 ${TTL_DAYS} 天有效期，请重新上传`
          })
        }
        noteHit(ip)
        return send(res, 200, { ok: true, ...record })
      } catch {
        noteMiss(ip)
        return send(res, 404, { ok: false, error: '该同步码还没有上传过进度' })
      }
    }

    // 教练看板：一次汇总多个学员同步码，只返回摘要
    if (pathname === '/api/coach/summary' && req.method === 'POST') {
      if (!coachAllowed(req)) {
        return send(res, 401, { ok: false, error: '教练口令不正确' })
      }
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })

      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }

      const codes = [...new Set(
        (Array.isArray(body?.codes) ? body.codes : [])
          .map((c) => String(c || '').toUpperCase().trim())
          .filter(Boolean)
      )]
      if (!codes.length) {
        return send(res, 400, { ok: false, error: '请提供至少一个同步码' })
      }
      if (codes.length > 50) {
        return send(res, 400, { ok: false, error: '一次最多汇总 50 个同步码' })
      }

      const members = []
      const missing = []
      for (const code of codes) {
        if (!CODE_RE.test(code)) {
          missing.push(code)
          continue
        }
        try {
          const record = JSON.parse(await readFile(path.join(DATA_DIR, `${code}.json`), 'utf8'))
          if (TTL_MS && Date.now() - Number(record.updatedAt || 0) > TTL_MS) {
            missing.push(code)
            continue
          }
          members.push(summarizeMember(code, record))
        } catch {
          missing.push(code)
        }
      }
      members.sort((a, b) => b.updatedAt - a.updatedAt)
      return send(res, 200, { ok: true, time: Date.now(), members, missing })
    }

    // —— HMA 账号代理：App 只连 CW，CW 转发到本机 HMA ——
    if (pathname === '/api/auth/me' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const token = bearerOf(req)
      if (!token) return send(res, 401, { code: 40101, message: '未登录或登录已过期', data: null })
      const resp = await hmaFetch('/api/me', { token })
      return send(res, resp.status, resp.data ?? { code: 50001, message: '账号服务暂时不可用', data: null })
    }

    const AUTH_PROXY_PATHS = new Set([
      '/api/auth/register', '/api/auth/login', '/api/auth/refresh', '/api/auth/logout',
      '/api/auth/verify-email', '/api/auth/resend-verification',
      '/api/auth/forgot-password', '/api/auth/reset-password',
      '/api/auth/change-password', '/api/auth/change-password/send-code'
    ])
    if (AUTH_PROXY_PATHS.has(pathname) && req.method === 'POST') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }
      // 改密等接口需要登录态：透传 Authorization（公开接口无令牌时不带头）
      const resp = await hmaFetch(pathname, { method: 'POST', body, token: bearerOf(req) })
      return send(res, resp.status, resp.data ?? { code: 50001, message: '账号服务暂时不可用', data: null })
    }

    // —— 账号：注册 / 登录 / 上传 / 下载 ——
    if (pathname.startsWith('/api/account/') && req.method === 'POST' &&
      (pathname === '/api/account/register' || pathname === '/api/account/login')
    ) {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      if (blocked(ip)) {
        return send(res, 429, { ok: false, error: '尝试次数过多，请 10 分钟后再试' })
      }
      if (AUTH_MODE === 'hma') {
        return send(res, 410, { ok: false, error: '请升级 App 后使用 HMA 研习社账号登录' })
      }

      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }

      const username = String(body?.username || '').trim()
      const password = String(body?.password || '')
      if (!USER_RE.test(username)) {
        return send(res, 400, { ok: false, error: '用户名需为 3–20 位字母、数字或下划线' })
      }
      if (password.length < PASS_MIN || password.length > PASS_MAX) {
        return send(res, 400, { ok: false, error: `密码需为 ${PASS_MIN}–${PASS_MAX} 位` })
      }

      const id = accountId(username)
      let record = await readAccount(id)

      if (pathname === '/api/account/register') {
        if (record) {
          noteMiss(ip)
          return send(res, 409, { ok: false, error: '该用户名已被注册' })
        }
        const salt = randomBytes(16).toString('hex')
        record = {
          id,
          username,
          salt,
          hash: hashPassword(password, salt),
          tokens: [],
          createdAt: Date.now(),
          updatedAt: 0,
          payload: null
        }
        const token = issueToken(record)
        await writeAccount(record)
        return send(res, 200, {
          ok: true,
          username: record.username,
          token,
          updatedAt: 0,
          hasPayload: false
        })
      }

      // 登录
      if (!record || !sameHash(record.hash, hashPassword(password, record.salt))) {
        noteMiss(ip)
        return send(res, 401, { ok: false, error: '用户名或密码不正确' })
      }
      const token = issueToken(record)
      await writeAccount(record)
      noteHit(ip)
      return send(res, 200, {
        ok: true,
        username: record.username,
        token,
        updatedAt: Number(record.updatedAt || 0),
        hasPayload: Boolean(record.payload)
      })
    }

    if (pathname === '/api/account/me' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const identity = await identityFromRequest(req)
      if (!identity) return send(res, 401, { ok: false, error: '登录已失效，请重新登录' })
      const record = identity.kind === 'hma' ? await readHmaAccount(identity.id) : identity.record
      return send(res, 200, {
        ok: true,
        source: identity.kind,
        username: identity.username,
        memberUntil: identity.memberUntil,
        updatedAt: Number(record?.updatedAt || 0),
        hasPayload: Boolean(record?.payload)
      })
    }

    if (pathname === '/api/account/push' && req.method === 'POST') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const identity = await identityFromRequest(req)
      if (!identity) return send(res, 401, { ok: false, error: '登录已失效，请重新登录' })

      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }
      if (!validPayload(body?.payload)) {
        return send(res, 400, { ok: false, error: '缺少有效的备份数据' })
      }

      let updatedAt
      if (identity.kind === 'hma') {
        updatedAt = await writeHmaAccount(identity.id, identity.username, body.payload)
      } else {
        identity.record.payload = body.payload
        identity.record.updatedAt = Date.now()
        await writeAccount(identity.record)
        updatedAt = identity.record.updatedAt
      }
      return send(res, 200, { ok: true, updatedAt })
    }

    if (pathname === '/api/account/pull' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const identity = await identityFromRequest(req)
      if (!identity) return send(res, 401, { ok: false, error: '登录已失效，请重新登录' })
      const record = identity.kind === 'hma' ? await readHmaAccount(identity.id) : identity.record
      if (!record || !record.payload) {
        return send(res, 404, { ok: false, error: '该账号还没有上传过进度' })
      }
      return send(res, 200, {
        ok: true,
        username: record.username || identity.username,
        updatedAt: Number(record.updatedAt || 0),
        payload: record.payload
      })
    }

    // —— 会员：公开配置 / 账号状态 / 下单占位 ——
    if (pathname === '/api/member/config' && req.method === 'GET') {
      const cfg = await readMemberConfig()
      return send(res, 200, { ok: true, ...cfg })
    }

    if (pathname === '/api/member/status' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const identity = await identityFromRequest(req)
      if (!identity) return send(res, 401, { ok: false, error: '登录已失效，请重新登录' })
      const cfg = await readMemberConfig()
      let until = identity.memberUntil
      if (identity.kind === 'hma') {
        // 会员状态以 HMA 为准，避免 Bearer 缓存导致刚兑换仍显示未开通
        try {
          const live = await hmaFetch('/api/member/status', { token: bearerOf(req) })
          if (live.status === 200 && live.data?.code === 0) {
            until = Number(live.data.data?.until) || 0
          }
        } catch {
          until = identity.memberUntil
        }
      }
      return send(res, 200, {
        ok: true,
        username: identity.username,
        enabled: cfg.enabled,
        price: cfg.price,
        memberUntil: until,
        active: until > Date.now()
      })
    }

    if (pathname === '/api/member/checkout' && req.method === 'POST') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const cfg = await readMemberConfig()
      if (!cfg.enabled) {
        return send(res, 403, { ok: false, error: '会员功能暂未开放' })
      }
      const identity = await identityFromRequest(req)
      if (!identity) return send(res, 401, { ok: false, error: '请先在账号云同步登录' })
      // 支付渠道尚未接入：先保留接口与订单入口，不产生任何扣费
      return send(res, 501, { ok: false, error: '支付渠道尚未接入，可使用兑换码开通或联系管理员' })
    }

    // 兑换码开通：校验卡密 → 续期账号 → 卡密标记已用
    if (pathname === '/api/member/redeem' && req.method === 'POST') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const cfg = await readMemberConfig()
      if (!cfg.enabled) {
        return send(res, 403, { ok: false, error: '会员功能暂未开放' })
      }
      const identity = await identityFromRequest(req)
      if (!identity) return send(res, 401, { ok: false, error: '请先在账号云同步登录' })

      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }
      const code = normalizeCode(body?.code)
      if (code.length < 8) {
        return send(res, 400, { ok: false, error: '兑换码格式不正确' })
      }

      // HMA 账号：兑换与权益都记在 HMA，CW 只做转发
      if (identity.kind === 'hma') {
        let resp
        try {
          resp = await hmaFetch('/api/member/redeem', {
            token: bearerOf(req),
            method: 'POST',
            body: { code }
          })
        } catch {
          return send(res, 502, { ok: false, error: '会员服务暂时不可用，请稍后再试' })
        }
        if (resp.status === 200 && resp.data?.code === 0) {
          // 兑换后清掉 Bearer 缓存，下一次查询立即看到新到期时间
          hmaCache.delete(hashToken(bearerOf(req)))
          return send(res, 200, {
            ok: true,
            username: identity.username,
            days: Number(resp.data.data?.days) || 0,
            memberUntil: Number(resp.data.data?.until) || 0
          })
        }
        return send(res, resp.status === 200 ? 400 : resp.status, {
          ok: false,
          error: resp.data?.message || '兑换失败'
        })
      }

      const record = identity.record
      const codes = await readCodes()
      const item = codes[code]
      if (!item) return send(res, 404, { ok: false, error: '兑换码无效' })
      if (item.usedBy) {
        return send(res, 409, { ok: false, error: `该兑换码已被 ${item.usedBy} 使用` })
      }

      const days = Number(item.days) || 0
      const memberUntil = grantMember(record, days)
      item.usedBy = record.username
      item.usedAt = Date.now()
      codes[code] = item
      await writeAccount(record)
      await writeCodes(codes)
      return send(res, 200, { ok: true, username: record.username, days, memberUntil })
    }

    // —— 站点公告：网站公告公开返回，会员公告仅对登录会员返回 ——
    if (pathname === '/api/notices' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const stamp = Date.now()
      const active = (await readNotices()).filter((item) => noticeActive(item, stamp))
      let isMember = false
      if (String(req.headers.authorization || '').startsWith('Bearer ')) {
        const identity = await identityFromRequest(req)
        isMember = Boolean(identity && Number(identity.memberUntil || 0) > stamp)
      }
      const site = active
        .filter((item) => item.scope !== 'member')
        .map(publicNotice)
        .sort((a, b) => b.createdAt - a.createdAt)
      const member = isMember
        ? active
            .filter((item) => item.scope === 'member')
            .map(publicNotice)
            .sort((a, b) => b.createdAt - a.createdAt)
        : []
      return send(res, 200, { ok: true, isMember, site, member, time: stamp })
    }

    // —— 更新公告弹窗：返回最新一条已发布公告（无则 null） ——
    if (pathname === '/api/updates' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const items = await readUpdates()
      const latest = latestPublishedUpdate(items)
      return send(res, 200, { ok: true, update: latest ? publicUpdate(latest) : null, time: Date.now() })
    }

    // —— 站长信箱：用户来信 ——
    if (pathname === '/api/inbox/send' && req.method === 'POST') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }
      const content = String(body?.content || '').trim()
      if (content.length < 5) return send(res, 400, { ok: false, error: '来信内容至少 5 个字' })
      if (content.length > 2000) return send(res, 400, { ok: false, error: '来信内容最多 2000 字' })

      const items = await readInbox()
      const item = {
        id: newInboxId(items),
        name: String(body?.name || '').trim().slice(0, 40),
        contact: String(body?.contact || '').trim().slice(0, 80),
        subject: String(body?.subject || '').trim().slice(0, 60),
        content,
        createdAt: Date.now(),
        ip,
        status: 'new',
        replies: []
      }
      items.unshift(item)
      if (items.length > INBOX_MAX) items.length = INBOX_MAX
      await writeInbox(items)
      return send(res, 200, { ok: true, id: item.id, createdAt: item.createdAt })
    }

    // —— 站长信箱：凭编号查看回信 ——
    if (pathname === '/api/inbox/thread' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const id = String(url.searchParams.get('id') || '').trim().toUpperCase()
      if (!/^IN[A-Z0-9]{4,12}$/.test(id)) {
        return send(res, 400, { ok: false, error: '来信编号格式不正确' })
      }
      const item = (await readInbox()).find((one) => String(one.id || '').toUpperCase() === id)
      if (!item) return send(res, 404, { ok: false, error: '没有找到该编号的来信' })
      return send(res, 200, { ok: true, item: publicInbox(item) })
    }

    // —— 管理后台 ——
    if (pathname === '/api/admin/login' && req.method === 'POST') {
      if (blocked(ip)) {
        return send(res, 429, { ok: false, error: '尝试次数过多，请 10 分钟后再试' })
      }
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })

      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }
      if (!sameText(body?.password || '', ADMIN_PASSWORD)) {
        noteMiss(ip)
        return send(res, 401, { ok: false, error: '管理员密码不正确' })
      }

      noteHit(ip)
      // 顺手清理过期 token，避免内存无限增长
      const now = Date.now()
      for (const [key, until] of adminTokens) {
        if (now > until) adminTokens.delete(key)
      }
      const token = randomBytes(24).toString('hex')
      const expiresAt = now + ADMIN_TTL_MS
      adminTokens.set(token, expiresAt)
      return send(res, 200, { ok: true, token, expiresAt })
    }

    if (pathname === '/api/admin/member' && req.method === 'GET') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      return send(res, 200, { ok: true, ...(await readMemberConfig()) })
    }

    // 访问统计：APP 下载量 / 独立 IP / 渠道 + 逐日趋势
    if (pathname === '/api/admin/analytics' && req.method === 'GET') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const days = Math.min(90, Math.max(1, Number(url.searchParams.get('days')) || 7))
      return send(res, 200, await collectAnalytics(days))
    }

    // AI 分析报告：format=json 返回完整聚合数据；默认 markdown 返回可下载报告
    if (pathname === '/api/admin/analytics/report' && req.method === 'GET') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const days = Math.min(90, Math.max(1, Number(url.searchParams.get('days')) || 30))
      const data = await collectAnalytics(days)
      if (url.searchParams.get('format') === 'json') {
        return send(res, 200, { ok: true, report: data })
      }
      const md = buildAnalyticsMarkdown(data)
      res.writeHead(200, {
        'content-type': 'text/markdown; charset=utf-8',
        'content-disposition': `attachment; filename="ham-analytics-${days}d-${dayKey(Date.now())}.md"`,
        ...CORS
      })
      return res.end(md)
    }

    if (pathname === '/api/admin/member' && req.method === 'POST') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }

      const enabled = Boolean(body?.enabled)
      // 关闭会员功能必须再次校验管理员密码
      if (!enabled && !sameText(body?.password || '', ADMIN_PASSWORD)) {
        return send(res, 403, { ok: false, error: '关闭会员功能需要管理员密码' })
      }

      const cfg = await readMemberConfig()
      cfg.enabled = enabled
      cfg.updatedAt = Date.now()
      await writeMemberConfig(cfg)
      return send(res, 200, { ok: true, ...cfg })
    }

    // —— 注册用户：完整注册情况 / 数据列表 / 账号管理（账号数据在 HMA） ——
    if (pathname === '/api/admin/accounts' && req.method === 'GET') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      if (!CW_INTERNAL_TOKEN) {
        return send(res, 503, { ok: false, error: '账号服务未配置内部接口，暂不能读取注册用户' })
      }
      const params = new URLSearchParams()
      for (const key of ['q', 'page', 'size', 'sort']) {
        const value = String(url.searchParams.get(key) || '')
        if (value) params.set(key, value)
      }
      let resp
      try {
        resp = await hmaFetch(`/api/internal/accounts?${params.toString()}`, { internal: true })
      } catch {
        return send(res, 502, { ok: false, error: '账号服务暂时不可用' })
      }
      if (resp.status !== 200 || resp.data?.code !== 0) {
        return send(res, resp.status === 200 ? 400 : resp.status, {
          ok: false,
          error: resp.data?.message || '读取注册用户失败'
        })
      }
      return send(res, 200, { ok: true, ...(resp.data.data || {}) })
    }

    if (pathname === '/api/admin/accounts/action' && req.method === 'POST') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }
      if (!CW_INTERNAL_TOKEN) {
        return send(res, 503, { ok: false, error: '账号服务未配置内部接口，暂不能管理注册用户' })
      }
      let resp
      try {
        resp = await hmaFetch('/api/internal/accounts/action', { internal: true, method: 'POST', body })
      } catch {
        return send(res, 502, { ok: false, error: '账号服务暂时不可用' })
      }
      if (resp.status !== 200 || resp.data?.code !== 0) {
        return send(res, resp.status === 200 ? 400 : resp.status, {
          ok: false,
          error: resp.data?.message || '操作失败'
        })
      }
      return send(res, 200, { ok: true, ...(resp.data.data || {}) })
    }

    // —— 后台：站点公告管理 ——
    if (pathname === '/api/admin/notices' && req.method === 'GET') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const items = await readNotices()
      items.sort((a, b) => (Number(b.createdAt) || 0) - (Number(a.createdAt) || 0))
      return send(res, 200, { ok: true, items, time: Date.now() })
    }

    if (pathname === '/api/admin/notices' && req.method === 'POST') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }

      const items = await readNotices()
      const action = String(body?.action || 'save')
      const id = String(body?.id || '')
      const target = id ? items.find((item) => item.id === id) : null
      if (id && !target && action !== 'delete') {
        return send(res, 404, { ok: false, error: '公告不存在' })
      }

      if (action === 'delete') {
        const left = items.filter((item) => item.id !== id)
        await writeNotices(left)
        left.sort((a, b) => (Number(b.createdAt) || 0) - (Number(a.createdAt) || 0))
        return send(res, 200, { ok: true, items: left })
      }

      if (action === 'toggle') {
        target.enabled = !target.enabled
        target.updatedAt = Date.now()
        await writeNotices(items)
        items.sort((a, b) => (Number(b.createdAt) || 0) - (Number(a.createdAt) || 0))
        return send(res, 200, { ok: true, items })
      }

      const text = String(body?.text || '').trim()
      if (!text) return send(res, 400, { ok: false, error: '公告内容不能为空' })
      if (text.length > 500) return send(res, 400, { ok: false, error: '公告内容最多 500 字' })
      const scope = NOTICE_SCOPES.has(body?.scope) ? body.scope : 'site'
      const level = NOTICE_LEVELS.has(body?.level) ? body.level : 'info'
      const startAt = Math.max(0, Number(body?.startAt) || 0)
      const endAt = Math.max(0, Number(body?.endAt) || 0)
      if (startAt && endAt && endAt <= startAt) {
        return send(res, 400, { ok: false, error: '结束时间需晚于开始时间' })
      }

      if (target) {
        Object.assign(target, { text, scope, level, startAt, endAt, updatedAt: Date.now() })
      } else {
        items.push({
          id: 'N' + randomBytes(5).toString('hex').toUpperCase(),
          text,
          scope,
          level,
          startAt,
          endAt,
          enabled: body?.enabled === false ? false : true,
          createdAt: Date.now(),
          updatedAt: Date.now()
        })
      }
      await writeNotices(items)
      items.sort((a, b) => (Number(b.createdAt) || 0) - (Number(a.createdAt) || 0))
      return send(res, 200, { ok: true, items })
    }

    // —— 后台：更新公告弹窗管理 ——
    if (pathname === '/api/admin/updates' && req.method === 'GET') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const items = (await readUpdates()).sort(
        (a, b) => (Number(b.publishedAt) || Number(b.createdAt) || 0) -
                  (Number(a.publishedAt) || Number(a.createdAt) || 0)
      )
      return send(res, 200, { ok: true, items, time: Date.now() })
    }

    if (pathname === '/api/admin/updates' && req.method === 'POST') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }

      const items = await readUpdates()
      const action = String(body?.action || 'save')
      const id = String(body?.id || '')
      const target = id ? items.find((item) => item.id === id) : null
      if (id && !target && action !== 'delete') {
        return send(res, 404, { ok: false, error: '更新公告不存在' })
      }

      if (action === 'delete') {
        const left = items.filter((item) => item.id !== id)
        await writeUpdates(left)
        return send(res, 200, { ok: true, items: sortUpdates(left) })
      }

      if (action === 'publish' || action === 'unpublish') {
        if (!target) return send(res, 404, { ok: false, error: '更新公告不存在' })
        if (action === 'publish') {
          // 全局仅保留一条已发布：旧公告自动停用
          for (const item of items) item.enabled = false
          target.enabled = true
          if (!target.publishedAt) target.publishedAt = Date.now()
          target.updatedAt = Date.now()
        } else {
          target.enabled = false
          target.updatedAt = Date.now()
        }
        await writeUpdates(items)
        return send(res, 200, { ok: true, items: sortUpdates(items) })
      }

      // save：新建或更新草稿 / 已发布内容
      const title = String(body?.title || '').trim()
      const content = String(body?.content || '').trim()
      const version = String(body?.version || '').trim()
      if (!title) return send(res, 400, { ok: false, error: '公告标题不能为空' })
      if (title.length > UPDATE_TITLE_MAX) return send(res, 400, { ok: false, error: `标题最多 ${UPDATE_TITLE_MAX} 字` })
      if (!content) return send(res, 400, { ok: false, error: '公告内容不能为空' })
      if (content.length > UPDATE_CONTENT_MAX) return send(res, 400, { ok: false, error: `内容最多 ${UPDATE_CONTENT_MAX} 字` })
      if (version.length > UPDATE_VERSION_MAX) return send(res, 400, { ok: false, error: `版本标签最多 ${UPDATE_VERSION_MAX} 字` })

      let saved
      if (target) {
        Object.assign(target, { title, content, version, updatedAt: Date.now() })
        saved = target
      } else {
        const now = Date.now()
        saved = {
          id: 'U' + randomBytes(5).toString('hex').toUpperCase(),
          title,
          content,
          version,
          enabled: false,
          publishedAt: 0,
          createdAt: now,
          updatedAt: now
        }
        items.push(saved)
      }
      await writeUpdates(items)
      return send(res, 200, { ok: true, items: sortUpdates(items), item: saved })
    }

    // —— 通联电子日志：会员云端备份与多端合并 ——
    if (pathname === '/api/logs' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      // 总开关关闭时云备份对所有登录用户开放；开启后仅会员（本地查看/导出不受影响）
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const identity = gate.identity
      const book = await readLogBook(identity.id)
      return send(res, 200, {
        ok: true,
        items: book.items.filter((item) => !item.deleted),
        tombstones: pruneTombstones(book.tombstones),
        updatedAt: book.updatedAt
      })
    }

    if (pathname === '/api/logs/sync' && req.method === 'POST') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const identity = gate.identity

      let raw
      try {
        raw = await readBody(req, LOG_SYNC_BODY_MAX)
      } catch {
        return send(res, 413, { ok: false, error: '日志数据过大，请分批同步（单次最多 5000 条）' })
      }
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }

      const incoming = Array.isArray(body?.records) ? body.records : []
      if (incoming.length > LOG_MAX_RECORDS) {
        return send(res, 400, { ok: false, error: `单次最多同步 ${LOG_MAX_RECORDS} 条日志` })
      }

      const book = await readLogBook(identity.id)
      const itemMap = new Map(book.items.map((item) => [item.id, item]))
      const tombMap = new Map(book.tombstones.map((t) => [t.id, t]))

      for (const rawRecord of incoming) {
        const record = sanitizeLogRecord(rawRecord)
        if (!record) continue
        const prev = itemMap.get(record.id)
        const prevTomb = tombMap.get(record.id)
        const prevAt = Math.max(Number(prev?.updatedAt) || 0, Number(prevTomb?.updatedAt) || 0)
        if (record.updatedAt < prevAt) continue // 旧版本不覆盖新版本
        if (record.deleted) {
          tombMap.set(record.id, { id: record.id, updatedAt: record.updatedAt })
          itemMap.delete(record.id)
        } else {
          record.deleted = false
          itemMap.set(record.id, record)
          tombMap.delete(record.id)
        }
      }

      const deletedIds = Array.isArray(body?.deletedIds) ? body.deletedIds : []
      for (const rawId of deletedIds) {
        const id = String(rawId || '').trim()
        if (!/^[A-Za-z0-9_-]{4,64}$/.test(id)) continue
        const now = Date.now()
        const prevTomb = tombMap.get(id)
        if (!prevTomb || now > Number(prevTomb.updatedAt)) tombMap.set(id, { id, updatedAt: now })
        itemMap.delete(id)
      }

      const items = [...itemMap.values()]
      if (items.length > LOG_MAX_RECORDS) {
        return send(res, 400, { ok: false, error: `云端日志超过 ${LOG_MAX_RECORDS} 条上限，请先导出备份后清理` })
      }
      book.items = items
      book.tombstones = pruneTombstones([...tombMap.values()])
      await writeLogBook(identity.id, book)

      return send(res, 200, {
        ok: true,
        items: book.items.filter((item) => !item.deleted),
        tombstones: book.tombstones,
        updatedAt: book.updatedAt
      })
    }

    // —— 后台：站长信箱 ——
    /** 站长邮箱统一返回体：按时间倒序 + 未读 / 待处理计数 */
    function inboxSummary(items) {
      const sorted = items.slice().sort((a, b) => (Number(b.createdAt) || 0) - (Number(a.createdAt) || 0))
      return {
        ok: true,
        items: sorted.slice(0, 200),
        total: items.length,
        fresh: items.filter((item) => item.status === 'new').length,
        unread: items.filter((item) => !item.readAt && item.status !== 'closed').length,
        replied: items.filter((item) => item.status === 'replied').length,
        closed: items.filter((item) => item.status === 'closed').length
      }
    }

    if (pathname === '/api/admin/inbox' && req.method === 'GET') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      return send(res, 200, inboxSummary(await readInbox()))
    }

    if (pathname === '/api/admin/inbox' && req.method === 'POST') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }
      const action = String(body?.action || '')
      const id = String(body?.id || '').toUpperCase()
      const items = await readInbox()
      const target = items.find((item) => String(item.id || '').toUpperCase() === id)
      if (!target) return send(res, 404, { ok: false, error: '来信不存在' })

      if (action === 'read') {
        // 打开即已读，不改动处理状态
        if (!target.readAt) target.readAt = Date.now()
        await writeInbox(items)
        return send(res, 200, inboxSummary(items))
      }

      if (action === 'reply') {
        const text = String(body?.text || '').trim()
        if (!text) return send(res, 400, { ok: false, error: '回信内容不能为空' })
        if (text.length > 2000) return send(res, 400, { ok: false, error: '回信内容最多 2000 字' })
        if (!Array.isArray(target.replies)) target.replies = []
        target.replies.push({ text, at: Date.now() })
        target.status = 'replied'
        target.readAt = target.readAt || Date.now()
      } else if (action === 'close') {
        target.status = 'closed'
        target.readAt = target.readAt || Date.now()
      } else if (action === 'reopen') {
        target.status = 'new'
      } else if (action === 'delete') {
        const left = items.filter((item) => item !== target)
        await writeInbox(left)
        return send(res, 200, inboxSummary(left))
      } else {
        return send(res, 400, { ok: false, error: '未知操作' })
      }

      await writeInbox(items)
      return send(res, 200, inboxSummary(items))
    }

    if (pathname === '/api/admin/grant' && req.method === 'POST') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }

      const username = String(body?.username || '').trim()
      if (!username || username.length > 120) {
        return send(res, 400, { ok: false, error: '用户名格式不正确' })
      }
      if (!CW_INTERNAL_TOKEN && !USER_RE.test(username)) {
        return send(res, 400, { ok: false, error: '用户名格式不正确' })
      }
      const days = Math.floor(Number(body?.days))
      if (!Number.isFinite(days) || days < 0 || days > 3650) {
        return send(res, 400, { ok: false, error: '天数需为 0–3650' })
      }

      // 会员数据在 HMA：优先走内部接口
      if (CW_INTERNAL_TOKEN) {
        let resp
        try {
          resp = await hmaFetch('/api/internal/member/grant', {
            internal: true,
            method: 'POST',
            body: { account: username, days }
          })
        } catch {
          return send(res, 502, { ok: false, error: '会员服务暂时不可用' })
        }
        if (resp.status === 200 && resp.data?.code === 0) {
          return send(res, 200, {
            ok: true,
            username: resp.data.data?.username || username,
            memberUntil: Number(resp.data.data?.until) || 0
          })
        }
        return send(res, resp.status === 200 ? 400 : resp.status, {
          ok: false,
          error: resp.data?.message || '操作失败'
        })
      }

      const record = await readAccount(accountId(username))
      if (!record) return send(res, 404, { ok: false, error: '该账号不存在' })
      const memberUntil = grantMember(record, days)
      await writeAccount(record)
      return send(res, 200, { ok: true, username: record.username, memberUntil })
    }

    if (pathname === '/api/admin/codes' && req.method === 'GET') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      if (CW_INTERNAL_TOKEN) {
        let resp
        try {
          resp = await hmaFetch('/api/internal/member/codes', { internal: true })
        } catch {
          return send(res, 502, { ok: false, error: '会员服务暂时不可用' })
        }
        if (resp.status !== 200 || resp.data?.code !== 0) {
          return send(res, resp.status === 200 ? 400 : resp.status, {
            ok: false,
            error: resp.data?.message || '读取兑换码失败'
          })
        }
        const list = (resp.data.data || []).map((item) => ({
          code: item.code,
          days: Number(item.days) || 0,
          createdAt: Number(item.createdAt) || 0,
          usedBy: item.usedBy || '',
          usedAt: Number(item.usedAt) || 0
        }))
        return send(res, 200, {
          ok: true,
          codes: list,
          unused: list.filter((c) => !c.usedBy).length,
          total: list.length
        })
      }
      const codes = await readCodes()
      const list = Object.entries(codes)
        .map(([code, item]) => ({
          code,
          days: Number(item.days) || 0,
          createdAt: Number(item.createdAt) || 0,
          usedBy: item.usedBy || '',
          usedAt: Number(item.usedAt) || 0
        }))
        .sort((a, b) => b.createdAt - a.createdAt)
        .slice(0, 300)
      return send(res, 200, {
        ok: true,
        codes: list,
        unused: list.filter((c) => !c.usedBy).length,
        total: Object.keys(codes).length
      })
    }

    if (pathname === '/api/admin/codes' && req.method === 'POST') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const raw = await readBody(req)
      let body
      try {
        body = JSON.parse(raw)
      } catch {
        return send(res, 400, { ok: false, error: 'JSON 格式错误' })
      }

      const days = Math.floor(Number(body?.days))
      const count = Math.floor(Number(body?.count))
      if (!Number.isFinite(days) || days < 1 || days > 3650) {
        return send(res, 400, { ok: false, error: '天数需为 1–3650' })
      }
      if (!Number.isFinite(count) || count < 1 || count > 100) {
        return send(res, 400, { ok: false, error: '一次最多生成 100 个兑换码' })
      }

      if (CW_INTERNAL_TOKEN) {
        let resp
        try {
          resp = await hmaFetch('/api/internal/member/codes', {
            internal: true,
            method: 'POST',
            body: { days, count }
          })
        } catch {
          return send(res, 502, { ok: false, error: '会员服务暂时不可用' })
        }
        if (resp.status === 200 && resp.data?.code === 0) {
          return send(res, 200, { ok: true, days, codes: resp.data.data?.codes || [] })
        }
        return send(res, resp.status === 200 ? 400 : resp.status, {
          ok: false,
          error: resp.data?.message || '生成兑换码失败'
        })
      }

      const codes = await readCodes()
      const created = []
      for (let i = 0; i < count; i++) {
        let code = newRedeemCode()
        while (codes[code]) code = newRedeemCode()
        codes[code] = { days, createdAt: Date.now(), usedBy: '', usedAt: 0 }
        created.push(code)
      }
      await writeCodes(codes)
      return send(res, 200, { ok: true, days, codes: created })
    }

    // —— 电子 QSL 卡片交换 ——
    // 媒体接口支持 ?access_token= 以便 <img> 标签携带登录态
    const qslMediaToken = url.searchParams.get('access_token')
    if (qslMediaToken && !bearerOf(req)) req.headers.authorization = `Bearer ${qslMediaToken}`

    if (pathname === '/api/qsl/profile' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const identity = gate.identity
      const profile = await readQslProfile(identity.id)
      const key = await readQrzKey(identity.id)
      return send(res, 200, { ok: true, profile, qrzConfigured: Boolean(key) })
    }

    if (pathname === '/api/qsl/profile' && req.method === 'PUT') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const identity = gate.identity
      let body
      try {
        body = JSON.parse(await readBody(req, 64 * 1024))
      } catch {
        return send(res, 400, { ok: false, error: '请求格式错误' })
      }
      const prev = await readQslProfile(identity.id)
      const profile = sanitizeQslProfile(body, prev)
      if (!profile) return send(res, 400, { ok: false, error: '呼号格式不正确（3–10 位字母数字）' })
      if (profile.cardId) {
        const card = await readQslCard(profile.cardId)
        if (!card || card.owner !== identity.id) profile.cardId = ''
      }
      const clash = await findQslProfileByCall(profile.callsign)
      if (clash && clash.uid !== identity.id) {
        return send(res, 409, { ok: false, code: 'call_taken', error: '该呼号已被其他用户登记' })
      }
      await writeQslProfile(identity.id, profile)
      return send(res, 200, { ok: true, profile })
    }

    if (pathname === '/api/qsl/card' && req.method === 'POST') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const identity = gate.identity
      const profile = await readQslProfile(identity.id)
      if (!profile) return send(res, 400, { ok: false, error: '请先保存本台呼号资料' })
      let buf
      try {
        buf = await readRawBody(req, QSL_CARD_MAX)
      } catch {
        return send(res, 413, { ok: false, error: '卡片图片不能超过 2MB' })
      }
      const mime = sniffImage(buf)
      if (!mime) return send(res, 400, { ok: false, error: '仅支持 JPG / PNG / WebP 图片' })
      const usage = await qslUserMediaSize(identity.id)
      if (usage.total + buf.length > QSL_USER_QUOTA) {
        return send(res, 413, { ok: false, error: '卡片空间已达 20MB 上限，请删除旧卡片后再上传' })
      }
      const cardId = qslId('qcard_')
      const ext = mime === 'image/png' ? 'png' : mime === 'image/webp' ? 'webp' : 'jpg'
      const fileName = `${cardId}.${ext}`
      await mkdir(path.join(QSL_MEDIA_DIR, identity.id), { recursive: true, mode: 0o700 })
      await writeFile(path.join(QSL_MEDIA_DIR, identity.id, fileName), buf, { mode: 0o600 })
      await qslWriteJson(path.join(QSL_CARDS_DIR, `${cardId}.json`), {
        id: cardId, owner: identity.id, file: fileName, mime, bytes: buf.length, createdAt: Date.now()
      })
      return send(res, 200, {
        ok: true,
        cardId,
        url: `/cw-sync/api/qsl/media/${cardId}`
      })
    }

    if (pathname.startsWith('/api/qsl/media/') && req.method === 'GET') {
      const cardId = pathname.slice('/api/qsl/media/'.length).split('/')[0]
      const card = await readQslCard(cardId)
      if (!card) return send(res, 404, { ok: false, error: '图片不存在' })
      const identity = await identityFromRequest(req)
      let allowed = Boolean(identity && identity.id === card.owner)
      if (!allowed && identity) {
        const idx = await readInboxIndex(identity.id)
        const ids = [...(idx.incoming || []), ...(idx.outgoing || [])]
        for (const exId of ids) {
          const ex = await readExchange(exId)
          if (ex && ex.cardId === cardId) { allowed = true; break }
        }
      }
      if (!allowed) {
        const token = String(url.searchParams.get('token') || '')
        if (token) {
          const tokenIndex = await readTokenIndex()
          const hit = tokenIndex[hashToken(token)]
          const ex = hit ? await readExchange(hit.id) : null
          if (ex && ex.cardId === cardId && Number(ex.tokenExpiresAt || 0) > Date.now()) allowed = true
        }
      }
      if (!allowed) {
        const ownerProfile = await readQslProfile(card.owner)
        if (ownerProfile?.publicCard && ownerProfile.cardId === cardId) allowed = true
      }
      if (!allowed) return send(res, 403, { ok: false, error: '无权查看该卡片' })
      const file = path.join(QSL_MEDIA_DIR, card.owner, card.file)
      if (!file.startsWith(QSL_MEDIA_DIR)) return send(res, 403, { ok: false, error: 'forbidden' })
      let data
      try {
        data = await readFile(file)
      } catch {
        return send(res, 404, { ok: false, error: '图片不存在' })
      }
      res.writeHead(200, {
        'content-type': card.mime || 'image/jpeg',
        'x-content-type-options': 'nosniff',
        'cache-control': 'private, max-age=300',
        ...CORS
      })
      return res.end(data)
    }

    if (pathname === '/api/qsl/lookup' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const identity = gate.identity
      const call = qslNormCall(url.searchParams.get('call') || '')
      if (!QSL_CALL_RE.test(call)) return send(res, 400, { ok: false, error: '呼号格式不正确' })
      const local = await findQslProfileByCall(call)
      const result = { local: local ? qslPublicProfile(local) : null }
      const provider = url.searchParams.get('provider') || ''
      if (provider === 'qrzcom') {
        const cred = await readQrzKey(identity.id)
        if (!cred) return send(res, 400, { ok: false, code: 'no_key', error: '尚未填写 QRZ 订阅凭据' })
        try {
          result.qrz = await qrzComLookup(cred.username, cred.password, call)
        } catch {
          result.qrz = { error: 'QRZ 服务暂时不可用，请稍后再试' }
        }
      }
      return send(res, 200, { ok: true, ...result })
    }

    if (pathname === '/api/qsl/qrz-key' && req.method === 'PUT') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const identity = gate.identity
      let body
      try {
        body = JSON.parse(await readBody(req, 16 * 1024))
      } catch {
        return send(res, 400, { ok: false, error: '请求格式错误' })
      }
      const username = qslStr(body?.username, 64)
      const password = String(body?.password || '').slice(0, 128)
      if (!username && !password) {
        await unlink(path.join(QSL_KEYS_DIR, `${identity.id}.json`)).catch(() => {})
        return send(res, 200, { ok: true, qrzConfigured: false })
      }
      if (!username || !password) return send(res, 400, { ok: false, error: '请同时填写 QRZ 用户名与密码' })
      const enc = qslEncrypt({ username, password }, await qslSecret())
      await qslWriteJson(path.join(QSL_KEYS_DIR, `${identity.id}.json`), { enc, updatedAt: Date.now() })
      return send(res, 200, { ok: true, qrzConfigured: true })
    }

    if (pathname === '/api/qsl/send' && req.method === 'POST') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const identity = gate.identity
      const profile = await readQslProfile(identity.id)
      if (!profile?.callsign) return send(res, 400, { ok: false, error: '请先保存本台呼号资料' })
      let body
      try {
        body = JSON.parse(await readBody(req, 64 * 1024))
      } catch {
        return send(res, 400, { ok: false, error: '请求格式错误' })
      }
      const toCall = qslNormCall(body?.toCall)
      if (!QSL_CALL_RE.test(toCall)) return send(res, 400, { ok: false, error: '对方呼号格式不正确' })
      const cardId = String(body?.cardId || '')
      const card = await readQslCard(cardId)
      if (!card || card.owner !== identity.id) return send(res, 400, { ok: false, error: '请先上传卡片图片' })
      const qsoId = /^[A-Za-z0-9_-]{4,64}$/.test(String(body?.qsoId || '')) ? String(body.qsoId) : ''
      const qso = qslSanitizeQso(body?.qso || body)
      if (!qso.toCall) qso.toCall = toCall

      const outIdx = await readInboxIndex(identity.id)
      const dayStart = new Date().setHours(0, 0, 0, 0)
      const todayCount = (outIdx.outgoing || []).length
        ? (await Promise.all((outIdx.outgoing || []).slice(-50).map(readExchange))).filter((e) => e && e.createdAt >= dayStart).length
        : 0
      if (todayCount >= QSL_SEND_DAILY) {
        return send(res, 429, { ok: false, error: `每天最多发送 ${QSL_SEND_DAILY} 张卡片` })
      }

      const qsoIndex = await readQsoIndex()
      if (qsoId) {
        const dupId = qsoIndex[`${identity.id}:${qsoId}`]
        const dup = dupId ? await readExchange(dupId) : null
        if (dup && dup.status === 'sent') {
          return send(res, 409, { ok: false, code: 'duplicate', error: '该通联已发送过卡片，等待对方确认中', exchange: exchangeSummary(dup) })
        }
      }

      const recipient = await findQslProfileByCall(toCall)
      const toUserId = recipient && recipient.uid !== identity.id ? recipient.uid : ''
      const exId = qslId('qex_')
      const now = Date.now()
      const ex = {
        id: exId,
        qsoId,
        fromUserId: identity.id,
        fromCall: profile.callsign,
        toCall,
        toUserId,
        channel: toUserId ? 'inapp' : 'public_link',
        cardId,
        qso,
        status: 'sent',
        tokenHash: '',
        tokenExpiresAt: 0,
        recipient: null,
        createdAt: now,
        history: [{ at: now, action: 'sent', by: identity.id }]
      }
      let token = ''
      if (toUserId) {
        const inIdx = await readInboxIndex(toUserId)
        inIdx.incoming = [exId, ...(inIdx.incoming || [])].slice(0, 500)
        await writeInboxIndex(toUserId, inIdx)
      } else {
        token = randomBytes(32).toString('hex')
        ex.tokenHash = hashToken(token)
        ex.tokenExpiresAt = now + QSL_TOKEN_TTL_MS
        const tokenIndex = await readTokenIndex()
        tokenIndex[ex.tokenHash] = { id: exId, cardId }
        await writeTokenIndex(tokenIndex)
      }
      const myIdx = await readInboxIndex(identity.id)
      myIdx.outgoing = [exId, ...(myIdx.outgoing || [])].slice(0, 500)
      await writeInboxIndex(identity.id, myIdx)
      if (qsoId) {
        qsoIndex[`${identity.id}:${qsoId}`] = exId
        await writeQsoIndex(qsoIndex)
        await touchLogQsl(identity.id, qsoId, 'qslSent', true)
      }
      await writeExchange(ex)
      return send(res, 200, {
        ok: true,
        exchange: exchangeSummary(ex),
        token: token || undefined,
        confirmUrl: token ? `/qsl/confirm/${token}` : undefined
      })
    }

    if (pathname === '/api/qsl/inbox' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      return send(res, 200, { ok: true, ...(await listForUser(gate.identity.id)) })
    }

    if (pathname.startsWith('/api/qsl/') && req.method === 'POST' && !pathname.startsWith('/api/qsl/license')) {
      const seg = pathname.slice('/api/qsl/'.length).split('/').filter(Boolean)
      // /api/qsl/public/:token/confirm|decline
      if (seg[0] === 'public' && seg.length === 3) {
        if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
        const action = seg[2]
        if (action !== 'confirm' && action !== 'decline') return send(res, 404, { ok: false, error: '接口不存在' })
        const tokenIndex = await readTokenIndex()
        const hit = tokenIndex[hashToken(seg[1])]
        const ex = hit ? await readExchange(hit.id) : null
        if (!ex || !ex.tokenHash) return send(res, 404, { ok: false, error: '链接不存在或已失效' })
        if (Number(ex.tokenExpiresAt) < Date.now()) {
          if (ex.status === 'sent') { ex.status = 'expired'; await writeExchange(ex) }
          return send(res, 410, { ok: false, error: '该确认链接已过期（90 天有效期）' })
        }
        let body = {}
        try { body = JSON.parse(await readBody(req, 8 * 1024)) } catch { body = {} }
        if (ex.status !== 'sent') {
          return send(res, 200, { ok: true, exchange: exchangeSummary(ex) })
        }
        const now = Date.now()
        if (action === 'confirm') {
          ex.status = 'confirmed'
          ex.confirmedAt = now
          ex.recipient = {
            name: qslStr(body.name, 60),
            email: qslStr(body.email, 120)
          }
          ex.history.push({ at: now, action: 'public_confirm' })
        } else {
          ex.status = 'declined'
          ex.declinedAt = now
          ex.history.push({ at: now, action: 'public_decline' })
        }
        await writeExchange(ex)
        return send(res, 200, { ok: true, exchange: exchangeSummary(ex) })
      }

      // 公开确认链接分支已在上方处理（无需登录、不受会员开关影响）；
      // 以下为登录用户的交换操作，统一走会员门控。
      const gate = await memberGate(req, res)
      if (gate.blocked) return

      // /api/qsl/:id/link：发送者重新生成公开确认链接（旧链接立即失效）
      if (seg.length === 2 && seg[1] === 'link') {
        const identity = await identityFromRequest(req)
        if (!identity) return send(res, 401, { ok: false, error: '登录已失效，请重新登录' })
        const ex = await readExchange(seg[0])
        if (!ex) return send(res, 404, { ok: false, error: '交换记录不存在' })
        if (ex.fromUserId !== identity.id) return send(res, 403, { ok: false, error: '无权操作该卡片' })
        if (ex.channel !== 'public_link') return send(res, 400, { ok: false, error: '站内卡片无需公开链接' })
        if (ex.status !== 'sent') return send(res, 409, { ok: false, error: '该卡片已处理，不能重新生成链接' })
        const token = randomBytes(32).toString('hex')
        const tokenIndex = await readTokenIndex()
        if (ex.tokenHash) delete tokenIndex[ex.tokenHash]
        ex.tokenHash = hashToken(token)
        ex.tokenExpiresAt = Date.now() + QSL_TOKEN_TTL_MS
        tokenIndex[ex.tokenHash] = { id: ex.id, cardId: ex.cardId }
        await writeTokenIndex(tokenIndex)
        await writeExchange(ex)
        return send(res, 200, { ok: true, confirmUrl: `/qsl/confirm/${token}` })
      }

      // /api/qsl/:id/read|confirm|decline
      if (seg.length === 2 && ['read', 'confirm', 'decline'].includes(seg[1])) {
        if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
        const identity = await identityFromRequest(req)
        if (!identity) return send(res, 401, { ok: false, error: '登录已失效，请重新登录' })
        const ex = await readExchange(seg[0])
        if (!ex) return send(res, 404, { ok: false, error: '交换记录不存在' })
        if (ex.toUserId !== identity.id) return send(res, 403, { ok: false, error: '无权操作该卡片' })
        const now = Date.now()
        if (seg[1] === 'read') {
          ex.incomingReadAt = now
          await writeExchange(ex)
          return send(res, 200, { ok: true })
        }
        if (ex.status !== 'sent') return send(res, 200, { ok: true, exchange: exchangeSummary(ex) })
        let body = {}
        try { body = JSON.parse(await readBody(req, 8 * 1024)) } catch { body = {} }
        if (seg[1] === 'confirm') {
          ex.status = 'confirmed'
          ex.confirmedAt = now
          ex.recipient = { name: qslStr(body.name, 60), email: qslStr(body.email, 120) }
          ex.history.push({ at: now, action: 'confirm', by: identity.id })
          await touchLogQsl(identity.id, ex.qsoId, 'qslRcvd', true)
        } else {
          ex.status = 'declined'
          ex.declinedAt = now
          ex.history.push({ at: now, action: 'decline', by: identity.id })
        }
        await writeExchange(ex)
        return send(res, 200, { ok: true, exchange: exchangeSummary(ex) })
      }
      return send(res, 404, { ok: false, error: '接口不存在' })
    }

    if (pathname.startsWith('/api/qsl/public/') && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const token = pathname.slice('/api/qsl/public/'.length).split('/')[0]
      const tokenIndex = await readTokenIndex()
      const hit = tokenIndex[hashToken(token)]
      const ex = hit ? await readExchange(hit.id) : null
      if (!ex || !ex.tokenHash) return send(res, 404, { ok: false, error: '链接不存在或已失效' })
      if (Number(ex.tokenExpiresAt) < Date.now()) {
        if (ex.status === 'sent') { ex.status = 'expired'; await writeExchange(ex) }
        return send(res, 410, { ok: false, error: '该确认链接已过期（90 天有效期）' })
      }
      const sender = await readQslProfile(ex.fromUserId)
      return send(res, 200, {
        ok: true,
        exchange: exchangeSummary(ex),
        sender: qslPublicProfile(sender),
        cardUrl: `/cw-sync/api/qsl/media/${ex.cardId}?token=${encodeURIComponent(token)}`
      })
    }

    if (pathname.startsWith('/api/qsl/u/') && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const call = qslNormCall(pathname.slice('/api/qsl/u/'.length).split('/')[0])
      const profile = await findQslProfileByCall(call)
      if (!profile) return send(res, 404, { ok: false, error: '未找到该呼号的 QSL 主页' })
      const publicCard = profile.publicCard && profile.cardId ? await readQslCard(profile.cardId) : null
      if (!profile.publicCard || !publicCard || publicCard.owner !== profile.uid) {
        return send(res, 200, { ok: true, public: false, profile: qslPublicProfile(profile) })
      }
      return send(res, 200, {
        ok: true,
        public: true,
        profile: qslPublicProfile(profile),
        cardUrl: `/cw-sync/api/qsl/media/${profile.cardId}`
      })
    }

    // —— 执照认证（用户侧）——
    if (pathname === '/api/qsl/license-media' && req.method === 'POST') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const identity = gate.identity
      const profile = await readQslProfile(identity.id)
      if (!profile?.callsign) return send(res, 400, { ok: false, error: '请先保存本台呼号资料' })
      let buf
      try {
        buf = await readRawBody(req, QSL_CARD_MAX)
      } catch {
        return send(res, 413, { ok: false, error: '执照图片不能超过 2MB' })
      }
      const mime = sniffImage(buf)
      if (!mime) return send(res, 400, { ok: false, error: '仅支持 JPG / PNG / WebP 图片（不接受 SVG）' })
      const ext = mime === 'image/png' ? 'png' : mime === 'image/webp' ? 'webp' : 'jpg'
      const imageId = 'qlicimg_' + randomBytes(12).toString('hex')
      await writeFile(path.join(QSL_LICENSE_DIR, `${imageId}.${ext}`), buf, { mode: 0o600 })
      return send(res, 200, { ok: true, imageId, mime })
    }

    if (pathname === '/api/qsl/license' && req.method === 'POST') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const identity = gate.identity
      const profile = await readQslProfile(identity.id)
      if (!profile?.callsign) return send(res, 400, { ok: false, error: '请先保存本台呼号资料' })
      let body
      try {
        body = JSON.parse(await readBody(req, 32 * 1024))
      } catch {
        return send(res, 400, { ok: false, error: '请求格式错误' })
      }
      const prev = await readLicense(identity.id)
      // 状态机门禁（服务端强制，前端隐藏按钮不可绕过）
      if (prev && prev.status === 'pending') {
        return send(res, 409, { ok: false, code: 'pending', error: '已有审核中的申请，请耐心等待' })
      }
      if (prev && prev.status === 'approved') {
        return send(res, 409, { ok: false, code: 'approved', error: '你的呼号已通过认证；如需更换资料请先撤回认证' })
      }
      const licenseNo = qslStr(body?.licenseNo, 24).toUpperCase()
      if (!QSL_LICENSE_RE.test(licenseNo)) {
        return send(res, 400, { ok: false, error: '请填写正确的执照/操作证编号（4–24 位字母数字）' })
      }
      // 一证一号：同一证号已被其他呼号有效登记（待审/待补/通过）时拒绝
      const clash = await findLicenseByNo(licenseNo, identity.id)
      if (clash) {
        return send(res, 409, {
          ok: false,
          code: 'license_taken',
          error: `该操作证编号已被呼号 ${clash.callsign} 登记，如信息有误请联系站长`
        })
      }
      const imageId = String(body?.imageId || '')
      if (!/^qlicimg_[a-f0-9]{24}$/.test(imageId)) {
        return send(res, 400, { ok: false, error: '请上传执照照片' })
      }
      const imgFiles = await readdir(QSL_LICENSE_DIR).catch(() => [])
      const imgFile = imgFiles.find((n) => n.startsWith(imageId + '.'))
      if (!imgFile) return send(res, 400, { ok: false, error: '执照图片已失效，请重新上传' })

      const now = Date.now()
      const rec = {
        id: prev?.id || 'qlic_' + randomBytes(12).toString('hex'),
        uid: identity.id,
        callsign: profile.callsign,
        name: qslStr(body?.name ?? profile.name, 60),
        licenseNo,
        licenseType: QSL_LICENSE_TYPES.has(body?.licenseType) ? body.licenseType : 'other',
        issuedBy: qslStr(body?.issuedBy, 60),
        image: imgFile,
        imageDeleted: false,
        status: 'pending',
        note: '',
        submittedAt: now,
        reviewedAt: 0,
        reviewedByName: '',
        imageDeleteAt: 0,
        history: [
          ...(prev?.history || []).slice(-19),
          { at: now, action: prev ? 'resubmit' : 'submit' }
        ]
      }
      // 重新提交：清理上一版图片
      if (prev?.image && prev.image !== imgFile) {
        await unlink(path.join(QSL_LICENSE_DIR, prev.image)).catch(() => {})
      }
      await writeLicense(rec)
      await appendLicenseAudit({ action: 'submit', uid: identity.id, licenseId: rec.id, callsign: rec.callsign, ip })
      return send(res, 200, { ok: true, license: qslLicenseView(rec) })
    }

    if (pathname === '/api/qsl/license' && req.method === 'GET') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const rec = await readLicense(gate.identity.id)
      return send(res, 200, { ok: true, license: qslLicenseView(rec) })
    }

    if (pathname === '/api/qsl/license/image' && req.method === 'GET') {
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const rec = await readLicense(gate.identity.id)
      if (!rec?.image || rec.imageDeleted) return send(res, 404, { ok: false, error: '执照图片不存在' })
      const file = path.join(QSL_LICENSE_DIR, rec.image)
      let data
      try { data = await readFile(file) } catch { return send(res, 404, { ok: false, error: '图片不存在' }) }
      res.writeHead(200, {
        'content-type': licenseMimeOf(rec.image),
        'x-content-type-options': 'nosniff',
        'cache-control': 'private, no-store',
        ...CORS
      })
      return res.end(data)
    }

    if (pathname === '/api/qsl/license' && req.method === 'DELETE') {
      if (rateLimited(ip)) return send(res, 429, { ok: false, error: '操作太频繁，请稍后再试' })
      const gate = await memberGate(req, res)
      if (gate.blocked) return
      const identity = gate.identity
      const rec = await readLicense(identity.id)
      if (!rec) return send(res, 404, { ok: false, error: '没有认证申请' })
      if (rec.status === 'withdrawn') return send(res, 200, { ok: true, license: qslLicenseView(rec) })
      const now = Date.now()
      rec.status = 'withdrawn'
      rec.history.push({ at: now, action: 'withdraw' })
      if (rec.image) {
        await unlink(path.join(QSL_LICENSE_DIR, rec.image)).catch(() => {})
        rec.image = ''
        rec.imageDeleted = true
      }
      rec.imageDeleteAt = now
      await writeLicense(rec)
      await applyLicenseVerdict(identity.id, false, '')
      await appendLicenseAudit({ action: 'withdraw', uid: identity.id, licenseId: rec.id, ip })
      return send(res, 200, { ok: true, license: qslLicenseView(rec) })
    }

    // —— 执照审核（管理员；x-admin-token 强制门禁 + 审计日志）——
    if (pathname === '/api/admin/qsl/licenses' && req.method === 'GET') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const status = String(url.searchParams.get('status') || 'pending')
      const q = qslNormCall(url.searchParams.get('q') || '')
      let names = []
      try { names = await readdir(QSL_LICENSE_DIR) } catch {}
      const items = []
      for (const name of names) {
        if (!name.endsWith('.json')) continue
        const rec = await qslReadJson(path.join(QSL_LICENSE_DIR, name), null)
        if (!rec) continue
        if (status !== 'all' && rec.status !== status) continue
        if (q && !(qslNormCall(rec.callsign).includes(q) || String(rec.licenseNo || '').toUpperCase().includes(q))) continue
        items.push(qslLicenseView(rec, { includeUid: true }))
      }
      items.sort((a, b) => (b.submittedAt || 0) - (a.submittedAt || 0))
      const counts = { pending: 0, approved: 0, rejected: 0, needs_more: 0, withdrawn: 0 }
      for (const name of names) {
        if (!name.endsWith('.json')) continue
        const rec = await qslReadJson(path.join(QSL_LICENSE_DIR, name), null)
        if (rec && QSL_LICENSE_STATUS.has(rec.status)) counts[rec.status] += 1
      }
      return send(res, 200, { ok: true, items, counts })
    }

    if (pathname.startsWith('/api/admin/qsl/licenses/') && req.method === 'GET' && pathname.endsWith('/image')) {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const id = pathname.split('/')[5]
      const rec = await findLicenseById(id)
      if (!rec?.image || rec.imageDeleted) return send(res, 404, { ok: false, error: '原图已删除或不存在' })
      const file = path.join(QSL_LICENSE_DIR, rec.image)
      let data
      try { data = await readFile(file) } catch { return send(res, 404, { ok: false, error: '图片不存在' }) }
      res.writeHead(200, {
        'content-type': licenseMimeOf(rec.image),
        'x-content-type-options': 'nosniff',
        'cache-control': 'private, no-store',
        ...CORS
      })
      return res.end(data)
    }

    if (pathname === '/api/admin/qsl/audit' && req.method === 'GET') {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const limit = Math.min(500, Math.max(10, Number(url.searchParams.get('limit')) || 200))
      const items = await readLicenseAudit(limit)
      return send(res, 200, { ok: true, items })
    }

    if (pathname.startsWith('/api/admin/qsl/licenses/') && req.method === 'POST' && pathname.endsWith('/review')) {
      if (!adminAuthed(req)) return send(res, 401, { ok: false, error: '管理员登录已失效' })
      const id = pathname.split('/')[5]
      let body
      try { body = JSON.parse(await readBody(req, 8 * 1024)) } catch { return send(res, 400, { ok: false, error: '请求格式错误' }) }
      const decision = String(body?.decision || '')
      const rec = await findLicenseById(id)
      if (!rec) return send(res, 404, { ok: false, error: '申请不存在' })
      const now = Date.now()

      if (decision === 'revoke') {
        if (rec.status !== 'approved') return send(res, 409, { ok: false, error: '仅已认证记录可撤销' })
        rec.status = 'rejected'
        rec.note = qslStr(body?.note, 200) || '管理员撤销认证'
        rec.reviewedAt = now
        rec.imageDeleteAt = now + QSL_LICENSE_IMAGE_KEEP_MS
        rec.history.push({ at: now, action: 'revoke' })
        await writeLicense(rec)
        await applyLicenseVerdict(rec.uid, false, '')
        await appendLicenseAudit({ action: 'revoke', licenseId: id, uid: rec.uid, ip, note: rec.note })
        return send(res, 200, { ok: true, license: qslLicenseView(rec, { includeUid: true }) })
      }

      if (!['approved', 'rejected', 'needs_more'].includes(decision)) {
        return send(res, 400, { ok: false, error: '审核结论无效' })
      }
      if (rec.status !== 'pending') {
        return send(res, 409, { ok: false, error: `该申请当前状态为 ${rec.status}，不能重复审核` })
      }
      const note = qslStr(body?.note, 200)
      // 业务规则后端强制：驳回/要求补材料必须给用户可见原因
      if ((decision === 'rejected' || decision === 'needs_more') && !note) {
        return send(res, 400, { ok: false, code: 'note_required', error: '驳回或要求补充材料时必须填写审核备注' })
      }
      // 通过前再次确认一证一号（防止两人同时待审同一证号）
      if (decision === 'approved') {
        const clash = await findLicenseByNo(rec.licenseNo, rec.uid)
        if (clash) {
          return send(res, 409, {
            ok: false,
            code: 'license_taken',
            error: `该证号已认证给 ${clash.callsign}，不能重复通过`
          })
        }
      }
      const licenseType = QSL_LICENSE_TYPES.has(body?.licenseType) ? body.licenseType : rec.licenseType
      rec.status = decision
      rec.licenseType = decision === 'approved' ? licenseType : rec.licenseType
      rec.note = note
      rec.reviewedAt = now
      rec.reviewedByName = 'admin'
      rec.imageDeleteAt = now + QSL_LICENSE_IMAGE_KEEP_MS
      rec.history.push({ at: now, action: decision })
      await writeLicense(rec)
      await applyLicenseVerdict(rec.uid, decision === 'approved', licenseType)
      await appendLicenseAudit({ action: decision, licenseId: id, uid: rec.uid, callsign: rec.callsign, ip, note })
      return send(res, 200, { ok: true, license: qslLicenseView(rec, { includeUid: true }) })
    }

    if (pathname.startsWith('/api/')) {
      return send(res, 404, { ok: false, error: '接口不存在' })
    }

    return await serveStatic(res, pathname)
  } catch (error) {
    return send(res, 500, { ok: false, error: error.message || '服务器内部错误' })
  }
})

server.on('upgrade', (req, socket, head) => {
  try {
    handleWsUpgrade(req, socket, head)
  } catch {
    try {
      socket.destroy()
    } catch {}
  }
})

server.listen(PORT, HOST, async () => {
  console.log(`CW sync server: http://${HOST}:${PORT}`)
  console.log(`数据目录: ${DATA_DIR}`)
  console.log(TTL_MS ? `保留期: ${TTL_DAYS} 天` : '保留期: 永不过期')
  console.log(SYNC_TOKEN ? '访问口令: 已启用' : '访问口令: 未启用')
  console.log(COACH_TOKEN ? '教练口令: 已启用' : '教练看板: 无需口令')
  console.log(`账号鉴权: ${AUTH_MODE}${AUTH_MODE === 'legacy' ? '' : `（HMA ${HMA_BASE}）`}`)
  if (AUTH_MODE !== 'legacy' && !CW_INTERNAL_TOKEN) {
    console.log('提示: 未配置 CW_INTERNAL_TOKEN，会员后台将回退到本地数据')
  }
  const memberCfg = await readMemberConfig()
  console.log(`会员功能: ${memberCfg.enabled ? '已开放' : '暂未开放'}（管理后台 /admin.html）`)
  if (!process.env.ADMIN_PASSWORD) console.log('管理密码: 使用默认值，建议设置 ADMIN_PASSWORD')

  const removed = await cleanupExpired()
  if (removed) console.log(`启动清理: 删除 ${removed} 条过期记录`)

  // 航班数据在首次请求时按需拉取（adsb.fi / adsb.lol 实时接口）

  // 每 6 小时巡检一次；unref 保证定时器不阻止进程退出
  if (TTL_MS) {
    setInterval(async () => {
      const count = await cleanupExpired()
      if (count) console.log(`定时清理: 删除 ${count} 条过期记录`)
    }, 6 * 3600_000).unref()
  }
})
