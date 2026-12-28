/*
 * 登录页“忘记密码？”入口（最小侵入补丁，无需重建 SPA）。
 * 注入到登录表单按钮区，跳转到账号云同步页的找回密码流程。
 * 对应 account.html 的 ?forgot=1 直达参数。
 */
(function () {
  'use strict'
  window.__hmaForgot = 'loaded'
  var HREF_BASE = '/cw-sync/account.html?forgot=1'
  var ROW_ID = 'hma-forgot-row'
  var STYLE_ID = 'hma-forgot-style'

  function ensureStyle() {
    if (document.getElementById(STYLE_ID)) return
    var style = document.createElement('style')
    style.id = STYLE_ID
    style.textContent =
      '#' + ROW_ID + '{margin-top:10px;text-align:right;font-size:12px;line-height:1.6}' +
      '#' + ROW_ID + ' a{color:inherit;opacity:.72;text-decoration:none;cursor:pointer}' +
      '#' + ROW_ID + ' a:hover{opacity:1;text-decoration:underline}'
    document.head.appendChild(style)
  }

  function buildHref() {
    var href = HREF_BASE
    try {
      var input =
        document.querySelector('.login input[type="email"]') ||
        document.querySelector('input[type="email"]') ||
        Array.prototype.slice.call(document.querySelectorAll('input')).filter(function (el) {
          return (el.placeholder || '').indexOf('邮箱') >= 0
        })[0]
      var email = input && input.value ? input.value.trim() : ''
      if (email) href += '&email=' + encodeURIComponent(email)
    } catch (e) {}
    return href
  }

  // 找到登录视图里的“登录/注册”提交按钮，返回其可插入链接的容器
  function findAnchor() {
    var actions = document.querySelector('.login__actions')
    if (actions) return { container: actions, after: null }
    var pw = document.querySelector('.login input[type="password"]') || document.querySelector('input[type="password"]')
    if (!pw) return null
    var scope = pw.closest('form') || pw.closest('.login__grid') || pw.parentElement.parentElement
    var btn = scope && (scope.querySelector('button[type="submit"]') ||
      Array.prototype.slice.call(scope.querySelectorAll('button')).filter(function (b) {
        return /登\s*录|登\s*录/.test(b.textContent || '')
      })[0])
    if (btn) {
      var box = btn.parentElement
      return { container: box, after: btn }
    }
    return { container: scope, after: null }
  }

  function inject() {
    if (document.getElementById(ROW_ID)) return
    var anchor = findAnchor()
    if (!anchor || !anchor.container) return
    ensureStyle()
    var row = document.createElement('div')
    row.id = ROW_ID
    var link = document.createElement('a')
    link.href = buildHref()
    link.textContent = '忘记密码？'
    row.appendChild(link)
    if (anchor.after && anchor.after.parentNode === anchor.container) {
      anchor.container.insertBefore(row, anchor.after.nextSibling)
    } else {
      anchor.container.appendChild(row)
    }
    window.__hmaForgot = 'injected'
  }

  var timer = setInterval(inject, 500)
  setTimeout(function () { clearInterval(timer) }, 120000)
  try {
    new MutationObserver(inject).observe(document.documentElement, { childList: true, subtree: true })
  } catch (e) {}
  inject()
})()
