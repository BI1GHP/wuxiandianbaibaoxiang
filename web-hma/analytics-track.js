/*
 * 网页版匿名使用埋点（无源码补丁，defer 加载）
 * 采集：路由功能打开/离开、停留时长、有效时长（前台且 30s 内有交互）、会话时长。
 * 上报：/cw-sync/api/telemetry（与 APP 同一接口，platform=web，匿名 vid）。
 */
(function () {
  'use strict'

  var ENDPOINT = '/cw-sync/api/telemetry'
  var VID_KEY = 'hma.vid'
  var TICK_MS = 10000
  var IDLE_MS = 30000

  function getVid() {
    var v = ''
    try { v = localStorage.getItem(VID_KEY) || '' } catch (e) {}
    if (!/^[A-Za-z0-9_-]{6,80}$/.test(v)) {
      v = 'web-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 12)
      try { localStorage.setItem(VID_KEY, v) } catch (e) {}
    }
    return v
  }
  var vid = getVid()

  var ROUTES = [
    [/^\/copy/, 'copy'],
    [/^\/learn/, 'learn'],
    [/^\/contest/, 'contest'],
    [/^\/translator/, 'translator'],
    [/^\/exam/, 'exam'],
    [/^\/accent/, 'accent'],
    [/^\/coach/, 'coach'],
    [/^\/log/, 'log'],
    [/^\/qsl/, 'qsl'],
    [/^\/member/, 'member'],
    [/^\/settings/, 'settings'],
    [/^\/account/, 'account'],
    [/^\/login/, 'login'],
    [/^\/handbook/, 'handbook']
  ]
  function featureOf(p) {
    for (var i = 0; i < ROUTES.length; i++) if (ROUTES[i][0].test(p)) return ROUTES[i][1]
    return p === '/' ? 'home' : ''
  }

  var lastInteract = Date.now()
  function bump() { lastInteract = Date.now() }
  ;['pointerdown', 'keydown', 'touchstart', 'click'].forEach(function (ev) {
    window.addEventListener(ev, bump, { passive: true, capture: true })
  })

  var cur = null          // {feature, start, activeMs}
  var sessionStart = Date.now()
  var sessionActive = 0

  function post(event, extra) {
    var payload = Object.assign({
      installId: vid,
      vid: vid,
      platform: 'web',
      event: event,
      ts: Date.now()
    }, extra || {})
    var text = JSON.stringify(payload)
    try {
      if (navigator.sendBeacon) {
        navigator.sendBeacon(ENDPOINT, new Blob([text], { type: 'application/json' }))
        return
      }
    } catch (e) { /* fall through */ }
    try {
      fetch(ENDPOINT, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: text,
        keepalive: true
      }).catch(function () {})
    } catch (e) {}
  }

  function flushFeature() {
    if (!cur) return
    var now = Date.now()
    post('feature_close', {
      feature: cur.feature,
      durationMs: now - cur.start,
      activeMs: cur.activeMs
    })
    cur = null
  }

  function openFeature(feature) {
    flushFeature()
    if (!feature) return
    cur = { feature: feature, start: Date.now(), activeMs: 0 }
    post('feature_open', { feature: feature })
  }

  function routeChange() {
    var f = featureOf(location.pathname.replace(/\/+$/, '') || '/')
    if (cur && cur.feature === f) return
    openFeature(f)
  }

  // 有效时长采样：前台且近期有交互才累计
  setInterval(function () {
    if (document.hidden) return
    if (Date.now() - lastInteract > IDLE_MS) return
    if (cur) cur.activeMs += TICK_MS
    sessionActive += TICK_MS
  }, TICK_MS)

  function endSession() {
    flushFeature()
    var now = Date.now()
    if (now - sessionStart >= 3000) {
      post('session_end', { durationMs: now - sessionStart, activeMs: sessionActive })
    }
  }

  document.addEventListener('visibilitychange', function () {
    if (document.hidden) {
      endSession()
      sessionStart = Date.now()
      sessionActive = 0
    } else {
      // 回到前台：重新登记当前功能，会话继续
      openFeature(featureOf(location.pathname.replace(/\/+$/, '') || '/'))
    }
  })
  window.addEventListener('pagehide', function () { endSession() })

  // 路由钩子
  ;['pushState', 'replaceState'].forEach(function (k) {
    var orig = history[k]
    history[k] = function () {
      var r = orig.apply(this, arguments)
      setTimeout(routeChange, 60)
      return r
    }
  })
  window.addEventListener('popstate', routeChange)

  // 初始上报
  setTimeout(routeChange, 300)
})()
