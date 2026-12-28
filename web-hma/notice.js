/* 站点公共组件：顶端公告栏 + 站长信箱
 * 由 index.html / handbook.html 里的 <script src="/notice.js" defer> 引入；
 * 样式全部走站点 CSS 变量（--surface-1 / --line / --amber / --text），随主题自动换肤。
 * 关闭信箱悬浮按钮：<script src="/notice.js" data-mail="0" defer>
 */
(function () {
  'use strict'

  var API = '/cw-sync/api'
  var scriptEl = document.currentScript
  var withMailbox = !scriptEl || scriptEl.getAttribute('data-mail') !== '0'
  var FONT = '-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif'
  var MONO = 'ui-monospace,SFMono-Regular,Menlo,Consolas,monospace'

  var CSS = [
    /* ---- 公告栏 ---- */
    '#cwNotice{position:relative;z-index:60;background:var(--surface-1,#0d1422);border-bottom:1px solid var(--line,#1e293b);color:var(--text,#f8fafc)}',
    '#cwNotice::before{content:"";position:absolute;left:0;right:0;top:0;height:2px;background:linear-gradient(90deg,transparent,var(--amber,#38bdf8),transparent);opacity:.6}',
    '.cw-notice__inner{max-width:var(--max-width,1180px);margin:0 auto;display:flex;align-items:center;gap:10px;padding:7px 14px;min-height:34px;font:500 13px/1.4 ' + FONT + '}',
    '.cw-notice__led{flex:0 0 auto;width:6px;height:6px;border-radius:50%;background:var(--amber,#38bdf8);box-shadow:0 0 8px var(--amber,#38bdf8);animation:cwNoticePulse 2.6s ease-in-out infinite}',
    '@keyframes cwNoticePulse{0%,100%{opacity:1}50%{opacity:.3}}',
    '.cw-notice__tag{flex:0 0 auto;font:600 10px/1 ' + MONO + ';letter-spacing:1.5px;color:var(--amber,#38bdf8);border:1px solid var(--line,#1e293b);border-radius:999px;padding:4px 8px}',
    '.cw-notice__win{flex:1 1 auto;overflow:hidden;position:relative;height:20px}',
    '.cw-notice__track{display:flex;transition:transform .5s cubic-bezier(.4,0,.2,1)}',
    '.cw-notice__item{flex:0 0 100%;display:flex;align-items:center;gap:8px;height:20px;min-width:0;white-space:nowrap}',
    '.cw-notice__lv{flex:0 0 auto;font:600 10px/1 ' + MONO + ';padding:3px 6px;border-radius:6px;background:rgba(56,189,248,.14);color:var(--amber,#38bdf8)}',
    '.cw-notice__lv--important{background:rgba(245,158,11,.16);color:#eab308}',
    '.cw-notice__lv--warning{background:rgba(248,113,113,.16);color:#f87171}',
    '.cw-notice__text{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}',
    '.cw-notice__dots{flex:0 0 auto;display:flex;gap:5px}',
    '.cw-notice__dot{width:6px;height:6px;padding:0;border:0;border-radius:50%;background:var(--line,#1e293b);cursor:pointer;opacity:.75}',
    '.cw-notice__dot.on{background:var(--amber,#38bdf8);opacity:1}',
    '.cw-notice__x{flex:0 0 auto;width:22px;height:22px;padding:0;border:1px solid transparent;border-radius:50%;background:transparent;color:var(--dim,#94a3b8);font:400 16px/1 ' + FONT + ';cursor:pointer}',
    '.cw-notice__x:hover{border-color:var(--line,#1e293b);color:var(--text,#f8fafc)}',
    '@media(max-width:520px){.cw-notice__inner{padding:6px 10px;gap:7px;font-size:12px}.cw-notice__dots{display:none}.cw-notice__tag{padding:3px 6px}}',
    /* ---- 站长信箱悬浮按钮（留出左下角在线/访客统计的位置） ---- */
    '#cwMailFab{position:fixed;left:14px;bottom:calc(58px + env(safe-area-inset-bottom));z-index:9997;display:flex;align-items:center;gap:7px;height:38px;padding:0 15px 0 12px;border:1px solid var(--line,#1e293b);border-radius:19px;background:var(--surface-1,#0d1422);color:var(--text,#f8fafc);font:600 13px/1 ' + FONT + ';cursor:pointer;box-shadow:0 8px 22px rgba(2,6,23,.34)}',
    '#cwMailFab:hover{border-color:var(--amber,#38bdf8);color:var(--amber,#38bdf8)}',
    '#cwMailFab svg{width:16px;height:16px;flex:0 0 auto}',
    '@media(max-width:520px){#cwMailFab{bottom:calc(112px + env(safe-area-inset-bottom));height:36px;font-size:12.5px}}',
    /* ---- 信箱弹窗 ---- */
    '.cw-mail-mask{position:fixed;inset:0;z-index:9999;display:flex;align-items:center;justify-content:center;padding:18px;background:rgba(3,7,18,.62);-webkit-backdrop-filter:blur(3px);backdrop-filter:blur(3px)}',
    '.cw-mail-card{width:min(560px,100%);max-height:calc(100vh - 48px);overflow:auto;border:1px solid var(--line,#1e293b);border-radius:18px;background:var(--surface-1,#0d1422);color:var(--text,#f8fafc);box-shadow:0 24px 60px rgba(2,6,23,.5);font:400 13px/1.6 ' + FONT + '}',
    '.cw-mail-head{display:flex;align-items:center;gap:10px;padding:14px 16px;border-bottom:1px solid var(--line,#1e293b)}',
    '.cw-mail-head b{font-size:15px;letter-spacing:1px}',
    '.cw-mail-head span{flex:1 1 auto;font:400 10px/1.4 ' + MONO + ';color:var(--dim,#94a3b8)}',
    '.cw-mail-x{width:26px;height:26px;padding:0;border:1px solid transparent;border-radius:50%;background:transparent;color:var(--dim,#94a3b8);font:400 18px/1 ' + FONT + ';cursor:pointer}',
    '.cw-mail-x:hover{border-color:var(--line,#1e293b);color:var(--text,#f8fafc)}',
    '.cw-mail-tabs{display:flex;gap:8px;padding:12px 16px 0}',
    '.cw-mail-tab{padding:7px 14px;border:1px solid var(--line,#1e293b);border-radius:999px;background:var(--surface-2,#0a111e);color:var(--dim,#94a3b8);font:600 12px/1 ' + FONT + ';cursor:pointer}',
    '.cw-mail-tab.on{border-color:var(--amber,#38bdf8);color:var(--amber,#38bdf8);background:rgba(56,189,248,.1)}',
    '.cw-mail-pane{padding:14px 16px 16px}',
    '.cw-mail-field{width:100%;margin-bottom:9px;padding:9px 11px;border:1px solid var(--line,#1e293b);border-radius:10px;background:var(--surface-2,#0a111e);color:var(--text,#f8fafc);font:400 13px/1.5 ' + FONT + ';outline:none}',
    '.cw-mail-field:focus{border-color:var(--amber,#38bdf8)}',
    'textarea.cw-mail-field{min-height:120px;resize:vertical}',
    '.cw-mail-row{display:flex;gap:10px;align-items:center;margin-top:4px}',
    '.cw-mail-primary{flex:1 1 auto;padding:10px 14px;border:1px solid var(--amber,#38bdf8);border-radius:10px;background:var(--amber,#38bdf8);color:#04121e;font:700 13px/1 ' + FONT + ';cursor:pointer}',
    '.cw-mail-primary:disabled{opacity:.5;cursor:not-allowed}',
    '.cw-mail-status{margin-top:10px;font:400 11px/1.6 ' + MONO + ';color:var(--dim,#94a3b8);white-space:pre-wrap}',
    '.cw-mail-status.ok{color:var(--green,#34d399)}',
    '.cw-mail-status.err{color:var(--red,#f87171)}',
    '.cw-mail-thread{margin-top:12px;display:flex;flex-direction:column;gap:9px}',
    '.cw-mail-msg{padding:10px 12px;border:1px solid var(--line,#1e293b);border-radius:12px;background:var(--surface-2,#0a111e);font-size:12.5px}',
    '.cw-mail-msg--me{border-color:rgba(56,189,248,.35)}',
    '.cw-mail-msg--boss{border-color:rgba(52,211,153,.35)}',
    '.cw-mail-msg i{display:block;margin-bottom:4px;font:600 10px/1 ' + MONO + ';font-style:normal;letter-spacing:1px;color:var(--dim,#94a3b8)}',
    '.cw-mail-msg p{margin:0;white-space:pre-wrap;word-break:break-word}',
    '.cw-mail-hint{font:400 10.5px/1.6 ' + MONO + ';color:var(--dim,#94a3b8)}',
    '.cw-mail-ids{display:flex;flex-wrap:wrap;gap:6px;margin-top:8px}',
    '.cw-mail-id{padding:4px 9px;border:1px solid var(--line,#1e293b);border-radius:999px;background:var(--surface-2,#0a111e);color:var(--amber,#38bdf8);font:600 11px/1 ' + MONO + ';cursor:pointer}',
    'html.cw-has-notice #app .shell{min-height:calc(100vh - var(--cw-notice-h,0px))}',
    /* ---- 首页入口融合：卫星追踪 + 太阳系 同框各占一半 ---- */
    '.cw-pair{display:flex;flex-wrap:wrap;gap:0;margin:0;border:1px solid var(--line,#1e293b);border-radius:16px;overflow:hidden;background:var(--surface-1,#0d1422);box-shadow:0 8px 24px rgba(0,0,0,.12)}',
    '.cw-pair>.sat-entry{flex:1 1 0!important;width:auto!important;min-width:0!important;max-width:none!important;margin:0!important;padding:12px 16px!important;border:0!important;border-radius:0!important;background:transparent!important;box-shadow:none!important;transform:none!important}',
    '.cw-pair>.sat-entry+.sat-entry{border-left:1px solid var(--line,#1e293b)!important}',
    '.cw-pair>.sat-entry:hover{transform:none!important;background:rgba(56,189,248,.06)!important}',
    '.cw-pair .sat-entry__text b{font-size:15px}',
    '.cw-pair .sat-entry__text small{display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}',
    'html[data-theme=frog] .cw-pair{border:2px solid var(--line,#2b1b0f);box-shadow:4px 4px #e08a2c}',
    '@media(max-width:720px){.cw-pair{flex-direction:column}.cw-pair>.sat-entry{flex:1 1 auto!important;padding:11px 13px!important}.cw-pair>.sat-entry+.sat-entry{border-left:0!important;border-top:1px solid var(--line,#1e293b)!important}}',
    /* ---- 更新公告弹窗（按公告 id 只弹一次） ---- */
    '#cwUpdMask{position:fixed;inset:0;z-index:100000;display:flex;align-items:center;justify-content:center;padding:20px;background:rgba(3,7,18,.66);-webkit-backdrop-filter:blur(4px);backdrop-filter:blur(4px);animation:cwUpdFade .25s ease}',
    '@keyframes cwUpdFade{from{opacity:0}to{opacity:1}}',
    '#cwUpdCard{width:min(580px,100%);max-height:84vh;display:flex;flex-direction:column;border:1px solid var(--line,#1e293b);border-radius:20px;background:var(--surface-1,#0d1422);color:var(--text,#f8fafc);box-shadow:0 28px 70px rgba(2,6,23,.55);overflow:hidden;animation:cwUpdPop .32s cubic-bezier(.2,.9,.3,1.2)}',
    '@keyframes cwUpdPop{from{opacity:0;transform:translateY(18px) scale(.97)}to{opacity:1;transform:none}}',
    '.cw-upd-head{position:relative;padding:18px 20px 15px;border-bottom:1px solid var(--line,#1e293b);background:linear-gradient(135deg,rgba(56,189,248,.12),rgba(56,189,248,.02))}',
    '.cw-upd-badges{display:flex;align-items:center;gap:8px;margin-bottom:9px}',
    '.cw-upd-tag{flex:0 0 auto;font:700 10px/1 ' + MONO + ';letter-spacing:2px;color:#04121e;background:var(--amber,#38bdf8);border-radius:999px;padding:4px 9px}',
    '.cw-upd-ver{flex:0 0 auto;font:600 10.5px/1 ' + MONO + ';color:var(--amber,#38bdf8);border:1px solid var(--line,#1e293b);border-radius:999px;padding:4px 9px}',
    '.cw-upd-date{flex:1 1 auto;text-align:right;font:400 10.5px/1 ' + MONO + ';color:var(--dim,#94a3b8)}',
    '.cw-upd-title{margin:0;padding-right:30px;font-size:18px;font-weight:800;letter-spacing:.5px;line-height:1.45}',
    '.cw-upd-x{position:absolute;top:13px;right:13px;width:30px;height:30px;padding:0;border:1px solid transparent;border-radius:50%;background:transparent;color:var(--dim,#94a3b8);font:400 20px/1 ' + FONT + ';cursor:pointer}',
    '.cw-upd-x:hover{border-color:var(--line,#1e293b);color:var(--text,#f8fafc)}',
    '.cw-upd-body{padding:17px 20px;overflow-y:auto;font:400 13.5px/1.85 ' + FONT + ';white-space:normal;word-break:break-word}',
    '.cw-upd-body p{margin:0 0 10px}.cw-upd-body p:last-child{margin-bottom:0}',
    '.cw-upd-foot{padding:13px 20px 17px;border-top:1px solid var(--line,#1e293b);display:flex;justify-content:flex-end}',
    '.cw-upd-btn{min-width:132px;padding:11px 22px;border:0;border-radius:12px;background:var(--amber,#38bdf8);color:#04121e;font:700 14px/1 ' + FONT + ';letter-spacing:2px;cursor:pointer;box-shadow:0 8px 22px rgba(56,189,248,.32);transition:filter .15s,transform .15s}',
    '.cw-upd-btn:hover{filter:brightness(1.08);transform:translateY(-1px)}',
    'body.cw-upd-lock{overflow:hidden}',
    '@media(max-width:520px){#cwUpdMask{padding:12px}.cw-upd-head{padding:15px 16px 12px}.cw-upd-title{font-size:16px}.cw-upd-body{padding:14px 16px;font-size:13px}.cw-upd-foot{padding:11px 16px 15px}.cw-upd-btn{width:100%}}'
  ].join('\n')

  function injectCss() {
    if (document.getElementById('cwNoticeCss')) return
    var style = document.createElement('style')
    style.id = 'cwNoticeCss'
    style.textContent = CSS
    ;(document.head || document.documentElement).appendChild(style)
  }

  function esc(text) {
    return String(text == null ? '' : text).replace(/[&<>"']/g, function (ch) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[ch]
    })
  }

  function readAuthToken() {
    try {
      var raw = localStorage.getItem('hma.auth')
      if (!raw) return ''
      var auth = JSON.parse(raw)
      return auth && auth.accessToken ? String(auth.accessToken) : ''
    } catch (error) {
      return ''
    }
  }

  /* ---------------- 公告栏 ---------------- */

  function noticeLevelText(level) {
    if (level === 'important') return '重要'
    if (level === 'warning') return '提示'
    return ''
  }

  var noticeTimer = null
  var noticeIndex = 0
  var noticeCount = 0
  var noticeTrack = null

  function paintNotice() {
    if (!noticeTrack) return
    noticeTrack.style.transform = 'translateX(' + -noticeIndex * 100 + '%)'
    var dots = noticeTrack.parentNode && noticeTrack.parentNode.parentNode
      ? noticeTrack.parentNode.parentNode.querySelectorAll('.cw-notice__dot')
      : []
    for (var i = 0; i < dots.length; i++) {
      dots[i].className = 'cw-notice__dot' + (i === noticeIndex ? ' on' : '')
    }
  }

  function startNoticeTimer() {
    if (noticeTimer || noticeCount < 2) return
    noticeTimer = setInterval(function () {
      noticeIndex = (noticeIndex + 1) % noticeCount
      paintNotice()
    }, 6000)
  }

  function stopNoticeTimer() {
    if (noticeTimer) {
      clearInterval(noticeTimer)
      noticeTimer = null
    }
  }

  function renderNotices(list) {
    if (!list || !list.length) return
    if (document.getElementById('cwNotice')) return

    var signature = list.map(function (item) { return item.id }).join(',')
    try {
      var closed = JSON.parse(localStorage.getItem('cw.notice.closed') || 'null')
      if (closed && closed.signature === signature && Date.now() < closed.until) return
    } catch (error) {}

    var bar = document.createElement('div')
    bar.id = 'cwNotice'
    bar.setAttribute('role', 'region')
    bar.setAttribute('aria-label', '站点公告')

    var itemsHTML = list.map(function (item) {
      var level = item.level || 'info'
      return '<div class="cw-notice__item">' +
        (level !== 'info' ? '<span class="cw-notice__lv cw-notice__lv--' + esc(level) + '">' + noticeLevelText(level) + '</span>' : '') +
        '<span class="cw-notice__text">' + esc(item.text) + '</span>' +
        '</div>'
    }).join('')

    var dotsHTML = list.length > 1
      ? '<div class="cw-notice__dots">' + list.map(function (item, index) {
        return '<button class="cw-notice__dot' + (index === 0 ? ' on' : '') + '" data-index="' + index + '" aria-label="第 ' + (index + 1) + ' 条公告"></button>'
      }).join('') + '</div>'
      : ''

    bar.innerHTML =
      '<div class="cw-notice__inner">' +
      '<span class="cw-notice__led"></span>' +
      '<span class="cw-notice__tag">公告</span>' +
      '<div class="cw-notice__win"><div class="cw-notice__track">' + itemsHTML + '</div></div>' +
      dotsHTML +
      '<button class="cw-notice__x" aria-label="关闭公告">×</button>' +
      '</div>'

    document.body.insertBefore(bar, document.body.firstChild)
    noticeTrack = bar.querySelector('.cw-notice__track')
    noticeCount = list.length
    noticeIndex = 0
    paintNotice()

    bar.addEventListener('mouseenter', stopNoticeTimer)
    bar.addEventListener('mouseleave', startNoticeTimer)
    bar.addEventListener('focusin', stopNoticeTimer)
    bar.addEventListener('focusout', startNoticeTimer)

    bar.addEventListener('click', function (event) {
      var dot = event.target.closest('.cw-notice__dot')
      if (dot) {
        noticeIndex = Number(dot.getAttribute('data-index')) || 0
        paintNotice()
        return
      }
      if (event.target.closest('.cw-notice__x')) {
        bar.parentNode.removeChild(bar)
        noticeTrack = null
        stopNoticeTimer()
        document.documentElement.style.setProperty('--cw-notice-h', '0px')
        try {
          localStorage.setItem('cw.notice.closed', JSON.stringify({
            signature: signature,
            until: Date.now() + 86400000
          }))
        } catch (error) {}
      }
    })

    var height = bar.offsetHeight || 35
    document.documentElement.style.setProperty('--cw-notice-h', height + 'px')
    document.documentElement.classList.add('cw-has-notice')
    startNoticeTimer()
  }

  function loadNotices() {
    var headers = {}
    var token = readAuthToken()
    if (token) headers.authorization = 'Bearer ' + token
    fetch(API + '/notices' + (token ? '?t=' + Date.now() : ''), { headers: headers, cache: 'no-store' })
      .then(function (res) { return res.json() })
      .then(function (data) {
        if (!data || !data.ok) return
        renderNotices((data.site || []).concat(data.member || []))
      })
      .catch(function () {})
  }

  /* ---------------- 站长信箱 ---------------- */

  function mailIds() {
    try {
      var list = JSON.parse(localStorage.getItem('cw.mail.ids') || '[]')
      return Array.isArray(list) ? list : []
    } catch (error) {
      return []
    }
  }

  function rememberMailId(id) {
    try {
      var list = mailIds().filter(function (one) { return one !== id })
      list.unshift(id)
      localStorage.setItem('cw.mail.ids', JSON.stringify(list.slice(0, 5)))
    } catch (error) {}
  }

  function buildMailbox() {
    if (document.getElementById('cwMailFab')) return

    var fab = document.createElement('button')
    fab.id = 'cwMailFab'
    fab.type = 'button'
    fab.title = '给站长写信 / 查看回信'
    fab.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="2.5" y="4.5" width="19" height="15" rx="2.5"/><path d="m3 6 9 6.5L21 6"/></svg><span>站长信箱</span>'

    var mask = document.createElement('div')
    mask.className = 'cw-mail-mask'
    mask.id = 'cwMailMask'
    mask.style.display = 'none'
    mask.innerHTML =
      '<div class="cw-mail-card" role="dialog" aria-modal="true" aria-label="站长信箱">' +
      '<div class="cw-mail-head"><b>站长信箱</b><span>一般 72 小时内回信 · 请留存来信编号</span><button class="cw-mail-x" type="button" aria-label="关闭">×</button></div>' +
      '<div class="cw-mail-tabs">' +
      '<button class="cw-mail-tab on" type="button" data-tab="write">写信</button>' +
      '<button class="cw-mail-tab" type="button" data-tab="read">查回信</button>' +
      '</div>' +
      '<div class="cw-mail-pane" data-pane="write">' +
      '<input class="cw-mail-field" id="cwMailName" maxlength="40" placeholder="呼号 / 称呼（可留空）" />' +
      '<input class="cw-mail-field" id="cwMailContact" maxlength="80" placeholder="联系方式，邮箱或微信（可留空）" />' +
      '<input class="cw-mail-field" id="cwMailSubject" maxlength="60" placeholder="主题（可留空）" />' +
      '<textarea class="cw-mail-field" id="cwMailBody" maxlength="2000" placeholder="想对站长说的话…（5–2000 字）"></textarea>' +
      '<div class="cw-mail-row"><button class="cw-mail-primary" id="cwMailSend" type="button">发送来信</button></div>' +
      '<div class="cw-mail-status" id="cwMailSendStatus"></div>' +
      '</div>' +
      '<div class="cw-mail-pane" data-pane="read" style="display:none">' +
      '<input class="cw-mail-field" id="cwMailId" maxlength="16" placeholder="来信编号，如 IN8KQ3M5" />' +
      '<div class="cw-mail-row"><button class="cw-mail-primary" id="cwMailQuery" type="button">查询回信</button></div>' +
      '<div class="cw-mail-ids" id="cwMailIds"></div>' +
      '<div class="cw-mail-thread" id="cwMailThread"></div>' +
      '<div class="cw-mail-status" id="cwMailReadStatus"></div>' +
      '</div>' +
      '</div>'

    document.body.appendChild(fab)
    document.body.appendChild(mask)

    var nameEl = mask.querySelector('#cwMailName')
    var contactEl = mask.querySelector('#cwMailContact')
    var subjectEl = mask.querySelector('#cwMailSubject')
    var bodyEl = mask.querySelector('#cwMailBody')
    var sendBtn = mask.querySelector('#cwMailSend')
    var sendStatus = mask.querySelector('#cwMailSendStatus')
    var idEl = mask.querySelector('#cwMailId')
    var queryBtn = mask.querySelector('#cwMailQuery')
    var threadEl = mask.querySelector('#cwMailThread')
    var readStatus = mask.querySelector('#cwMailReadStatus')
    var idsEl = mask.querySelector('#cwMailIds')

    function setStatus(el, text, kind) {
      el.textContent = text || ''
      el.className = 'cw-mail-status' + (kind ? ' ' + kind : '')
    }

    function paintIds() {
      var list = mailIds()
      idsEl.innerHTML = list.length
        ? list.map(function (id) {
          return '<button class="cw-mail-id" type="button" data-id="' + esc(id) + '">' + esc(id) + '</button>'
        }).join('')
        : '<span class="cw-mail-hint">还没有保存的来信编号</span>'
    }

    function open() {
      mask.style.display = 'flex'
      paintIds()
      setTimeout(function () { nameEl.focus() }, 40)
    }

    function close() {
      mask.style.display = 'none'
    }

    function switchTab(name) {
      var tabs = mask.querySelectorAll('.cw-mail-tab')
      for (var i = 0; i < tabs.length; i++) {
        tabs[i].className = 'cw-mail-tab' + (tabs[i].getAttribute('data-tab') === name ? ' on' : '')
      }
      var panes = mask.querySelectorAll('.cw-mail-pane')
      for (var j = 0; j < panes.length; j++) {
        panes[j].style.display = panes[j].getAttribute('data-pane') === name ? '' : 'none'
      }
    }

    fab.addEventListener('click', open)
    mask.addEventListener('click', function (event) {
      if (event.target === mask) close()
    })
    mask.querySelector('.cw-mail-x').addEventListener('click', close)
    document.addEventListener('keydown', function (event) {
      if (event.key === 'Escape' && mask.style.display !== 'none') close()
    })
    mask.querySelectorAll('.cw-mail-tab').forEach(function (tab) {
      tab.addEventListener('click', function () { switchTab(tab.getAttribute('data-tab')) })
    })

    sendBtn.addEventListener('click', function () {
      var content = (bodyEl.value || '').trim()
      if (content.length < 5) return setStatus(sendStatus, '来信内容至少 5 个字', 'err')
      sendBtn.disabled = true
      setStatus(sendStatus, '发送中…')
      fetch(API + '/inbox/send', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          name: nameEl.value.trim(),
          contact: contactEl.value.trim(),
          subject: subjectEl.value.trim(),
          content: content
        })
      })
        .then(function (res) { return res.json().catch(function () { return {} }).then(function (data) { return { res: res, data: data } }) })
        .then(function (out) {
          if (!out.res.ok || !out.data.ok) throw new Error(out.data.error || '发送失败')
          rememberMailId(out.data.id)
          bodyEl.value = ''
          setStatus(sendStatus, '已发送，来信编号 ' + out.data.id + '\n请留存编号，稍后可在「查回信」查看回复。', 'ok')
          idEl.value = out.data.id
          paintIds()
        })
        .catch(function (error) {
          setStatus(sendStatus, error.message, 'err')
        })
        .then(function () { sendBtn.disabled = false })
    })

    function renderThread(item) {
      var parts = []
      parts.push('<div class="cw-mail-msg cw-mail-msg--me"><i>我的来信 · ' + esc(new Date(item.createdAt).toLocaleString()) + '</i><p>' + esc(item.content) + '</p></div>')
      ;(item.replies || []).forEach(function (reply) {
        parts.push('<div class="cw-mail-msg cw-mail-msg--boss"><i>站长回信 · ' + esc(new Date(reply.at).toLocaleString()) + '</i><p>' + esc(reply.text) + '</p></div>')
      })
      if (!item.replies || !item.replies.length) {
        parts.push('<div class="cw-mail-hint">站长还没有回复，请稍后再来查看。</div>')
      }
      threadEl.innerHTML = parts.join('')
    }

    function query() {
      var id = (idEl.value || '').trim().toUpperCase()
      if (!id) return setStatus(readStatus, '请填写来信编号', 'err')
      queryBtn.disabled = true
      setStatus(readStatus, '查询中…')
      fetch(API + '/inbox/thread?id=' + encodeURIComponent(id), { cache: 'no-store' })
        .then(function (res) { return res.json().catch(function () { return {} }).then(function (data) { return { res: res, data: data } }) })
        .then(function (out) {
          if (!out.res.ok || !out.data.ok) throw new Error(out.data.error || '查询失败')
          renderThread(out.data.item)
          rememberMailId(out.data.item.id)
          paintIds()
          setStatus(readStatus, out.data.item.replies && out.data.item.replies.length ? '已有回信' : '暂无回信', out.data.item.replies && out.data.item.replies.length ? 'ok' : '')
        })
        .catch(function (error) {
          threadEl.innerHTML = ''
          setStatus(readStatus, error.message, 'err')
        })
        .then(function () { queryBtn.disabled = false })
    }

    queryBtn.addEventListener('click', query)
    idEl.addEventListener('keydown', function (event) {
      if (event.key === 'Enter') query()
    })
    idsEl.addEventListener('click', function (event) {
      var btn = event.target.closest('.cw-mail-id')
      if (!btn) return
      idEl.value = btn.getAttribute('data-id')
      query()
    })
  }

  /* ---------------- 首页入口融合：卫星追踪 + 太阳系 同框各占一半 ---------------- */

  function fuseEntries() {
    var sat = document.querySelector('a.sat-entry[href="/sat/"]')
    var solar = document.querySelector('a.sat-entry[href="/solar/"]')
    if (!sat || !solar || !sat.parentNode) return
    var parent = sat.parentNode
    if (parent.classList && parent.classList.contains('cw-pair')) return
    // 两张卡片必须同一父级且相邻，才适合并排
    if (parent !== solar.parentNode || sat.nextElementSibling !== solar) return
    var box = document.createElement('div')
    box.className = 'cw-pair'
    parent.insertBefore(box, sat)
    box.appendChild(sat)
    box.appendChild(solar)
  }

  function watchEntries() {
    try {
      fuseEntries()
    } catch (error) {}
    if (!window.MutationObserver) return
    var timer = 0
    var observer = new MutationObserver(function () {
      if (timer) return
      // 路由切换后 Vue 会重建节点，这里延迟重试合并
      timer = setTimeout(function () {
        timer = 0
        try {
          fuseEntries()
        } catch (error) {}
      }, 240)
    })
    observer.observe(document.body, { childList: true, subtree: true })
  }

  /* ---------------- 更新公告弹窗：后台发布，按 id 只弹一次 ---------------- */

  var UPDATE_SEEN_PREFIX = 'hma.update.seen.'

  function updateSeen(id) {
    try { return localStorage.getItem(UPDATE_SEEN_PREFIX + id) === '1' } catch (error) { return false }
  }

  function markUpdateSeen(id) {
    try { localStorage.setItem(UPDATE_SEEN_PREFIX + id, '1') } catch (error) {}
  }

  function fmtUpdateDate(ts) {
    if (!ts) return ''
    var d = new Date(ts)
    if (isNaN(d.getTime())) return ''
    var p = function (n) { return n < 10 ? '0' + n : '' + n }
    return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate())
  }

  function showUpdateModal(item) {
    if (!item || (!item.title && !item.content)) return
    if (updateSeen(item.id) || document.getElementById('cwUpdMask')) return

    var mask = document.createElement('div')
    mask.id = 'cwUpdMask'
    var card = document.createElement('div')
    card.id = 'cwUpdCard'
    card.setAttribute('role', 'dialog')
    card.setAttribute('aria-modal', 'true')
    card.setAttribute('aria-label', item.title || '更新公告')

    var head = document.createElement('div')
    head.className = 'cw-upd-head'
    var badges = document.createElement('div')
    badges.className = 'cw-upd-badges'
    var tag = document.createElement('span')
    tag.className = 'cw-upd-tag'
    tag.textContent = '更新公告'
    badges.appendChild(tag)
    if (item.version) {
      var ver = document.createElement('span')
      ver.className = 'cw-upd-ver'
      ver.textContent = item.version
      badges.appendChild(ver)
    }
    var dateText = fmtUpdateDate(item.publishedAt)
    if (dateText) {
      var date = document.createElement('span')
      date.className = 'cw-upd-date'
      date.textContent = dateText
      badges.appendChild(date)
    }
    var title = document.createElement('h3')
    title.className = 'cw-upd-title'
    title.textContent = item.title || '站点更新公告'
    var closeX = document.createElement('button')
    closeX.type = 'button'
    closeX.className = 'cw-upd-x'
    closeX.setAttribute('aria-label', '关闭')
    closeX.innerHTML = '&times;'
    head.appendChild(badges)
    head.appendChild(title)
    head.appendChild(closeX)

    var body = document.createElement('div')
    body.className = 'cw-upd-body'
    var paragraphs = String(item.content || '').split(/\n{1,}/).map(function (s) { return s.trim() }).filter(Boolean)
    if (paragraphs.length) {
      paragraphs.forEach(function (text) {
        var p = document.createElement('p')
        p.textContent = text
        body.appendChild(p)
      })
    } else {
      body.textContent = item.content || ''
    }

    var foot = document.createElement('div')
    foot.className = 'cw-upd-foot'
    var okBtn = document.createElement('button')
    okBtn.type = 'button'
    okBtn.className = 'cw-upd-btn'
    okBtn.textContent = '我知道了'
    foot.appendChild(okBtn)

    card.appendChild(head)
    card.appendChild(body)
    card.appendChild(foot)
    mask.appendChild(card)
    document.body.appendChild(mask)
    document.body.classList.add('cw-upd-lock')

    var closed = false
    function close() {
      if (closed) return
      closed = true
      markUpdateSeen(item.id) // 仅用户主动关闭时写入；下一次发布（新 id）会再次弹出
      document.body.classList.remove('cw-upd-lock')
      mask.style.animation = 'cwUpdFade .2s ease reverse'
      setTimeout(function () { mask.remove() }, 180)
    }
    closeX.addEventListener('click', close)
    okBtn.addEventListener('click', close)
    mask.addEventListener('click', function (e) { if (e.target === mask) close() })
    document.addEventListener('keydown', function onKey(e) {
      if (e.key === 'Escape') { close(); document.removeEventListener('keydown', onKey) }
    })
    setTimeout(function () { try { okBtn.focus() } catch (error) {} }, 60)
  }

  function loadUpdatePopup() {
    fetch(API + '/updates', { cache: 'no-store' })
      .then(function (res) { return res.json().catch(function () { return {} }) })
      .then(function (data) {
        if (!data || !data.ok || !data.update) return
        var item = data.update
        if (updateSeen(item.id)) return
        // 启动封面未关闭时，等用户进入后再弹，避免双遮罩叠加
        var splash = document.getElementById('ham-splash-mask')
        if (!splash) {
          setTimeout(function () { showUpdateModal(item) }, 350)
          return
        }
        var done = false
        var finish = function () {
          if (done) return
          done = true
          setTimeout(function () { showUpdateModal(item) }, 420)
        }
        window.addEventListener('message', function handler(e) {
          if (e.data && e.data.type === 'ham-splash-enter') {
            window.removeEventListener('message', handler)
            finish()
          }
        })
        setTimeout(finish, 9000) // 兜底：封面异常时不永久阻塞弹窗
      })
      .catch(function () { /* 公告接口不可用时静默 */ })
  }

  function boot() {
    injectCss()
    if (withMailbox) {
      try { buildMailbox() } catch (error) {}
    }
    watchEntries()
    loadNotices()
    loadUpdatePopup()
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot)
  } else {
    boot()
  }
})()
