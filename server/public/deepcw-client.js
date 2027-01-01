/*
 * DeepCW 流式解码引擎 · 网页客户端
 * ------------------------------------------------------------------
 * 引擎与协议源自 BI1GHP/cw-decoder-android（AGPL-3.0-only，BG4ICC）：
 *   deepcw/dcwworker.js 为 ONNX Runtime Web Worker（model.onnx 本地推理）。
 * 本文件仅做生命周期/消息协议封装与音频采集，不包含引擎算法实现。
 * 来源与许可见 deepcw/NOTICE.md、deepcw/LICENSE.AGPL。
 */
(function (global) {
  'use strict';

  var SCRIPT_URL = (document.currentScript && document.currentScript.src) ||
    (location.origin + '/cw-sync/deepcw-client.js');
  var BASE = new URL('deepcw/', SCRIPT_URL).href; // 以 / 结尾的引擎资产目录

  function DeepCwClient(callbacks) {
    this.cb = callbacks || {};
    this.worker = null;
    this.state = 'idle'; // idle | loading | ready | running | error
    this.sr = 48000;
    this.cfgSig = '';
    this._readyWait = null;
    this._flushedWaits = [];
    this._loadMs = 0;
    this._disposed = false;
    this._gen = 0;
  }

  DeepCwClient.prototype._emit = function (name, arg) {
    var fn = this.cb[name];
    if (typeof fn === 'function') {
      try { fn(arg); } catch (e) { /* 回调异常不影响引擎 */ }
    }
  };

  /** 预取模型并上报下载进度（同时预热 HTTP 缓存，Worker 内再取时零网络） */
  DeepCwClient.prototype._prefetchModel = function () {
    var self = this;
    var url = BASE + 'model.onnx';
    if (typeof fetch !== 'function') return Promise.resolve();
    return fetch(url).then(function (res) {
      if (!res.ok || !res.body || !res.body.getReader) return;
      var total = Number(res.headers.get('Content-Length')) || 0;
      var reader = res.body.getReader();
      var received = 0;
      function pump() {
        return reader.read().then(function (r) {
          if (r.done) return;
          received += r.value.length;
          self._emit('onProgress', total ? received / total : 0);
          return pump();
        });
      }
      return pump();
    }).catch(function () { /* 预取失败不阻断：Worker 仍会自行 fetch */ });
  };

  DeepCwClient.prototype.init = function () {
    var self = this;
    // dispose 后允许重建：复位标志与代次
    this._disposed = false;
    if (this.worker) return this._readyWait;
    var gen = ++this._gen;
    this.state = 'loading';
    this._emit('onState', 'loading');

    try {
      this.worker = new Worker(new URL('deepcw/dcwworker.js', SCRIPT_URL).href);
    } catch (e) {
      this._fail(e);
      return Promise.reject(e);
    }

    this._readyWait = new Promise(function (resolve, reject) {
      var timer = setTimeout(function () {
        if (gen !== self._gen) return;
        self._fail(new Error('DeepCW 引擎加载超时（120s）'));
        reject(new Error('timeout'));
      }, 120000);

      self.worker.onmessage = function (ev) {
        if (gen !== self._gen) return; // 旧 Worker 的晚到消息一律忽略
        var m = ev.data || {};
        if (m.type === 'ready') {
          clearTimeout(timer);
          self.state = 'ready';
          self._loadMs = m.ms || 0;
          self._emit('onState', 'ready');
          self._emit('onReady', m);
          resolve(m);
          return;
        }
        if (m.type === 'error' && m.where === 'init') {
          clearTimeout(timer);
          var err = new Error(m.msg || 'DeepCW init error');
          self._fail(err);
          reject(err);
          return;
        }
        if (m.type === 'commit') {
          self._emit('onCommit', m.text || '');
        } else if (m.type === 'tnt') {
          self._emit('onTentative', m.text || '');
        } else if (m.type === 'stat') {
          self._emit('onStat', m);
        } else if (m.type === 'flushed') {
          var wait = self._flushedWaits.shift();
          if (wait) wait();
        } else if (m.type === 'error') {
          self._emit('onError', new Error(m.where + ': ' + (m.msg || 'error')));
        }
        // edfix/dbg 等诊断消息忽略
      };

      self.worker.onerror = function (e) {
        if (gen !== self._gen) return;
        clearTimeout(timer);
        var err = new Error((e && e.message) || 'worker error');
        self._fail(err);
        reject(err);
      };

      // 先预取（带进度），再让 Worker 初始化（命中 HTTP 缓存）
      self._prefetchModel().then(function () {
        if (self._disposed || gen !== self._gen) return;
        try {
          self.worker.postMessage({ type: 'init', base: BASE });
        } catch (e) {
          self._fail(e);
          reject(e);
        }
      });
    });

    return this._readyWait;
  };

  DeepCwClient.prototype._fail = function (err) {
    this.state = 'error';
    this._emit('onState', 'error');
    this._emit('onError', err);
  };

  /** 开启/复位一次解码会话；sr 为输入 PCM 采样率（任意，引擎内部重采样到 3.2kHz） */
  DeepCwClient.prototype.start = function (sr) {
    this.sr = sr || 48000;
    this.cfgSig = '';
    this.state = 'running';
    if (this.worker) this.worker.postMessage({ type: 'start', sr: this.sr });
    this._emit('onState', 'running');
  };

  /** 发送单声道 Float32 PCM；buffer 所有权转移给 Worker，调用方不应再复用该数组 */
  DeepCwClient.prototype.feed = function (pcm, sr) {
    if (!this.worker || this.state === 'error' || !pcm) return;
    var rate = sr || this.sr;
    try {
      this.worker.postMessage(
        { type: 'audio', sr: rate, buf: pcm.buffer },
        [pcm.buffer]
      );
    } catch (e) {
      // 数组可能已被 transfer，忽略重复发送
    }
  };

  /** 下发引擎参数；cfg 相同则不重复发送（内部按签名去重） */
  DeepCwClient.prototype.cfg = function (o) {
    if (!this.worker) return;
    var sig = JSON.stringify(o);
    if (sig === this.cfgSig) return;
    this.cfgSig = sig;
    this.worker.postMessage({
      type: 'cfg',
      narrow: !!o.narrow,
      fc: Math.round(o.fc || 700),
      beam: o.beam !== false,
      alpha: o.alpha != null ? o.alpha : 0.3,
      bw: o.bw || 16,
      scale: o.scale != null ? o.scale : (o.beam !== false ? 1 : 0)
    });
  };

  /** 收尾：冲刷尾部数据，等待 flushed 回执；多次 flush 按序配对，8s 超时兜底 */
  DeepCwClient.prototype.flush = function () {
    var self = this;
    if (!this.worker) return Promise.resolve();
    return new Promise(function (resolve) {
      self._flushedWaits.push(resolve);
      self.worker.postMessage({ type: 'flush' });
      setTimeout(function () {
        var i = self._flushedWaits.indexOf(resolve);
        if (i >= 0) { self._flushedWaits.splice(i, 1); resolve(); }
      }, 8000);
    });
  };

  /** 清空当前会话（等价于 start 复位，不销毁 Worker） */
  DeepCwClient.prototype.reset = function () {
    if (this.worker) this.worker.postMessage({ type: 'start', sr: this.sr });
  };

  DeepCwClient.prototype.dispose = function () {
    this._disposed = true;
    this._gen++;
    this._flushedWaits = [];
    if (this.worker) {
      try { this.worker.terminate(); } catch (e) {}
      this.worker = null;
    }
    this.state = 'idle';
  };

  // ---------------- 音频采集 / 文件解码工具 ----------------

  /**
   * 麦克风/线路输入采集。返回 {stop}；onPcm(Float32Array 副本, sr) 回调。
   * 关闭 AEC/NS/AGC，避免电报音被处理。
   */
  function startMicCapture(onPcm) {
    var stopped = false;
    var stream = null;
    var ctx = null;
    var src = null;
    var proc = null;
    var mute = null;

    function teardown() {
      stopped = true;
      try { proc && proc.disconnect(); } catch (e) {}
      try { src && src.disconnect(); } catch (e) {}
      try { mute && mute.disconnect(); } catch (e) {}
      try { stream && stream.getTracks().forEach(function (t) { t.stop(); }); } catch (e) {}
      try { ctx && ctx.close(); } catch (e) {}
    }

    return navigator.mediaDevices.getUserMedia({
      audio: {
        echoCancellation: false,
        noiseSuppression: false,
        autoGainControl: false,
        channelCount: 1
      }
    }).then(function (s) {
      if (stopped) { s.getTracks().forEach(function (t) { t.stop(); }); throw new Error('stopped'); }
      stream = s;
      var Ctx = window.AudioContext || window.webkitAudioContext;
      ctx = new Ctx();
      return ctx.resume().then(function () {
        src = ctx.createMediaStreamSource(stream);
        proc = ctx.createScriptProcessor(4096, 1, 1);
        mute = ctx.createGain();
        mute.gain.value = 0;
        proc.onaudioprocess = function (ev) {
          if (stopped) return;
          var ch = ev.inputBuffer.getChannelData(0);
          var pcm = new Float32Array(ch.length);
          pcm.set(ch); // 拷贝，避免输入缓冲被复用
          onPcm(pcm, ctx.sampleRate);
          var ob = ev.outputBuffer;
          for (var c = 0; c < ob.numberOfChannels; c++) ob.getChannelData(c).fill(0);
        };
        src.connect(proc);
        proc.connect(mute);
        mute.connect(ctx.destination);
        return { sr: ctx.sampleRate, stop: teardown };
      }).catch(function (e) {
        // resume 失败等异常：释放已获取的麦克风轨道与 AudioContext
        teardown();
        throw e;
      });
    });
  }

  /** 读取音频文件并混合为单声道 PCM（OfflineAudioContext，离线快速解码） */
  function decodeFile(file) {
    return file.arrayBuffer().then(function (buf) {
      var Ctx = window.OfflineAudioContext || window.webkitOfflineAudioContext;
      var tmp = new Ctx(1, 1, 44100);
      return tmp.decodeAudioData(buf).then(function (ab) {
        var n = ab.length;
        var mono = new Float32Array(n);
        for (var ch = 0; ch < ab.numberOfChannels; ch++) {
          var data = ab.getChannelData(ch);
          for (var i = 0; i < n; i++) mono[i] += data[i] / ab.numberOfChannels;
        }
        return { pcm: mono, sr: ab.sampleRate, seconds: n / ab.sampleRate };
      });
    });
  }

  global.DeepCw = {
    BASE: BASE,
    Client: DeepCwClient,
    startMicCapture: startMicCapture,
    decodeFile: decodeFile
  };
})(window);
