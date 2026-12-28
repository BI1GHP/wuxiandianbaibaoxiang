/*
 * 管理后台分区导航（运行时改造，不修改原静态结构与任何 id/事件）。
 * 把 #panel 内按 .divider 分隔的功能块动态归组，左侧生成侧栏，点击切换。
 * 依赖：#panel（登录后由原脚本加 .on 显示）。
 */
(function () {
  'use strict'

  // 9 个原始功能块（按 DOM 顺序，以 .divider 分隔）
  // 0 会员门控 / 1 手动开通 / 2 兑换码 / 3 站点公告 / 4 更新弹窗 /
  // 5 站长信箱 / 6 执照审核 / 7 下载量 / 8 注册用户
  var NAV = [
    { id: 'overview', label: '总览', groups: [0] },
    { id: 'member', label: '会员与兑换', groups: [1, 2] },
    { id: 'content', label: '内容运营', groups: [3, 4] },
    { id: 'license', label: '执照审核', groups: [6] },
    { id: 'inbox', label: '站长信箱', groups: [5] },
    { id: 'data', label: '数据与用户', groups: [7, 8] }
  ]

  function init() {
    var panel = document.getElementById('panel')
    if (!panel || panel.dataset.adminNav === '1') return
    panel.dataset.adminNav = '1'

    // 1) 按 divider 切分原始子节点
    var groups = []
    var cur = { title: '', nodes: [] }
    function flush() {
      if (cur.nodes.some(function (n) { return n.nodeType === 1 })) groups.push(cur)
      cur = { title: '', nodes: [] }
    }
    Array.prototype.slice.call(panel.childNodes).forEach(function (node) {
      if (node.nodeType === 1 && node.classList && node.classList.contains('divider')) {
        flush()
        return
      }
      if (node.nodeType === 1 && node.classList && node.classList.contains('section-title')) {
        cur.title = node.textContent.trim()
      }
      cur.nodes.push(node)
    })
    flush()
    if (!groups.length) return

    // 2) 构建侧栏 + 分组容器
    var shell = document.createElement('div')
    shell.className = 'admin-shell'

    var sidebar = document.createElement('aside')
    sidebar.className = 'admin-sidebar'
    var sbTitle = document.createElement('div')
    sbTitle.className = 'admin-sidebar__title'
    sbTitle.textContent = '控制台分区'
    sidebar.appendChild(sbTitle)

    var main = document.createElement('div')
    main.className = 'admin-main'

    var groupBoxes = groups.map(function (g, i) {
      var box = document.createElement('div')
      box.className = 'admin-group'
      box.dataset.index = String(i)
      g.nodes.forEach(function (n) { box.appendChild(n) })
      main.appendChild(box)
      return box
    })

    // 3) 导航按钮
    function activate(navId) {
      var conf = NAV.filter(function (n) { return n.id === navId })[0] || NAV[0]
      var activeIdx = {}
      conf.groups.forEach(function (i) { activeIdx[i] = true })
      groupBoxes.forEach(function (box, i) {
        box.classList.toggle('active', !!activeIdx[i])
      })
      Array.prototype.forEach.call(sidebar.querySelectorAll('.admin-nav-btn'), function (b) {
        b.classList.toggle('active', b.dataset.id === conf.id)
      })
    }

    NAV.forEach(function (n, idx) {
      var btn = document.createElement('button')
      btn.type = 'button'
      btn.className = 'admin-nav-btn' + (idx === 0 ? ' active' : '')
      btn.dataset.id = n.id
      var num = document.createElement('span')
      num.className = 'idx'
      num.textContent = String(idx + 1).padStart(2, '0')
      var txt = document.createElement('span')
      txt.textContent = n.label
      btn.appendChild(num)
      btn.appendChild(txt)
      btn.addEventListener('click', function () { activate(n.id) })
      sidebar.appendChild(btn)
    })

    shell.appendChild(sidebar)
    shell.appendChild(main)
    panel.appendChild(shell) // shell 放在最后；旧节点已移入 main
    activate(NAV[0].id)
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init)
  } else {
    init()
  }
})()
