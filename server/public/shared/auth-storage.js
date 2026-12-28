/*
 * 跨应用登录态读取：独立页同时兼容
 *  - cw-sync 体系：localStorage.cw_access / cw_refresh
 *  - 主站 SPA（Vue 构建产物）：某个 JSON 键 {accessToken, refreshToken, user}
 * 同一套 HMA JWT，仅存储位置不同；保存时两种位置都更新，避免 SPA 会话失效。
 */
(function () {
  'use strict'

  function load() {
    var access = localStorage.getItem('cw_access') || ''
    var refresh = localStorage.getItem('cw_refresh') || ''
    var sourceKey = ''
    var user = null

    if (!access || !refresh) {
      for (var i = 0; i < localStorage.length; i++) {
        var key = localStorage.key(i)
        if (key === 'cw_access' || key === 'cw_refresh') continue
        try {
          var raw = localStorage.getItem(key)
          if (!raw || raw.charAt(0) !== '{') continue
          var v = JSON.parse(raw)
          if (v && v.accessToken && v.refreshToken) {
            if (!access) access = v.accessToken
            if (!refresh) refresh = v.refreshToken
            sourceKey = key
            user = v.user || null
            break
          }
        } catch (e) { /* 非 JSON 键忽略 */ }
      }
    }
    return { access: access, refresh: refresh, sourceKey: sourceKey, user: user }
  }

  function save(access, refresh, sourceKey) {
    if (access) localStorage.setItem('cw_access', access)
    if (refresh) localStorage.setItem('cw_refresh', refresh)
    if (sourceKey) {
      try {
        var v = JSON.parse(localStorage.getItem(sourceKey) || '{}')
        if (access) v.accessToken = access
        if (refresh) v.refreshToken = refresh
        localStorage.setItem(sourceKey, JSON.stringify(v))
      } catch (e) { /* 原键不可写时仅保留 cw_ 键 */ }
    }
  }

  /**
   * APP WebView 令牌引导：change-password.html?at=ACCESS&rt=REFRESH&u=USERNAME
   * 写入 hma.auth 后立即从地址栏移除令牌参数，避免留在历史记录/分享链接中。
   */
  function bootstrapFromUrl() {
    try {
      var params = new URLSearchParams(location.search)
      var at = params.get('at')
      var rt = params.get('rt')
      var un = params.get('u')
      if (!at && !rt) return
      var key = 'hma.auth'
      var v = {}
      try { v = JSON.parse(localStorage.getItem(key) || '{}') || {} } catch (e) { v = {} }
      if (at) v.accessToken = at
      if (rt) v.refreshToken = rt
      if (un) v.user = Object.assign({}, v.user, { username: un })
      localStorage.setItem(key, JSON.stringify(v))
      params.delete('at'); params.delete('rt'); params.delete('u')
      var qs = params.toString()
      history.replaceState(null, '', location.pathname + (qs ? '?' + qs : '') + location.hash)
    } catch (e) { /* 参数解析失败时忽略，走正常登录态读取 */ }
  }
  bootstrapFromUrl()

  window.HmaAuth = { load: load, save: save }
})()
