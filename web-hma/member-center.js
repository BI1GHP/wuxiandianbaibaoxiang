/*
 * 会员中心补丁（SPA 无源码，外置注入，不改动构建产物）
 * 1. /member 权益对比按当前实际会员门控统一重写（与 App MemberScreen 一致）：
 *    免费=训练/题库/本机日志/CSV 导出；PLUS=日志云同步/QSL 交换/跨端权益。
 * 2. /member 增加「账号与安全」入口，跳转独立账号页（修改密码/邮箱验证），
 *    与个人中心 /account 形成互通。
 * Vue 重渲染会覆盖注入内容，用 MutationObserver + 轮询幂等补齐。
 */
(function () {
  'use strict'

  var BENEFITS = {
    free: [
      ['全部训练模块', '听抄 / 背码 / 发码 / 考试'],
      ['题库 · 错题本', 'A / B / C 类题库与模拟考'],
      ['本机通联日志', 'QSO 记录本地保存与编辑'],
      ['CSV 导出', '日志一键导出，备份不丢失']
    ],
    plus: [
      ['日志云同步', 'App + 网页多设备同步通联日志'],
      ['QSL 卡片交换', '电子卡片设计、呼号查询与交换'],
      ['跨端会员权益', '会员标识在 App 与网页一致生效'],
      ['新功能优先体验', '更多高级功能持续开放']
    ]
  }

  var STYLE = '' +
    '#hma-benefits .plans{display:grid;grid-template-columns:1fr 1fr;gap:14px}' +
    '#hma-benefits .plan{border:1.5px solid var(--line,#2b1b0f);border-radius:14px;padding:16px;background:var(--surface-1,#fbf2de)}' +
    '#hma-benefits .plan--plus{border-color:#d97a22;box-shadow:3px 3px 0 rgba(217,122,34,.35)}' +
    '#hma-benefits .section-title{font-family:ui-monospace,Menlo,Consolas,monospace;font-size:10px;letter-spacing:2px;color:#7a6548}' +
    '#hma-benefits .plan strong{display:block;margin:6px 0 10px;font-size:16px;letter-spacing:1px}' +
    '#hma-benefits .plan ul{margin:0;padding-left:18px}' +
    '#hma-benefits .plan li{font-size:12.5px;line-height:1.9;color:#2b1b0f}' +
    '#hma-account-entry{margin:14px 0 0;display:flex;gap:10px;flex-wrap:wrap;align-items:center}' +
    '#hma-account-entry a{display:inline-flex;align-items:center;gap:6px;padding:10px 18px;border-radius:10px;' +
    'border:1.5px solid #2b1b0f;background:#fbf2de;color:#2b1b0f;font-size:13px;font-weight:700;text-decoration:none}' +
    '#hma-account-entry a:hover{border-color:#d97a22;color:#b45309}' +
    '@media (max-width:720px){#hma-benefits .plans{grid-template-columns:1fr}}'

  function ensureStyle() {
    if (document.getElementById('hma-member-center-style')) return
    var s = document.createElement('style')
    s.id = 'hma-member-center-style'
    s.textContent = STYLE
    document.head.appendChild(s)
  }

  function plansInnerHTML() {
    function col(title, cls, items) {
      var lis = items.map(function (it) {
        return '<li><b>' + it[0] + '</b> · ' + it[1] + '</li>'
      }).join('')
      return '<div class="plan ' + cls + '">' +
        '<span class="section-title">' + title + '</span>' +
        '<strong>' + (cls === 'plan--plus' ? 'PLUS 会员' : '免费版') + '</strong>' +
        '<ul>' + lis + '</ul></div>'
    }
    return col('FREE', '', BENEFITS.free) + col('PLUS', 'plan--plus', BENEFITS.plus)
  }

  function path() {
    return location.pathname.replace(/\/+$/, '') || '/'
  }

  function findNativeSection() {
    var heads = document.querySelectorAll('h2')
    for (var i = 0; i < heads.length; i++) {
      if ((heads[i].textContent || '').trim() === '权益对比') {
        var sec = heads[i].closest('section') || heads[i].parentElement
        // 跳过游客态注入卡，避免把补丁当成原生区块
        if (sec && sec.getAttribute('data-hma-guest') === '1') continue
        return sec
      }
    }
    return null
  }

  function patchBenefits(section) {
    var plans = section.querySelector('.plans')
    if (!plans) return
    if (plans.getAttribute('data-hma-benefits') === '1') return
    plans.setAttribute('data-hma-benefits', '1')
    plans.innerHTML = plansInnerHTML()
    section.id = 'hma-benefits'
  }

  var ENTRY_HTML = '<a href="/cw-sync/account.html">账号与安全（修改密码 / 邮箱验证）›</a>'

  function injectAccountEntryAfter(section) {
    if (document.getElementById('hma-account-entry')) return
    var box = document.createElement('div')
    box.id = 'hma-account-entry'
    box.innerHTML = ENTRY_HTML
    section.parentNode.insertBefore(box, section.nextSibling)
  }

  // 游客态：SPA 未登录时不渲染权益对比，补丁在页面底部补一张完整卡片
  function injectGuestCard() {
    if (document.querySelector('[data-hma-guest="1"]')) return
    var host = document.querySelector('main') || document.getElementById('app') || document.body
    var card = document.createElement('section')
    card.className = 'card panel'
    card.id = 'hma-benefits'
    card.setAttribute('data-hma-guest', '1')
    card.innerHTML =
      '<h2>权益对比</h2>' +
      '<div class="plans" data-hma-benefits="1">' + plansInnerHTML() + '</div>' +
      '<div id="hma-account-entry">' + ENTRY_HTML + '</div>'
    host.appendChild(card)
  }

  function scan() {
    if (path() !== '/member') return
    ensureStyle()
    var section = findNativeSection()
    if (section) {
      // 已登录：替换原生权益表并注入入口；移除游客注入卡避免重复
      var guest = document.querySelector('[data-hma-guest="1"]')
      if (guest) guest.remove()
      patchBenefits(section)
      injectAccountEntryAfter(section)
      return
    }
    // 游客：原生权益表不渲染，补一张（Vue 重渲染后由 observer/轮询重建）
    injectGuestCard()
  }

  var mo = null
  try {
    mo = new MutationObserver(function () { scan() })
    mo.observe(document.documentElement, { childList: true, subtree: true })
  } catch (e) {}
  setInterval(scan, 1200)
  window.addEventListener('popstate', scan)
  scan()
})()
