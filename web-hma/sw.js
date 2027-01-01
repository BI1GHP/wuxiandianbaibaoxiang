/**
 * 蛤蟆HAM宝典 Service Worker。
 * - 导航请求：网络优先，离线回退到缓存的 index.html（History 路由可离线打开任意页面）。
 * - 同源静态资源：缓存优先，首次访问后写入运行时缓存。
 * - 题库与题库元数据：安装时预缓存，保证离线可打开题库与练习。
 * - /api 请求一律不缓存、不拦截，避免把账号数据写入磁盘。
 */

const VERSION = 'hma-v17'
const SHELL_CACHE = `${VERSION}-shell`
const RUNTIME_CACHE = `${VERSION}-runtime`

const SHELL_ASSETS = [
  '/',
  '/index.html',
  '/responsive.css',
  '/manifest.webmanifest',
  '/favicon.svg',
  '/icons/icon.svg',
  '/robots.txt',
  '/sitemap.xml',
  '/data/question_bank_2025.json',
  '/data/bank_meta.json'
]

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches
      .open(SHELL_CACHE)
      .then((cache) => cache.addAll(SHELL_ASSETS))
      .then(() => self.skipWaiting())
  )
})

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) =>
        Promise.all(keys.filter((key) => key !== SHELL_CACHE && key !== RUNTIME_CACHE).map((key) => caches.delete(key)))
      )
      .then(() => self.clients.claim())
  )
})

async function networkFirst(request) {
  const cache = await caches.open(SHELL_CACHE)
  try {
    const response = await fetch(request)
    if (response.ok) await cache.put('/index.html', response.clone())
    return response
  } catch {
    return (
      (await cache.match(request)) ??
      (await cache.match('/index.html')) ??
      new Response('当前处于离线状态，且没有可用的页面缓存。', {
        status: 503,
        headers: { 'content-type': 'text/plain; charset=utf-8' }
      })
    )
  }
}

async function cacheFirst(request) {
  const cached = await caches.match(request)
  if (cached) return cached

  const response = await fetch(request)
  if (response.ok && response.type === 'basic') {
    const cache = await caches.open(RUNTIME_CACHE)
    await cache.put(request, response.clone())
  }
  return response
}

self.addEventListener('fetch', (event) => {
  const { request } = event
  if (request.method !== 'GET') return

  const url = new URL(request.url)
  if (url.origin !== self.location.origin) return
  // 动态接口（账号 / 云同步 / 在线统计 / 定位）一律不缓存，避免旧数据与隐私落盘
  if (
    url.pathname.startsWith('/api/') ||
    // CW 同步服务（解码器页面/API/引擎资产）一律不进 SW：页面体积大且版本更新频繁，
    // 避免大页面加载超时时 networkFirst 回退到旧缓存（其响应还会污染 /index.html 键）
    url.pathname.startsWith('/cw-sync/') ||
    url.pathname === '/geo'
  ) {
    return
  }

  if (request.mode === 'navigate') {
    event.respondWith(networkFirst(request))
    return
  }

  event.respondWith(cacheFirst(request))
})
