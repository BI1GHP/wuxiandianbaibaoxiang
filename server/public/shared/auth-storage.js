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

  window.HmaAuth = { load: load, save: save }
})()
