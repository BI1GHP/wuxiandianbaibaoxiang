/*
 * 蛤蟆HAM宝典 · 独立页统一顶部导航
 * 用法：<body data-page="account"> ... </body>，页面引入本脚本。
 * - 页面已有 .topnav 容器时：填充统一菜单项（保留容器布局）。
 * - 没有时：在 .wrap 顶部（或 body 顶部）插入统一导航。
 */
(function () {
  'use strict'

  var ITEMS = [
    { page: 'home', label: '首页', href: '/' },
    { page: 'account', label: '账号云同步', href: '/cw-sync/account.html' },
    { page: 'coach', label: '教练看板', href: '/cw-sync/coach.html' },
    { page: 'accounts', label: '注册用户', href: '/cw-sync/accounts.html' },
    { page: 'mailbox', label: '站长信箱', href: '/cw-sync/mailbox.html' },
    { page: 'analytics', label: '访问统计', href: '/cw-sync/analytics.html' },
    { page: 'admin', label: '管理后台', href: '/cw-sync/admin.html' }
  ]

  // 找回/修改密码等账号辅助页：仅保留首页与个人中心入口（APP WebView 场景，
  // 不暴露教练看板/管理后台等运营入口）
  var MINIMAL_PAGES = { forgot: true, change: true }
  var MINIMAL_ITEMS = [
    { page: 'home', label: '首页', href: '/' },
    { page: 'account', label: '个人中心', href: '/cw-sync/account.html' }
  ]

  function currentPage() {
    var p = document.body.getAttribute('data-page') || ''
    if (p) return p
    var path = location.pathname
    if (/account\.html/.test(path)) return 'account'
    if (/coach\.html/.test(path)) return 'coach'
    if (/accounts\.html/.test(path)) return 'accounts'
    if (/mailbox\.html/.test(path)) return 'mailbox'
    if (/analytics\.html/.test(path)) return 'analytics'
    if (/admin\.html/.test(path)) return 'admin'
    if (/forgot-password/.test(path)) return 'forgot'
    if (/change-password/.test(path)) return 'change'
    return 'home'
  }

  function buildNav() {
    var cur = currentPage()
    var items = MINIMAL_PAGES[cur] ? MINIMAL_ITEMS : ITEMS
    var nav = document.createElement('nav')
    nav.className = 'site-nav'
    nav.setAttribute('aria-label', '站点导航')

    var brand = document.createElement('a')
    brand.className = 'site-nav__brand'
    brand.href = '/'
    brand.innerHTML =
      '<img src="/icons/icon.svg" alt="" onerror="this.style.display=\'none\'" />' +
      '<span>蛤蟆HAM宝典</span>'
    nav.appendChild(brand)

    var links = document.createElement('div')
    links.className = 'site-nav__links'
    items.forEach(function (it) {
      var a = document.createElement('a')
      a.className = 'nav-item' + (it.page === cur ? ' active' : '')
      a.href = it.href
      a.textContent = it.label
      links.appendChild(a)
    })
    nav.appendChild(links)
    return nav
  }

  function mount() {
    var nav = buildNav()
    // 账号辅助页预置了空的 nav.site-nav 占位：直接填充，避免再插入一份导航
    var placeholder = document.querySelector('nav.site-nav')
    if (placeholder) {
      placeholder.replaceWith(nav)
      return
    }
    var existing = document.querySelector('.topnav')
    if (existing) {
      // 用统一导航整体替换旧 topnav（旧容器样式不再参与，保证全站一致）
      existing.replaceWith(nav)
      return
    }
    // 注意：部分页面（如 cw.html）内部存在 class="row wrap" 的弹性行，
    // 且可能位于 [hidden] 折叠区内，不能误选；仅当 .wrap 可见时才挂入，
    // 否则统一挂到 body 顶部，保证导航始终可见。
    var host = document.querySelector('.wrap')
    if (host && host.closest('[hidden]')) host = null
    if (!host) host = document.body
    host.insertBefore(nav, host.firstChild)
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', mount)
  } else {
    mount()
  }
})()
