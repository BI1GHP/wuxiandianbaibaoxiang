/*
 * 通联世界地图修复补丁（SPA 无源码，外置注入）
 * 修复两个问题：
 *  1) world-110m 中跨 180° 经线未切割的多边形（斐济/俄罗斯远东/南极等），
 *     直接投影会产生横贯全图的水平直线，在放大视图里表现为断续线条。
 *     做法：解析 .map-country 的 d，相邻点经度跳变超过半个地图宽度时抬笔
 *     （Z + M），并对跨缝闭合环省略 Z（fill 仍会隐式闭合填充）。
 *  2) 日志页初始按通联中心放大 1.7 倍并裁切，首次进入时复位为完整世界视图，
 *     之后用户缩放/平移不受干预。
 * 幂等：修复后的 d 不再含跨缝段，重复执行不会反复改写。
 */
(function () {
  'use strict'

  var JUMP = 450 // 1000 坐标系下半个世界宽度（180°），超过即判定跨缝

  // 解析页面生成的 d（仅含 M/L/Z 与数字）
  function parseD(d) {
    var tokens = []
    var re = /([MLZ])\s*(-?\d+(?:\.\d+)?)(?:[ ,]+(-?\d+(?:\.\d+)?))?/g
    var m
    while ((m = re.exec(d))) {
      if (m[1] === 'Z') tokens.push({ c: 'Z' })
      else tokens.push({ c: m[1], x: parseFloat(m[2]), y: parseFloat(m[3]) })
    }
    return tokens
  }

  function rebuild(tokens) {
    var out = []
    var subFirst = null
    var prev = null
    var pendingMove = false

    function startSub(x, y) {
      out.push('M' + x.toFixed(1) + ',' + y.toFixed(1))
      subFirst = { x: x, y: y }
      prev = { x: x, y: y }
    }

    for (var i = 0; i < tokens.length; i++) {
      var tk = tokens[i]
      if (tk.c === 'M') {
        // 若上一子路径已开但未闭合（理论上不会），先补 Z
        if (subFirst && prev && Math.abs(prev.x - subFirst.x) <= JUMP) out.push('Z')
        startSub(tk.x, tk.y)
        pendingMove = false
      } else if (tk.c === 'L') {
        if (!prev) { startSub(tk.x, tk.y); continue }
        if (Math.abs(tk.x - prev.x) > JUMP) {
          // 跨 180°：结束当前子路径；若后面还有点，则抬笔到新点
          out.push('Z')
          if (i + 1 < tokens.length) {
            startSub(tk.x, tk.y)
          } else {
            // 末点跨缝：仅结束，不再制造零长度子路径
            subFirst = null
            prev = { x: tk.x, y: tk.y }
          }
        } else {
          out.push('L' + tk.x.toFixed(1) + ',' + tk.y.toFixed(1))
          prev = { x: tk.x, y: tk.y }
        }
      } else if (tk.c === 'Z') {
        // 仅当闭合点与子路径起点不跨缝时才输出 Z，避免跨缝闭合横线
        if (subFirst && prev && Math.abs(prev.x - subFirst.x) <= JUMP) out.push('Z')
        subFirst = null
      }
    }
    return out.join('')
  }

  function hasCrossSeam(d) {
    var tokens = parseD(d)
    var prev = null
    for (var i = 0; i < tokens.length; i++) {
      var tk = tokens[i]
      if (tk.c === 'Z') { prev = null; continue }
      if (tk.c === 'M') { prev = { x: tk.x, y: tk.y }; continue }
      if (prev && Math.abs(tk.x - prev.x) > JUMP) return true
      prev = { x: tk.x, y: tk.y }
    }
    return false
  }

  function fixPath(pathEl) {
    var d = pathEl.getAttribute('d')
    if (!d || d.indexOf('M') === -1) return
    if (!hasCrossSeam(d)) return
    var fixed = rebuild(parseD(d))
    if (fixed && fixed !== d) pathEl.setAttribute('d', fixed)
  }

  function fixSvg(svg) {
    var paths = svg.querySelectorAll('path.map-country')
    for (var i = 0; i < paths.length; i++) fixPath(paths[i])
  }

  // 初始聚焦缩放完成后复位为全图（每个地图 svg 只执行一次；数据加载前的全图状态不标记）
  function maybeReset(svg) {
    var vb = (svg.getAttribute('viewBox') || '').split(/\s+/)
    var w = vb.length >= 3 ? parseFloat(vb[2]) : 1000
    if (w >= 990) return // 尚未聚焦或已是全图
    if (svg.dataset.mapReset === '1') return
    svg.dataset.mapReset = '1'
    setTimeout(function () {
      if (!document.contains(svg)) return
      var host = svg.closest('.log-map__canvas') || svg.parentElement
      var btn = host && host.querySelector('.map-zoom button[aria-label="复位地图视图"]')
      if (btn) {
        try { btn.click() } catch (e) {}
      }
    }, 1200)
  }

  function scan() {
    var svgs = document.querySelectorAll('.log-map__svg')
    for (var i = 0; i < svgs.length; i++) {
      fixSvg(svgs[i])
      maybeReset(svgs[i])
    }
  }

  try {
    new MutationObserver(scan).observe(document.documentElement, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['d']
    })
  } catch (e) {}
  setInterval(scan, 1200)
  scan()
})()
