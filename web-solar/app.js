/* 太阳系 · 实时星图
 * 位置：NASA/JPL 近似开普勒根数（J2000 历元 + 世纪变化率）
 * 贴图：Solar System Scope (CC BY 4.0) / NASA derived
 */
import * as THREE from 'three';
import { OrbitControls } from './vendor/three/controls/OrbitControls.js';
import { EffectComposer } from './vendor/three/postprocessing/EffectComposer.js';
import { RenderPass } from './vendor/three/postprocessing/RenderPass.js';
import { UnrealBloomPass } from './vendor/three/postprocessing/UnrealBloomPass.js';
import { OutputPass } from './vendor/three/postprocessing/OutputPass.js';
import { createCSSModel, createISSModel } from './vendor/stations-hd.js';

/* ------------------------------------------------------------------ 画质档位 */
const UA = navigator.userAgent;
const IS_MOBILE = /Android|iPhone|iPad|iPod|Mobile|HarmonyOS/i.test(UA) || window.innerWidth < 780;
const MAX_DPR = IS_MOBILE ? 1.75 : 2;
const HD = !IS_MOBILE && window.innerWidth >= 1024;
const TEX2 = './textures/2k/';
const TEX_HD = './textures/4k/';
const N_STARS = IS_MOBILE ? 7000 : 16000;
const N_ASTEROIDS = IS_MOBILE ? 1200 : 3600;

/* ------------------------------------------------------------------ 距离 / 尺寸映射 */
const SUN_R = 7.2;
const DIST_K = 40;      // 1 AU = 40 场景单位
const DIST_P = 1.0;     // 距离按真实比例线性映射：行星、卫星、彗星与太阳的距离关系与实际一致
const distScale = au => DIST_K * Math.pow(Math.max(au, 1e-6), DIST_P);
// 天体半径：以地球为基准（地球 0.256 单位，约真实比例的 150 倍），
// 各行星按 er^0.62 保持"木星明显大于地球、水星更小"的真实次序
const sizeFromEarthRadii = x => 0.256 * Math.pow(x, 0.62);

/* ------------------------------------------------------------------ 行星数据 */
const PLANETS = [
  {
    key: 'mercury', cn: '水星', en: 'MERCURY', color: '#a3a3a3', tex: 'mercury',
    radiusKm: 2439.7, er: 0.383, periodY: 0.2408, rotH: 1407.6, moons: 0,
    tilt: 0.03, exposure: 1.0,
    desc: '离太阳最近的行星，几乎没有大气，昼夜温差可超过 600℃。',
    el: { a: [0.38709927, 0.00000037], e: [0.20563593, 0.00001906], I: [7.00497902, -0.00594749], L: [252.25032350, 149472.67411175], w: [77.45779628, 0.16047689], O: [48.33076593, -0.12534081] }
  },
  {
    key: 'venus', cn: '金星', en: 'VENUS', color: '#e8c98a', tex: 'venus_surface',
    radiusKm: 6051.8, er: 0.949, periodY: 0.6152, rotH: -5832.5, moons: 0,
    tilt: 2.64,
    desc: '被浓硫酸云层包裹，温室效应使地表高达 464℃，自转方向与多数行星相反。',
    el: { a: [0.72333566, 0.00000390], e: [0.00677672, -0.00004107], I: [3.39467605, -0.00078890], L: [181.97909950, 58517.81538729], w: [131.60246718, 0.00268329], O: [76.67984255, -0.27769418] }
  },
  {
    key: 'earth', cn: '地球', en: 'EARTH', color: '#4b8bf5', tex: 'earth_daymap', earth: true,
    radiusKm: 6371, er: 1, periodY: 1.0, rotH: 23.934, moons: 1,
    tilt: 23.44,
    desc: '目前已知唯一存在生命的行星，71% 的表面被液态水覆盖。',
    el: { a: [1.00000261, 0.00000562], e: [0.01671123, -0.00004392], I: [-0.00001531, -0.01294668], L: [100.46457166, 35999.37244981], w: [102.93768193, 0.32327364], O: [0.0, 0.0] }
  },
  {
    key: 'mars', cn: '火星', en: 'MARS', color: '#d2683f', tex: 'mars',
    radiusKm: 3389.5, er: 0.532, periodY: 1.881, rotH: 24.62, moons: 2,
    tilt: 25.19,
    desc: '表面遍布氧化铁使其呈红色，拥有太阳系最高的火山奥林帕斯山。',
    el: { a: [1.52371034, 0.00001847], e: [0.09339410, 0.00007882], I: [1.84969142, -0.00813131], L: [-4.55343205, 19140.30268499], w: [-23.94362959, 0.44441088], O: [49.55953891, -0.29257343] }
  },
  {
    key: 'jupiter', cn: '木星', en: 'JUPITER', color: '#d9a86c', tex: 'jupiter', gas: true,
    radiusKm: 69911, er: 10.97, periodY: 11.862, rotH: 9.925, moons: 95,
    tilt: 3.13,
    desc: '太阳系最大的行星，质量是其余行星总和的 2.5 倍，大红斑是持续数百年的风暴。',
    el: { a: [5.20288700, -0.00011607], e: [0.04838624, -0.00013253], I: [1.30439695, -0.00183714], L: [34.39644051, 3034.74612775], w: [14.72847983, 0.21252668], O: [100.47390909, 0.20469106] }
  },
  {
    key: 'saturn', cn: '土星', en: 'SATURN', color: '#e3cf9a', tex: 'saturn', gas: true, ring: true,
    radiusKm: 58232, er: 9.14, periodY: 29.457, rotH: 10.66, moons: 146,
    tilt: 26.73,
    desc: '以壮观的环系著称，环主要由冰粒与岩石碎块组成，厚度却不足百米。',
    el: { a: [9.53667594, -0.00125060], e: [0.05386179, -0.00050991], I: [2.48599187, 0.00193609], L: [49.95424423, 1222.49362201], w: [92.59887831, -0.41897216], O: [113.66242448, -0.28867794] }
  },
  {
    key: 'uranus', cn: '天王星', en: 'URANUS', color: '#8fd8de', tex: 'uranus', gas: true,
    radiusKm: 25362, er: 3.98, periodY: 84.02, rotH: -17.24, moons: 28,
    tilt: 97.77,
    desc: '自转轴几乎躺倒在轨道面上，甲烷大气使其呈青蓝色。',
    el: { a: [19.18916464, -0.00196176], e: [0.04725744, -0.00004397], I: [0.77263783, -0.00242939], L: [313.23810451, 428.48202785], w: [170.95427630, 0.40805281], O: [74.01692503, 0.04240589] }
  },
  {
    key: 'neptune', cn: '海王星', en: 'NEPTUNE', color: '#5b7de0', tex: 'neptune', gas: true,
    radiusKm: 24622, er: 3.86, periodY: 164.8, rotH: 16.11, moons: 16,
    tilt: 28.32,
    desc: '距太阳最远的行星，风速可达 2100 km/h，是靠数学计算预测后才被观测到的。',
    el: { a: [30.06992276, 0.00026291], e: [0.00859048, 0.00005105], I: [1.77004347, 0.00035372], L: [-55.12002969, 218.45945325], w: [44.96476227, -0.32241464], O: [131.78422574, -0.00508664] }
  }
];

/* ------------------------------------------------------------------ 星历计算 */
const CENT = 36525;
const D2R = Math.PI / 180;
const jdFromDate = d => d.getTime() / 86400000 + 2440587.5;

function elementsAt(el, T) {
  return {
    a: el.a[0] + el.a[1] * T,
    e: el.e[0] + el.e[1] * T,
    I: (el.I[0] + el.I[1] * T) * D2R,
    L: (el.L[0] + el.L[1] * T) * D2R,   // 平黄经：与 w/O 统一为弧度，否则开普勒方程会算错相位
    w: (el.w[0] + el.w[1] * T) * D2R,
    O: (el.O[0] + el.O[1] * T) * D2R
  };
}

function orbitalPoint(k, E) {
  const xv = k.a * (Math.cos(E) - k.e);
  const yv = k.a * Math.sqrt(Math.max(0, 1 - k.e * k.e)) * Math.sin(E);
  const om = k.w - k.O;
  const cw = Math.cos(om), sw = Math.sin(om);
  const cO = Math.cos(k.O), sO = Math.sin(k.O);
  const cI = Math.cos(k.I), sI = Math.sin(k.I);
  return new THREE.Vector3(
    (cw * cO - sw * sO * cI) * xv + (-sw * cO - cw * sO * cI) * yv,
    (cw * sO + sw * cO * cI) * xv + (-sw * sO + cw * cO * cI) * yv,
    (sw * sI) * xv + (cw * sI) * yv
  );
}

/** 日心黄道坐标（AU） */
function heliocentric(el, jd) {
  const T = (jd - 2451545.0) / CENT;
  const k = elementsAt(el, T);
  const M = k.L - k.w;
  let Mr = ((M + Math.PI) % (Math.PI * 2) + Math.PI * 2) % (Math.PI * 2) - Math.PI;
  let E = Mr;
  for (let i = 0; i < 7; i++) E -= (E - k.e * Math.sin(E) - Mr) / (1 - k.e * Math.cos(E));
  return orbitalPoint(k, E);
}

/** 月球地心黄经 / 黄纬（Meeus 低精度解析式，误差 < 0.5°），单位：度 */
function moonEcliptic(jd) {
  const T = (jd - 2451545.0) / CENT;
  const Lp = 218.3164477 + 481267.88123421 * T - 0.0015786 * T * T;
  const D = 297.8501921 + 445267.1114034 * T - 0.0018819 * T * T;
  const M = 357.5291092 + 35999.0502909 * T;
  const Mp = 134.9633964 + 477198.8675055 * T;
  const F = 93.2720950 + 483202.0175233 * T;
  const s = (x) => Math.sin(x * D2R);
  return {
    lambda: Lp + 6.289 * s(Mp) + 1.274 * s(2 * D - Mp) + 0.658 * s(2 * D) +
      0.214 * s(2 * Mp) - 0.186 * s(M) - 0.114 * s(2 * F) +
      0.059 * s(2 * D - 2 * Mp) + 0.057 * s(2 * D - M - Mp) +
      0.053 * s(2 * D + Mp) + 0.046 * s(2 * D - M) - 0.041 * s(M - Mp),
    beta: 5.128 * s(F) + 0.281 * s(Mp + F) - 0.278 * s(F - Mp) - 0.173 * s(F - 2 * D)
  };
}

/** 黄道坐标 -> 场景坐标（距离压缩，Y 轴向上） */
function toScene(au) {
  const r = au.length() || 1e-6;
  const s = distScale(r) / r;
  return new THREE.Vector3(au.x * s, au.z * s, -au.y * s);
}

/* ------------------------------------------------------------------ 渲染器 */
const canvas = document.getElementById('c');
const renderer = new THREE.WebGLRenderer({ canvas, antialias: !IS_MOBILE, powerPreference: 'high-performance', stencil: false });
renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, MAX_DPR));
renderer.setSize(window.innerWidth, window.innerHeight);
renderer.toneMapping = THREE.ACESFilmicToneMapping;
renderer.toneMappingExposure = 1.08;
renderer.outputColorSpace = THREE.SRGBColorSpace;

const scene = new THREE.Scene();
const camera = new THREE.PerspectiveCamera(46, window.innerWidth / window.innerHeight, 0.05, 40000);
camera.position.set(0, 210, 430);

const controls = new OrbitControls(camera, renderer.domElement);
controls.enableDamping = true;
controls.dampingFactor = 0.06;
controls.rotateSpeed = 0.55;
controls.zoomSpeed = 0.85;
controls.minDistance = 0.6;
controls.maxDistance = 3000;
controls.enablePan = false;

/* ------------------------------------------------------------------ 噪声 GLSL */
const GLSL_NOISE = `
float hash31(vec3 p){ p = fract(p * 0.3183099 + 0.1); p *= 17.0; return fract(p.x * p.y * p.z * (p.x + p.y + p.z)); }
float noise3(vec3 x){
  vec3 i = floor(x), f = fract(x); f = f * f * (3.0 - 2.0 * f);
  return mix(mix(mix(hash31(i + vec3(0,0,0)), hash31(i + vec3(1,0,0)), f.x),
                 mix(hash31(i + vec3(0,1,0)), hash31(i + vec3(1,1,0)), f.x), f.y),
             mix(mix(hash31(i + vec3(0,0,1)), hash31(i + vec3(1,0,1)), f.x),
                 mix(hash31(i + vec3(0,1,1)), hash31(i + vec3(1,1,1)), f.x), f.y), f.z);
}
float fbm(vec3 p){ float a = 0.5, s = 0.0; for (int i = 0; i < 5; i++){ s += a * noise3(p); p *= 2.03; a *= 0.5; } return s; }
`;

/* ------------------------------------------------------------------ 银河背景 */
function buildGalaxyBackground() {
  const size = IS_MOBILE ? 512 : 1024;
  const galaxyScene = new THREE.Scene();
  const geo = new THREE.SphereGeometry(60, 48, 32);
  const mat = new THREE.ShaderMaterial({
    side: THREE.BackSide, depthWrite: false, depthTest: false,
    vertexShader: `
      varying vec3 vDir;
      void main(){ vDir = normalize(position); gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0); }
    `,
    fragmentShader: `
      varying vec3 vDir;
      ${GLSL_NOISE}
      void main(){
        vec3 d = normalize(vDir);
        vec3 GN = normalize(vec3(0.32, 0.80, -0.51));
        float b = dot(d, GN);
        float band = exp(-b * b * 13.0);
        float core = exp(-b * b * 44.0);
        float n = fbm(d * 2.4);
        float n2 = fbm(d * 6.8 + 11.0);
        vec3 warm = vec3(1.0, 0.83, 0.60);
        vec3 cool = vec3(0.50, 0.64, 1.0);
        vec3 col = mix(cool, warm, clamp(core * 0.9 + 0.12, 0.0, 1.0));
        col *= band * (0.30 + 0.95 * n);
        float dust = smoothstep(0.40, 0.74, n2) * core;
        col -= vec3(0.30, 0.19, 0.10) * dust * band * 0.7;
        col += vec3(0.035, 0.05, 0.11) * fbm(d * 1.4 + 3.0) * 0.55;
        col = max(col, vec3(0.0)) * 0.045;
        gl_FragColor = vec4(col, 1.0);
      }
    `
  });
  galaxyScene.add(new THREE.Mesh(geo, mat));
  const rt = new THREE.WebGLCubeRenderTarget(size, { generateMipmaps: true, minFilter: THREE.LinearMipmapLinearFilter });
  const cubeCam = new THREE.CubeCamera(0.1, 200, rt);
  cubeCam.update(renderer, galaxyScene);
  mat.dispose();
  geo.dispose();
  return rt.texture;
}

/* ------------------------------------------------------------------ 星空 */
function buildStars() {
  const pos = new Float32Array(N_STARS * 3);
  const col = new Float32Array(N_STARS * 3);
  const c = new THREE.Color();
  for (let i = 0; i < N_STARS; i++) {
    const u = Math.random() * 2 - 1;
    const th = Math.random() * Math.PI * 2;
    const r = 5200 + Math.random() * 900;
    const s = Math.sqrt(1 - u * u);
    pos[i * 3] = Math.cos(th) * s * r;
    pos[i * 3 + 1] = u * r;
    pos[i * 3 + 2] = Math.sin(th) * s * r;
    const t = Math.pow(Math.random(), 1.7);
    c.setHSL(0.55 + (Math.random() - 0.5) * 0.22, 0.35 - t * 0.28, 0.62 + t * 0.32);
    col[i * 3] = c.r; col[i * 3 + 1] = c.g; col[i * 3 + 2] = c.b;
  }
  const g = new THREE.BufferGeometry();
  g.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  g.setAttribute('color', new THREE.BufferAttribute(col, 3));
  const m = new THREE.PointsMaterial({ size: IS_MOBILE ? 1.9 : 1.55, sizeAttenuation: false, vertexColors: true, transparent: true, opacity: 0.82, depthWrite: false });
  const p = new THREE.Points(g, m);
  p.frustumCulled = false;
  return p;
}

/* ------------------------------------------------------------------ 深空天体：银河带 / 星云 / 星系 */
/* 位置全部按真实赤道坐标（赤经/赤纬）与银道坐标换算，与行星共用同一套"黄道面 -> 场景"映射 */
const SKY_R = 5800;
const OBLIQ = 23.4393 * D2R;

/** 赤道坐标（度）-> 赤道直角坐标 */
function eqVec(raDeg, decDeg) {
  const ra = raDeg * D2R, dec = decDeg * D2R;
  return new THREE.Vector3(Math.cos(dec) * Math.cos(ra), Math.cos(dec) * Math.sin(ra), Math.sin(dec));
}
/** 赤道直角坐标 -> 场景方向（黄道倾角 23.44°，与行星一致：(x, z, -y)） */
function eqToScene(v) {
  const ye = v.y * Math.cos(OBLIQ) + v.z * Math.sin(OBLIQ);
  const ze = -v.y * Math.sin(OBLIQ) + v.z * Math.cos(OBLIQ);
  return new THREE.Vector3(v.x, ze, -ye).normalize();
}
function skyDir(raDeg, decDeg) {
  return eqToScene(eqVec(raDeg, decDeg));
}
/** 银道坐标(l, b) -> 场景方向：以银心(l=0)为基准，北银极为法线 */
const GAL_X = eqVec(266.405, -28.936);
const GAL_Z = eqVec(192.85948, 27.12825);
const GAL_Y = new THREE.Vector3().crossVectors(GAL_Z, GAL_X).normalize();
function galDir(lDeg, bDeg) {
  const l = lDeg * D2R, b = bDeg * D2R;
  const v = GAL_X.clone().multiplyScalar(Math.cos(b) * Math.cos(l))
    .addScaledVector(GAL_Y, Math.cos(b) * Math.sin(l))
    .addScaledVector(GAL_Z, Math.sin(b));
  return eqToScene(v.normalize());
}

