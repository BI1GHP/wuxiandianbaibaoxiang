/**
 * HMA研习社 Service Worker。
 * - 导航请求：网络优先，离线回退到缓存的 index.html（History 路由可离线打开任意页面）。
 * - 同源静态资源：缓存优先，首次访问后写入运行时缓存。
 * - 题库与题库元数据：安装时预缓存，保证离线可打开题库与练习。
 * - /api 与 /cw-sync/api 等实时接口一律不缓存、不拦截，避免 APRS 等数据被缓存成静态值。
 * 部署位置：站点根 /opt/hma-web/web/sw.js（不是 /sat/ 目录）；改动后必须递增 VERSION 以清理旧缓存。
 */

const VERSION = 'hma-v9'
const SHELL_CACHE = `${VERSION}-shell`
const RUNTIME_CACHE = `${VERSION}-runtime`

const SHELL_ASSETS = [
  '/',
  '/index.html',
  '/manifest.webmanifest',
  '/icons/logo-192.png',
  '/icons/logo-512.png',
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
  if (url.pathname.includes('/api/')) return

  if (request.mode === 'navigate') {
    event.respondWith(networkFirst(request))
    return
  }

  event.respondWith(cacheFirst(request))
})