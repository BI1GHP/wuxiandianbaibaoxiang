/* CW 解码器 · 网页版
 * 与 App 端同源的流式解码思路：
 *   I/Q 或音频 → 抗混叠抽取 → 宽带 FFT 频谱 + 48 kHz 解码链
 *   → 多路 NCO + 可调带宽滤波 → 4 ms 包络 → 自适应摩尔斯时序解码
 * 支持麦克风、立体声音频 I/Q、rtl_tcp（经服务端 WebSocket 桥接）与 rigctld CAT。
 */
(() => {
  'use strict';

  // ---------------- 常量 ----------------
  const TARGET_RATE = 48000;
  const DECODE_FFT = 2048;
  const DECODE_HOP = 1024;
  const DISPLAY_TARGET = 192000;
  const DISPLAY_FFT = 4096;
  const DISPLAY_HOP = 2048;
  const DECODE_FRAME_MS = 4;
  const PEAK_SNR_DB = 12;
  const CHANNEL_LOCK_HZ = 150;
  const MAX_CHANNELS = 32;

  const MORSE = {
    '.-': 'A', '-...': 'B', '-.-.': 'C', '-..': 'D', '.': 'E', '..-.': 'F',
    '--.': 'G', '....': 'H', '..': 'I', '.---': 'J', '-.-': 'K', '.-..': 'L',
    '--': 'M', '-.': 'N', '---': 'O', '.--.': 'P', '--.-': 'Q', '.-.': 'R',
    '...': 'S', '-': 'T', '..-': 'U', '...-': 'V', '.--': 'W', '-..-': 'X',
    '-.--': 'Y', '--..': 'Z',
    '-----': '0', '.----': '1', '..---': '2', '...--': '3', '....-': '4',
    '.....': '5', '-....': '6', '--...': '7', '---..': '8', '----.': '9',
    '.-.-.-': '.', '--..--': ',', '..--..': '?', '-.-.--': '!', '-..-.': '/',
    '-.--.': '(', '-.--.-': ')', '.-...': '&', '---...': ':', '-.-.-.': ';',
    '-...-': '=', '.-.-.': '+', '-....-': '-', '..--.-': '_', '.-..-.': '"',
    '...-..-': '$', '.--.-.': '@'
  };
  const UNKNOWN = '¿';

  const clamp = (v, a, b) => (v < a ? a : v > b ? b : v);
  const median = (arr) => {
    if (!arr.length) return 0;
    const s = Array.from(arr).sort((a, b) => a - b);
    const m = s.length >> 1;
    return s.length % 2 ? s[m] : (s[m - 1] + s[m]) / 2;
  };

  // ---------------- FFT ----------------
  class Fft {
    constructor(n) {
      this.n = n;
      this.rev = new Uint32Array(n);
      const bits = Math.round(Math.log2(n));
      for (let i = 0; i < n; i++) {
        let r = 0;
        for (let b = 0; b < bits; b++) r = (r << 1) | ((i >> b) & 1);
        this.rev[i] = r;
      }
      this.cos = new Float64Array(n / 2);
      this.sin = new Float64Array(n / 2);
      for (let i = 0; i < n / 2; i++) {
        this.cos[i] = Math.cos((2 * Math.PI * i) / n);
        this.sin[i] = Math.sin((2 * Math.PI * i) / n);
      }
    }
    transform(re, im) {
      const n = this.n;
      const rev = this.rev;
      for (let i = 0; i < n; i++) {
        const j = rev[i];
        if (j > i) {
          let t = re[i]; re[i] = re[j]; re[j] = t;
          t = im[i]; im[i] = im[j]; im[j] = t;
        }
      }
      for (let size = 2; size <= n; size <<= 1) {
        const half = size >> 1;
        const step = n / size;
        for (let i = 0; i < n; i += size) {
          for (let k = 0; k < half; k++) {
            const c = this.cos[k * step];
            const s = this.sin[k * step];
            const a = i + k;
            const b = a + half;
            const tr = re[b] * c + im[b] * s;
            const ti = im[b] * c - re[b] * s;
            re[b] = re[a] - tr;
            im[b] = im[a] - ti;
            re[a] += tr;
            im[a] += ti;
          }
        }
      }
    }
  }

  function designLowPass(len, fc) {
    const h = new Float64Array(len);
    const mid = (len - 1) / 2;
    let sum = 0;
    for (let n = 0; n < len; n++) {
      const m = n - mid;
      const sinc = Math.abs(m) < 1e-9 ? 2 * fc : Math.sin(2 * Math.PI * fc * m) / (Math.PI * m);
      const w = 0.54 - 0.46 * Math.cos((2 * Math.PI * n) / (len - 1));
      h[n] = sinc * w;
      sum += h[n];
    }
    for (let n = 0; n < len; n++) h[n] /= sum;
    return h;
  }

  // ---------------- 时序解码器（与 App 同逻辑） ----------------
  class CwDecoder {
    constructor(wpm = 20, sensitivity = 0.6) {
      this.sens = clamp(sensitivity, 0, 1);
      this.initialUnit = clamp(1200 / clamp(wpm, 4, 66), 16, 350);
      this.unit = this.initialUnit;
      this.noiseFloor = 1e-5;
      this.warmup = 4;
      this.isOn = false;
      this.onRun = 0;
      this.offRun = 0;
      this.lastFrameAt = -1;
      this.downAt = -1;
      this.lastUpAt = -1;
      this.elems = [];
      this.gaps = [];
      this.unitSamples = [];
      this.dotSamples = [];
      this.out = '';
      this.level = 0;
    }
    get text() { return this.out; }
    get wpm() { return this.unit > 0 ? 1200 / this.unit : 0; }
    get dotMs() {
      if (!this.dotSamples.length) return 0;
      return this.dotSamples.reduce((a, b) => a + b, 0) / this.dotSamples.length;
    }
    get signalOn() { return this.isOn; }

    seedNoise(level) {
      if (!(level > 0)) return;
      this.noiseFloor = Math.max(level, 1e-6);
      this.warmup = 0;
    }

    reset() {
      this.unit = this.initialUnit;
      this.noiseFloor = 1e-5;
      this.warmup = 4;
      this.isOn = false;
      this.onRun = 0;
      this.offRun = 0;
      this.lastFrameAt = -1;
      this.downAt = -1;
      this.lastUpAt = -1;
      this.elems = [];
      this.gaps = [];
      this.unitSamples = [];
      this.dotSamples = [];
      this.out = '';
      this.level = 0;
    }

    feed(level, nowMs) {
      const lv = Math.max(0, level);
      this.level = lv;
      if (this.lastFrameAt < 0) {
        this.lastFrameAt = nowMs;
        return;
      }
      const dt = clamp(nowMs - this.lastFrameAt, 1, 60);
      this.lastFrameAt = nowMs;

      const onTh = Math.max(this.noiseFloor * (3.2 - 0.8 * this.sens), 1e-5);
      const holdTh = Math.max(this.noiseFloor * (2.4 - 0.6 * this.sens), 5e-6);
      const lit = lv > (this.isOn ? holdTh : onTh);

      if (lit) { this.onRun++; this.offRun = 0; }
      else { this.offRun++; this.onRun = 0; }

      if (this.warmup > 0) {
        this.noiseFloor = this.noiseFloor * 0.7 + lv * 0.3;
        this.warmup--;
        if (this.warmup === 0) this.noiseFloor = Math.max(this.noiseFloor, 1e-6);
        return;
      }

      if (!this.isOn && this.onRun >= 2) {
        this.isOn = true;
        this.beginSignal(Math.round(nowMs - (this.onRun - 1) * dt));
      } else if (this.isOn && this.offRun >= 2) {
        this.isOn = false;
        this.endSignal(Math.round(nowMs - (this.offRun - 1) * dt));
      }

      if (!this.isOn && !lit) {
        this.noiseFloor = this.noiseFloor * 0.92 + lv * 0.08;
      }
    }

    tick(nowMs) {
      if (this.isOn || this.lastUpAt < 0) return;
      const gap = nowMs - this.lastUpAt;
      if (this.elems.length && gap > this.gapLimit()) {
        this.flushLetter(gap);
        return;
      }
      if (!this.elems.length && this.out && !this.out.endsWith(' ') && gap > this.wordLimit()) {
        this.out += ' ';
      }
    }

    commit() {
      if (this.elems.length) this.flushLetter(0);
      this.downAt = -1;
      this.lastUpAt = -1;
      this.isOn = false;
      this.onRun = 0;
      this.offRun = 0;
      this.lastFrameAt = -1;
    }

    beginSignal(t) {
      if (this.lastUpAt >= 0) {
        const gap = t - this.lastUpAt;
        if (gap > 0) {
          if (this.elems.length) {
            if (gap > this.gapLimit()) this.flushLetter(gap);
            else this.gaps.push(gap);
          } else if (this.out && !this.out.endsWith(' ') && gap > this.wordLimit()) {
            this.out += ' ';
          }
        }
      }
      this.downAt = t;
    }

    endSignal(t) {
      if (this.downAt < 0) return;
      const dur = t - this.downAt;
      this.downAt = -1;
      if (dur < 10 || dur > 2500) return;
      this.lastUpAt = t;
      this.elems.push(dur);
    }

    gapLimit() {
      const last = this.elems.length ? this.elems[this.elems.length - 1] : null;
      if (last === null) return this.unit * 2.2;
      const byPulse = last > this.unit * 2 ? last * 0.85 : last * 2;
      return Math.max(this.unit * 2.2, byPulse);
    }
    wordLimit() { return Math.max(this.unit * 5.5, this.gapLimit() * 1.8); }

    flushLetter(letterGap) {
      if (!this.elems.length) return;
      const est = this.letterUnitEstimate(letterGap);
      if (est > 0) {
        this.unitSamples.push(est);
        if (this.unitSamples.length > 12) this.unitSamples.shift();
        const med = median(this.unitSamples);
        this.unit = Math.abs(med - this.unit) > this.unit * 0.35
          ? med
          : this.unit * 0.7 + med * 0.3;
        this.unit = clamp(this.unit, 16, 350);
      }
      const threshold = this.unit * 2;
      let code = '';
      for (const d of this.elems) {
        if (d > threshold) code += '-';
        else {
          code += '.';
          this.dotSamples.push(d);
          if (this.dotSamples.length > 12) this.dotSamples.shift();
        }
      }
      this.out += MORSE[code] || UNKNOWN;
      this.elems.length = 0;
      this.gaps.length = 0;
    }

    letterUnitEstimate(letterGap) {
      if (!this.elems.length) return 0;
      const sorted = this.elems.slice().sort((a, b) => a - b);
      const take = Math.max(1, Math.floor(sorted.length / 3));
      const pulseEst = median(sorted.slice(0, take));
      const gapEst = this.gaps.length ? median(this.gaps) : 0;
      const structural = gapEst > 0 ? gapEst : (this.elems.length >= 2 ? pulseEst : 0);
      if (structural > 0) return clamp(structural, 16, 350);
      if (letterGap > 0 && letterGap < this.unit * 15) return clamp(letterGap / 3, 16, 350);
      return 0;
    }
  }

  // ---------------- 多通道 SDR 引擎 ----------------
  class CwEngine {
    constructor(inputRate, opts = {}) {
      this.inputRate = inputRate;
      this.sensitivity = opts.sensitivity ?? 0.6;
      this.invert = !!opts.invert;
      this.centerHz = opts.centerHz || 0;
      this.maxChannels = clamp(opts.maxChannels || 12, 1, MAX_CHANNELS);
      this.channelBandwidth = clamp(opts.bandwidth || 400, 200, 800);
      this.qSign = this.invert ? -1 : 1;

      this.decimation = Math.max(1, Math.floor((inputRate + TARGET_RATE / 2) / TARGET_RATE));
      this.outputRate = Math.floor(inputRate / this.decimation);
      const len = Math.min(255, Math.max(63, (this.decimation * 4) | 1));
      this.fir = designLowPass(len, (0.45 * this.outputRate) / inputRate);
      this.histI = new Float64Array(len);
      this.histQ = new Float64Array(len);
      this.histPos = 0;
      this.decimCount = 0;

      this.fft = new Fft(DECODE_FFT);
      this.hann = new Float64Array(DECODE_FFT);
      for (let i = 0; i < DECODE_FFT; i++) this.hann[i] = 0.5 - 0.5 * Math.cos((2 * Math.PI * i) / DECODE_FFT);
      this.winI = new Float64Array(DECODE_FFT);
      this.winQ = new Float64Array(DECODE_FFT);
      this.winPos = 0;
      this.hopCount = 0;
      this.fftRe = new Float64Array(DECODE_FFT);
      this.fftIm = new Float64Array(DECODE_FFT);
      this.smoothDb = new Float32Array(DECODE_FFT);
      this.smoothInit = false;

      this.frameSamples = Math.max(1, Math.floor((this.outputRate * DECODE_FRAME_MS) / 1000));
      this.totalSamples = 0;
      this.seq = 0;
      this.noiseEnv = 0;
      this.decodePeaks = [];
      this.frame = null;

      this.displayDecimation = Math.max(1, Math.floor((inputRate + DISPLAY_TARGET / 2) / DISPLAY_TARGET));
      this.displayRate = Math.floor(inputRate / this.displayDecimation);
      const dLen = Math.min(255, Math.max(63, (this.displayDecimation * 4) | 1));
      this.displayFir = designLowPass(dLen, (0.45 * this.displayRate) / inputRate);
      this.dHistI = new Float64Array(dLen);
      this.dHistQ = new Float64Array(dLen);
      this.dHistPos = 0;
      this.dDecimCount = 0;

      this.dfft = new Fft(DISPLAY_FFT);
      this.dHann = new Float64Array(DISPLAY_FFT);
      for (let i = 0; i < DISPLAY_FFT; i++) this.dHann[i] = 0.5 - 0.5 * Math.cos((2 * Math.PI * i) / DISPLAY_FFT);
      this.dWinI = new Float64Array(DISPLAY_FFT);
      this.dWinQ = new Float64Array(DISPLAY_FFT);
      this.dWinPos = 0;
      this.dHopCount = 0;
      this.dFftRe = new Float64Array(DISPLAY_FFT);
      this.dFftIm = new Float64Array(DISPLAY_FFT);
      this.dSmoothDb = new Float32Array(DISPLAY_FFT);
      this.dSmoothInit = false;

      this.channels = [];
      this.nextChannelId = 1;
      this.selectedId = null;
      this.autoMode = true;
      this.manualOffset = 700;
    }

    // ---- 输入 ----
    feedIq8(buf) {
      for (let i = 0; i + 1 < buf.length; i += 2) {
        const iv = buf[i] - 127.5;
        const qv = (buf[i + 1] - 127.5) * this.qSign;
        this.decimate(iv, qv);
        this.displayDecimate(iv, qv);
      }
    }
    feedComplex(iv, qv) {
      this.decimate(iv, qv);
      this.displayDecimate(iv, qv);
    }

    decimate(iv, qv) {
      this.histI[this.histPos] = iv;
      this.histQ[this.histPos] = qv;
      this.histPos = (this.histPos + 1) % this.fir.length;
      this.decimCount++;
      if (this.decimCount < this.decimation) return;
      this.decimCount = 0;
      let si = 0;
      let sq = 0;
      let idx = this.histPos;
      const f = this.fir;
      for (let k = 0; k < f.length; k++) {
        idx = idx === 0 ? f.length - 1 : idx - 1;
        si += f[k] * this.histI[idx];
        sq += f[k] * this.histQ[idx];
      }
      this.processBaseband(si, sq);
    }

    displayDecimate(iv, qv) {
      if (this.displayDecimation === 1) { this.displayProcess(iv, qv); return; }
      this.dHistI[this.dHistPos] = iv;
      this.dHistQ[this.dHistPos] = qv;
      this.dHistPos = (this.dHistPos + 1) % this.displayFir.length;
      this.dDecimCount++;
      if (this.dDecimCount < this.displayDecimation) return;
      this.dDecimCount = 0;
      let si = 0;
      let sq = 0;
      let idx = this.dHistPos;
      const f = this.displayFir;
      for (let k = 0; k < f.length; k++) {
        idx = idx === 0 ? f.length - 1 : idx - 1;
        si += f[k] * this.dHistI[idx];
        sq += f[k] * this.dHistQ[idx];
      }
      this.displayProcess(si, sq);
    }

    processBaseband(iv, qv) {
      this.totalSamples++;
      const nowMs = Math.floor((this.totalSamples * 1000) / this.outputRate);

      this.winI[this.winPos] = iv;
      this.winQ[this.winPos] = qv;
      this.winPos = (this.winPos + 1) % DECODE_FFT;
      this.hopCount++;
      if (this.hopCount >= DECODE_HOP) {
        this.hopCount = 0;
        this.computeSpectrum(nowMs);
      }

      for (const ch of this.channels) ch.process(iv, qv, nowMs);
    }

    computeSpectrum(nowMs) {
      let idx = this.winPos;
      for (let k = 0; k < DECODE_FFT; k++) {
        this.fftRe[k] = this.winI[idx] * this.hann[k];
        this.fftIm[k] = this.winQ[idx] * this.hann[k];
        idx = (idx + 1) % DECODE_FFT;
      }
      this.fft.transform(this.fftRe, this.fftIm);

      const db = new Float32Array(DECODE_FFT);
      for (let j = 0; j < DECODE_FFT; j++) {
        const k = (j + DECODE_FFT / 2) % DECODE_FFT;
        const p = this.fftRe[k] * this.fftRe[k] + this.fftIm[k] * this.fftIm[k];
        db[j] = 10 * Math.log10(p / (DECODE_FFT * DECODE_FFT) + 1e-12);
      }
      if (!this.smoothInit) {
        this.smoothDb.set(db);
        this.smoothInit = true;
      } else {
        for (let j = 0; j < DECODE_FFT; j++) {
          this.smoothDb[j] = 0.55 * this.smoothDb[j] + 0.45 * db[j];
        }
      }
      const sorted = Array.from(this.smoothDb).sort((a, b) => a - b);
      const noise = sorted[DECODE_FFT >> 1];
      const peaks = this.detectPeaks(this.smoothDb, noise);
      this.updateNoiseEnv(noise);
      this.decodePeaks = peaks;
      this.assignChannels(peaks, nowMs);
    }

    updateNoiseEnv(noiseDb) {
      const lpfLen = Math.max(1, Math.round(this.outputRate / this.channelBandwidth));
      const sigma = Math.pow(10, (noiseDb + 10 * Math.log10(DECODE_FFT) + 4.26) / 20);
      const env = (1.253 * sigma) / Math.sqrt(lpfLen) / 127.5;
      if (!isFinite(env) || env <= 0) return;
      const v = Math.max(env, 3e-4);
      this.noiseEnv = this.noiseEnv <= 0 ? v : this.noiseEnv * 0.8 + v * 0.2;
    }

    detectPeaks(db, noise) {
      const result = [];
      const minBin = Math.floor(DECODE_FFT * 0.05);
      const maxBin = DECODE_FFT - minBin;
      const prefix = new Float64Array(DECODE_FFT + 1);
      for (let j = 0; j < DECODE_FFT; j++) prefix[j + 1] = prefix[j] + db[j];
      const half = 48;
      for (let j = minBin + 2; j < maxBin - 2; j++) {
        const c = db[j];
        const lo = Math.max(0, j - half);
        const hi = Math.min(DECODE_FFT, j + half + 1);
        const base = (prefix[hi] - prefix[lo]) / (hi - lo);
        if (c - base > PEAK_SNR_DB && c - noise > PEAK_SNR_DB &&
            c > db[j - 1] && c >= db[j + 1] && c > db[j - 2] && c >= db[j + 2]) {
          const left = db[j - 1];
          const right = db[j + 1];
          const denom = left - 2 * c + right;
          const delta = Math.abs(denom) > 1e-9 ? (0.5 * (left - right)) / denom : 0;
          const freq = (j - DECODE_FFT / 2 + clamp(delta, -0.5, 0.5)) * (this.outputRate / DECODE_FFT);
          result.push({ freqHz: freq, powerDb: c, snrDb: c - noise });
        }
      }
      const minSpacing = Math.max(250, (this.outputRate * 4) / DECODE_FFT);
      const merged = [];
      result.sort((a, b) => b.snrDb - a.snrDb);
      for (const p of result) {
        if (merged.every((q) => Math.abs(q.freqHz - p.freqHz) >= minSpacing)) merged.push(p);
      }
      return merged.slice(0, Math.max(this.maxChannels, 8) * 2);
    }

    assignChannels(peaks, nowMs) {
      if (!this.autoMode) {
        const ch = this.ensureManualChannel();
        if (!ch.seeded && this.noiseEnv > 0) ch.seedNoise(this.noiseEnv);
        const near = this.nearest(peaks, ch.offsetHz);
        ch.snrDb = near && Math.abs(near.freqHz - ch.offsetHz) < CHANNEL_LOCK_HZ ? near.snrDb : 0;
        return;
      }
      const top = peaks.filter((p) => Math.abs(p.freqHz) < this.outputRate * 0.46).slice(0, this.maxChannels);
      for (const ch of this.channels) {
        const near = this.nearest(top, ch.offsetHz);
        if (near && Math.abs(near.freqHz - ch.offsetHz) < CHANNEL_LOCK_HZ) {
          if (Math.abs(near.freqHz - ch.offsetHz) > 4) ch.retune(near.freqHz);
          ch.snrDb = near.snrDb;
          ch.lastPeakMs = nowMs;
        } else {
          ch.snrDb = 0;
        }
      }
      for (const p of top) {
        if (this.channels.some((c) => Math.abs(c.offsetHz - p.freqHz) < CHANNEL_LOCK_HZ)) continue;
        const reusable = this.channels.find((c) =>
          nowMs - c.lastPeakMs > 2500 && !c.core.signalOn && c.id !== this.selectedId
        );
        if (reusable) {
          reusable.reassign(p.freqHz);
          reusable.seedNoise(this.noiseEnv);
          reusable.snrDb = p.snrDb;
          reusable.lastPeakMs = nowMs;
        } else if (this.channels.length < this.maxChannels) {
          const ch = new Channel(this, this.nextChannelId++, p.freqHz);
          ch.seedNoise(this.noiseEnv);
          ch.snrDb = p.snrDb;
          ch.lastPeakMs = nowMs;
          this.channels.push(ch);
        }
      }
    }

    nearest(list, freq) {
      let best = null;
      let bestD = Infinity;
      for (const p of list) {
        const d = Math.abs(p.freqHz - freq);
        if (d < bestD) { bestD = d; best = p; }
      }
      return best;
    }

    ensureManualChannel() {
      if (!this.channels.length) this.channels.push(new Channel(this, this.nextChannelId++, this.manualOffset));
      return this.channels[0];
    }

    displayProcess(iv, qv) {
      this.dWinI[this.dWinPos] = iv;
      this.dWinQ[this.dWinPos] = qv;
      this.dWinPos = (this.dWinPos + 1) % DISPLAY_FFT;
      this.dHopCount++;
      if (this.dHopCount >= DISPLAY_HOP) {
        this.dHopCount = 0;
        this.computeDisplaySpectrum();
      }
    }

    computeDisplaySpectrum() {
      let idx = this.dWinPos;
      for (let k = 0; k < DISPLAY_FFT; k++) {
        this.dFftRe[k] = this.dWinI[idx] * this.dHann[k];
        this.dFftIm[k] = this.dWinQ[idx] * this.dHann[k];
        idx = (idx + 1) % DISPLAY_FFT;
      }
      this.dfft.transform(this.dFftRe, this.dFftIm);
      const db = new Float32Array(DISPLAY_FFT);
      for (let j = 0; j < DISPLAY_FFT; j++) {
        const k = (j + DISPLAY_FFT / 2) % DISPLAY_FFT;
        const p = this.dFftRe[k] * this.dFftRe[k] + this.dFftIm[k] * this.dFftIm[k];
        db[j] = 10 * Math.log10(p / (DISPLAY_FFT * DISPLAY_FFT) + 1e-12);
      }
      if (!this.dSmoothInit) {
        this.dSmoothDb.set(db);
        this.dSmoothInit = true;
      } else {
        for (let j = 0; j < DISPLAY_FFT; j++) {
          this.dSmoothDb[j] = 0.55 * this.dSmoothDb[j] + 0.45 * db[j];
        }
      }
      const sorted = Array.from(this.dSmoothDb).sort((a, b) => a - b);
      const noise = sorted[DISPLAY_FFT >> 1];
      this.frame = {
        outputRate: this.displayRate,
        decodeRate: this.outputRate,
        fftSize: DISPLAY_FFT,
        centerHz: this.centerHz,
        db: this.dSmoothDb,
        noiseDb: noise,
        peaks: this.decodePeaks,
        seq: ++this.seq
      };
    }

    // ---- 控制 ----
    selectFrequency(offsetHz) {
      this.autoMode = false;
      this.manualOffset = offsetHz;
      this.channels.length = 0;
      const ch = this.ensureManualChannel();
      ch.retune(offsetHz);
      ch.seedNoise(this.noiseEnv);
      this.selectedId = ch.id;
    }
    setAutoMode() {
      this.autoMode = true;
      this.selectedId = null;
      this.channels.length = 0;
    }
    selectChannel(id) {
      this.selectedId = this.channels.some((c) => c.id === id) ? id : null;
    }
    setBandwidth(hz) {
      this.channelBandwidth = clamp(hz, 200, 800);
      this.noiseEnv = 0;
      for (const ch of this.channels) ch.applyBandwidth();
    }
    setMaxChannels(n) {
      this.maxChannels = clamp(n, 1, MAX_CHANNELS);
      while (this.channels.length > this.maxChannels) {
        let idx = -1;
        for (let i = this.channels.length - 1; i >= 0; i--) {
          if (this.channels[i].id !== this.selectedId) { idx = i; break; }
        }
        if (idx < 0) break;
        this.channels.splice(idx, 1);
      }
    }
    setCenter(hz) {
      if (Math.abs(hz - this.centerHz) < 100) return;
      this.centerHz = hz;
      this.channels.length = 0;
      this.selectedId = null;
      if (!this.autoMode) this.ensureManualChannel();
    }
    isAutoMode() { return this.autoMode; }

    mainChannel() {
      if (!this.channels.length) return null;
      if (!this.autoMode) return this.channels[0];
      if (this.selectedId != null) {
        const sel = this.channels.find((c) => c.id === this.selectedId);
        if (sel) return sel;
      }
      let best = null;
      let bestScore = -Infinity;
      const withText = this.channels.filter((c) => c.core.text);
      const pool = withText.length ? withText : this.channels;
      for (const ch of pool) {
        const score = (ch.core.signalOn ? 1000 : 0) + ch.snrDb + ch.level * 10;
        if (score > bestScore) { bestScore = score; best = ch; }
      }
      return best || this.channels[0];
    }

    snapshot() {
      const m = this.mainChannel();
      return {
        text: m ? m.core.text : '',
        wpm: m ? m.core.wpm : 0,
        dotMs: m ? m.core.dotMs : 0,
        toneHz: m ? m.offsetHz : 0,
        level: m ? m.level : 0,
        signal: m ? m.core.signalOn : false
      };
    }

    channelStates() {
      const main = this.mainChannel();
      return this.channels.map((ch) => ({
        id: ch.id,
        offsetHz: ch.offsetHz,
        text: ch.core.text,
        wpm: ch.core.wpm,
        dotMs: ch.core.dotMs,
        level: ch.level,
        signal: ch.core.signalOn,
        snrDb: ch.snrDb,
        selected: main && main.id === ch.id
      }));
    }

    /** 取出主通道累积的解调音频（供 DeepCW），返回 Float32Array 或 null。
     *  DeepCW 模型仅覆盖约 400–1200Hz 音调，窗外侧通道清空缓存不送引擎。 */
    drainAudioTap() {
      const ch = this.mainChannel();
      if (!ch || !ch.audioBuf.length) return null;
      const off = Math.abs(ch.offsetHz);
      if (off < 350 || off > 1300) { ch.audioBuf.length = 0; return null; }
      const out = new Float32Array(ch.audioBuf.length);
      for (let i = 0; i < out.length; i++) out[i] = ch.audioBuf[i];
      ch.audioBuf.length = 0;
      return out;
    }

    commit() { for (const ch of this.channels) ch.core.commit(); }
    reset() { for (const ch of this.channels) ch.core.reset(); }
  }

  class Channel {
    constructor(eng, id, offset) {
      this.eng = eng;
      this.id = id;
      this.offsetHz = offset;
      this.core = new CwDecoder(20, eng.sensitivity);
      this.cs = 1; this.sn = 0; this.cosP = 1; this.sinP = 0;
      this.ring1I = new Float64Array(1); this.ring1Q = new Float64Array(1);
      this.ring2I = new Float64Array(1); this.ring2Q = new Float64Array(1);
      this.pos1 = 0; this.pos2 = 0;
      this.sum1I = 0; this.sum1Q = 0; this.sum2I = 0; this.sum2Q = 0;
      this.acc = 0; this.mag = 0; this.level = 0;
      this.snrDb = 0; this.lastPeakMs = 0; this.seeded = false;
      this.audioBuf = [];
      this.updateStep();
      this.rebuildFilter();
    }
    updateStep() {
      const step = (2 * Math.PI * this.offsetHz) / this.eng.outputRate;
      this.cs = Math.cos(step);
      this.sn = Math.sin(step);
    }
    rebuildFilter() {
      const n = clamp(Math.round(this.eng.outputRate / this.eng.channelBandwidth), 8, this.eng.outputRate / 2);
      const l = Math.max(4, Math.floor(n / 2));
      this.ring1I = new Float64Array(l); this.ring1Q = new Float64Array(l);
      this.ring2I = new Float64Array(l); this.ring2Q = new Float64Array(l);
      this.clearFilter();
    }
    clearFilter() {
      this.ring1I.fill(0); this.ring1Q.fill(0);
      this.ring2I.fill(0); this.ring2Q.fill(0);
      this.pos1 = 0; this.pos2 = 0;
      this.sum1I = 0; this.sum1Q = 0; this.sum2I = 0; this.sum2Q = 0;
      this.acc = 0; this.mag = 0;
    }
    retune(f) { this.offsetHz = f; this.updateStep(); }
    reassign(f) {
      this.offsetHz = f;
      this.updateStep();
      this.clearFilter();
      this.core.reset();
      this.seeded = false;
    }
    applyBandwidth() { this.rebuildFilter(); }
    seedNoise(env) {
      if (env > 0) { this.core.seedNoise(env * 1.5); this.seeded = true; }
    }
    process(iv, qv, nowMs) {
      // 与 Kotlin 端一致：混频与 tap 重载波使用同一（NCO 更新前）相位
      const phaseCos = this.cosP, phaseSin = this.sinP;
      const mI = iv * phaseCos + qv * phaseSin;
      const mQ = -iv * phaseSin + qv * phaseCos;
      const nc = this.cs * this.cosP - this.sn * this.sinP;
      this.sinP = this.sn * this.cosP + this.cs * this.sinP;
      this.cosP = nc;

      const l = this.ring1I.length;
      this.sum1I += mI - this.ring1I[this.pos1];
      this.sum1Q += mQ - this.ring1Q[this.pos1];
      this.ring1I[this.pos1] = mI;
      this.ring1Q[this.pos1] = mQ;
      this.pos1 = this.pos1 + 1 >= l ? 0 : this.pos1 + 1;

      this.sum2I += this.sum1I - this.ring2I[this.pos2];
      this.sum2Q += this.sum1Q - this.ring2Q[this.pos2];
      this.ring2I[this.pos2] = this.sum1I;
      this.ring2Q[this.pos2] = this.sum1Q;
      this.pos2 = this.pos2 + 1 >= l ? 0 : this.pos2 + 1;

      // DeepCW 音频 tap：两级滑动和稳态为 l²·A，必须 /l² 并按 8-bit I/Q 尺度
      // /127.5 归一化到 ±1，否则 log1p 频谱特征饱和。
      const norm = l * l * 127.5;
      const zI = this.sum2I / norm;
      const zQ = this.sum2Q / norm;
      this.audioSample = zI * phaseCos - zQ * phaseSin;
      if (this.audioBuf.length < 8192) this.audioBuf.push(this.audioSample);

      this.acc++;
      if (this.acc < this.eng.frameSamples) return;
      this.acc = 0;
      this.mag = Math.sqrt(this.sum2I * this.sum2I + this.sum2Q * this.sum2Q) / (l * l) / 127.5;
      this.core.feed(this.mag, nowMs);
      this.core.tick(nowMs);
      this.level = clamp(this.mag * 3, 0, 1);
    }
  }

  // ---------------- 希尔伯特变换（麦克风单声道 → 解析信号） ----------------
  class Hilbert {
    constructor(n = 63) {
      this.n = n;
      this.h = new Float64Array(n);
      this.buf = new Float64Array(n);
      const m = (n - 1) / 2;
      for (let i = 0; i < n; i++) {
        const k = i - m;
        let v = 0;
        if (k !== 0 && (Math.abs(k) & 1) === 1) v = 2 / (Math.PI * k);
        v *= 0.54 - 0.46 * Math.cos((2 * Math.PI * i) / (n - 1));
        this.h[i] = v;
      }
      this.pos = 0;
      this.delay = Math.round(m);
      this.i = 0;
      this.q = 0;
    }
    process(x) {
      const n = this.n;
      const b = this.buf;
      b[this.pos] = x;
      let q = 0;
      let idx = this.pos;
      for (let k = 0; k < n; k++) {
        q += this.h[k] * b[idx];
        idx = idx === 0 ? n - 1 : idx - 1;
      }
      const di = (this.pos - this.delay + n) % n;
      this.i = b[di];
      this.q = q;
      this.pos = this.pos + 1 >= n ? 0 : this.pos + 1;
    }
  }

  // ---------------- 页面状态 ----------------
  const els = {
    led: document.getElementById('led'),
    status: document.getElementById('status'),
    freq: document.getElementById('freq'),
    rate: document.getElementById('rate'),
    rateField: document.getElementById('rateField'),
    tcpFields: document.getElementById('tcpFields'),
    tcpHost: document.getElementById('tcpHost'),
    tcpPort: document.getElementById('tcpPort'),
    sourceChips: document.getElementById('sourceChips'),
    srcTabs: document.getElementById('srcTabs'),
    bwChips: document.getElementById('bwChips'),
    chChips: document.getElementById('chChips'),
    connectBtn: document.getElementById('connectBtn'),
    clearBtn: document.getElementById('clearBtn'),
    hint: document.getElementById('hint'),
    canvas: document.getElementById('spectrum'),
    leftFreq: document.getElementById('leftFreq'),
    centerFreq: document.getElementById('centerFreq'),
    rightFreq: document.getElementById('rightFreq'),
    autoBtn: document.getElementById('autoBtn'),
    manualBtn: document.getElementById('manualBtn'),
    stats: document.getElementById('stats'),
    text: document.getElementById('text'),
    channels: document.getElementById('channels'),
    rigHost: document.getElementById('rigHost'),
    rigPort: document.getElementById('rigPort'),
    rigBtn: document.getElementById('rigBtn'),
    followBtn: document.getElementById('followBtn'),
    rigFreq: document.getElementById('rigFreq'),
    rigStatus: document.getElementById('rigStatus'),
    advToggle: document.getElementById('advToggle'),
    advBody: document.getElementById('advBody'),
    pitch: document.getElementById('pitch'),
    sidebandChips: document.getElementById('sidebandChips'),
    fileBox: document.getElementById('fileBox'),
    fileInput: document.getElementById('fileInput'),
    filePick: document.getElementById('filePick'),
    fileName: document.getElementById('fileName'),
    fileProgress: document.getElementById('fileProgress'),
    fileProgressBar: document.getElementById('fileProgressBar'),
    fileHint: document.getElementById('fileHint'),
    engineChips: document.getElementById('engineChips'),
    engineState: document.getElementById('engineState'),
    tentative: document.getElementById('tentative'),
    freqField: document.getElementById('freqField')
  };

  const state = {
    mode: 'tcp',        // tcp（SDR）；mic/file 入口已迁至 cw-audio.html 上游全套页
    decoder: 'deep',    // deep | legacy
    running: false,
    engine: null,
    bandwidth: 400,
    maxChannels: 12,
    follow: true,
    invert: false,
    pitch: 700
  };

  // DeepCW 神经网络引擎（单例 Worker，跨源复用）
  const dcw = new window.DeepCw.Client({
    onState: (s) => {
      if (s === 'loading') els.engineState.textContent = '模型加载中…';
      else if (s === 'ready') els.engineState.textContent = 'DeepCW 就绪';
      else if (s === 'running') els.engineState.textContent = 'DeepCW 解码中';
      else if (s === 'error') { els.engineState.textContent = 'DeepCW 不可用'; els.engineState.classList.add('err'); }
    },
    onProgress: (p) => { els.engineState.textContent = `模型加载 ${Math.round(p * 100)}%`; },
    onReady: (m) => { els.engineState.textContent = `DeepCW 就绪（${m.ms}ms）`; },
    onCommit: (t) => { dcwCommit(t); },
    onTentative: (t) => { els.tentative.textContent = t ? '~ ' + t : ''; els.tentative.hidden = !t; },
    onStat: (m) => { state.dcwStat = m; },
    onError: (e) => {
      setStatus('DeepCW 错误：' + (e && e.message ? e.message : e));
      maybeFallbackLegacy();
    }
  });
  let dcwSessionSr = 0;
  let starting = false; // 启动防重入（模型加载/文件解码 await 期间按钮不可重复触发）
  let startGen = 0;     // 源切换/停止代次，使迟到的异步启动失效
  let dcwGen = 0;       // flush/reset 代次，避免旧 flush 回调冲掉新会话
  let dcwText = '';
  let dcwCommitAccum = '';

  function dcwCommit(t) {
    // 引擎文本按提交块到达；直接追加（模型已含词间空格），段尾补一个空格便于后续拼接
    dcwText += t;
    if (dcwText && !/\s$/.test(dcwText)) dcwText += ' ';
    els.text.textContent = dcwText.trim() || '—';
    els.text.scrollTop = els.text.scrollHeight;
  }

  let audio = null;
  let hilbert = null;
  let ws = null;
  let fileHandle = null;
  let fileCancel = false;
  let tcpAudioAccum = [];
  let iqQueue = [];
  let iqHeader = null;
  let rigWs = null;
  let rigOpen = false;
  let rigTimer = null;
  let rigBuf = '';
  let rigFreqHz = null;

  const freqHz = () => {
    const v = Number(els.freq.value);
    return isFinite(v) && v > 0 ? Math.round(v * 1000) : 7020000;
  };
  const setStatus = (t) => { els.status.textContent = t; };

  // ---------------- DeepCW 会话管理 ----------------
  async function ensureDcwSession(sr) {
    if (dcw.state === 'error') dcw.dispose();
    if (!dcw.worker) {
      setStatus('DeepCW 模型加载中（首次约 15MB）…');
      await dcw.init();
    }
    if (dcwSessionSr !== sr || dcw.state !== 'running') {
      dcw.start(sr);
      dcw.cfg({ narrow: false, fc: state.pitch, beam: true });
      dcwSessionSr = sr;
    }
  }

  function maybeFallbackLegacy(reason) {
    if (state.decoder !== 'deep') return;
    state.decoder = 'legacy';
    for (const b of els.engineChips.querySelectorAll('.chip')) {
      b.classList.toggle('on', b.dataset.eng === 'legacy');
    }
    els.engineState.textContent = '已回退传统 DSP';
    els.engineState.classList.add('err');
    setStatus('DeepCW 不可用（' + (reason || '加载失败') + '），已自动切换传统解码');
    if (state.running && state.mode !== 'file') {
      // 麦克风：显示用引擎仍在运行，文本改由传统引擎渲染
      lastText = '';
    }
  }

  function resetDcwText() {
    dcwText = '';
    els.tentative.textContent = '';
    els.tentative.hidden = true;
  }

  // ---------------- 音频 / rtl_tcp 启动 ----------------
  async function startMic() {
    const wantDeep = state.decoder === 'deep';
    const myGen = startGen;
    let eng = null;
    let ready = false;

    const handle = await window.DeepCw.startMicCapture((pcm, sr) => {
      if (!ready) return; // 首块在引擎就绪前丢弃
      // 传统显示链
      const n = pcm.length;
      for (let i = 0; i < n; i++) {
        hilbert.process(pcm[i]);
        eng.feedComplex(hilbert.i, hilbert.q);
      }
      // DeepCW 解码链
      if (state.decoder === 'deep' && dcw.state === 'running') {
        dcw.feed(pcm, sr);
      }
    });
    audio = handle;
    const rate = handle.sr;

    // 显示用传统引擎（频谱/瀑布/通道）始终保留
    eng = new CwEngine(rate, {
      maxChannels: state.maxChannels,
      centerHz: freqHz(),
      bandwidth: state.bandwidth,
      invert: state.invert,
      sensitivity: 0.6
    });
    state.engine = eng;
    hilbert = new Hilbert(63);

    if (wantDeep) {
      try {
        await ensureDcwSession(rate);
      } catch (e) {
        maybeFallbackLegacy(e && e.message ? e.message : '模型加载失败');
      }
    }
    if (myGen !== startGen) { audio && audio.stop(); return eng; }
    ready = true;
    state.running = true;
    setStatus(`麦克风输入 · ${(rate / 1000).toFixed(1)} kHz · ${state.decoder === 'deep' ? 'DeepCW' : '传统'}`);
    return eng;
  }

  function rtlCmd(command, value) {
    if (!ws || ws.readyState !== WebSocket.OPEN) return;
    const b = new Uint8Array(5);
    b[0] = command;
    new DataView(b.buffer).setUint32(1, value >>> 0, false);
    ws.send(b);
  }

  function startTcp(host, port, sampleRate) {
    const proto = location.protocol === 'https:' ? 'wss' : 'ws';
    const url = `${proto}://${location.host}/ws/iq?host=${encodeURIComponent(host)}&port=${port}`;
    iqQueue = [];
    iqHeader = null;
    const rate = sampleRate;
    const eng = new CwEngine(rate, {
      maxChannels: state.maxChannels,
      centerHz: freqHz(),
      bandwidth: state.bandwidth,
      invert: state.invert,
      sensitivity: 0.6
    });
    state.engine = eng;
    ws = new WebSocket(url);
    ws.binaryType = 'arraybuffer';
    ws.onopen = () => {
      state.running = true;
      rtlCmd(0x02, rate);
      rtlCmd(0x01, freqHz());
      rtlCmd(0x03, 0);
      rtlCmd(0x04, 0);
      rtlCmd(0x05, 0);
      setStatus(`rtl_tcp · ${host}:${port} · ${(rate / 1000).toFixed(0)} kSPS`);
      syncUi();
      pumpIq();
    };
    ws.onmessage = (ev) => {
      if (typeof ev.data === 'string') {
        try {
          const msg = JSON.parse(ev.data);
          if (msg.type === 'error') setStatus(`rtl_tcp 错误：${msg.message}`);
        } catch {}
        return;
      }
      let u = new Uint8Array(ev.data);
      if (!iqHeader) {
        iqHeader = new Uint8Array(12);
        let filled = 0;
        while (filled < 12 && u.length) {
          const take = Math.min(12 - filled, u.length);
          iqHeader.set(u.subarray(0, take), filled);
          filled += take;
          u = u.subarray(take);
        }
        if (filled < 12) return;
        const tag = String.fromCharCode(iqHeader[0], iqHeader[1], iqHeader[2], iqHeader[3]);
        if (tag !== 'RTL0') {
          setStatus('不是 rtl_tcp 服务');
          stopAll();
          return;
        }
      }
      if (u.length) {
        iqQueue.push(u);
        if (iqQueue.length > 64) iqQueue.splice(0, iqQueue.length - 64);
      }
    };
    ws.onerror = () => setStatus('rtl_tcp WebSocket 连接失败');
    ws.onclose = () => {
      if (state.running && state.mode === 'tcp') {
        state.running = false;
        setStatus('rtl_tcp 已断开');
        syncUi();
      }
    };
  }

  function pumpIq() {
    if (!state.running || state.mode !== 'tcp') return;
    const eng = state.engine;
    const start = performance.now();
    while (iqQueue.length && performance.now() - start < 12) {
      const chunk = iqQueue.shift();
      eng.feedIq8(chunk);
    }
    // DeepCW：取选中通道的解调音频（约 outputRate 单声道）
    if (state.decoder === 'deep' && dcw.state === 'running') {
      const tap = eng.drainAudioTap();
      if (tap && tap.length) dcw.feed(tap, eng.outputRate);
    }
    requestAnimationFrame(pumpIq);
  }

  function stopAudio() {
    if (!audio) return;
    // V3.7.0：采集句柄统一为 {sr, stop()}（DeepCw.startMicCapture）
    try { if (typeof audio.stop === 'function') audio.stop(); } catch {}
    audio = null;
    hilbert = null;
  }

  function stopAll() {
    state.running = false;
    starting = false;
    startGen++; // 使所有在途的异步启动/解码失效
    fileCancel = true;
    stopAudio();
    if (fileHandle) { try { fileHandle.stop && fileHandle.stop(); } catch {} fileHandle = null; }
    if (ws) {
      try { ws.close(); } catch {}
      ws = null;
    }
    iqQueue = [];
    iqHeader = null;
    // 冲刷 DeepCW 尾段后复位会话（Worker 保留，避免重新加载模型）。
    // 会话号同步清零；flush 回调按代次判断，避免冲掉重启后的新会话。
    dcwSessionSr = 0;
    const gen = ++dcwGen;
    if (dcw.worker && dcw.state === 'running') {
      dcw.flush().then(() => {
        if (gen === dcwGen) { try { dcw.reset(); } catch {} }
      });
    }
    els.fileProgress.hidden = true;
    syncUi();
  }

  async function start() {
    if (starting) return; // 模型加载/文件解码期间防重入
    starting = true;
    startGen++;
    const mode = state.mode;
    try {
      if (mode === 'tcp') {
        const host = els.tcpHost.value.trim();
        const port = Number(els.tcpPort.value);
        if (!host || !(port > 0 && port < 65536)) {
          setStatus('请填写有效的 rtl_tcp 主机与端口');
          return;
        }
        stopAudio();
        resetDcwText();
        startTcp(host, port, Number(els.rate.value) * 1000);
        if (state.decoder === 'deep') {
          try { await ensureDcwSession(state.engine.outputRate); }
          catch (e) { maybeFallbackLegacy(e && e.message); }
        }
      } else if (mode === 'file') {
        await startFile();
      } else {
        if (ws) { try { ws.close(); } catch {} ws = null; }
        resetDcwText();
        await startMic();
      }
      syncUi();
    } catch (e) {
      setStatus(`启动失败：${e && e.message ? e.message : e}`);
      stopAll();
    } finally {
      starting = false;
    }
  }

  // ---------------- 音频文件解码 ----------------
  async function startFile() {
    const file = els.fileInput.files && els.fileInput.files[0];
    if (!file) { setStatus('请先选择音频文件'); return; }
    const myGen = startGen;
    fileCancel = false;
    resetDcwText();
    els.fileProgress.hidden = false;
    els.fileProgressBar.style.width = '0%';
    els.fileHint.textContent = '正在本地解码文件…';
    setStatus('解码音频文件…');

    let decoded;
    try {
      decoded = await window.DeepCw.decodeFile(file);
    } catch (e) {
      setStatus('音频文件读取失败：' + (e && e.message ? e.message : e));
      return;
    }
    if (fileCancel || myGen !== startGen) return;
    const { pcm, sr, seconds } = decoded;

    // 显示用引擎（希尔伯特 → 频谱/通道），离线快速喂入
    const eng = new CwEngine(sr, {
      maxChannels: state.maxChannels,
      centerHz: freqHz(),
      bandwidth: state.bandwidth,
      invert: state.invert,
      sensitivity: 0.6
    });
    state.engine = eng;
    hilbert = new Hilbert(63);
    state.running = true;

    if (state.decoder === 'deep') {
      try {
        await ensureDcwSession(sr);
      } catch (e) {
        maybeFallbackLegacy(e && e.message ? e.message : '模型加载失败');
      }
      if (dcw.state !== 'running') maybeFallbackLegacy('模型不可用');
    }
    if (fileCancel || myGen !== startGen) return;

    const chunk = sr * 2; // 2 秒一块
    const total = pcm.length;
    for (let off = 0; off < total && !fileCancel; off += chunk) {
      const n = Math.min(chunk, total - off);
      const part = pcm.slice(off, off + n);
      // 传统显示链（同步离线处理）
      for (let i = 0; i < n; i++) {
        hilbert.process(part[i]);
        eng.feedComplex(hilbert.i, hilbert.q);
      }
      if (state.decoder === 'deep' && dcw.state === 'running') {
        dcw.feed(part, sr);
      }
      const pct = Math.round((off + n) / total * 100);
      els.fileProgressBar.style.width = pct + '%';
      els.fileHint.textContent = `解码中 ${pct}%（${(off / sr).toFixed(0)}s / ${seconds.toFixed(0)}s）`;
      // 让出主线程，使进度与渲染可见
      await new Promise((r) => setTimeout(r, 0));
    }

    if (fileCancel || myGen !== startGen) return;
    if (state.decoder === 'deep' && dcw.state === 'running') {
      await dcw.flush();
    }
    if (fileCancel || myGen !== startGen) return;
    els.fileHint.textContent = `解码完成：${file.name}（${seconds.toFixed(1)}s）。可清空后重新选择文件。`;
    setStatus('文件解码完成');
    state.running = false;
    els.connectBtn.textContent = '开始解码';
    els.led.classList.remove('on');
    els.fileProgress.hidden = true;
  }

  function syncUi() {
    els.led.classList.toggle('on', state.running);
    els.connectBtn.classList.toggle('stop', state.running);
    els.connectBtn.textContent = state.running ? '停止解码' : '开始解码';
    const isTcp = state.mode === 'tcp';
    const isFile = state.mode === 'file';
    els.rateField.style.display = isTcp ? '' : 'none';
    els.tcpFields.hidden = !isTcp;
    els.freqField.style.display = isTcp ? '' : 'none';
    els.fileBox.hidden = !isFile;
    els.hint.classList.toggle('warn', false);
    els.hint.textContent = isFile
      ? '选择本地音频文件后点击「开始解码」，全程在本机浏览器内完成。'
      : isTcp
        ? 'rtl_tcp：在局域网电脑 / 树莓派上运行 rtl_tcp -a 0.0.0.0 -p 1234，本页经服务端 WebSocket 桥接取流。'
        : '麦克风模式采集环境中的电报音（单声道）；侧音或电台扬声器音量适中即可。';
  }

  // ---------------- CAT（rigctld over WebSocket） ----------------
  function rigSend(s) {
    if (rigWs && rigWs.readyState === WebSocket.OPEN) rigWs.send(s);
  }

  function connectRig() {
    const host = els.rigHost.value.trim();
    const port = Number(els.rigPort.value);
    if (!host || !(port > 0 && port < 65536)) {
      els.rigStatus.textContent = '请填写有效的 rigctld 主机与端口';
      return;
    }
    const proto = location.protocol === 'https:' ? 'wss' : 'ws';
    rigWs = new WebSocket(`${proto}://${location.host}/ws/rig?host=${encodeURIComponent(host)}&port=${port}`);
    rigWs.onopen = () => {
      rigOpen = true;
      els.rigBtn.textContent = '断开 CAT';
      els.rigStatus.textContent = 'CAT 已连接';
      rigSend(`M CW ${state.bandwidth}\n`);
      pollRig();
    };
    rigWs.onmessage = (ev) => {
      let text = '';
      if (typeof ev.data === 'string') text = ev.data;
      else text = new TextDecoder().decode(new Uint8Array(ev.data));
      rigBuf += text;
      const lines = rigBuf.split('\n');
      rigBuf = lines.pop() || '';
      for (const line of lines) {
        const m = line.match(/(\d{4,})/);
        if (!m) continue;
        const v = Number(m[1]);
        if (!(v > 0)) continue;
        rigFreqHz = v;
        els.rigFreq.textContent = `${(v / 1e6).toFixed(5)} MHz`;
        if (state.follow && state.running && state.engine &&
            Math.abs(v - state.engine.centerHz) > 100) {
          state.engine.setCenter(v);
          if (state.mode === 'tcp') rtlCmd(0x01, v);
        }
      }
    };
    rigWs.onclose = () => {
      rigOpen = false;
      els.rigBtn.textContent = '连接 CAT';
      els.rigStatus.textContent = 'CAT 已断开';
      if (rigTimer) { clearTimeout(rigTimer); rigTimer = null; }
    };
    rigWs.onerror = () => { els.rigStatus.textContent = 'CAT 连接失败'; };
  }

  function pollRig() {
    if (!rigOpen) return;
    rigSend('f\n');
    rigTimer = setTimeout(pollRig, 700);
  }

  function toggleRig() {
    if (rigOpen || rigWs) {
      if (rigTimer) { clearTimeout(rigTimer); rigTimer = null; }
      try { rigWs && rigWs.close(); } catch {}
      rigWs = null;
      rigOpen = false;
      els.rigBtn.textContent = '连接 CAT';
      els.rigStatus.textContent = 'CAT 已断开';
    } else {
      connectRig();
    }
  }

  // ---------------- 选择频率 ----------------
  function selectOffset(offset) {
    const eng = state.engine;
    if (!eng) return;
    const frame = eng.frame;
    const decodeHalf = frame ? frame.decodeRate * 0.45 : 20000;
    if (rigOpen) {
      rigSend(`F ${Math.round(eng.centerHz + offset)}\n`);
      rigSend(`M CW ${state.bandwidth}\n`);
    }
    if (Math.abs(offset) > decodeHalf) {
      const target = eng.centerHz + Math.round(offset);
      eng.setCenter(target);
      if (state.mode === 'tcp') rtlCmd(0x01, target);
      if (!eng.autoMode) eng.selectFrequency(0);
    } else if (!rigOpen || !state.follow) {
      eng.selectFrequency(offset);
    }
    syncModeButtons();
  }

  function syncModeButtons() {
    const auto = !state.engine || state.engine.isAutoMode();
    els.autoBtn.classList.toggle('on', auto);
    els.manualBtn.classList.toggle('on', !auto);
  }

  // ---------------- 频谱 / 瀑布绘制 ----------------
  // 分辨率自适应：按 CSS 实际尺寸 × devicePixelRatio 设置画布物理像素，
  // 高清屏（dpr=2/3）不再模糊；窗口/视口变化时重建缓冲，绘制代码按
  // c.width/c.height 坐标自适应，无需改动绘图逻辑。
  function fitSpectrumCanvas() {
    const c = els.canvas;
    if (!c) return;
    const rect = c.getBoundingClientRect();
    const dpr = Math.min(window.devicePixelRatio || 1, 3);
    const w = Math.max(1, Math.round(rect.width * dpr));
    const h = Math.max(1, Math.round(rect.height * dpr));
    if (c.width !== w || c.height !== h) {
      c.width = w;
      c.height = h;
    }
  }
  if (typeof ResizeObserver !== 'undefined') {
    new ResizeObserver(fitSpectrumCanvas).observe(els.canvas);
  }
  window.addEventListener('resize', fitSpectrumCanvas, { passive: true });
  window.addEventListener('orientationchange', () => setTimeout(fitSpectrumCanvas, 200));

  const wfCanvas = document.createElement('canvas');
  wfCanvas.width = 256;
  wfCanvas.height = 48;
  const wfCtx = wfCanvas.getContext('2d');
  let wfLastSeq = 0;

  function heat(t) {
    const x = clamp(t, 0, 1);
    let r = 0, g = 0, b = 0;
    if (x < 0.25) { b = (x / 0.25) * 170; }
    else if (x < 0.5) { g = ((x - 0.25) / 0.25) * 190; b = 170; }
    else if (x < 0.75) {
      r = ((x - 0.5) / 0.25) * 255;
      g = 190 + ((x - 0.5) / 0.25) * 50;
      b = 170 * (1 - (x - 0.5) / 0.25);
    } else {
      r = 255;
      g = 240 * (1 - (x - 0.75) / 0.25);
    }
    return [r | 0, g | 0, b | 0];
  }

  function pushWaterfall(frame) {
    if (frame.seq === wfLastSeq) return;
    wfLastSeq = frame.seq;
    wfCtx.drawImage(wfCanvas, 0, 0, 256, 48, 0, 1, 256, 47);
    const maxDb = Math.max(...frame.db);
    const minDb = Math.max(frame.noiseDb - 4, maxDb - 55);
    const hiDb = maxDb + 2;
    const img = wfCtx.createImageData(256, 1);
    for (let x = 0; x < 256; x++) {
      const j = Math.floor((x * (frame.db.length - 1)) / 255);
      const t = clamp((frame.db[j] - minDb) / (hiDb - minDb || 1), 0, 1);
      const c = heat(t);
      img.data[x * 4] = c[0];
      img.data[x * 4 + 1] = c[1];
      img.data[x * 4 + 2] = c[2];
      img.data[x * 4 + 3] = 255;
    }
    wfCtx.putImageData(img, 0, 0);
  }

  function drawSpectrum() {
    const c = els.canvas;
    const ctx = c.getContext('2d');
    const W = c.width;
    const H = c.height;
    ctx.clearRect(0, 0, W, H);
    const eng = state.engine;
    const frame = eng && eng.frame;
    if (!frame) {
      ctx.fillStyle = '#7a8599';
      ctx.font = '12px monospace';
      ctx.textAlign = 'center';
      ctx.fillText('等待 I/Q 数据…', W / 2, H / 2);
      els.leftFreq.textContent = '—';
      els.centerFreq.textContent = '—';
      els.rightFreq.textContent = '—';
      return;
    }
    const specH = H * 0.56;
    const wfTop = specH + 5;
    const db = frame.db;
    const n = db.length;
    let maxDb = -Infinity;
    for (let i = 0; i < n; i++) if (db[i] > maxDb) maxDb = db[i];
    const topDb = Math.max(maxDb + 3, frame.noiseDb + 25);
    const bottomDb = Math.min(frame.noiseDb - 4, topDb - 55);
    const range = Math.max(10, topDb - bottomDb);
    const xOf = (hz) => ((hz / frame.outputRate) + 0.5) * W;
    const yOf = (v) => specH * (1 - clamp((v - bottomDb) / range, 0, 1));

    ctx.strokeStyle = '#2a3240';
    ctx.lineWidth = 1;
    for (let i = 0; i <= 3; i++) {
      const y = (specH * i) / 3;
      ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(W, y); ctx.stroke();
    }
    for (let i = 0; i <= 4; i++) {
      const x = (W * i) / 4;
      ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, specH); ctx.stroke();
    }

    ctx.beginPath();
    for (let j = 0; j < n; j++) {
      const x = (j / (n - 1)) * W;
      const y = yOf(db[j]);
      if (j === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
    }
    ctx.strokeStyle = '#3ddc97';
    ctx.lineWidth = 1.4;
    ctx.stroke();
    ctx.lineTo(W, specH);
    ctx.lineTo(0, specH);
    ctx.closePath();
    ctx.fillStyle = 'rgba(61,220,151,.12)';
    ctx.fill();

    ctx.strokeStyle = 'rgba(122,133,153,.55)';
    ctx.setLineDash([4, 4]);
    ctx.beginPath();
    ctx.moveTo(0, yOf(frame.noiseDb));
    ctx.lineTo(W, yOf(frame.noiseDb));
    ctx.stroke();
    ctx.setLineDash([]);

    ctx.fillStyle = '#ffc857';
    for (const p of frame.peaks.slice(0, 8)) {
      ctx.beginPath();
      ctx.arc(xOf(p.freqHz), yOf(p.powerDb) - 8, 3.5, 0, Math.PI * 2);
      ctx.fill();
    }

    // 解码窗口边界
    if (frame.decodeRate < frame.outputRate) {
      const edge = xOf(frame.decodeRate / 2);
      ctx.strokeStyle = 'rgba(255,200,87,.35)';
      ctx.lineWidth = 1;
      for (const x of [edge, W - edge]) {
        ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, specH); ctx.stroke();
      }
    }

    const channels = eng.channelStates();
    const halfW = ((state.bandwidth / 2) / frame.outputRate) * W;
    ctx.font = '10px monospace';
    for (const ch of channels) {
      const x = xOf(ch.offsetHz);
      const color = ch.selected ? '#ffc857' : '#7a8599';
      ctx.fillStyle = ch.selected ? 'rgba(255,200,87,.16)' : 'rgba(61,220,151,.07)';
      ctx.fillRect(x - halfW, 0, halfW * 2, specH);
      ctx.strokeStyle = color;
      ctx.lineWidth = ch.selected ? 2 : 1;
      ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, specH); ctx.stroke();
      ctx.fillStyle = color;
      ctx.fillText(`CH${ch.id}`, x + 4, 14);
    }

    pushWaterfall(frame);
    ctx.drawImage(wfCanvas, 0, wfTop, W, H - wfTop);

    ctx.fillStyle = '#7a8599';
    ctx.font = '10px monospace';
    ctx.fillText(`噪声 ${Math.round(frame.noiseDb)} dB`, 7, specH - 7);

    const halfK = frame.outputRate / 2000;
    els.leftFreq.textContent = `-${halfK.toFixed(1)} kHz`;
    els.centerFreq.textContent = `${(frame.centerHz / 1e6).toFixed(4)} MHz`;
    els.rightFreq.textContent = `+${halfK.toFixed(1)} kHz`;
  }

  // ---------------- 渲染 ----------------
  let lastText = '';
  let lastChSig = '';
  function render() {
    const eng = state.engine;
    const snap = eng ? eng.snapshot() : null;
    drawSpectrum();
    syncModeButtons();
    if (!snap) { els.stats.textContent = state.decoder === 'deep' && state.dcwStat ? 'DeepCW' : '0 WPM'; return; }
    if (state.decoder === 'deep') {
      const st = state.dcwStat;
      els.stats.textContent = st
        ? `DeepCW · ${st.ms || 0} ms · ${(st.pendS || 0).toFixed(1)}s`
        : `${snap.wpm.toFixed(0)} WPM · ${snap.dotMs.toFixed(0)} ms`;
      // 文本由 DeepCW commit/tentative 回调维护，这里不覆盖
    } else {
      els.stats.textContent = `${snap.wpm.toFixed(0)} WPM · ${snap.dotMs.toFixed(0)} ms`;
      const t = snap.text || '—';
      if (t !== lastText) {
        lastText = t;
        els.text.textContent = t;
        els.text.scrollTop = els.text.scrollHeight;
      }
    }
    const states = eng.channelStates().filter((s) => s.text || s.selected);
    const sig = states.map((s) => `${s.id}:${s.text}:${s.snrDb.toFixed(0)}:${s.selected ? 1 : 0}`).join('|');
    if (sig !== lastChSig) {
      lastChSig = sig;
      els.channels.innerHTML = '';
      if (!states.length) {
        const d = document.createElement('div');
        d.className = 'ch empty';
        d.textContent = '尚未检测到信号';
        els.channels.appendChild(d);
      }
      for (const s of states) {
        const row = document.createElement('div');
        row.className = 'ch' + (s.selected ? ' sel' : '');
        const f = document.createElement('span');
        f.textContent = `CH${s.id}`;
        const hz = document.createElement('span');
        hz.textContent = `${(( (eng.frame ? eng.frame.centerHz : 0) + s.offsetHz) / 1e6).toFixed(5)}`;
        const txt = document.createElement('span');
        txt.className = 'txt';
        txt.textContent = s.text || '…';
        const meta = document.createElement('span');
        meta.className = s.signal ? 'sig' : '';
        meta.textContent = `${Math.round(s.wpm)}w`;
        row.append(f, hz, txt, meta);
        row.onclick = () => { eng.selectChannel(s.id); syncModeButtons(); };
        els.channels.appendChild(row);
      }
    }
  }

  // ---------------- 事件绑定 ----------------
  // 输入源分组：SDR（rtl_tcp）/ 麦克风 / 音频文件
  const SRC_GROUP = { tcp: 'sdr', mic: 'mic', file: 'file' };

  function applySourceGroup(group) {
    for (const tab of els.srcTabs.querySelectorAll('.src-tab')) {
      tab.classList.toggle('on', tab.dataset.group === group);
    }
    for (const chip of els.sourceChips.querySelectorAll('.chip')) {
      chip.style.display = chip.dataset.group === group ? '' : 'none';
    }
    // 当前模式不属于该组时，自动切到该组第一个源（文件组无 chip，直接切模式）
    if (SRC_GROUP[state.mode] !== group) {
      if (state.running || starting) stopAll();
      if (group === 'file') {
        state.mode = 'file';
      } else {
        const first = els.sourceChips.querySelector(`.chip[data-group="${group}"]`);
        if (first) first.click();
      }
      syncUi();
    }
  }

  els.srcTabs.addEventListener('click', (e) => {
    const tab = e.target.closest('.src-tab');
    if (!tab) return;
    applySourceGroup(tab.dataset.group);
  });

  els.sourceChips.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-src]');
    if (!btn) return;
    const src = btn.dataset.src;
    if (src === state.mode) return;
    if (state.running || starting) stopAll();
    state.mode = src;
    for (const b of els.sourceChips.querySelectorAll('.chip')) b.classList.toggle('on', b === btn);
    syncUi();
  });

  // 音频文件选择
  els.filePick.addEventListener('click', () => els.fileInput.click());
  els.fileInput.addEventListener('change', () => {
    const f = els.fileInput.files && els.fileInput.files[0];
    els.fileName.textContent = f ? f.name : '未选择文件';
    els.fileName.title = f ? f.name : '';
    els.fileProgress.hidden = true;
    els.fileProgressBar.style.width = '0%';
    els.fileHint.textContent = f
      ? `已选择 ${f.name}，点击「开始解码」（${(f.size / 1048576).toFixed(1)} MB）。`
      : '支持 WAV / MP3 / M4A 等常见格式，文件仅在本机浏览器内解码，不会上传。';
  });

  // 引擎选择
  els.engineChips.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-eng]');
    if (!btn) return;
    const eng = btn.dataset.eng;
    if (eng === state.decoder) return;
    state.decoder = eng;
    for (const b of els.engineChips.querySelectorAll('.chip')) b.classList.toggle('on', b === btn);
    if (eng === 'deep') {
      els.engineState.classList.remove('err');
      els.engineState.textContent = dcw.worker ? 'DeepCW 就绪' : 'DeepCW 待加载';
    } else {
      els.engineState.textContent = '传统 DSP 引擎';
    }
    // 运行中切换：停止当前源，由用户重新开始（避免两条解码链状态错乱）
    if (state.running) {
      setStatus('引擎已切换，请重新开始解码');
      stopAll();
    }
  });

  els.bwChips.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-bw]');
    if (!btn) return;
    state.bandwidth = Number(btn.dataset.bw);
    for (const b of els.bwChips.querySelectorAll('.chip')) b.classList.toggle('on', b === btn);
    if (state.engine) state.engine.setBandwidth(state.bandwidth);
    if (rigOpen) rigSend(`M CW ${state.bandwidth}\n`);
  });

  els.chChips.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-ch]');
    if (!btn) return;
    state.maxChannels = Number(btn.dataset.ch);
    for (const b of els.chChips.querySelectorAll('.chip')) b.classList.toggle('on', b === btn);
    if (state.engine) state.engine.setMaxChannels(state.maxChannels);
  });

  els.connectBtn.addEventListener('click', () => {
    if (state.running) stopAll(); else start();
  });
  els.clearBtn.addEventListener('click', () => {
    if (state.engine) state.engine.reset();
    lastText = '';
    lastChSig = '';
    resetDcwText();
    els.text.textContent = '—';
    if (dcw.worker) dcw.reset();
  });
  els.autoBtn.addEventListener('click', () => {
    if (state.engine) state.engine.setAutoMode();
    syncModeButtons();
  });
  els.manualBtn.addEventListener('click', () => {
    if (!state.engine) return;
    const snap = state.engine.snapshot();
    state.engine.selectFrequency(snap.toneHz || state.pitch);
    syncModeButtons();
  });

  // 高级参数折叠：展开 / 收起（不丢失输入）
  els.advToggle.addEventListener('click', () => {
    const open = els.advBody.hasAttribute('hidden');
    if (open) els.advBody.removeAttribute('hidden');
    else els.advBody.setAttribute('hidden', '');
    els.advToggle.querySelector('.chev').textContent = open ? '收起' : '展开';
  });

  // CW 偏移：手动单路的默认锁定频点（300–900 Hz）
  els.pitch.addEventListener('input', () => {
    const v = parseInt(els.pitch.value, 10);
    if (isFinite(v)) state.pitch = Math.max(300, Math.min(900, v));
  });

  // 边带：连接时生效（与采样率同级，运行中修改需重新连接）
  els.sidebandChips.addEventListener('click', (e) => {
    const btn = e.target.closest('[data-sb]');
    if (!btn) return;
    state.invert = btn.dataset.sb === '1';
    for (const b of els.sidebandChips.querySelectorAll('.chip')) {
      b.classList.toggle('on', b === btn);
    }
  });

  els.canvas.addEventListener('click', (e) => {
    const eng = state.engine;
    const frame = eng && eng.frame;
    if (!frame) return;
    const rect = els.canvas.getBoundingClientRect();
    const px = ((e.clientX - rect.left) / rect.width) * els.canvas.width;
    selectOffset(((px / els.canvas.width) - 0.5) * frame.outputRate);
  });

  els.rigBtn.addEventListener('click', toggleRig);
  els.followBtn.addEventListener('click', () => {
    state.follow = !state.follow;
    els.followBtn.classList.toggle('on', state.follow);
  });

  setInterval(render, 80);
  // 初始标签与默认模式（麦克风）保持一致
  applySourceGroup('sdr');
  syncUi();
  fitSpectrumCanvas();
  drawSpectrum();
})();