/** 程序化生成星云/星系贴图（多层柔光叠加，边缘羽化） */
function nebulaTex(palette, kind) {
  const S = 256, cv = document.createElement('canvas');
  cv.width = cv.height = S;
  const g = cv.getContext('2d');
  const mid = S / 2;
  g.globalCompositeOperation = 'lighter';
  if (kind === 'galaxy') {
    for (let i = 0; i < 11; i++) {
      const rad = S * (0.48 - i * 0.04);
      const al = 0.07 + i * 0.016;
      const grd = g.createRadialGradient(mid, mid, 0, mid, mid, rad);
      grd.addColorStop(0, 'rgba(255,248,235,' + (al * 1.7).toFixed(3) + ')');
      grd.addColorStop(0.34, palette[0].replace('ALPHA', al.toFixed(3)));
      grd.addColorStop(1, 'rgba(0,0,0,0)');
      g.save();
      g.translate(mid, mid); g.scale(1, 0.46); g.translate(-mid, -mid);
      g.fillStyle = grd;
      g.beginPath(); g.arc(mid, mid, rad, 0, Math.PI * 2); g.fill();
      g.restore();
    }
  } else if (kind === 'cluster') {
    const grd = g.createRadialGradient(mid, mid, 0, mid, mid, S * 0.46);
    grd.addColorStop(0, palette[0].replace('ALPHA', '0.20'));
    grd.addColorStop(1, 'rgba(0,0,0,0)');
    g.fillStyle = grd;
    g.beginPath(); g.arc(mid, mid, S * 0.46, 0, Math.PI * 2); g.fill();
    for (let i = 0; i < 22; i++) {
      const a = Math.random() * Math.PI * 2, d = Math.pow(Math.random(), 0.7) * S * 0.30;
      const px = mid + Math.cos(a) * d, py = mid + Math.sin(a) * d;
      const r = 1.1 + Math.random() * 2.6;
      const sg = g.createRadialGradient(px, py, 0, px, py, r * 3.2);
      sg.addColorStop(0, 'rgba(226,238,255,0.95)');
      sg.addColorStop(0.32, 'rgba(180,210,255,0.34)');
      sg.addColorStop(1, 'rgba(0,0,0,0)');
      g.fillStyle = sg;
      g.beginPath(); g.arc(px, py, r * 3.2, 0, Math.PI * 2); g.fill();
    }
  } else {
    const n = kind === 'cloud' ? 12 : 17;
    for (let i = 0; i < n; i++) {
      const px = mid + (Math.random() - 0.5) * S * 0.52;
      const py = mid + (Math.random() - 0.5) * S * 0.52;
      const rad = S * (0.10 + Math.random() * 0.24);
      const c1 = palette[Math.floor(Math.random() * palette.length)];
      const grd = g.createRadialGradient(px, py, 0, px, py, rad);
      grd.addColorStop(0, c1.replace('ALPHA', '0.26'));
      grd.addColorStop(0.45, c1.replace('ALPHA', '0.10'));
      grd.addColorStop(1, 'rgba(0,0,0,0)');
      g.fillStyle = grd;
      g.beginPath(); g.arc(px, py, rad, 0, Math.PI * 2); g.fill();
    }
  }
  const mask = g.createRadialGradient(mid, mid, S * 0.26, mid, mid, S * 0.5);
  mask.addColorStop(0, 'rgba(0,0,0,0)');
  mask.addColorStop(1, 'rgba(0,0,0,1)');
  g.globalCompositeOperation = 'destination-out';
  g.fillStyle = mask;
  g.fillRect(0, 0, S, S);
  const t = new THREE.CanvasTexture(cv);
  t.colorSpace = THREE.SRGBColorSpace;
  return t;
}

/** 银河：沿银道面分布的密集恒星带（银心方向更亮更黄） */
function buildMilkyWay() {
  const N = IS_MOBILE ? 6000 : 13000;
  const pos = new Float32Array(N * 3), col = new Float32Array(N * 3);
  const c = new THREE.Color();
  for (let i = 0; i < N; i++) {
    const l = Math.random() * 360;
    const gauss = (Math.random() + Math.random() + Math.random() - 1.5) / 1.5;
    const b = gauss * (Math.random() < 0.14 ? 15 : 5.6);
    const d = galDir(l, b);
    const r = SKY_R + Math.random() * 190;
    pos[i * 3] = d.x * r;
    pos[i * 3 + 1] = d.y * r;
    pos[i * 3 + 2] = d.z * r;
    const toCenter = Math.cos((l - 0) * D2R);   // 靠近银心更黄更亮
    const hue = 0.58 - 0.075 * Math.max(0, toCenter);
    c.setHSL(hue, 0.16 + 0.12 * Math.max(0, toCenter), 0.66 + Math.random() * 0.30);
    col[i * 3] = c.r; col[i * 3 + 1] = c.g; col[i * 3 + 2] = c.b;
  }
  const geo = new THREE.BufferGeometry();
  geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  geo.setAttribute('color', new THREE.BufferAttribute(col, 3));
  const mat = new THREE.PointsMaterial({
    size: IS_MOBILE ? 1.7 : 1.3, sizeAttenuation: false,
    vertexColors: true, transparent: true, opacity: 0.60, depthWrite: false
  });
  const p = new THREE.Points(geo, mat);
  p.frustumCulled = false;
  return p;
}

/** 银河弥散光云：沿银道随机铺淡色云雾 sprite，让银河带呈现"乳白"效果 */
function buildMilkyWayClouds() {
  const group = new THREE.Group();
  const texes = [];
  for (let i = 0; i < 3; i++) {
    texes.push(nebulaTex(['rgba(196,214,255,ALPHA)', 'rgba(255,238,210,ALPHA)'], 'cloud'));
  }
  const n = IS_MOBILE ? 16 : 30;
  for (let i = 0; i < n; i++) {
    const d = galDir(Math.random() * 360, (Math.random() - 0.5) * 12);
    const size = 1000 + Math.random() * 2000;
    const sp = new THREE.Sprite(new THREE.SpriteMaterial({
      map: texes[i % 3], transparent: true, depthWrite: false,
      blending: THREE.AdditiveBlending, opacity: 0.14
    }));
    sp.position.copy(d).multiplyScalar(SKY_R * 1.06);
    sp.scale.set(size, size, 1);
    group.add(sp);
  }
  return group;
}

/** 银河暗尘带：沿银道叠加几层极暗的遮光云，把银河分成明暗相间的两股，观感更接近实拍 */
function buildMilkyWayDust() {
  const group = new THREE.Group();
  const cv = document.createElement('canvas');
  cv.width = cv.height = 128;
  const g = cv.getContext('2d');
  for (let i = 0; i < 9; i++) {
    const px = 64 + (Math.random() - 0.5) * 46;
    const py = 64 + (Math.random() - 0.5) * 46;
    const rad = 22 + Math.random() * 26;
    const grd = g.createRadialGradient(px, py, 0, px, py, rad);
    grd.addColorStop(0, 'rgba(0,0,0,0.55)');
    grd.addColorStop(1, 'rgba(0,0,0,0)');
    g.fillStyle = grd;
    g.beginPath(); g.arc(px, py, rad, 0, Math.PI * 2); g.fill();
  }
  const mask = g.createRadialGradient(64, 64, 30, 64, 64, 64);
  mask.addColorStop(0, 'rgba(0,0,0,0)');
  mask.addColorStop(1, 'rgba(0,0,0,1)');
  g.globalCompositeOperation = 'destination-out';
  g.fillStyle = mask;
  g.fillRect(0, 0, 128, 128);
  const tex = new THREE.CanvasTexture(cv);
  const n = IS_MOBILE ? 6 : 10;
  for (let i = 0; i < n; i++) {
    const d = galDir(Math.random() * 360, (Math.random() - 0.5) * 7);
    const sp = new THREE.Sprite(new THREE.SpriteMaterial({
      map: tex, transparent: true, depthWrite: false, opacity: 0.30
    }));
    sp.position.copy(d).multiplyScalar(SKY_R * 0.99);
    const s = 1400 + Math.random() * 1600;
    sp.scale.set(s, s * 0.45, 1);
    group.add(sp);
  }
  return group;
}

/** 已知深空天体：按真实视大小与赤经/赤纬摆放（仙女座、猎户座大星云、昴星团、大小麦哲伦云等） */
const DSO_LIST = [
  { cn: '仙女座星系', en: 'M31', ra: 10.68, dec: 41.27, ang: 3.4, kind: 'galaxy', pal: ['rgba(198,212,255,ALPHA)'] },
  { cn: '三角座星系', en: 'M33', ra: 23.46, dec: 30.66, ang: 1.2, kind: 'galaxy', pal: ['rgba(198,214,255,ALPHA)'] },
  { cn: '猎户座大星云', en: 'M42', ra: 83.82, dec: -5.39, ang: 1.1, kind: 'emission', pal: ['rgba(255,150,192,ALPHA)', 'rgba(176,214,255,ALPHA)'] },
  { cn: '昴星团', en: 'M45', ra: 56.75, dec: 24.12, ang: 1.8, kind: 'cluster', pal: ['rgba(168,204,255,ALPHA)'] },
  { cn: '蟹状星云', en: 'M1', ra: 83.63, dec: 22.01, ang: 0.4, kind: 'emission', pal: ['rgba(186,220,255,ALPHA)'] },
  { cn: '玫瑰星云', en: 'NGC2237', ra: 97.98, dec: 4.95, ang: 1.3, kind: 'emission', pal: ['rgba(255,132,150,ALPHA)'] },
  { cn: '礁湖星云', en: 'M8', ra: 270.90, dec: -24.38, ang: 1.0, kind: 'emission', pal: ['rgba(255,140,172,ALPHA)'] },
  { cn: '鹰状星云', en: 'M16', ra: 274.70, dec: -13.79, ang: 0.6, kind: 'emission', pal: ['rgba(255,162,190,ALPHA)'] },
  { cn: '北美洲星云', en: 'NGC7000', ra: 314.75, dec: 44.33, ang: 2.2, kind: 'emission', pal: ['rgba(255,124,140,ALPHA)'] },
  { cn: '大麦哲伦云', en: 'LMC', ra: 80.90, dec: -69.75, ang: 10.7, kind: 'cloud', pal: ['rgba(202,216,255,ALPHA)'] },
  { cn: '小麦哲伦云', en: 'SMC', ra: 13.19, dec: -72.83, ang: 5.2, kind: 'cloud', pal: ['rgba(202,216,255,ALPHA)'] }
];

function buildDeepSky() {
  const group = new THREE.Group();
  DSO_LIST.forEach(d => {
    const angRad = Math.max(d.ang, 0.42) * D2R;
    const size = 2 * SKY_R * Math.tan(angRad / 2);
    const sp = new THREE.Sprite(new THREE.SpriteMaterial({
      map: nebulaTex(d.pal, d.kind), transparent: true, depthWrite: false,
      blending: THREE.AdditiveBlending, opacity: 0.95
    }));
    sp.position.copy(skyDir(d.ra, d.dec)).multiplyScalar(SKY_R * 1.01);
    sp.scale.set(size, size * (d.kind === 'galaxy' ? 0.48 : 1), 1);
    group.add(sp);
  });
  return group;
}

/* ------------------------------------------------------------------ 太阳 */
function glowTexture() {
  const s = 256, cv = document.createElement('canvas');
  cv.width = cv.height = s;
  const x = cv.getContext('2d');
  const g = x.createRadialGradient(s / 2, s / 2, 0, s / 2, s / 2, s / 2);
  g.addColorStop(0, 'rgba(255,248,220,1)');
  g.addColorStop(0.12, 'rgba(255,214,140,0.92)');
  g.addColorStop(0.32, 'rgba(255,150,60,0.36)');
  g.addColorStop(0.62, 'rgba(255,110,40,0.10)');
  g.addColorStop(1, 'rgba(255,90,30,0)');
  x.fillStyle = g; x.fillRect(0, 0, s, s);
  const t = new THREE.CanvasTexture(cv);
  t.colorSpace = THREE.SRGBColorSpace;
  return t;
}

function buildSun(map) {
  const group = new THREE.Group();
  const mat = new THREE.ShaderMaterial({
    uniforms: { uMap: { value: map }, uTime: { value: 0 } },
    vertexShader: `
      varying vec2 vUv; varying vec3 vN; varying vec3 vV;
      void main(){
        vUv = uv;
        vec4 wp = modelMatrix * vec4(position, 1.0);
        vN = normalize(mat3(modelMatrix) * normal);
        vV = normalize(cameraPosition - wp.xyz);
        gl_Position = projectionMatrix * viewMatrix * wp;
      }
    `,
    fragmentShader: `
      uniform sampler2D uMap; uniform float uTime;
      varying vec2 vUv; varying vec3 vN; varying vec3 vV;
      ${GLSL_NOISE}
      void main(){
        vec3 N = normalize(vN);
        float fres = 1.0 - clamp(dot(N, normalize(vV)), 0.0, 1.0);
        vec3 base = texture2D(uMap, vUv + vec2(uTime * 0.0015, 0.0)).rgb;
        float n = fbm(N * 5.0 + vec3(uTime * 0.06));
        float n2 = fbm(N * 14.0 - vec3(uTime * 0.1));
        vec3 col = base * (0.72 + 1.05 * n);
        col += vec3(1.0, 0.62, 0.22) * pow(n2, 2.2) * 0.85;
        col = mix(col, vec3(1.0, 0.74, 0.36), pow(fres, 1.7) * 0.55);
        col += vec3(1.0, 0.55, 0.18) * pow(fres, 3.2) * 0.7;
        gl_FragColor = vec4(col * 1.45, 1.0);
      }
    `
  });
  const mesh = new THREE.Mesh(new THREE.SphereGeometry(SUN_R, 72, 48), mat);
  group.add(mesh);

  const gt = glowTexture();
  const halo = new THREE.Sprite(new THREE.SpriteMaterial({ map: gt, color: 0xffb868, transparent: true, blending: THREE.AdditiveBlending, depthWrite: false, opacity: 0.42 }));
  halo.scale.setScalar(SUN_R * 5.6);
  group.add(halo);
  const halo2 = new THREE.Sprite(new THREE.SpriteMaterial({ map: gt, color: 0xffd9a0, transparent: true, blending: THREE.AdditiveBlending, depthWrite: false, opacity: 0.28 }));
  halo2.scale.setScalar(SUN_R * 2.8);
  group.add(halo2);

  const light = new THREE.PointLight(0xfff2dc, 3.4, 0, 0);
  group.add(light);

  return { group, mesh, mat, halo, halo2, light };
}

