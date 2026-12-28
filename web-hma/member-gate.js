/*
 * 会员门控补丁（SPA 无源码，外置注入，不改动构建产物）
 * 规则（与服务端 memberGate 一致）：
 *  - 总开关关闭：全部免费，不展示任何拦截；
 *  - 总开关开启：/qsl 工作台整体拦截（公开页 /qsl/u/:call、/qsl/confirm/:token 除外）；
 *    /log 保留本地查看与导出，仅云同步/交换操作受会员限制（横幅 + 403 弹窗）。
 *  - 配置/状态拉取失败时 fail-open，避免后端故障锁死页面。
 */
(function () {
  'use strict'

  var API = '/cw-sync/api/member'
  var LOG_RE = /\/api\/logs(\/|$|\?)/
  var state = {
    enabled: false,
    active: false,
    loggedIn: false,
    cfgAt: 0,
    statusAt: 0,
    checking: false
  }
  var bannerDismissed = false

  function token() {
    try {
      var raw = localStorage.getItem('hma.auth')
      if (!raw) return ''
      var v = JSON.parse(raw)
      return v && v.accessToken ? v.accessToken : ''
    } catch (e) { return '' }
  }

  function fetchJson(url, headers) {
    return fetch(url, { headers: headers || {} }).then(function (r) {
      return r.json().catch(function () { return {} }).then(function (j) {
        return { status: r.status, json: j }
      })
    })
  }

  function refresh(force) {
    var now = Date.now()
    var jobs = []
    if (force || now - state.cfgAt > 60000) {
      state.cfgAt = now
      jobs.push(fetchJson(API + '/config').then(function (r) {
        if (r.json && typeof r.json.enabled === 'boolean') state.enabled = r.json.enabled
      }).catch(function () {}))
    }
    var at = token()
    state.loggedIn = !!at
    if (at && (force || now - state.statusAt > 30000)) {
      state.statusAt = now
      jobs.push(fetchJson(API + '/status', { authorization: 'Bearer ' + at }).then(function (r) {
        if (r.json && r.json.ok) state.active = !!r.json.active
      }).catch(function () {}))
    } else if (!at) {
      state.active = false
    }
    return Promise.all(jobs).then(function () { apply() })
  }

  function path() {
    return location.pathname.replace(/\/+$/, '') || '/'
  }
  function isQslPublic(p) {
    return p.indexOf('/qsl/u/') === 0 || p.indexOf('/qsl/confirm/') === 0
  }

  var STYLE = '' +
    '#hma-gate-mask{position:fixed;inset:0;z-index:9998;background:rgba(43,27,15,.55);display:flex;align-items:center;justify-content:center;padding:20px}' +
    '#hma-gate-card{width:min(440px,100%);background:#fbf2de;border:2px solid #2b1b0f;border-radius:18px;box-shadow:0 18px 48px rgba(43,27,15,.35);padding:26px 24px;text-align:center;color:#2b1b0f}' +
    '#hma-gate-card h2{margin:0 0 8px;font-size:20px;letter-spacing:2px}' +
    '#hma-gate-card p{margin:0 0 18px;color:#7a6548;font-size:13px;line-height:1.8}' +
    '#hma-gate-card .row{display:flex;gap:10px;justify-content:center;flex-wrap:wrap}' +
    '#hma-gate-card a,.hma-gate-btn{display:inline-block;background:#d97a22;color:#fbf2de;border:2px solid #2b1b0f;border-radius:10px;padding:10px 18px;font-size:13px;font-weight:700;text-decoration:none;cursor:pointer;font-family:inherit}' +
    '#hma-gate-card a.ghost{background:transparent;color:#7a6548;font-weight:400}' +
    '#hma-log-banner{display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin:0 0 14px;padding:10px 14px;border:1px solid #d97a22;border-radius:12px;background:rgba(217,122,34,.10);color:#2b1b0f;font-size:12px;line-height:1.6}' +
    '#hma-log-banner .spacer{flex:1}' +
    '#hma-log-banner a{color:#b45309;font-weight:700;text-decoration:none;border:1px solid #d97a22;border-radius:8px;padding:4px 12px;background:#fbf2de}' +
    '#hma-log-banner button{border:0;background:transparent;color:#7a6548;cursor:pointer;font-size:14px}'

  function ensureStyle() {
    if (document.getElementById('hma-gate-style')) return
    var s = document.createElement('style')
    s.id = 'hma-gate-style'
    s.textContent = STYLE
    document.head.appendChild(s)
  }

  function gateMaskHTML(title, desc) {
    return '<div id="hma-gate-mask"><div id="hma-gate-card">' +
      '<div style="font-family:monospace;font-size:10px;letter-spacing:3px;color:#7a6548">MEMBER ONLY</div>' +
      '<h2>' + title + '</h2>' +
      '<p>' + desc + '</p>' +
      '<div class="row"><a href="/member">开通会员</a><a class="ghost" href="/">返回首页</a></div>' +
      '</div></div>'
  }

  function showQslGate() {
    ensureStyle()
    if (document.getElementById('hma-gate-mask')) return
    var wrap = document.createElement('div')
    wrap.innerHTML = gateMaskHTML('QSL 电子卡片', 'QSL 卡片设计、呼号查询与通联交换为会员功能。<br>开通会员后即可使用；已发出的公开卡片链接不受影响。')
    document.body.appendChild(wrap.firstChild)
  }
  function hideQslGate() {
    var el = document.getElementById('hma-gate-mask')
    if (el) el.remove()
  }

  function showLogBanner() {
    if (bannerDismissed) return
    ensureStyle()
    if (document.getElementById('hma-log-banner')) return
    var main = document.querySelector('main') || document.getElementById('app') || document.body
    var b = document.createElement('div')
    b.id = 'hma-log-banner'
    b.innerHTML = '<span>🔒 通联日志云同步为会员功能；当前可本地记录、查看与导出 CSV。</span>' +
      '<span class="spacer"></span><a href="/member">开通会员</a>' +
      '<button type="button" aria-label="关闭">×</button>'
    b.querySelector('button').addEventListener('click', function () {
      bannerDismissed = true
      b.remove()
    })
    main.insertBefore(b, main.firstChild)
  }
  function hideLogBanner() {
    var el = document.getElementById('hma-log-banner')
    if (el) el.remove()
  }

  function showMemberModal(feature) {
    ensureStyle()
    var old = document.getElementById('hma-gate-mask')
    if (old) old.remove()
    var wrap = document.createElement('div')
    wrap.innerHTML = gateMaskHTML((feature || '该功能') + ' · 会员功能', '会员功能开放后，云同步与交换服务仅对会员开放。<br>本地数据与导出仍可正常使用。')
    document.body.appendChild(wrap.firstChild)
    var mask = document.getElementById('hma-gate-mask')
    mask.addEventListener('click', function (e) { if (e.target === mask) mask.remove() })
  }

  function apply() {
    var p = path()
    var gated = state.enabled && !state.active
    var qslBlock = gated && p === '/qsl'
    var logBlock = gated && p === '/log'
    if (qslBlock) showQslGate(); else hideQslGate()
    if (logBlock) showLogBanner(); else hideLogBanner()
  }

  // 包装 fetch：日志云接口 403 时弹开通引导（QSL 已由路由遮罩覆盖）
  var origFetch = window.fetch
  if (origFetch && !window.__hmaGateFetchWrapped) {
    window.__hmaGateFetchWrapped = true
    window.fetch = function (input, init) {
      var url = typeof input === 'string' ? input : ((input && input.url) || '')
      return origFetch.apply(this, arguments).then(function (res) {
        // 仅在日志页弹云同步提示，避免异步请求在离开页面后替换 QSL 遮罩
        if (state.enabled && res.status === 403 && LOG_RE.test(url) && path() === '/log') {
          res.clone().json().then(function (j) {
            if (j && j.code === 'member_required') showMemberModal('通联日志云同步')
          }).catch(function () {})
        }
        return res
      })
    }
  }

  // 路由监听（history 模式）
  function onRoute() { refresh(true).catch(function () {}) }
  ;['pushState', 'replaceState'].forEach(function (k) {
    var orig = history[k]
    history[k] = function () {
      var r = orig.apply(this, arguments)
      setTimeout(onRoute, 60)
      return r
    }
  })
  window.addEventListener('popstate', onRoute)
  document.addEventListener('visibilitychange', function () {
    if (!document.hidden) refresh(true).catch(function () {})
  })
  window.addEventListener('storage', function (e) {
    if (e.key === 'hma.auth') refresh(true).catch(function () {})
  })
  // 兜底轮询：Vue 重渲染/首次加载后确保横幅与遮罩在位
  setInterval(function () { apply() }, 1500)
  refresh(true).catch(function () {})
})()
