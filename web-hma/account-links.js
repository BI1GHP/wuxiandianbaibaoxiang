/*
 * 个人中心“账号操作”区注入“修改密码”入口（最小侵入，不改构建产物）。
 * 跳转到独立专用页 /cw-sync/change-password.html（邮箱验证码核对流程）。
 * 复用 SPA 全局 .btn 样式；Vue 重渲染后由 observer 自动重新注入。
 */
(function () {
  'use strict'
  var ROW_ID = 'hma-account-change'
  var HREF = '/cw-sync/change-password.html'

  function inject() {
    var logout = null
    var buttons = document.querySelectorAll('button')
    for (var i = 0; i < buttons.length; i++) {
      if ((buttons[i].textContent || '').trim() === '退出登录') { logout = buttons[i]; break }
    }
    if (!logout) return

    var row = logout.parentElement
    if (!row || row.querySelector('#' + ROW_ID)) return

    var link = document.createElement('a')
    link.id = ROW_ID
    link.className = 'btn'
    link.href = HREF
    link.textContent = '修改密码'
    // 放在“退出登录”按钮之前，保持操作顺序：改密 / 退出 / 注销
    row.insertBefore(link, logout)
  }

  var timer = setInterval(inject, 600)
  setTimeout(function () { clearInterval(timer) }, 120000)
  try {
    new MutationObserver(inject).observe(document.documentElement, { childList: true, subtree: true })
  } catch (e) {}
  inject()
})()