/* ------------------------------------------------------------------ 地球 */
function buildEarth(maps) {
  const R = sizeFromEarthRadii(1);
  const group = new THREE.Group();
  const tiltGroup = new THREE.Group();
  tiltGroup.rotation.z = THREE.MathUtils.degToRad(23.44);
  group.add(tiltGroup);

  const sunDir = { value: new THREE.Vector3(1, 0, 0) };
  const detail = { value: 0 };

  const surfMat = new THREE.ShaderMaterial({
    uniforms: {
      dayMap: { value: maps.earth_day }, nightMap: { value: maps.earth_night },
      specMap: { value: maps.earth_specular }, uSun: sunDir, uDetail: detail, uAtmoBoost: { value: 0 }
    },
    vertexShader: `
      varying vec2 vUv; varying vec3 vN; varying vec3 vV;
      void main(){
        vUv = uv;
        vec4 wp = modelMatrix * vec4(position, 1.0);
        vN = normalize(mat3(modelMatrix) * normal);
        vV = normalize(cameraPosition - wp.xyz);
        gl_Position = projectionMatrix * viewMatrix * wp;
      }
    `,
    fragmentShader: `
      uniform sampler2D dayMap; uniform sampler2D nightMap; uniform sampler2D specMap;
      uniform vec3 uSun; uniform float uDetail; uniform float uAtmoBoost;
      varying vec2 vUv; varying vec3 vN; varying vec3 vV;
      void main(){
        vec3 N = normalize(vN);
        vec3 V = normalize(vV);
        float ndl = dot(N, uSun);
        float dayAmt = smoothstep(-0.14, 0.30, ndl);
        float ndlD = mix(ndl, 1.0, uDetail);          // 近景观察时压平光照，露出白昼贴图
        vec3 day = texture2D(dayMap, vUv).rgb;
        day = pow(day, vec3(0.92)) * 1.38;
        vec3 night = texture2D(nightMap, vUv).rgb;
        float lights = dot(night, vec3(0.33));
        vec3 col = day * clamp(ndlD * 1.25, 0.0, 1.0);
        col += vec3(0.95, 0.78, 0.44) * pow(lights, 1.45) * (1.0 - dayAmt) * 2.0 * (1.0 - uDetail) * (1.0 + 0.65 * uAtmoBoost);
        float spec = texture2D(specMap, vUv).g;
        vec3 H = normalize(uSun + V);
        float s = pow(max(dot(N, H), 0.0), 46.0) * spec * dayAmt * (1.0 - uDetail);
        col += vec3(0.92, 0.96, 1.0) * s * 1.6;
        col += vec3(0.55, 0.30, 0.13) * pow(1.0 - abs(ndl), 3.4) * 0.30 * (1.0 - uDetail);
        col += vec3(0.02, 0.05, 0.10) * (1.0 - dayAmt);
        col += day * 0.045 * (1.0 + 2.4 * uAtmoBoost);   // 夜面微弱补光，避免死黑（近景再提亮一些，像月光）
        // 近景增强（观察空间站时）：晨昏暖带 + 夜侧气辉 + 昼侧边缘散射
        if (uAtmoBoost > 0.001) {
          float tw = smoothstep(0.42, 0.0, abs(ndl));
          col += vec3(1.0, 0.44, 0.17) * pow(tw, 1.7) * 0.55 * uAtmoBoost;
          float ng = smoothstep(-0.42, 0.06, ndl) * (1.0 - dayAmt);
          col += vec3(0.12, 0.26, 0.42) * ng * 0.62 * uAtmoBoost;
          float fres = pow(1.0 - max(dot(N, V), 0.0), 3.0);
          col += vec3(0.42, 0.62, 1.0) * fres * smoothstep(-0.10, 0.55, ndl) * 0.75 * uAtmoBoost;
        }
        gl_FragColor = vec4(col, 1.0);
      }
    `
  });
  const surf = new THREE.Mesh(new THREE.SphereGeometry(R, 96, 64), surfMat);
  tiltGroup.add(surf);

  let clouds = null;
  if (maps.earth_clouds) {
    const cm = new THREE.ShaderMaterial({
      uniforms: { cMap: { value: maps.earth_clouds }, uSun: sunDir, uFade: { value: 1 } },
      transparent: true, depthWrite: false,
      vertexShader: `
        varying vec2 vUv; varying vec3 vN;
        void main(){
          vUv = uv;
          vN = normalize(mat3(modelMatrix) * normal);
          gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
        }
      `,
      fragmentShader: `
        uniform sampler2D cMap; uniform vec3 uSun; uniform float uFade;
        varying vec2 vUv; varying vec3 vN;
        void main(){
          vec4 t = texture2D(cMap, vUv);
          float a = max(t.r, max(t.g, t.b));
          float ndl = dot(normalize(vN), uSun);
          float lit = smoothstep(-0.18, 0.42, ndl);
          vec3 c = mix(vec3(0.09, 0.13, 0.22), vec3(1.0, 0.99, 0.96), lit);
          gl_FragColor = vec4(c, a * (0.18 + 0.82 * lit) * uFade);
        }
      `
    });
    clouds = new THREE.Mesh(new THREE.SphereGeometry(R * 1.012, 80, 52), cm);
    tiltGroup.add(clouds);
  }

  const atmMat = new THREE.ShaderMaterial({
    transparent: true, depthWrite: false, blending: THREE.AdditiveBlending,
    uniforms: { uSun: sunDir, uBoost: { value: 0 } },
    vertexShader: `
      varying vec3 vN; varying vec3 vV;
      void main(){
        vec4 wp = modelMatrix * vec4(position, 1.0);
        vN = normalize(mat3(modelMatrix) * normal);
        vV = normalize(cameraPosition - wp.xyz);
        gl_Position = projectionMatrix * viewMatrix * wp;
      }
    `,
    fragmentShader: `
      uniform vec3 uSun; uniform float uBoost; varying vec3 vN; varying vec3 vV;
      void main(){
        vec3 N = normalize(vN); vec3 V = normalize(vV);
        float ndv = max(dot(N, V), 0.0);
        float rim = pow(1.0 - ndv, 4.2 - 0.9 * uBoost);
        float lit = smoothstep(-0.45, 0.55, dot(N, uSun));
        float glow = 0.20 + 0.80 * lit;               // 夜侧仍保留微弱的边缘气辉，地球轮廓才看得出来
        vec3 c = mix(vec3(0.16, 0.38, 1.0), vec3(0.62, 0.78, 1.0), rim);
        // 晨昏线附近的大气散射偏暖（日出/日落色）
        float warm = smoothstep(0.55, 0.0, abs(dot(N, uSun))) * 0.55;
        c = mix(c, vec3(1.0, 0.55, 0.28), warm * uBoost);
        gl_FragColor = vec4(c * rim * glow * 1.05 * (1.0 + 0.9 * uBoost), rim * glow * 0.62 * (1.0 + 0.75 * uBoost));
      }
    `
  });
  group.add(new THREE.Mesh(new THREE.SphereGeometry(R * 1.055, 72, 48), atmMat));

  return { group, surf, clouds, atmMat, surfMat, sunDir, radius: R };
}

/* 月球：独立天体，可点击、可近景观察月面细节（半径按真实比例 0.273 倍地球） */
function buildMoon(maps) {
  const R = sizeFromEarthRadii(1) * 0.273;
  const group = new THREE.Group();
  const mat = new THREE.MeshStandardMaterial({
    map: maps.moon || null,
    bumpMap: maps.moon || null,
    bumpScale: maps.moonHD ? 0.012 : 0.008,
    color: maps.moon ? 0xffffff : 0x9a9a9a,
    roughness: 1,
    metalness: 0,
    emissive: 0x2a2a2a
  });
  const mesh = new THREE.Mesh(new THREE.SphereGeometry(R, 96, 64), mat);
  group.add(mesh);
  return { group, mesh, mat, radius: R };
}

/* ------------------------------------------------------------------ 通用行星 */
/* 卫星：真实半径 / 公转周期 / 轨道半径，视觉尺寸与轨道按真实比例对数压缩 */
const MOON_SETS = {
  jupiter: [
    { name: 'Io', cn: '木卫一 · 伊奥', r: 0.325, d: 3.40, c: 0xe8d98a, radiusKm: 1821.6, periodD: 1.769, distKm: 421700,
      tex: { base: '#d9b23c', light: '#f2e6a0', dark: '#7a4a12', craters: 30, grain: 20 },
      desc: '太阳系火山活动最剧烈的天体，表面 400 多座活火山，硫化物把地表染成黄橙色，轨道周期仅 1.77 天。' },
    { name: 'Europa', cn: '木卫二 · 欧罗巴', r: 0.312, d: 3.90, c: 0xd8cbb0, radiusKm: 1560.8, periodD: 3.551, distKm: 671034,
      tex: { base: '#d8cfc2', light: '#f6f2ec', dark: '#8d6a55', crackColor: '#a25c46', cracks: 90, craters: 6, grain: 10 },
      desc: '冰壳之下可能存在全球性液态海洋，水量或为地球的两倍，表面布满红褐色冰裂，是寻找地外生命的首选目标。' },
    { name: 'Ganymede', cn: '木卫三 · 盖尼米德', r: 0.355, d: 4.40, c: 0xa89a86, radiusKm: 2634.1, periodD: 7.155, distKm: 1070412,
      tex: { base: '#9a8f80', light: '#cfc6b6', dark: '#4f473d', craters: 40, grain: 14 },
      desc: '太阳系最大的卫星，比水星还大，也是唯一拥有自身磁场的卫星，表面是明暗交错的古老冰岩地貌。' },
    { name: 'Callisto', cn: '木卫四 · 卡利斯托', r: 0.348, d: 5.00, c: 0x7c7066, radiusKm: 2410.3, periodD: 16.689, distKm: 1882709,
      tex: { base: '#6f6257', light: '#a89a8a', dark: '#3a322b', craters: 80, grain: 16 },
      desc: '太阳系撞击坑最密集的天体之一，表面是 40 亿年前留下的古老地貌，几乎没有地质活动。' }
  ],
  saturn: [
    { name: 'Mimas', cn: '土卫一 · 米马斯', r: 0.233, d: 2.90, c: 0xb9b6b0, radiusKm: 198.2, periodD: 0.942, distKm: 185539,
      tex: { base: '#c2bfb8', light: '#f4f2ee', dark: '#4a4642', craters: 95, grain: 16, bigCrater: true },
      desc: '直径不到 400 公里的小冰球，表面有直径 130 公里的赫歇尔撞击坑，几乎占其直径的三分之一，因此被称为「死星」。' },
    { name: 'Enceladus', cn: '土卫二 · 恩克拉多斯', r: 0.242, d: 3.25, c: 0xe8eef2, radiusKm: 252.1, periodD: 1.370, distKm: 238020,
      tex: { base: '#eef3f6', light: '#ffffff', dark: '#b9c7d2', crackColor: '#9fb4c4', cracks: 60, craters: 8, grain: 6 },
      desc: '南极不断喷出含盐水汽羽流，是土星 E 环的物质来源，冰下有全球性海洋，是太阳系最有可能存在生命的地方之一。' },
    { name: 'Tethys', cn: '土卫三 · 忒堤斯', r: 0.269, d: 3.60, c: 0xd5d8d8, radiusKm: 531.1, periodD: 1.888, distKm: 294619,
      tex: { base: '#cfd2d2', light: '#f6f8f8', dark: '#6f7678', craters: 70, grain: 12, bigCrater: true },
      desc: '几乎全部由水冰构成的高反照率卫星，表面有巨大的奥德修斯撞击坑和长达 2000 公里的伊萨卡峡谷。' },
    { name: 'Dione', cn: '土卫四 · 狄俄涅', r: 0.310, d: 3.95, c: 0xc8c4bd, radiusKm: 561.4, periodD: 2.737, distKm: 377396,
      tex: { base: '#c8c4bd', light: '#eeebe5', dark: '#7e7a74', crackColor: '#efe9df', cracks: 40, craters: 25, grain: 10 },
      desc: '冰质地壳上分布着明亮的冰崖条纹，卡西尼号发现它有稀薄的氧分子外逸层。' },
    { name: 'Rhea', cn: '土卫五 · 瑞亚', r: 0.288, d: 4.40, c: 0xc8c4bb, radiusKm: 763.8, periodD: 4.518, distKm: 527108,
      tex: { base: '#c2beb7', light: '#eae7e1', dark: '#7b7770', craters: 45, grain: 10 },
      desc: '土星第二大卫星，主要由水冰构成，表面布满明亮的撞击坑，曾被怀疑拥有自己的环系统。' },
    { name: 'Titan', cn: '土卫六 · 泰坦', r: 0.379, d: 5.20, c: 0xd6a860, radiusKm: 2574.7, periodD: 15.945, distKm: 1221870,
      tex: { base: '#c79a52', light: '#e8c07c', dark: '#8a5f22', craters: 0, grain: 8 },
      desc: '拥有浓厚氮气大气与液态甲烷湖泊，是除地球外唯一有稳定液体循环的天体，惠更斯号曾在此着陆。' }
  ]
};

/* 程序化生成卫星贴图（真实影像特征：硫化物色斑 / 冰裂 / 撞击坑 / 明暗地形） */
function makeMoonTexture(seedKey, cfg) {
  const W = IS_MOBILE ? 512 : 1024, H = W / 2;
  const cv = document.createElement('canvas');
  cv.width = W; cv.height = H;
  const g = cv.getContext('2d');
  let seed = 0;
  for (let i = 0; i < seedKey.length; i++) seed = (seed * 131 + seedKey.charCodeAt(i)) >>> 0;
  const rnd = () => { seed = (seed * 1664525 + 1013904223) >>> 0; return seed / 4294967296; };
  const S = W / 512;

  g.fillStyle = cfg.base || '#9a9a9a';
  g.fillRect(0, 0, W, H);
  const light = cfg.light || '#d8d8d8', dark = cfg.dark || '#5a5a5a';

  // 大尺度地貌色块（明暗分区，形成明显的区域差异）
  for (let i = 0; i < 46; i++) {
    const r = (28 + rnd() * 110) * S;
    g.globalAlpha = 0.18 + rnd() * 0.34;
    g.fillStyle = rnd() < 0.5 ? light : dark;
    g.beginPath();
    g.ellipse(rnd() * W, rnd() * H, r, r * (0.45 + rnd() * 0.7), rnd() * Math.PI, 0, Math.PI * 2);
    g.fill();
  }
  // 中尺度斑块
  for (let i = 0; i < 620; i++) {
    g.globalAlpha = 0.10 + rnd() * 0.30;
    g.fillStyle = rnd() < 0.5 ? light : dark;
    g.beginPath(); g.arc(rnd() * W, rnd() * H, (2 + rnd() * 13) * S, 0, Math.PI * 2); g.fill();
  }
  g.globalAlpha = 1;

  // 撞击坑
  for (let i = 0; i < (cfg.craters || 0); i++) {
    const x = rnd() * W, y = rnd() * H, r = (3 + rnd() * 17) * S;
    g.globalAlpha = 0.6;
    g.strokeStyle = dark; g.lineWidth = Math.max(1, r * 0.3);
    g.beginPath(); g.arc(x, y, r, 0, Math.PI * 2); g.stroke();
    g.globalAlpha = 0.3; g.fillStyle = light;
    g.beginPath(); g.arc(x - r * 0.18, y - r * 0.18, r * 0.72, 0, Math.PI * 2); g.fill();
  }
  // 冰裂 / 条纹
  for (let i = 0; i < (cfg.cracks || 0); i++) {
    g.globalAlpha = 0.45 + rnd() * 0.4;
    g.strokeStyle = cfg.crackColor || dark;
    g.lineWidth = (1 + rnd() * 2.4) * S;
    let x = rnd() * W, y = rnd() * H;
    g.beginPath(); g.moveTo(x, y);
    for (let k = 0; k < 4; k++) {
      x += (rnd() - 0.5) * 260 * S; y += (rnd() - 0.5) * 110 * S;
      g.lineTo(x, y);
    }
    g.stroke();
  }
  g.globalAlpha = 1;

  // 标志性巨型撞击坑（土卫一的赫歇尔坑、土卫三的奥德修斯坑）
  if (cfg.bigCrater) {
    const cx = W * 0.42, cy = H * 0.46, R0 = W * 0.085;
    const grd = g.createRadialGradient(cx, cy, R0 * 0.15, cx, cy, R0);
    grd.addColorStop(0, 'rgba(58,55,51,0.62)');
    grd.addColorStop(0.72, 'rgba(118,113,106,0.42)');
    grd.addColorStop(1, 'rgba(240,238,233,0.6)');
    g.globalAlpha = 1; g.fillStyle = grd;
    g.beginPath(); g.arc(cx, cy, R0, 0, Math.PI * 2); g.fill();
    g.strokeStyle = 'rgba(52,49,45,0.65)'; g.lineWidth = 3 * S;
    g.beginPath(); g.arc(cx, cy, R0, 0, Math.PI * 2); g.stroke();
  }

  // 细颗粒 + 对比度拉伸，近看才有真实岩面质感
  const img = g.getImageData(0, 0, W, H), dd = img.data, gr = cfg.grain || 12;
  for (let i = 0; i < dd.length; i += 4) {
    const n = (rnd() - 0.5) * gr * 1.6;
    for (let c = 0; c < 3; c++) {
      let v = (dd[i + c] + n - 128) * 1.32 + 128;
      dd[i + c] = v < 0 ? 0 : v > 255 ? 255 : v;
    }
  }
  g.putImageData(img, 0, 0);

  const tex = new THREE.CanvasTexture(cv);
  tex.colorSpace = THREE.SRGBColorSpace;
  tex.wrapS = THREE.RepeatWrapping;
  tex.anisotropy = 8;
  return tex;
}

const MOON_INFO = {
  cn: '月球', en: 'MOON', color: '#c9c9c9', type: '卫星',
  radiusKm: 1737.4, periodD: 27.32, distKm: 384400,
  desc: '地球唯一的天然卫星，被潮汐锁定因而永远以同一面朝向地球。表面布满环形山与月海，是人类唯一亲身登陆过的地外天体。'
};

function buildPlanet(p, maps) {
  const group = new THREE.Group();
  const tiltGroup = new THREE.Group();
  tiltGroup.rotation.z = THREE.MathUtils.degToRad(p.tilt);
  group.add(tiltGroup);

  const R = sizeFromEarthRadii(p.er);
  const tex = maps[p.tex] || null;
  const mat = new THREE.MeshStandardMaterial({
    map: tex || null,
    color: tex ? 0xffffff : new THREE.Color(p.color),
    roughness: p.gas ? 1.0 : 0.88,
    metalness: 0.0
  });
  const mesh = new THREE.Mesh(new THREE.SphereGeometry(R, p.gas ? 72 : 56, p.gas ? 48 : 36), mat);
  tiltGroup.add(mesh);

  let ring = null;
  if (p.ring) {
    const rt = maps.saturn_ring || null;
    const inner = R * 1.35, outer = R * 2.35;
    const g = new THREE.RingGeometry(inner, outer, 180, 4);
    const pos = g.attributes.position, uv = g.attributes.uv;
    const v = new THREE.Vector3();
    for (let i = 0; i < pos.count; i++) {
      v.fromBufferAttribute(pos, i);
      uv.setXY(i, (v.length() - inner) / (outer - inner), 0.5);
    }
    const rm = new THREE.MeshStandardMaterial({
      map: rt, color: rt ? 0xffffff : 0xd9c9a0, transparent: true, opacity: 0.96,
      side: THREE.DoubleSide, roughness: 1, metalness: 0, depthWrite: false
    });
    ring = new THREE.Mesh(g, rm);
    ring.rotation.x = Math.PI / 2;
    tiltGroup.add(ring);
  }

  const moons = [];
  const set = MOON_SETS[p.key];
  if (set) {
    set.forEach((m, idx) => {
      const mm = new THREE.Mesh(
        new THREE.SphereGeometry(R * m.r, 32, 20),
        new THREE.MeshStandardMaterial({
          map: m.tex ? makeMoonTexture(p.key + m.name, m.tex) : null,
          color: m.tex ? 0xffffff : m.c,
          roughness: 1, metalness: 0,
          emissive: m.c, emissiveIntensity: 0.04
        })
      );
      mm.userData.sp = m.sp;
      group.add(mm);
      moons.push({ key: p.key + '-' + m.name.toLowerCase(), mesh: mm, d: R * m.d, sp: m.sp, phase: idx * 1.7, meta: m, parent: p.key });
    });
  }

  return { group, tiltGroup, mesh, ring, moons, radius: R };
}

