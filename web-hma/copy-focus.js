/*!
 * 听抄练习：点击“开始播放”后自动聚焦抄收输入框，直接键入即可，无需再点输入区。
 * 非侵入补丁：仅作用于 CopyView（section.copy 内 textarea.desk__input）。
 */
(function () {
  'use strict';
  if (window.__copyFocusInstalled) return;
  window.__copyFocusInstalled = true;

  function focusInput(btn) {
    var view = btn.closest ? btn.closest('section.copy') : null;
    if (!view) return;
    var ta = view.querySelector('textarea.desk__input');
    if (!ta || ta.disabled) return;

    // ① 点击手势内同步聚焦：移动端据此唤起软键盘
    try {
      ta.focus({ preventScroll: true });
      var len = ta.value.length;
      try { ta.setSelectionRange(len, len); } catch (e) {}
    } catch (e) {}

    // ② Vue 状态刷新后再兜底一次（同一元素通常被复用，不会重建）
    setTimeout(function () {
      var again = view.querySelector('textarea.desk__input');
      if (again && !again.disabled && document.activeElement !== again) {
        try {
          again.focus({ preventScroll: true });
          var n = again.value.length;
          try { again.setSelectionRange(n, n); } catch (e) {}
        } catch (e) {}
      }
    }, 60);
  }

  document.addEventListener('click', function (ev) {
    var t = ev.target;
    if (!t || !t.closest) return;
    var btn = t.closest('.desk__actions button.btn--solid');
    if (!btn) return;
    var view = btn.closest('section.copy');
    if (!view) return;
    var label = (btn.textContent || '').replace(/\s+/g, '');
    // 仅“开始播放”触发；“停止播放”不抢焦点
    if (label.indexOf('开始播放') === -1) return;
    focusInput(btn);
  }, true);

  // 输入的小写字母即时转大写：在 capture 阶段改写 value，先于 Vue v-model 读取，
  // 这样 state、DOM、粘贴内容均为大写；仅处理 ASCII a-z，长度不变，光标位置保持。
  function toUpperAscii(el) {
    var v = el.value;
    var up = v.replace(/[a-z]/g, function (c) { return c.toUpperCase(); });
    if (up === v) return;
    var start = el.selectionStart;
    var end = el.selectionEnd;
    el.value = up;
    try { el.setSelectionRange(start, end); } catch (e) {}
  }

  document.addEventListener('input', function (ev) {
    var el = ev.target;
    if (!el || el.tagName !== 'TEXTAREA' || !el.classList || !el.classList.contains('desk__input')) return;
    if (!el.closest('section.copy')) return;
    if (ev.isComposing) return; // 中文输入法组合期间不打断
    toUpperAscii(el);
  }, true);

  // IME 组合结束后兜底转换
  document.addEventListener('compositionend', function (ev) {
    var el = ev.target;
    if (!el || el.tagName !== 'TEXTAREA' || !el.classList || !el.classList.contains('desk__input')) return;
    if (!el.closest('section.copy')) return;
    toUpperAscii(el);
  }, true);
})();
