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
})();