/* ------------------------------------------------------------------ 轨道线 */
function buildOrbit(p, jd) {
  const T = (jd - 2451545.0) / CENT;
  const k = elementsAt(p.el, T);
  const N = 320;
  const pts = [];
  for (let i = 0; i <= N; i++) pts.push(toScene(orbitalPoint(k, (i / N) * Math.PI * 2)));
  const g = new THREE.BufferGeometry().setFromPoints(pts);
  const m = new THREE.LineBasicMaterial({ color: new THREE.Color(p.color), transparent: true, opacity: 0.17, depthWrite: false });
  const line = new THREE.Line(g, m);
  line.frustumCulled = false;
  return line;
}

/* ------------------------------------------------------------------ 小行星带 */
function buildAsteroids() {
  const geo = new THREE.DodecahedronGeometry(1, 0);
  const mat = new THREE.MeshStandardMaterial({ color: 0x9a8f80, roughness: 1, metalness: 0 });
  const mesh = new THREE.InstancedMesh(geo, mat, N_ASTEROIDS);
  const m4 = new THREE.Matrix4(), q = new THREE.Quaternion(), e = new THREE.Euler(), s = new THREE.Vector3();
  for (let i = 0; i < N_ASTEROIDS; i++) {
    const au = 2.06 + Math.random() * 1.26;
    const th = Math.random() * Math.PI * 2;
    const inc = (Math.random() - 0.5) * 0.16;
    const p = toScene(new THREE.Vector3(Math.cos(th) * au, Math.sin(th) * au, inc * au * 0.6));
    e.set(Math.random() * 6.28, Math.random() * 6.28, Math.random() * 6.28);
    q.setFromEuler(e);
    const sc = 0.035 + Math.pow(Math.random(), 2.4) * 0.11;
    s.set(sc, sc * (0.6 + Math.random() * 0.7), sc);
    m4.compose(p, q, s);
    mesh.setMatrixAt(i, m4);
  }
  mesh.instanceMatrix.needsUpdate = true;
  mesh.frustumCulled = false;
  return mesh;
}

/* ------------------------------------------------------------------ 贴图加载 */
function loadTex(loader, url, srgb) {
  return new Promise(res => {
    loader.load(url, t => {
      if (srgb !== false) t.colorSpace = THREE.SRGBColorSpace;
      t.anisotropy = Math.min(8, renderer.capabilities.getMaxAnisotropy());
      t.wrapS = THREE.RepeatWrapping;
      res(t);
    }, undefined, () => res(null));
  });
}

const TEX_LIST = [
  ['sun', 'sun', true], ['mercury', 'mercury', true], ['venus_surface', 'venus_surface', true],
  ['earth_daymap', 'earth_day', true], ['earth_nightmap', 'earth_night', true], ['earth_clouds', 'earth_clouds', true],
  ['earth_specular', 'earth_specular', false], ['moon', 'moon', true], ['mars', 'mars', true],
  ['jupiter', 'jupiter', true], ['saturn', 'saturn', true], ['saturn_ring', 'saturn_ring', true],
  ['uranus', 'uranus', true], ['neptune', 'neptune', true]
];

function loadAll(onProgress) {
  const loader = new THREE.TextureLoader();
  const maps = {};
  let done = 0;
  const tasks = TEX_LIST.map(([file, key, srgb]) => {
    const isPng = key === 'saturn_ring';
    const base = TEX2 + file + (isPng ? '.png' : '.jpg');
    let url = base;
    if (HD && key === 'earth_day') url = TEX_HD + 'earth_daymap.jpg';
    if (HD && key === 'earth_night') url = TEX_HD + 'earth_nightmap.jpg';
    if (HD && key === 'moon') url = TEX_HD + 'moon.jpg';
    return loadTex(loader, url, srgb).then(t => {
      if (t && key === 'moon' && url !== base) maps.moonHD = true;
      return t ? t : url !== base ? loadTex(loader, base, srgb) : null;
    })
      .then(t => { maps[key] = t; done++; if (onProgress) onProgress(done / TEX_LIST.length); });
  });
  return Promise.all(tasks).then(() => maps);
}

/* ------------------------------------------------------------------ 状态 */
const state = {
  jd: jdFromDate(new Date()),
  playing: true,
  speed: 1,             // 默认实时：进入板块即为当前真实时刻
  focus: null,
  bodies: {},
  tween: null
};
const clock = new THREE.Clock();
let sunObj = null, composer = null, bloomPass = null;

/* ------------------------------------------------------------------ 标签 / 天体信息 */
/** key -> { cn, en, color, type, radiusKm, desc, ... } */
const BODY_INFO = {};
function registerInfo(key, info) { BODY_INFO[key] = info; }

function makeLabel(key) {
  const info = BODY_INFO[key];
  const b = state.bodies[key];
  if (!info || !b) return null;
  const el = document.createElement('div');
  el.className = 'lbl' + (info.type === '卫星' ? ' lbl--moon' : '');
  el.innerHTML = `<b style="color:${info.color}">${info.cn}</b><i>${info.en}</i>`;
  // 空间站等高速移动的标签，click 常因按下与抬起之间元素移开而丢失，改用 pointerdown 立即触发
  let firedAt = 0;
  el.addEventListener('pointerdown', ev => {
    ev.stopPropagation();
    ev.preventDefault();
    firedAt = Date.now();
    focusOn(key);
  });
  el.addEventListener('click', ev => {
    ev.stopPropagation();
    if (Date.now() - firedAt > 600) focusOn(key);
  });
  document.getElementById('labels').appendChild(el);
  b.labelEl = el;
  return el;
}

function buildChips() {
  const wrap = document.getElementById('chips');
  PLANETS.forEach(p => {
    const b = document.createElement('div');
    b.className = 'chip';
    b.dataset.key = p.key;
    b.innerHTML = `<s style="background:${p.color};color:${p.color}"></s>${p.cn}`;
    b.addEventListener('click', () => focusOn(p.key));
    wrap.appendChild(b);
  });
  // 月球单列一个入口，方便直接看地月系统与月面细节
  if (state.bodies.moon) {
    const mb = document.createElement('div');
    mb.className = 'chip';
    mb.dataset.key = 'moon';
    mb.innerHTML = '<s style="background:#cfc9bd;color:#cfc9bd"></s>月球';
    mb.addEventListener('click', () => focusOn('moon'));
    wrap.appendChild(mb);
  }
}

function updateChips() {
  const key = state.focus;
  const b = state.bodies[key];
  const chipKey = b && b.parent ? b.parent : key;
  document.querySelectorAll('.chip').forEach(c => c.classList.toggle('on', c.dataset.key === chipKey || c.dataset.key === key));
}

/* ------------------------------------------------------------------ 相机聚焦 */
/** 旋转 / 缩放灵敏度随距离自适应：贴得越近越细腻，避免近景甩飞 */
function updateSensitivity() {
  const b = state.bodies[state.focus] || state.bodies.earth;
  if (!b || !b.worldPos || !b.radius) return;
  const d = camera.position.distanceTo(b.worldPos) / b.radius;
  const k = THREE.MathUtils.clamp((d - 1.05) / 4.2, 0, 1);
  const s = k * k * (3 - 2 * k);           // smoothstep
  controls.rotateSpeed = 0.16 + 0.40 * s;
  controls.zoomSpeed = 0.52 + 0.38 * s;
}

function tweenCamera(toPos, toTarget, dur) {
  FLIGHT = null;
  state.tween = {
    t0: performance.now(), dur: dur || 1100,
    p0: camera.position.clone(), p1: toPos.clone(),
    t1: controls.target.clone(), t2: toTarget.clone()
  };
}

function focusOn(key) {
  const b = state.bodies[key];
  if (!b || !b.worldPos) return;
  FLIGHT = null;
  state.focus = key;
  const target = b.worldPos.clone();
  if (!isFinite(target.x) || !isFinite(target.y) || !isFinite(target.z)) {
    notify('该天体当前坐标不可用', 2400);
    return;
  }
  let dist;
  // 地球取景包含整个地月系统：目标点偏向月球一侧，机位按地月间距放大
  const moonB = state.bodies.moon;
  const look = target.clone();
  let earthMoonSep = 0;
  if (key === 'earth' && moonB && moonB.worldPos) {
    earthMoonSep = target.distanceTo(moonB.worldPos);
    if (earthMoonSep > 0) look.lerp(moonB.worldPos, 0.42);
  }
  // 空间站最长边（含太阳翼）约为半径的 2～2.4 倍，机位给到 3 倍半径才能完整入画
  dist = key === 'moon' ? Math.max(b.radius * 4.2, 0.3)
    : b.station ? Math.max(b.radius * 3.2, 0.11)
    : b.parent ? Math.max(b.radius * 4.0, 0.012)
    : key === 'sun' ? SUN_R * 4.4
    : Math.max(b.radius * (key === 'earth' ? 11.5 : 6.5), key === 'earth' ? earthMoonSep * 1.7 : 3.2);
  const dir = new THREE.Vector3(0.52, 0.34, 0.82).normalize();
  // 选中天体时把机位向太阳侧偏 45%，避免飞到背光面看到一个全黑球
  if (key !== 'sun') dir.lerp(target.clone().negate().normalize(), 0.45).normalize();
  dir.multiplyScalar(dist);
  // 最近距离必须大于相机近裁剪面（0.05）+ 模型半径，否则拉到底会把模型裁掉、看起来"消失"
  controls.minDistance = b.station ? Math.max(b.radius * 3.2, 0.09)
    : b.parent ? Math.max(b.radius * 1.5, 0.004)
    : key === 'earth' ? b.radius * 1.045 : 0.6;
  if (b.station) {
    // 空间站在高速绕地，直接吸附到位
    state.tween = null;
    const up = target.clone().normalize();
    const st = STATION.list.find(x => x.key === key);
    // 天宫的 T 字构型与两片大翼几乎共面，若沿该平面法线正对着看就会像一张纸片；
    // 这里取「斜法线 + 上方 + 侧向」的机位，保证能看到舱体厚度与立体结构
    // 天宫与 ISS 的主结构（核心舱+实验舱 / 桁架+太阳翼）都铺在模型的 XZ 平面内，
    // 因此构图法线是模型的局部 +Y 轴；相机要站在「上方」俯视，才能看到完整的 T 字与桁架，
    // 若沿局部 X 或 Z 看，整个站会退化成一条竖线
    const nz = st ? new THREE.Vector3(0, 1, 0).applyQuaternion(st.group.quaternion).normalize()
                  : new THREE.Vector3(0, 1, 0);
    if (nz.dot(up) < 0) nz.negate();
    const side = new THREE.Vector3().crossVectors(up, nz);
    if (side.lengthSq() < 1e-6) side.set(0, 0.2, 1);
    side.normalize();
    const toSun = target.clone().normalize().multiplyScalar(-1);
    // 相机站在构型平面的法线方向（取朝太阳的那一面），保证永远看到完整的 T 字正面，
    // 不会因为和舱体侧面共面而被压成一条线；再略偏向阳侧保证受光
    const nzv = nz.clone();
    if (nzv.dot(toSun) < 0) nzv.negate();
    const view = nzv.multiplyScalar(0.88)
      .addScaledVector(toSun, 0.28)
      .addScaledVector(up, 0.22)
      .addScaledVector(side, 0.14).normalize();
    if (view.dot(toSun) < 0) view.negate();
    view.multiplyScalar(dist);
    controls.target.copy(target);
    camera.position.copy(target).add(view);
    controls.update();
    updateChips();
    showInfo(key);
    return;
  }
  tweenCamera(look.clone().add(dir), look, IS_MOBILE ? 900 : 1200);
  updateChips();
  showInfo(key);
}

/* ------------------------------------------------------------------ 定位 */
let locBusy = false, toastTimer = 0;
function notify(text, ms) {
  const el = document.getElementById('toast');
  if (!el) return;
  clearTimeout(toastTimer);
  el.textContent = text;
  el.classList.add('on');
  toastTimer = setTimeout(() => el.classList.remove('on'), ms || 3600);
}

/* ------------------------------------------------------------------ 定位点 / 飞入动画 */
const LOC = { lat: null, lon: null, label: '', group: null, ring: null, dot: null };
let FLIGHT = null;

/** 经纬度 → 世界方向单位向量（含地球自转与地轴倾角） */
function dirFromLatLon(lat, lon, E) {
  const lam = lon * D2R, phi = lat * D2R;
  const lx = Math.cos(lam) * Math.cos(phi), ly = Math.sin(phi), lz = -Math.sin(lam) * Math.cos(phi);
  const th = E.surf.rotation.y;
  const v = new THREE.Vector3(
    lx * Math.cos(th) + lz * Math.sin(th), ly,
    -lx * Math.sin(th) + lz * Math.cos(th)
  );
  // 必须叠加地轴倾角（tiltGroup 的世界旋转），否则定位点会偏出二十多度
  E.surf.parent.updateMatrixWorld();
  const rot = new THREE.Matrix4().extractRotation(E.surf.parent.matrixWorld);
  return v.applyMatrix4(rot).normalize();
}

/** 在地球表面生成定位点标记（3D 与平面视图共用坐标） */
function setLocMarker(lat, lon) {
  const E = AMAP.earth || state.bodies.earth;
  if (!E) return;
  if (!LOC.group) {
    const g = new THREE.Group();
    const ringGeo = new THREE.RingGeometry(E.radius * 0.011, E.radius * 0.017, 40);
    const ringMat = new THREE.MeshBasicMaterial({
      color: 0x5cc0ff, transparent: true, opacity: 0.9, side: THREE.DoubleSide,
      depthWrite: false, toneMapped: false
    });
    const ring = new THREE.Mesh(ringGeo, ringMat);
    const dotGeo = new THREE.CircleGeometry(E.radius * 0.0055, 24);
    const dotMat = new THREE.MeshBasicMaterial({
      color: 0xbfe6ff, transparent: true, opacity: 0.95, side: THREE.DoubleSide,
      depthWrite: false, toneMapped: false
    });
    const dot = new THREE.Mesh(dotGeo, dotMat);
    ring.renderOrder = 6; dot.renderOrder = 7;
    g.add(ring, dot);
    E.surf.parent.add(g);
    LOC.group = g; LOC.ring = ring; LOC.dot = dot;
  }
  const phi = lat * D2R, lam = lon * D2R;
  const n = new THREE.Vector3(
    Math.cos(lam) * Math.cos(phi), Math.sin(phi), -Math.sin(lam) * Math.cos(phi)
  ).normalize();
  const pos = n.clone().multiplyScalar(E.radius * 1.004);
  LOC.group.position.copy(pos);
  const q = new THREE.Quaternion().setFromUnitVectors(new THREE.Vector3(0, 0, 1), n);
  LOC.ring.quaternion.copy(q);
  LOC.dot.quaternion.copy(q);
}

/** 解析「纬度,经度」输入，支持中英文逗号、空格、分号 */
function parseCoords(s) {
  if (!s) return null;
  const m = String(s).replace(/[，、;/]/g, ',').trim()
    .match(/^(-?\d+(?:\.\d+)?)\s*[,\s]\s*(-?\d+(?:\.\d+)?)$/);
  if (!m) return null;
  const lat = parseFloat(m[1]), lon = parseFloat(m[2]);
  if (!isFinite(lat) || !isFinite(lon)) return null;
  if (Math.abs(lat) > 90 || Math.abs(lon) > 180) return null;
  return { lat, lon };
}

function updateLocMarker(now) {
  if (!LOC.group) return;
  const E = AMAP.earth;
  if (E && E.surf) LOC.group.rotation.y = E.surf.rotation.y;   // 跟随自转
  if (!LOC.group.visible) return;
  const t = (now % 1700) / 1700;
  const s = 1 + t * 1.75;
  LOC.ring.scale.setScalar(s);
  LOC.ring.material.opacity = 0.85 * (1 - t);
  LOC.dot.scale.setScalar(1 + 0.12 * Math.sin(now / 260));
}

/** 飞向经纬度：沿球面弧线下降，穿大气层 / 云层，最后停在近地轨道高度并切入高清视图 */
function flyToLatLon(lat, lon, label) {
  const E = AMAP.earth || state.bodies.earth;
  if (!E) return;
  LOC.lat = lat; LOC.lon = lon; LOC.label = label;
  setLocMarker(lat, lon);
  state.focus = 'earth';
  state.locatedAt = Date.now();
  controls.minDistance = E.radius * AMAP.RMIN;
  updateChips();
  showInfo('earth');
  notify(label, 4200);

  const center = E.group.position;
  const from = camera.position.clone().sub(center);
  const r0 = Math.max(from.length(), E.radius * 1.02);
  state.tween = null;
  FLIGHT = {
    E, lat, lon,
    t0: performance.now(),
    dur: IS_MOBILE ? 2400 : 2900,
    fromDir: from.normalize(),
    r0,
    r1: E.radius * AMAP.RMIN,
    target0: controls.target.clone()
  };
}

function updateFlight() {
  if (!FLIGHT) return;
  const F = FLIGHT;
  const E = F.E;
  let k = (performance.now() - F.t0) / F.dur;
  if (k > 1) k = 1;
  // 先加速后减速；半径取对数插值，远段掠过大尺度、近段放缓，像真的在下降
  const e = k < 0.5 ? 4 * k * k * k : 1 - Math.pow(-2 * k + 2, 3) / 2;
  const toDir = dirFromLatLon(F.lat, F.lon, E);
  const dir = F.fromDir.clone().lerp(toDir, e).normalize();
  const center = E.group.position;
  const r = F.r0 * Math.pow(F.r1 / F.r0, e);
  camera.position.copy(center).add(dir.clone().multiplyScalar(r));
  const tgt = center.clone().add(toDir.clone().multiplyScalar(E.radius));
  controls.target.lerpVectors(F.target0, tgt, e);
  if (k >= 1) FLIGHT = null;
}

/** IP 粗略定位（服务端 /geo 代查，避开跨域与跨境问题；结果本地缓存 30 分钟） */
function ipLocate(force) {
  const CK = 'geo_cache_v1';
  if (!force) {
    try {
      const c = JSON.parse(localStorage.getItem(CK) || 'null');
      if (c && c.v && Date.now() - c.t < 1800000) return Promise.resolve(c.v);
    } catch (e) { /* ignore */ }
  }
  const ctl = typeof AbortController !== 'undefined' ? new AbortController() : null;
  const to = setTimeout(() => { if (ctl) ctl.abort(); }, 6500);
  return fetch('/geo', { cache: 'no-store', signal: ctl ? ctl.signal : undefined })
    .then(r => r.json())
    .then(j => {
      clearTimeout(to);
      const v = (j && j.status === 'success' && isFinite(j.lat) && isFinite(j.lon))
        ? { lat: +j.lat, lon: +j.lon, label: [j.city, j.regionName].filter(Boolean).join(' ') || 'IP 定位' }
        : null;
      if (v) { try { localStorage.setItem(CK, JSON.stringify({ t: Date.now(), v })); } catch (e) { /* ignore */ } }
      return v;
    })
    .catch(() => { clearTimeout(to); return null; });
}

function locateMe(auto) {
  if (locBusy) return;
  locBusy = true;
  notify(auto ? '正在定位…' : '正在获取位置…', 1500);
  const fail = () => { locBusy = false; notify('定位不可用：需要 HTTPS 访问或允许定位权限', 4600); };
  const ok = (lat, lon, label, src) => {
    locBusy = false;
    flyToLatLon(lat, lon, `已定位：${label} · ${lat.toFixed(2)}°, ${lon.toFixed(2)}°（${src}）`);
  };
  const byIp = () => ipLocate(false).then(r => (r ? ok(r.lat, r.lon, r.label, 'IP 粗定位') : fail()));
  if (!navigator.geolocation) return byIp();
  let settled = false;
  navigator.geolocation.getCurrentPosition(
    p => { if (settled) return; settled = true; ok(p.coords.latitude, p.coords.longitude, '当前位置', '精确定位'); },
    () => { if (settled) return; settled = true; byIp(); },
    { enableHighAccuracy: false, timeout: 6000, maximumAge: 900000 }
  );
}

function fmtNum(n) { return Math.round(n).toLocaleString(); }

function showInfo(key) {
  const info = BODY_INFO[key];
  const b = state.bodies[key];
  if (!info) return;
  document.getElementById('info').classList.remove('hide');
  document.getElementById('iName').innerHTML =
    `<s style="width:9px;height:9px;border-radius:50%;background:${info.color};box-shadow:0 0 10px ${info.color};display:inline-block"></s>${info.cn} <em>${info.en}</em>`;
  let sub = info.sub || '';
  const rows = [];
  const earth = state.bodies.earth;

  if (info.type === '行星' && b && b.au) {
    const au = b.au.length();
    const distE = key !== 'earth' && earth ? b.au.distanceTo(earth.au) : 0;
    sub = `距太阳 ${au.toFixed(3)} AU` + (distE ? ` · 距地 ${distE.toFixed(3)} AU` : '');
    const lm = distE * 8.3167;
    const lt = distE === 0 ? '—' : (lm < 1 ? `${(lm * 60).toFixed(0)} 秒` : `${Math.floor(lm)} 分 ${Math.round((lm % 1) * 60)} 秒`);
    const p = info.raw;
    rows.push(['半径', `${fmtNum(info.radiusKm)} km（${p.er.toFixed(2)} 地球）`]);
    rows.push(['日距', `${au.toFixed(3)} AU`]);
    rows.push(['地距', distE ? `${distE.toFixed(3)} AU` : '—']);
    rows.push(['光行时', lt]);
    rows.push(['公转周期', p.periodY < 1 ? `${(p.periodY * 365.25).toFixed(1)} 天` : `${p.periodY.toFixed(2)} 年`]);
    rows.push(['自转周期', `${Math.abs(p.rotH) > 48 ? (Math.abs(p.rotH) / 24).toFixed(1) + ' 天' : Math.abs(p.rotH).toFixed(2) + ' 时'}${p.rotH < 0 ? '（逆行）' : ''}`]);
    rows.push(['已知卫星', `${p.moons} 颗`]);
  } else if (info.type === '卫星') {
    if (info.artificial) {
      rows.push(['尺寸', info.sizeText || '—']);
      rows.push(['轨道高度', info.altKm ? `约 ${fmtNum(info.altKm)} km` : '—']);
      rows.push(['轨道倾角', info.inclDeg ? `${info.inclDeg}°` : '—']);
      rows.push(['绕地周期', info.periodD ? `${(info.periodD * 1440).toFixed(1)} 分钟` : '—']);
      rows.push(['类型', '人造航天器']);
    } else {
      rows.push(['半径', `${fmtNum(info.radiusKm)} km`]);
      rows.push(['母星', info.parentCn || '—']);
      rows.push(['轨道半径', info.distKm ? `${fmtNum(info.distKm)} km` : '约 ' + (info.distApprox || '—')]);
      rows.push(['公转周期', `${info.periodD.toFixed(2)} 天`]);
      rows.push(['类型', '天然卫星']);
    }
  } else if (info.type === '恒星') {
    rows.push(['半径', `${fmtNum(info.radiusKm)} km（109 地球）`]);
    rows.push(['质量占比', '太阳系总质量的 99.86%']);
    rows.push(['表面温度', '约 5,500 ℃']);
    rows.push(['自转周期', '25.4 天（赤道）']);
  } else if (info.type === '彗星') {
    const c = COMET;
    rows.push(['彗核直径', '约 11 km']);
    rows.push(['公转周期', `${c.P.toFixed(2)} 年`]);
    rows.push(['近日点', `${c.q} AU`]);
    rows.push(['远日点', `${c.Q} AU`]);
    rows.push(['上次回归', '1986 年 2 月']);
    rows.push(['下次回归', '2061 年 7 月']);
  }
  document.getElementById('iSub').textContent = sub;
  document.getElementById('iList').innerHTML = rows.map(([k, v]) => `<dt>${k}</dt><dd>${v}</dd>`).join('');
  document.getElementById('iDesc').textContent = info.desc || '';
  const lb = document.getElementById('iLocate');
  if (lb) lb.classList.toggle('on', key === 'earth');
  const lr = document.getElementById('iLocRow');
  if (lr) lr.classList.toggle('on', key === 'earth');
}

/* ------------------------------------------------------------------ 时间显示 */
function fmtTime(ms) {
  const d = new Date(ms);
  const p = n => String(n).padStart(2, '0');
  return `${d.getUTCFullYear()}-${p(d.getUTCMonth() + 1)}-${p(d.getUTCDate())} ${p(d.getUTCHours())}:${p(d.getUTCMinutes())}:${p(d.getUTCSeconds())} UTC`;
}

/* 哈雷彗星（1P/Halley）：真实轨道根数与回归周期 */
const COMET = {
  key: 'halley', cn: '哈雷彗星', en: '1P/HALLEY', color: '#9fe6ff', type: '彗星',
  P: 75.32, Tp: 2446470.5,                 // 周期（年）、1986-02-09 过近日点的儒略日
  el: { a: 17.834, e: 0.96714, I: 162.26, w: 111.33, O: 58.42 },
  radiusKm: 5.5, q: 0.586, Q: 35.08,
  desc: '最著名的短周期彗星，约每 75.3 年回归一次。上次过近日点是 1986 年，下一次预计在 2061 年 7 月。彗核直径约 11 km，是太阳系中最暗的天体之一。'
};

function cometPosition(jd) {
  const n = Math.PI * 2 / (COMET.P * 365.25);
  let M = ((jd - COMET.Tp) * n) % (Math.PI * 2);
  if (M > Math.PI) M -= Math.PI * 2;
  if (M < -Math.PI) M += Math.PI * 2;
  const e = COMET.el.e;
  let E = M;
  for (let i = 0; i < 12; i++) E -= (E - e * Math.sin(E) - M) / (1 - e * Math.cos(E));
  return orbitalPoint({
    a: COMET.el.a, e,
    I: COMET.el.I * D2R, w: COMET.el.w * D2R, O: COMET.el.O * D2R
  }, E);
}

function tailTexture() {
  const cv = document.createElement('canvas');
  cv.width = 64; cv.height = 256;
  const x = cv.getContext('2d');
  const g = x.createLinearGradient(0, 0, 0, 256);
  g.addColorStop(0, 'rgba(200,235,255,0.9)');
  g.addColorStop(0.25, 'rgba(150,205,255,0.42)');
  g.addColorStop(1, 'rgba(90,140,255,0)');
  x.fillStyle = g;
  x.fillRect(0, 0, 64, 256);
  const side = x.createLinearGradient(0, 0, 64, 0);
  side.addColorStop(0, 'rgba(0,0,0,0)');
  side.addColorStop(0.5, 'rgba(0,0,0,1)');
  side.addColorStop(1, 'rgba(0,0,0,0)');
  x.globalCompositeOperation = 'destination-in';
  x.fillStyle = side;
  x.fillRect(0, 0, 64, 256);
  const t = new THREE.CanvasTexture(cv);
  t.colorSpace = THREE.SRGBColorSpace;
  return t;
}

function buildComet() {
  const group = new THREE.Group();
  const core = new THREE.Mesh(
    new THREE.SphereGeometry(0.16, 16, 12),
    new THREE.MeshBasicMaterial({ color: 0xdff4ff })
  );
  group.add(core);
  const gt = glowTexture();
  const coma = new THREE.Sprite(new THREE.SpriteMaterial({
    map: gt, color: 0x9fe6ff, transparent: true, blending: THREE.AdditiveBlending, depthWrite: false, opacity: 0.9
  }));
  coma.scale.setScalar(2.4);
  group.add(coma);
  const tail = new THREE.Sprite(new THREE.SpriteMaterial({
    map: tailTexture(), color: 0x9fd8ff, transparent: true, blending: THREE.AdditiveBlending, depthWrite: false, opacity: 0.8
  }));
  tail.center.set(0.5, 0.0);
  tail.scale.set(3.4, 14, 1);
  group.add(tail);
  return { group, core, coma, tail, radius: 0.16 };
}

function buildCometOrbit() {
  const N = 480;
  const k = {
    a: COMET.el.a, e: COMET.el.e,
    I: COMET.el.I * D2R, w: COMET.el.w * D2R, O: COMET.el.O * D2R
  };
  const pts = [];
  for (let i = 0; i <= N; i++) pts.push(toScene(orbitalPoint(k, i / N * Math.PI * 2)));
  const g = new THREE.BufferGeometry().setFromPoints(pts);
  const m = new THREE.LineBasicMaterial({ color: new THREE.Color(COMET.color), transparent: true, opacity: 0.12, depthWrite: false });
  const line = new THREE.Line(g, m);
  line.frustumCulled = false;
  return line;
}

/* ------------------------------------------------------------------ 地球近景：高德卫星瓦片层 */
/* 逐块球冠 mesh + 双缓冲交叉淡入：不再拼 1792² 大画布，避免每次拖动上传十几 MB 纹理导致卡顿 */
const AMAP = {
  group: null, noteGroup: null, tiles: new Map(), notes: new Map(), stale: [], cache: new Map(),
  key: '', timer: 0, earth: null, T: 6,
  NEAR: 2.4, FULL: 1.9, fade: 0, loaded: 0,
  Z3D: 6, DZ6: 1.072, RMIN: 1.045   // 3D 球面只到 z6；缩到 DZ6 半径即切平面高清视图（与 z6 视野一致）
};

function buildAmapLayer(earth) {
  if (!earth) return;
  const g = new THREE.Group();
  g.visible = false;
  earth.surf.parent.add(g);
  AMAP.group = g;
  const ng = new THREE.Group();
  ng.visible = false;
  earth.surf.parent.add(ng);
  AMAP.noteGroup = ng;
  AMAP.earth = earth;
  window.__amap = AMAP;
  if (!AMAP.hooked) {
    AMAP.hooked = true;
    // 拖动/缩放期间冻结瓦片请求，松手 200ms 后按新中心一次性补位
    controls.addEventListener('start', () => { AMAP.dragging = true; });
    controls.addEventListener('end', () => {
      AMAP.dragging = false;
      AMAP.releaseAt = performance.now();
    });
  }
}

/* 单块瓦片 → 球冠几何 + 独立纹理（到达即可上屏）；note=true 为地名/路网注记层 */
function makeTileMesh(E, z, x, y, img, note) {
  const n = Math.pow(2, z);
  const lon0 = x / n * 360 - 180, lon1 = (x + 1) / n * 360 - 180;
  const latOf = yf => Math.atan(Math.sinh(Math.PI * (1 - 2 * yf))) * 180 / Math.PI;
  const lat1 = latOf(y / n), lat0 = latOf((y + 1) / n);
  const SEG = 5;
  const R = E.radius * (note ? 1.0026 : 1.0018);
  const pos = [], uvs = [], idx = [];
  for (let j = 0; j <= SEG; j++) {
    const v = j / SEG;
    const lat = (lat1 + (lat0 - lat1) * v) * D2R;
    const cl = Math.cos(lat), sl = Math.sin(lat);
    for (let i = 0; i <= SEG; i++) {
      const u = i / SEG;
      const lon = (lon0 + (lon1 - lon0) * u) * D2R;
      pos.push(R * Math.cos(lon) * cl, R * sl, -R * Math.sin(lon) * cl);
      uvs.push(u, 1 - v);
    }
  }
  for (let j = 0; j < SEG; j++) {
    for (let i = 0; i < SEG; i++) {
      const a = j * (SEG + 1) + i, b = a + 1, c = a + SEG + 1, dd = c + 1;
      idx.push(a, c, b, b, c, dd);
    }
  }
  const geo = new THREE.BufferGeometry();
  geo.setAttribute('position', new THREE.Float32BufferAttribute(pos, 3));
  geo.setAttribute('uv', new THREE.Float32BufferAttribute(uvs, 2));
  geo.setIndex(idx);
  geo.computeVertexNormals();

  const tex = new THREE.Texture(img);
  tex.colorSpace = THREE.SRGBColorSpace;
  tex.generateMipmaps = true;
  tex.minFilter = THREE.LinearMipmapLinearFilter;
  tex.magFilter = THREE.LinearFilter;
  tex.anisotropy = Math.min(8, renderer.capabilities.getMaxAnisotropy());
  tex.needsUpdate = true;

  const mat = new THREE.MeshBasicMaterial({
    map: tex, transparent: true, opacity: 0, depthWrite: false, toneMapped: false
  });
  const mesh = new THREE.Mesh(geo, mat);
  mesh.renderOrder = note ? 3 : 2;
  mesh.userData.born = performance.now();
  return mesh;
}

function clearStaleTiles() {
  AMAP.stale.forEach(t => {
    AMAP.group.remove(t.mesh);
    t.mesh.geometry.dispose();
    if (t.mesh.material.map) t.mesh.material.map.dispose();
    t.mesh.material.dispose();
  });
  AMAP.stale = [];
}

function tileUrl(x, y, z, note) {
  if (AMAP.direct) {
    const host = 'webst0' + (1 + ((x + y) % 4));
    return 'https://' + host + '.is.autonavi.com/appmaptile?style=' + (note ? 8 : 6) +
      '&x=' + x + '&y=' + y + '&z=' + z;
  }
  return (note ? '/amap/note/' : '/amap/') + z + '/' + x + '/' + y;
}

function loadTile(x, y, z, note) {
  const k = (note ? 'n' : '') + z + '/' + x + '/' + y;
  if (AMAP.cache.has(k)) return AMAP.cache.get(k);
  const p = new Promise(res => {
    const img = new Image();
    img.crossOrigin = 'anonymous';
    let settled = false;
    const finish = v => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      if (!v) AMAP.cache.delete(k);
      res(v);
    };
    const timer = setTimeout(() => finish(null), 4500);   // 慢瓦片不阻塞整体
    img.onload = () => {
      if (img.decode) img.decode().then(() => finish(img), () => finish(img));
      else finish(img);
    };
    img.onerror = () => {
      // 代理不可用（旧部署 / 被拦截）时自动退回浏览器直连高德
      if (!AMAP.direct) {
        AMAP.direct = true;
        AMAP.key = '';
      }
      finish(null);
    };
    img.src = tileUrl(x, y, z, note);
  });
  AMAP.cache.set(k, p);
  if (AMAP.cache.size > 420) AMAP.cache.delete(AMAP.cache.keys().next().value);
  return p;
}

/* 静止 420ms 后预取下一级中心 3×3：继续拉近时几乎零等待 */
function maybePrefetch(key, z, x0, y0, now) {
  if (AMAP.prefetchFor === key || AMAP.dragging || z >= 9) return;
  if (now - (AMAP.keyAt || 0) < 420) return;
  AMAP.prefetchFor = key;
  const T = AMAP.T;
  const cx = Math.floor(x0 + (T - 1) / 2), cy = Math.floor(y0 + (T - 1) / 2);
  for (let dy = -1; dy <= 1; dy++) {
    for (let dx = -1; dx <= 1; dx++) {
      loadTile(cx * 2 + dx, cy * 2 + dy, z + 1).catch(() => {});
    }
  }
}

/* 判定瓦片是否为空黑片（高德在部分远洋/低级别返回纯黑图） */
function isBlankTile(img) {
  const cv = AMAP.probe || (AMAP.probe = document.createElement('canvas'));
  cv.width = cv.height = 8;
  const p = cv.getContext('2d');
  try {
    p.drawImage(img, 0, 0, 8, 8);
    const d = p.getImageData(0, 0, 8, 8).data;
    let s = 0;
    for (let i = 0; i < d.length; i += 4) s += d[i] + d[i + 1] + d[i + 2];
    return s / (64 * 3) < 18;   // 仅把纯黑无数据片判为空白，避免误杀深海影像
  } catch (e) {
    return true;
  }
}

function setTileStatus(text) {
  if (!AMAP.statusEl) AMAP.statusEl = document.getElementById('tileHint');
  const el = AMAP.statusEl;
  if (!el) return;
  if (text) { el.textContent = text; el.classList.add('on'); }
  else { el.classList.remove('on'); }
}

function updateTiles() {
  const E = AMAP.earth;
  if (!AMAP.group || !E || FLAT.open) return;
  const cam = camera.position;
  const d = cam.distanceTo(E.group.position) / E.radius;
  const fade = THREE.MathUtils.clamp((AMAP.NEAR - d) / (AMAP.NEAR - AMAP.FULL), 0, 1);
  AMAP.fade = fade;
  const now = performance.now();

  // 观察空间站时：一张卫星瓦片都不加载，地球完全走原生云层 + 大气 + 光照渲染（电影级效果）
  let nearStation = false;
  if (STATION.ready) {
    for (let i = 0; i < STATION.list.length; i++) {
      const sb = state.bodies[STATION.list[i].key];
      if (sb && sb.worldPos && cam.distanceToSquared(sb.worldPos) < 0.36) { nearStation = true; break; }
    }
  }
  const watchingStation = nearStation || !!(state.focus && state.bodies[state.focus] && state.bodies[state.focus].station);
  // 近景大气增强系数平滑过渡，切换视角时不跳变
  const wantBoost = watchingStation ? 1 : 0;
  if (E.surfMat && E.surfMat.uniforms.uAtmoBoost) {
    const u = E.surfMat.uniforms.uAtmoBoost;
    u.value += (wantBoost - u.value) * 0.15;
  }
  if (E.atmMat && E.atmMat.uniforms.uBoost) {
    const u = E.atmMat.uniforms.uBoost;
    u.value += (wantBoost - u.value) * 0.15;
  }
  if (watchingStation) {
    if (AMAP.group.visible) { AMAP.group.visible = false; AMAP.noteGroup.visible = false; setTileStatus(''); AMAP.key = ''; }
    if (E.surfMat && E.surfMat.uniforms.uDetail) E.surfMat.uniforms.uDetail.value = 0;
    if (E.clouds) {
      E.clouds.visible = true;
      const cu = E.clouds.material && E.clouds.material.uniforms;
      if (cu && cu.uFade) cu.uFade.value = 1;
    }
    return;
  }

  // 逐块淡入；旧层缓慢淡出（双缓冲，避免拖动时闪白）
  AMAP.tiles.forEach(t => {
    const k = Math.min(1, (now - t.mesh.userData.born) / 220);
    t.mesh.material.opacity = fade * k;
  });
  AMAP.stale.forEach(t => {
    t.mesh.material.opacity = Math.max(0, t.mesh.material.opacity - 0.055);
  });

  AMAP.notes.forEach(t => {
    const k = Math.min(1, (now - t.mesh.userData.born) / 260);
    t.mesh.material.opacity = fade * 0.95 * k;
  });

  // 云层：越靠近越薄，最后一段淡出，配合飞行动画形成「穿云」观感
  if (E.clouds) {
    const cf = THREE.MathUtils.clamp((d - AMAP.DZ6) / 0.055, 0, 1);
    if (E.clouds.material && E.clouds.material.uniforms && E.clouds.material.uniforms.uFade) {
      E.clouds.material.uniforms.uFade.value = cf;
    }
    E.clouds.visible = cf > 0.02;
  }
  if (E.surfMat && E.surfMat.uniforms.uDetail) E.surfMat.uniforms.uDetail.value = fade;

  if (d > AMAP.NEAR || d < 1.002 || !E.group.visible) {
    if (AMAP.group.visible) { AMAP.group.visible = false; setTileStatus(''); }
    if (AMAP.noteGroup.visible) AMAP.noteGroup.visible = false;
    return;
  }
  AMAP.group.visible = true;
  AMAP.group.rotation.y = E.surf.rotation.y;
  AMAP.noteGroup.visible = true;
  AMAP.noteGroup.rotation.y = E.surf.rotation.y;

  const now2 = performance.now();
  if (now2 - AMAP.timer < 260) return;
  AMAP.timer = now2;
  if (AMAP.dragging) return;
  if (AMAP.releaseAt && now2 - AMAP.releaseAt < 200) return;

  E.group.updateMatrixWorld(true);
  // 用地表网格自身的局部坐标：含自转角，避免瓦片与地球自转错位
  const local = E.surf.worldToLocal(cam.clone());
  const r = local.length() || 1;
  const lat = Math.asin(THREE.MathUtils.clamp(local.y / r, -1, 1)) * 180 / Math.PI;
  let lon = Math.atan2(local.z, -local.x) / (Math.PI * 2) * 360 - 180;
  if (lon < -180) lon += 360;

  // 按「可见弧段」挑层级：3D 球面只到 z6，再近就交给平面高清视图（两者在 z6 的视野一致）
  const T = AMAP.T;
  const thetaDeg = 2 * Math.acos(Math.min(1, 1 / Math.max(1.0001, d))) * 180 / Math.PI;
  const zRaw = Math.log2((T * 360) / Math.max(1, thetaDeg * 0.8));
  const z = Math.max(3, Math.min(AMAP.Z3D, Math.round(zRaw)));
  const n = Math.pow(2, z);
  const lat2y = la => (1 - Math.log(Math.tan(la * D2R) + 1 / Math.cos(la * D2R)) / Math.PI) / 2 * n;
  const cx = (lon + 180) / 360 * n;
  const cy = lat2y(THREE.MathUtils.clamp(lat, -84, 84));
  const x0 = Math.floor(cx - T / 2), y0 = Math.floor(cy - T / 2);
  const key = z + ':' + x0 + ':' + y0;
  // 缩到近地尺度就自动切到「地表高清视图」：球面在更近的尺度会有浮点抖动，平面瓦片才是高清的正确画法
  // 锁定卫星/空间站、或相机就在空间站旁边（正在看模型）时绝不自动切换，避免旋转镜头时被平面地图顶掉
  const lockBody = (state.focus && state.focus !== 'earth') || nearStation;
  const flatThr = lockBody ? 0 : 1.058;
  if (d <= flatThr && now2 > FLAT.reopenAt) { flatOpen(lat, lon, AMAP.Z3D); return; }
  if (key === AMAP.key) { maybePrefetch(key, z, x0, y0, now2); return; }
  AMAP.key = key;
  AMAP.keyAt = now2;
  AMAP.prefetchFor = '';

  // 旧层转入 stale，等新层铺到六成再回收；注记层直接随视野切换
  if (AMAP.tiles.size) {
    AMAP.tiles.forEach(t => AMAP.stale.push(t));
    AMAP.tiles.clear();
  }
  if (AMAP.notes.size) {
    AMAP.notes.forEach(t => {
      AMAP.noteGroup.remove(t.mesh);
      t.mesh.geometry.dispose();
      if (t.mesh.material.map) t.mesh.material.map.dispose();
      t.mesh.material.dispose();
    });
    AMAP.notes.clear();
  }
  setTileStatus('高德卫星影像加载中… z' + z);

  const cells = [];
  const cT = (T - 1) / 2;
  for (let j = 0; j < T; j++) {
    for (let i = 0; i < T; i++) cells.push([i, j]);
  }
  cells.sort((a, b) => (Math.abs(a[0] - cT) + Math.abs(a[1] - cT)) - (Math.abs(b[0] - cT) + Math.abs(b[1] - cT)));
  const total = cells.length;
  const wantNotes = z >= 5;
  let arrived = 0, notes = 0;
  cells.forEach(([i, j]) => {
    const tx = x0 + i, ty = y0 + j;
    loadTile(tx, ty, z).then(img => {
      if (AMAP.key !== key) return;                    // 视野已变化，丢弃过期结果
      if (!img || isBlankTile(img)) return;
      const mesh = makeTileMesh(E, z, tx, ty, img);
      AMAP.group.add(mesh);
      AMAP.tiles.set(z + '/' + tx + '/' + ty, { mesh });
      arrived++;
      AMAP.loaded++;
      setTileStatus('高德卫星影像 z' + z + ' · ' + arrived + '/' + total + ' 块' +
        (wantNotes ? ' · 注记 ' + notes : ''));
      if (AMAP.stale.length && arrived >= total * 0.6) clearStaleTiles();
    });
    if (wantNotes) {
      loadTile(tx, ty, z, true).then(img => {
        if (AMAP.key !== key || !img) return;
        const mesh = makeTileMesh(E, z, tx, ty, img, true);
        AMAP.noteGroup.add(mesh);
        AMAP.notes.set(z + '/' + tx + '/' + ty, { mesh });
        notes++;
      });
    }
  });
  setTimeout(() => { if (AMAP.key === key) clearStaleTiles(); }, 9000);
  if (!arrived) setTileStatus('高德卫星影像加载中… z' + z);
}

/* ------------------------------------------------------------------ 每帧更新 */
function updateBodies() {
  const jd = state.jd;

  const sun = state.bodies.sun;
  if (sun && sun.worldPos) sun.worldPos.set(0, 0, 0);

  PLANETS.forEach(p => {
    const b = state.bodies[p.key];
    if (!b) return;
    const au = heliocentric(p.el, jd);
    b.au.copy(au);
    b.group.position.copy(toScene(au));
    b.worldPos.copy(b.group.position);
    let spin = ((jd - 2451545.0) * 24 / p.rotH) * Math.PI * 2;
    if (p.earth && b.surf) {
      // 地球：让太阳直射点落在真实经度（UTC 决定），补上自行转周期换算里缺掉的初相位
      const tg = b.surf.parent;
      tg.updateMatrixWorld();
      const S = b.group.position.clone().negate().normalize();
      const inv = new THREE.Matrix4().copy(tg.matrixWorld).invert();
      const Sl = S.transformDirection(inv);
      const lamTarget = Math.atan2(-Sl.z, Sl.x);
      const us = ((((jd + 0.5) % 1) + 1) % 1) * 24;     // UTC 小时
      const lamSun = (180 - us * 15) * D2R;              // 太阳直射经度
      spin = lamTarget - lamSun;
    }
    if (b.surf) {
      b.surf.rotation.y = spin;
      if (b.clouds) b.clouds.rotation.y = spin * 1.04;
    } else if (b.mesh) {
      b.mesh.rotation.y = spin;
    }
    if (b.moons && b.moons.length) {
      // 卫星球：太远时和小行星没区别，只在靠近木星/土星时显示，并带上名称标签
      const camD = camera.position.distanceTo(b.group.position);
      const nearP = camD < b.radius * 46 || state.focus === p.key;
      b.moons.forEach(m => {
        const period = m.meta.periodD || 1;                     // 真实公转周期（天）
        const a = ((jd - 2451545.0) / period) * Math.PI * 2 + m.phase;
        m.mesh.position.set(Math.cos(a) * m.d, Math.sin(a) * m.d * 0.12, Math.sin(a) * m.d);
        m.mesh.rotation.y = -a + 1.2;      // 潮汐锁定：自转周期 = 公转周期
        m.mesh.visible = nearP || state.focus === m.key;
        const mb = state.bodies[m.key];
        if (mb && mb.worldPos) {
          // 注意：mb.group 就是这颗卫星的 mesh，位置是行星的局部坐标，不能再用世界坐标覆盖
          mb.worldPos.copy(b.group.position).add(m.mesh.position);
        }
      });
    }
  });

  // 月球（独立天体，绕地球公转）：地心黄经用真实天文解析式，方向与行星同向
  const earth = state.bodies.earth;
  const moon = state.bodies.moon;
  if (earth && moon) {
    const geo = moonEcliptic(jd);
    const lam = geo.lambda * D2R;
    // 地月距离：真实为 60.3 倍地球半径；场景取 10 倍，是"看得清"与真实比例的折中
    const R = earth.radius * 10;
    // 与行星同一映射：黄经 λ -> (cos λ, ·, -sin λ)，因此公转方向、相对太阳的相位都与实际一致
    moon.worldPos.set(
      earth.group.position.x + Math.cos(lam) * R,
      earth.group.position.y + Math.sin(geo.beta * D2R) * R,
      earth.group.position.z - Math.sin(lam) * R
    );
    moon.group.position.copy(moon.worldPos);
    // 潮汐锁定：月球正面（局部 +Z）始终朝向地球
    moon.mesh.rotation.y = Math.atan2(-Math.cos(lam), Math.sin(lam));
  }

  // 哈雷彗星
  const cm = state.bodies[COMET.key];
  if (cm) {
    const au = cometPosition(jd);
    cm.worldPos.copy(toScene(au));
    cm.group.position.copy(cm.worldPos);
    cm.au = cm.au || new THREE.Vector3();
    cm.au.copy(au);
  }
}

/* 彗尾始终背离太阳 */
function updateCometTail() {
  const c = state.bodies[COMET.key];
  if (!c || !c.comet) return;
  const tail = c.comet.tail;
  const pc = c.worldPos.clone().project(camera);
  const ps = new THREE.Vector3(0, 0, 0).project(camera);
  const ang = Math.atan2(pc.y - ps.y, pc.x - ps.x);
  tail.material.rotation = ang - Math.PI / 2;
  const d = camera.position.distanceTo(c.worldPos);
  const sc = THREE.MathUtils.clamp(d * 0.09, 3, 26);
  tail.scale.set(sc * 0.26, sc * 2.0, 1);
  c.comet.coma.scale.setScalar(THREE.MathUtils.clamp(d * 0.045, 1.2, 6));
}

function updateSunAndLight() {
  if (!sunObj) return;
  sunObj.mat.uniforms.uTime.value = clock.getElapsedTime();
  const earth = state.bodies.earth;
  if (earth && earth.sunDir) {
    earth.sunDir.value.copy(earth.group.position).negate().normalize();
  }
}

function updateLabels() {
  const w = window.innerWidth, h = window.innerHeight;
  const v = new THREE.Vector3();
  const cam = camera.position;
  Object.keys(state.bodies).forEach(key => {
    const b = state.bodies[key];
    const el = b && b.labelEl;
    if (!el || !b.worldPos) return;
    if (b.parent) {
      const parent = state.bodies[b.parent];
      const pd = parent ? cam.distanceTo(parent.worldPos) : 1e9;
      const near = parent ? pd < Math.max(parent.radius * 46, 9) : false;
      if (!(near || state.focus === key || state.focus === b.parent)) {
        el.style.opacity = '0'; el.style.pointerEvents = 'none'; return;
      }
    }
    v.copy(b.worldPos);
    const dist = cam.distanceTo(v);
    const R = b.radius || 1;
    v.y += R * 1.05 + dist * 0.013;
    v.project(camera);
    if (v.z >= 1 || Math.abs(v.x) > 1.15 || Math.abs(v.y) > 1.15) {
      el.style.opacity = '0'; el.style.pointerEvents = 'none'; return;
    }
    el.style.opacity = '1'; el.style.pointerEvents = 'auto';
    el.style.left = ((v.x * 0.5 + 0.5) * w).toFixed(1) + 'px';
    el.style.top = ((-v.y * 0.5 + 0.5) * h).toFixed(1) + 'px';
  });
}

function animate() {
  requestAnimationFrame(animate);
  const dt = Math.min(clock.getDelta(), 0.1);

  // 平面高清视图整层不透明覆盖，暂停 3D 渲染以省 GPU
  if (FLAT.open) return;

  if (state.playing) {
    state.jd += (dt * state.speed) / 86400;
    document.getElementById('simTime').textContent = fmtTime((state.jd - 2440587.5) * 86400000);
  }

  const fb = state.focus && state.bodies[state.focus] ? state.bodies[state.focus].worldPos : null;
  const focusBefore = fb ? fb.clone() : null;

  if (state.tween) {
    const tw = state.tween;
    let k = (performance.now() - tw.t0) / tw.dur;
    if (k >= 1) { k = 1; state.tween = null; }
    const e = k < 0.5 ? 4 * k * k * k : 1 - Math.pow(-2 * k + 2, 3) / 2;
    camera.position.lerpVectors(tw.p0, tw.p1, e);
    controls.target.lerpVectors(tw.t1, tw.t2, e);
  }

  updateBodies();
  updateFlight();
  updateStations();

  if (state.focus && focusBefore && !state.tween && !FLIGHT) {
    const b = state.bodies[state.focus];
    if (b && b.worldPos) {
      if (b.station) {
        // 绝对跟随：保持相机相对空间站的偏移，不会累积漂移
        const off = camera.position.clone().sub(controls.target);
        controls.target.copy(b.worldPos);
        camera.position.copy(b.worldPos).add(off);
      } else {
        const delta = b.worldPos.clone().sub(focusBefore);
        camera.position.add(delta);
        controls.target.add(delta);
      }
    }
  }

  updateSunAndLight();
  updateTiles();
  updateSensitivity();
  updateLocMarker(performance.now());
  updateCometTail();
  controls.update();
  composer.render();
  updateLabels();

  if (state.focus) {
    const p = PLANETS.find(x => x.key === state.focus);
    const b = state.bodies[state.focus];
    if (p && b) document.getElementById('iSub').textContent =
      `距太阳 ${b.au.length().toFixed(3)} AU · 距地 ${state.focus === 'earth' ? '—' : b.au.distanceTo(state.bodies.earth.au).toFixed(3) + ' AU'}`;
  }
}

/* ------------------------------------------------------------------ 尺寸变化 */
function onResize() {
  const w = window.innerWidth, h = window.innerHeight;
  camera.aspect = w / h;
  camera.updateProjectionMatrix();
  renderer.setSize(w, h);
  if (composer) composer.setSize(w, h);
}

/* ------------------------------------------------------------------ 启动 */
async function init() {
  const loadTxt = document.getElementById('loadTxt');
  const loadBar = document.getElementById('loadBar');

  scene.background = buildGalaxyBackground();
  scene.add(buildStars());
  scene.add(buildMilkyWay());
  scene.add(buildMilkyWayClouds());
  scene.add(buildMilkyWayDust());
  scene.add(buildDeepSky());
  scene.add(new THREE.AmbientLight(0xffffff, 0.13));

  const maps = await loadAll(f => { loadBar.style.width = (f * 100).toFixed(0) + '%'; });
  loadTxt.textContent = '正在计算行星位置…';

  sunObj = buildSun(maps.sun);
  scene.add(sunObj.group);
  scene.add(buildAsteroids());

  // 太阳
  state.bodies.sun = { group: sunObj.group, mesh: sunObj.mesh, radius: SUN_R, worldPos: new THREE.Vector3() };
  sunObj.mesh.userData.bodyKey = 'sun';
  registerInfo('sun', {
    cn: '太阳', en: 'SUN', color: '#ffb04d', type: '恒星', radiusKm: 696340,
    sub: '太阳系中心天体 · 距地 1 AU',
    desc: '一颗 G2V 型主序星，占太阳系总质量的 99.86%。核心每秒把约 6 亿吨氢聚变为氦，光和热需要 8 分 20 秒才能到达地球。'
  });

  PLANETS.forEach(p => {
    let body;
    if (p.earth) {
      const e = buildEarth(maps);
      body = { group: e.group, mesh: e.surf, surf: e.surf, clouds: e.clouds, atmMat: e.atmMat, surfMat: e.surfMat, sunDir: e.sunDir, radius: e.radius, moons: null };
    } else {
      const b = buildPlanet(p, maps);
      body = { group: b.group, mesh: b.mesh, ring: b.ring, moons: b.moons, radius: b.radius };
    }
    body.au = new THREE.Vector3();
    body.worldPos = new THREE.Vector3();
    body.planet = p;
    state.bodies[p.key] = body;
    scene.add(body.group);
    scene.add(buildOrbit(p, state.jd));
    body.mesh.userData.bodyKey = p.key;
    registerInfo(p.key, {
      cn: p.cn, en: p.en, color: p.color, type: '行星', radiusKm: p.radiusKm, desc: p.desc, raw: p
    });
    // 卫星信息
    if (body.moons) {
      body.moons.forEach(m => {
        const mb = { group: m.mesh, mesh: m.mesh, radius: m.mesh.geometry.parameters.radius, worldPos: new THREE.Vector3(), parent: p.key };
        state.bodies[m.key] = mb;
        m.mesh.userData.bodyKey = m.key;
        registerInfo(m.key, {
          cn: m.meta.cn, en: m.meta.name.toUpperCase(), color: '#' + m.meta.c.toString(16).padStart(6, '0'),
          type: '卫星', radiusKm: m.meta.radiusKm, periodD: m.meta.periodD,
          parentCn: p.cn, distKm: m.meta.distKm,
          desc: m.meta.desc
        });
      });
    }
  });

  // 月球（独立、可点击）
  const moonParts = buildMoon(maps);
  scene.add(moonParts.group);
  moonParts.mesh.userData.bodyKey = 'moon';
  state.bodies.moon = {
    group: moonParts.group, mesh: moonParts.mesh, radius: moonParts.radius,
    worldPos: new THREE.Vector3(), parent: 'earth'
  };
  registerInfo('moon', {
    cn: MOON_INFO.cn, en: MOON_INFO.en, color: MOON_INFO.color, type: '卫星',
    radiusKm: MOON_INFO.radiusKm, periodD: MOON_INFO.periodD, distKm: MOON_INFO.distKm,
    parentCn: '地球', desc: MOON_INFO.desc
  });

  // 哈雷彗星
  const cometParts = buildComet();
  scene.add(cometParts.group);
  cometParts.core.userData.bodyKey = COMET.key;
  cometParts.group.userData.comet = cometParts;
  state.bodies[COMET.key] = {
    group: cometParts.group, mesh: cometParts.core, radius: 0.6,
    worldPos: new THREE.Vector3(), comet: cometParts
  };
  registerInfo(COMET.key, {
    cn: COMET.cn, en: COMET.en, color: COMET.color, type: '彗星',
    radiusKm: COMET.radiusKm, desc: COMET.desc,
    sub: '周期彗星 · 逆行轨道'
  });
  scene.add(buildCometOrbit());

  // 所有天体标签
  Object.keys(state.bodies).forEach(key => makeLabel(key));
  buildChips();
  updateBodies();

  // 地球近景：高德卫星瓦片层
  buildAmapLayer(state.bodies.earth);

  const w = window.innerWidth, h = window.innerHeight;
  composer = new EffectComposer(renderer);
  composer.addPass(new RenderPass(scene, camera));
  bloomPass = new UnrealBloomPass(new THREE.Vector2(w, h), IS_MOBILE ? 0.45 : 0.62, 0.5, IS_MOBILE ? 0.9 : 0.86);
  composer.addPass(bloomPass);
  composer.addPass(new OutputPass());

  /* 交互 */
  document.getElementById('btnPlay').addEventListener('click', e => {
    state.playing = !state.playing;
    e.currentTarget.textContent = state.playing ? '❚❚' : '▶';
  });
  document.getElementById('selSpeed').addEventListener('change', e => {
    state.speed = parseFloat(e.target.value);
    // 选「实时」时立即把时间拉回当前时刻，各天体状态同步复位
    if (state.speed === 1) {
      state.jd = jdFromDate(new Date());
      notify('已回到实时：' + new Date().toLocaleString('zh-CN', { hour12: false }), 2600);
    }
    if (!state.playing) { state.playing = true; document.getElementById('btnPlay').textContent = '❚❚'; }
  });
  document.getElementById('btnNow').addEventListener('click', () => { state.jd = jdFromDate(new Date()); });
  document.getElementById('btnReset').addEventListener('click', () => {
    state.focus = null; updateChips();
    document.getElementById('info').classList.add('hide');
    tweenCamera(new THREE.Vector3(0, 96, 196), new THREE.Vector3(0, 0, 0), 900);
  });
  document.getElementById('infoClose').addEventListener('click', () => {
    document.getElementById('info').classList.add('hide');
  });
  const locBtn = document.getElementById('iLocate');
  if (locBtn) locBtn.addEventListener('click', () => locateMe(false));

  const locInput = document.getElementById('locInput');
  const locGo = document.getElementById('locGo');
  const doCoord = () => {
    const v = parseCoords(locInput ? locInput.value : '');
    if (!v) { notify('请按「纬度,经度」输入，例如 39.9042,116.4074', 4000); return; }
    flyToLatLon(v.lat, v.lon, `坐标定位 ${v.lat.toFixed(4)}°, ${v.lon.toFixed(4)}°`);
  };
  if (locGo) locGo.addEventListener('click', doCoord);
  if (locInput) locInput.addEventListener('keydown', e => {
    if (e.key === 'Enter') { e.preventDefault(); doCoord(); }
  });

  const ray = new THREE.Raycaster();
  const ndc = new THREE.Vector2();
  let downXY = null;
  renderer.domElement.addEventListener('pointerdown', e => { downXY = [e.clientX, e.clientY]; });
  renderer.domElement.addEventListener('pointerup', e => {
    if (!downXY) return;
    const moved = Math.hypot(e.clientX - downXY[0], e.clientY - downXY[1]);
    downXY = null;
    if (moved > 6) return;
    ndc.x = (e.clientX / window.innerWidth) * 2 - 1;
    ndc.y = -(e.clientY / window.innerHeight) * 2 + 1;
    ray.setFromCamera(ndc, camera);
    const objs = [];
    Object.keys(state.bodies).forEach(k => {
      const b = state.bodies[k];
      if (b && b.mesh) objs.push(b.mesh);
    });
    const hit = ray.intersectObjects(objs, false)[0];
    if (hit && hit.object.userData && hit.object.userData.bodyKey) focusOn(hit.object.userData.bodyKey);
  });

  window.addEventListener('resize', onResize);
  controls.addEventListener('start', () => { state.tween = null; });

  document.getElementById('simTime').textContent = fmtTime((state.jd - 2440587.5) * 86400000);
  document.getElementById('loader').classList.add('done');
  animate();
  loadStations();
  setTimeout(handleDeepLink, 320);
}

/* 深链：主站「我的位置」入口跳过来时自动定位并播放飞入动画
 * 支持 /solar/?lat=39.9&lon=116.4&fly=1  或  /solar/?locate=1 */
function handleDeepLink() {
  const q = new URLSearchParams(location.search);
  const lat = parseFloat(q.get('lat')), lon = parseFloat(q.get('lon'));
  if (isFinite(lat) && isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180) {
    state.locatedAt = 0;
    flyToLatLon(lat, lon, `定位 ${lat.toFixed(4)}°, ${lon.toFixed(4)}°`);
  } else if (q.get('locate') === '1' || q.get('fly') === '1') {
    locateMe(true);
  }
}

init().catch(err => {
  console.error(err);
  const t = document.getElementById('loadTxt');
  if (t) t.textContent = '加载失败：' + (err && err.message ? err.message : err);
});

/* ==================================================================
 * 地表高清视图（平面）
 * 球面在几百米高度会有浮点抖动，高清卫星影像的正确画法是平面瓦片：
 * 地球拉到接近地表时淡入此视图，可无级缩放到 z17（约 1 米/像素）。
 * ================================================================== */
/* ==================================================================
 * 空间站：国际空间站 ISS / 中国空间站天宫
 * 真实 TLE + SGP4 定轨，绕地球飞行；模型按真实尺寸比例搭建
 * ================================================================== */
const STATION = { list: [], tex: {}, ready: false };

function makePanelTexture() {
  const cv = document.createElement('canvas');
  cv.width = 256; cv.height = 128;
  const g = cv.getContext('2d');
  g.fillStyle = '#0e1c2e'; g.fillRect(0, 0, 256, 128);
  for (let x = 0; x < 256; x += 16) {
    g.fillStyle = 'rgba(70,120,190,.5)'; g.fillRect(x, 0, 1, 128);
    for (let y = 0; y < 128; y += 16) {
      g.fillStyle = 'rgba(120,175,240,.22)'; g.fillRect(x + 1, y + 1, 14, 14);
    }
  }
  const t = new THREE.CanvasTexture(cv);
  t.colorSpace = THREE.SRGBColorSpace;
  return t;
}

function buildISSModel(size) {
  const g = new THREE.Group();
  // 与天宫同等精度的真实米制模型（桁架/太阳翼/舱段/机械臂），按真实最长边等比缩放
  const m = createISSModel();
  const box = new THREE.Box3().setFromObject(m);
  const span = Math.max(box.max.x - box.min.x, box.max.y - box.min.y, box.max.z - box.min.z) || 1;
  const k = (size * 2.4) / span;
  m.scale.setScalar(k);
  m.position.sub(box.getCenter(new THREE.Vector3()).multiplyScalar(k));
  g.add(m);
  return g;
}

function buildCSSModel(size) {
  const g = new THREE.Group();
  // 按官方尺寸重建的高清天宫（天和 16.6 m + 问天/梦天各 17.9 m，柔性翼单翼 28 m）
  const m = createCSSModel();
  const box = new THREE.Box3().setFromObject(m);
  const span = Math.max(box.max.x - box.min.x, box.max.y - box.min.y, box.max.z - box.min.z) || 1;
  const k = (size * 2.4) / span;
  m.scale.setScalar(k);
  m.position.sub(box.getCenter(new THREE.Vector3()).multiplyScalar(k));
  g.add(m);
  return g;
}

/* 服务端 TLE 每小时更新，前端定时重新拉取，保证轨道参数与实际一致 */
async function refreshStationTLE() {
  if (!STATION.list.length || !window.satellite) return;
  try {
    const txt = await (await fetch('/sat/vendor/stations.tle', { cache: 'no-store' })).text();
    const L = txt.split(/\r?\n/).map(s => s.replace(/\s+$/, ''));
    for (let i = 0; i + 2 < L.length; i++) {
      if (!/^1 /.test(L[i + 1]) || !/^2 /.test(L[i + 2])) continue;
      const nm = L[i].trim();
      const key = /^ISS \(ZARYA\)/i.test(nm) ? 'iss' : /^CSS \(TIANHE\)/i.test(nm) ? 'css' : null;
      if (!key) continue;
      const s = STATION.list.find(x => x.key === key);
      if (!s) continue;
      const rec = window.satellite.twoline2satrec(L[i + 1], L[i + 2]);
      if (rec) { s.satrec = rec; s.l1 = L[i + 1]; s.l2 = L[i + 2]; STATION.tleAt = new Date(); }
    }
  } catch (e) { /* 拉取失败时继续用旧 TLE */ }
}

async function loadStations() {
  if (!window.satellite) return;
  try {
    const res = await fetch('/sat/vendor/stations.tle', { cache: 'no-store' });
    const txt = await res.text();
    const L = txt.split(/\r?\n/).map(s => s.replace(/\s+$/, ''));
    const want = [
      { test: /^ISS \(ZARYA\)/i, key: 'iss', cn: '国际空间站', en: 'ISS', size: 0.020, type: 'iss' },
      { test: /^CSS \(TIANHE\)/i, key: 'css', cn: '中国空间站 · 天宫', en: 'CSS', size: 0.011, type: 'css' }
    ];
    const found = [];
    for (let i = 0; i + 2 < L.length; i++) {
      const nm = L[i].trim();
      if (!nm || !/^1 /.test(L[i + 1]) || !/^2 /.test(L[i + 2])) continue;
      const w = want.find(x => x.test.test(nm));
      if (!w) continue;
      const satrec = window.satellite.twoline2satrec(L[i + 1], L[i + 2]);
      if (satrec) found.push(Object.assign({}, w, { l1: L[i + 1], l2: L[i + 2], satrec }));
    }
    const E = state.bodies.earth;
    if (!E || !found.length) return;
    const holder = E.surf.parent;      // 与地球同一坐标系（含地轴倾角）

    STATION.tex.panel = makePanelTexture();
    const loader = new THREE.TextureLoader();
    loader.load('./textures/tiangong-panel.jpg', t => {
      t.colorSpace = THREE.SRGBColorSpace;
      STATION.tex.panel = t;
    });
    loader.load('./textures/tiangong-module.jpg', t => {
      t.colorSpace = THREE.SRGBColorSpace;
      STATION.tex.module = t;
    });

    found.forEach(s => {
      const model = s.type === 'iss' ? buildISSModel(s.size) : buildCSSModel(s.size);
      // 透明命中球：空间站太小、又一直在动，用它保证点击能选中
      const hit = new THREE.Mesh(
        new THREE.SphereGeometry(s.size * 0.9, 12, 8),
        new THREE.MeshBasicMaterial({ transparent: true, opacity: 0, depthWrite: false })
      );
      hit.userData.bodyKey = s.key;
      model.add(hit);
      const grp = new THREE.Group();
      grp.add(model);
      // 与卫星追踪页「3D 跟随」一致的光照配置：环境光 + 冷色补光（只作用于空间站，不影响行星）
      const ambS = new THREE.AmbientLight(0xffffff, 0.5);
      ambS.layers.set(2);
      grp.add(ambS);
      const fillS = new THREE.DirectionalLight(0x9fb6d8, 0.55);
      fillS.position.set(-0.5, -0.6, -1);
      fillS.layers.set(2);
      grp.add(fillS);
      model.traverse(o => { if (o.isMesh) o.layers.enable(2); });
      holder.add(grp);
      s.group = grp;
      STATION.list.push(s);

      const b = { group: grp, mesh: model, radius: s.size * 1.2, worldPos: new THREE.Vector3(), parent: 'earth', station: true };
      state.bodies[s.key] = b;
      grp.userData.bodyKey = s.key;
      registerInfo(s.key, {
        cn: s.cn, en: s.en, color: '#9fe0ff', type: '卫星', artificial: true,
        radiusKm: s.type === 'iss' ? 54.5 : 27.5,
        sizeText: s.type === 'iss' ? '桁架翼展 109 m' : '总长 55 m（三舱 T 字）',
        altKm: s.type === 'iss' ? 418 : 385,
        inclDeg: s.type === 'iss' ? 51.63 : 41.47,
        periodD: s.type === 'iss' ? 0.06436 : 0.06403,
        desc: s.type === 'iss'
          ? '国际空间站（1998 年开建、2011 年建成）：桁架翼展 109 米，常驻约 400 公里近地轨道，倾角 51.6°，每 92.7 分钟绕地球一圈，长期 6~7 人在轨。'
          : '中国空间站「天宫」（2022 年建成）：三舱 T 字构型，总长约 55 米，常驻约 390 公里轨道，倾角 41.5°，每 92.2 分钟绕地球一圈，长期 3 人在轨。'
      });
      makeLabel(s.key);
      if (b.labelEl) b.labelEl.classList.add('lbl--sta');
    });
    STATION.ready = true;
    refreshStationTLE();
    setInterval(refreshStationTLE, 30 * 60 * 1000);
    // 调试钩子：便于排查定轨/相机异常
    window.__sta = () => STATION.list.map(s => {
      const b = state.bodies[s.key];
      let pv = null;
      try {
        const p = window.satellite.propagate(s.satrec, new Date());
        pv = p && p.position ? [p.position.x, p.position.y, p.position.z] : 'null';
      } catch (e) { pv = String(e); }
      return { key: s.key, pos: s.group.position.toArray(), wp: b ? b.worldPos.toArray() : null, pv };
    });
    window.__cam = () => ({ p: camera.position.toArray(), t: controls.target.toArray(), focus: state.focus, tween: !!state.tween });
  } catch (e) { /* TLE 不可用时静默跳过，不影响其它功能 */ }
}

function updateStations() {
  if (!STATION.ready || !STATION.list.length) return;
  const sat = window.satellite;
  const E = state.bodies.earth;
  if (!sat || !E) return;
  const R = E.radius;
  // 始终按真实当前时间解算：TLE 就是按现实时刻给的，模拟时间被加速后外推会失真
  const date = new Date();
  const gmst = sat.gstime(date);
  STATION.list.forEach(s => {
    try {
      const pv = sat.propagate(s.satrec, date);
      if (!pv || !pv.position) return;
      const geo = sat.eciToGeodetic(pv.position, gmst);
      if (!isFinite(geo.latitude) || !isFinite(geo.longitude) || !isFinite(geo.height)) return;
      const r = R * (1 + geo.height / 6371);
      const lam = geo.longitude, phi = geo.latitude;
      const cl = Math.cos(phi);
      const pos = new THREE.Vector3(r * Math.cos(lam) * cl, r * Math.sin(phi), -r * Math.sin(lam) * cl);
      if (!isFinite(pos.x) || !isFinite(pos.y) || !isFinite(pos.z)) return;
      s.group.position.copy(pos);

      const vEcf = sat.eciToEcf(pv.velocity, gmst);
      const fwd = new THREE.Vector3(vEcf.x, vEcf.z, -vEcf.y);
      if (fwd.lengthSq() > 1e-12) fwd.normalize(); else fwd.set(1, 0, 0);
      const up = pos.clone().normalize();
      const side = new THREE.Vector3().crossVectors(up, fwd);
      if (side.lengthSq() > 1e-12) {
        side.normalize();
        const f2 = new THREE.Vector3().crossVectors(side, up).normalize();
        s.group.quaternion.setFromRotationMatrix(new THREE.Matrix4().makeBasis(f2, up, side));
      }

      const b = state.bodies[s.key];
      if (b) b.worldPos.copy(s.group.getWorldPosition(new THREE.Vector3()));
    } catch (e) { /* 单点解算失败忽略 */ }
  });
}

const FLAT = {
  el: null, cv: null, ctx: null, open: false, z: 6,
  cx: 0, cy: 0, dpr: 1, tiles: new Map(), notes: new Map(), prev: null,
  pending: new Set(), drag: null, raf: 0, lastLat: 0, lastLon: 0, reopenAt: 0,
  revealed: false, revealAt: 0
};

function mercYf(lat) {
  const r = Math.max(-85, Math.min(85, lat)) * D2R;
  return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2;
}

function flatResize() {
  if (!FLAT.el) return;
  const dpr = Math.min(2, window.devicePixelRatio || 1);
  FLAT.dpr = dpr;
  const w = FLAT.el.clientWidth, h = FLAT.el.clientHeight;
  FLAT.cv.width = Math.max(1, Math.round(w * dpr));
  FLAT.cv.height = Math.max(1, Math.round(h * dpr));
  FLAT.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
}

function trimTileMap(m) {
  if (m.size > 300) { const k0 = m.keys().next(); if (!k0.done) m.delete(k0.value); }
}

function flatLoadTile(key, x, y, z) {
  if (FLAT.pending.has(key) || FLAT.tiles.has(key)) return;
  FLAT.pending.add(key);
  const img = new Image();
  img.crossOrigin = 'anonymous';
  img.onload = () => {
    FLAT.pending.delete(key);
    if (FLAT.z !== z) return;                       // 层级已变化，丢弃过期结果
    FLAT.tiles.set(key, img);
    trimTileMap(FLAT.tiles);
    flatDraw();
  };
  img.onerror = () => { FLAT.pending.delete(key); };
  img.src = '/amap/' + z + '/' + x + '/' + y;
  if (z >= 6) {
    const n = new Image();
    n.crossOrigin = 'anonymous';
    n.onload = () => {
      if (FLAT.z !== z) return;
      FLAT.notes.set(key, n);
      trimTileMap(FLAT.notes);
      flatDraw();
    };
    n.src = '/amap/note/' + z + '/' + x + '/' + y;
  }
}

/* 画一层瓦片（zz 为该层层级，换算到当前层的像素尺度），用作底图或正图 */
function flatPaintLayer(map, noteMap, zz, left, top, w, h) {
  if (!map.size) return;
  const ctx = FLAT.ctx;
  const k = Math.pow(2, FLAT.z - zz);
  const S = 256 * k;
  if (S < 2) return;
  const n = Math.pow(2, zz);
  const x0 = Math.floor(left / S) - 1, x1 = Math.floor((left + w) / S) + 1;
  const y0 = Math.floor(top / S) - 1, y1 = Math.floor((top + h) / S) + 1;
  for (let ty = y0; ty <= y1; ty++) {
    if (ty < 0 || ty >= n) continue;
    for (let tx = x0; tx <= x1; tx++) {
      const wx = ((tx % n) + n) % n;
      const key = zz + '|' + wx + '|' + ty;
      const img = map.get(key);
      if (!img) continue;
      const sx = tx * S - left, sy = ty * S - top;
      ctx.drawImage(img, sx, sy, S + 0.6, S + 0.6);
      const nt = noteMap && noteMap.get(key);
      if (nt) ctx.drawImage(nt, sx, sy, S + 0.6, S + 0.6);
    }
  }
}

function flatPaint() {
  if (!FLAT.open) return;
  const ctx = FLAT.ctx;
  const w = FLAT.el.clientWidth, h = FLAT.el.clientHeight;
  const left = FLAT.cx - w / 2, top = FLAT.cy - h / 2;
  ctx.fillStyle = '#071019';
  ctx.fillRect(0, 0, w, h);
  // 上一层先铺底（放大/缩小），新层到位后覆盖 → 换级不闪白
  if (FLAT.prev) flatPaintLayer(FLAT.prev.tiles, FLAT.prev.notes, FLAT.prev.z, left, top, w, h);
  flatPaintLayer(FLAT.tiles, FLAT.notes, FLAT.z, left, top, w, h);

  // 当前层缺哪块补哪块
  const z = FLAT.z, S = 256, n = Math.pow(2, z);
  const x0 = Math.floor(left / S), x1 = Math.floor((left + w) / S);
  const y0 = Math.floor(top / S), y1 = Math.floor((top + h) / S);
  for (let ty = y0; ty <= y1; ty++) {
    if (ty < 0 || ty >= n) continue;
    for (let tx = x0; tx <= x1; tx++) {
      const wx = ((tx % n) + n) % n;
      const key = z + '|' + wx + '|' + ty;
      if (!FLAT.tiles.has(key)) flatLoadTile(key, wx, ty, z);
    }
  }

  // 定位点（与 3D 标记同一坐标）
  if (LOC.lat != null) {
    const wx = (LOC.lon + 180) / 360 * n * S;
    const wy = mercYf(LOC.lat) * n * S;
    const sx = wx - left, sy = wy - top;
    if (sx > -30 && sx < w + 30 && sy > -30 && sy < h + 30) {
      ctx.save();
      ctx.beginPath(); ctx.arc(sx, sy, 13, 0, 6.2832);
      ctx.fillStyle = 'rgba(92,192,255,.18)'; ctx.fill();
      ctx.beginPath(); ctx.arc(sx, sy, 4.6, 0, 6.2832);
      ctx.fillStyle = '#5cc0ff';
      ctx.shadowColor = '#3aa6ff'; ctx.shadowBlur = 12;
      ctx.fill();
      ctx.restore();
    }
  }

  const zEl = document.getElementById('flatZ');
  if (zEl) zEl.textContent = 'z' + z;

  // 首帧铺好再淡入，避免白屏 / 闪屏
  if (!FLAT.revealed) {
    const cxk = z + '|' + (((Math.floor(FLAT.cx / S) % n) + n) % n) + '|' + Math.floor(FLAT.cy / S);
    if (FLAT.tiles.has(cxk) || FLAT.tiles.size >= 3 || performance.now() > FLAT.revealAt) {
      FLAT.revealed = true;
      FLAT.el.classList.add('on');
    }
  }
}

function flatDraw() {
  if (FLAT.raf) return;
  FLAT.raf = requestAnimationFrame(() => { FLAT.raf = 0; flatPaint(); });
}

function flatZoom(dz, ax, ay) {
  const w = FLAT.el.clientWidth, h = FLAT.el.clientHeight;
  const nz = Math.max(6, Math.min(17, FLAT.z + dz));
  if (nz === FLAT.z) return;
  const px = FLAT.cx + (ax - w / 2), py = FLAT.cy + (ay - h / 2);
  const k = Math.pow(2, nz - FLAT.z);
  // 旧层保留作底图，新层逐块覆盖：换级过程不闪白
  FLAT.prev = { z: FLAT.z, tiles: FLAT.tiles, notes: FLAT.notes };
  FLAT.z = nz;
  FLAT.cx = px * k - (ax - w / 2);
  FLAT.cy = py * k - (ay - h / 2);
  FLAT.tiles = new Map();
  FLAT.notes = new Map();
  FLAT.pending.clear();
  flatDraw();
}

/* 逐级下潜：定位飞入后用 240ms 一级的连续缩放，视觉上像继续俯冲到城市级 */
function flatDiveTo(zTarget) {
  const step = () => {
    if (!FLAT.open || FLAT.z >= zTarget) return;
    flatZoom(1, FLAT.el.clientWidth / 2, FLAT.el.clientHeight / 2);
    setTimeout(step, 240);
  };
  setTimeout(step, 140);
}

function flatOpen(lat, lon, z) {
  if (FLAT.open) return;
  FLAT.open = true;
  FLAT.lastLat = lat;
  FLAT.lastLon = lon;
  FLAT.z = z || AMAP.Z3D;
  FLAT.cx = (lon + 180) / 360 * 256 * Math.pow(2, FLAT.z);
  FLAT.cy = mercYf(lat) * 256 * Math.pow(2, FLAT.z);
  FLAT.tiles = new Map();
  FLAT.notes = new Map();
  FLAT.prev = null;
  FLAT.pending.clear();
  FLAT.revealed = false;
  FLAT.revealAt = performance.now() + 420;
  FLAT.el.classList.remove('on');     // 先铺首帧，铺好再淡入
  setTileStatus('');
  flatResize();
  flatDraw();
  if (performance.now() - (state.locatedAt || 0) > 3000) {
    notify('地表高清视图 · 拉远回 3D · ESC 返回全景', 2800);
  } else {
    // 定位飞入：继续下潜到城市级，落在定位点上
    flatDiveTo(Math.min(10, FLAT.z + 4));
  }
}

/** 回到太阳系全景 */
function goPanorama() {
  FLIGHT = null;
  state.focus = null;
  state.locatedAt = 0;
  controls.minDistance = 0.6;
  document.getElementById('info').classList.add('hide');
  updateChips();
  tweenCamera(new THREE.Vector3(0, 96, 196), new THREE.Vector3(0, 0, 0), IS_MOBILE ? 1200 : 1500);
}

function flatClose(panorama) {
  if (!FLAT.open) return;
  FLAT.open = false;
  FLAT.el.classList.remove('on');
  FLAT.revealed = false;
  FLIGHT = null;
  // 返回 3D 时相机还在近距离，冷却一段时间，避免 updateTiles 立刻又淡入高清视图
  FLAT.reopenAt = performance.now() + 1800;
  if (panorama) {
    // ESC：直接退出到太阳系全景
    goPanorama();
    return;
  }
  const E = AMAP.earth;
  if (!E) return;
  // 回到 3D 时保持当前视野中心与 z6 尺度，球面瓦片层级一致 → 视觉连续
  const n = Math.pow(2, FLAT.z);
  const lon = FLAT.cx / (256 * n) * 360 - 180;
  const my = THREE.MathUtils.clamp(FLAT.cy / (256 * n), 0.0001, 0.9999);
  const lat = Math.atan(Math.sinh(Math.PI * (1 - 2 * my))) * 180 / Math.PI;
  const dir = dirFromLatLon(lat, lon, E);
  const center = E.group.position;
  controls.minDistance = E.radius * AMAP.RMIN;
  state.focus = 'earth';
  tweenCamera(
    center.clone().add(dir.clone().multiplyScalar(E.radius * 1.12)),
    center.clone().add(dir.clone().multiplyScalar(E.radius)),
    950
  );
}

function flatInit() {
  FLAT.el = document.getElementById('flat');
  FLAT.cv = document.getElementById('flatCanvas');
  if (!FLAT.el || !FLAT.cv) return;
  FLAT.ctx = FLAT.cv.getContext('2d');

  const back = document.getElementById('flatBack');
  if (back) back.addEventListener('click', () => flatClose(false));
  const zin = document.getElementById('flatZoomIn');
  if (zin) zin.addEventListener('click', () => flatZoom(1, FLAT.el.clientWidth / 2, FLAT.el.clientHeight / 2));
  const zout = document.getElementById('flatZoomOut');
  if (zout) zout.addEventListener('click', () => {
    if (FLAT.z <= 6) return;                       // 最小层级不再自动返回，交给滚轮 / ESC
    flatZoom(-1, FLAT.el.clientWidth / 2, FLAT.el.clientHeight / 2);
  });

  FLAT.cv.addEventListener('pointerdown', e => {
    FLAT.drag = { x: e.clientX, y: e.clientY };
    FLAT.cv.setPointerCapture(e.pointerId);
  });
  FLAT.cv.addEventListener('pointermove', e => {
    if (!FLAT.drag) return;
    FLAT.cx -= e.clientX - FLAT.drag.x;
    FLAT.cy -= e.clientY - FLAT.drag.y;
    FLAT.drag.x = e.clientX;
    FLAT.drag.y = e.clientY;
    flatDraw();
  });
  const up = e => { FLAT.drag = null; try { FLAT.cv.releasePointerCapture(e.pointerId); } catch (err) {} };
  FLAT.cv.addEventListener('pointerup', up);
  FLAT.cv.addEventListener('pointercancel', up);
  FLAT.cv.addEventListener('wheel', e => {
    e.preventDefault();
    if (e.deltaY < 0) { flatZoom(1, e.clientX, e.clientY); return; }
    if (FLAT.z <= 6) { flatClose(false); return; }  // 已到最远，继续滚轮拉远即退出到 3D
    flatZoom(-1, e.clientX, e.clientY);
  }, { passive: false });
  // 双击不再自动返回/缩放，只保留滚轮与 ESC
  window.addEventListener('keydown', e => {
    if (e.key !== 'Escape') return;
    const ae = document.activeElement;
    if (ae && (ae.tagName === 'INPUT' || ae.tagName === 'TEXTAREA')) { ae.blur(); return; }
    if (FLAT.open) { e.preventDefault(); flatClose(true); return; }
    if (state.focus) { e.preventDefault(); goPanorama(); }   // 3D 内也能 ESC 回全景
  });
  window.addEventListener('resize', () => { if (FLAT.open) { flatResize(); flatDraw(); } });
  window.__flat = FLAT;
}

/* ---------------- 全屏模式 ---------------- */
function fullscreenInit() {
  const btn = document.getElementById('btnFull');
  if (!btn) return;
  const isFs = () => !!(document.fullscreenElement || document.webkitFullscreenElement);
  const sync = () => {
    const on = isFs();
    const label = btn.querySelector('span');
    if (label) label.textContent = on ? '退出' : '全屏';
    btn.title = on ? '退出全屏（Esc）' : '全屏';
    btn.classList.toggle('on', on);
    setTimeout(() => window.dispatchEvent(new Event('resize')), 80);
  };
  btn.addEventListener('pointerdown', e => e.stopPropagation());
  btn.addEventListener('click', () => {
    const el = document.documentElement;
    if (isFs()) {
      const exit = document.exitFullscreen || document.webkitExitFullscreen;
      if (exit) exit.call(document);
      return;
    }
    const req = el.requestFullscreen || el.webkitRequestFullscreen;
    if (!req) { notify('当前浏览器不支持全屏，可添加到主屏幕获得无边框体验', 3200); return; }
    try {
      const r = req.call(el);
      if (r && r.catch) r.catch(() => notify('全屏被浏览器拒绝', 2400));
    } catch (err) { notify('全屏不可用', 2400); }
  });
  document.addEventListener('fullscreenchange', sync);
  document.addEventListener('webkitfullscreenchange', sync);
  // 快捷键 F
  window.addEventListener('keydown', e => {
    if (e.key === 'f' || e.key === 'F') {
      const tag = (document.activeElement && document.activeElement.tagName) || '';
      if (/INPUT|SELECT|TEXTAREA/.test(tag)) return;
      btn.click();
    }
  });
}

if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', () => { flatInit(); fullscreenInit(); });
} else {
  flatInit();
  fullscreenInit();
}
