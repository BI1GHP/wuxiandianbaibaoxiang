/* 中国空间站「天宫」与国际空间站 ISS 高清模型
 * 全部按公开发布的官方尺寸以「米」为单位建模，由外层按视觉尺寸统一等比缩放。
 * 材质为程序化生成的「照片级」贴图：白色多层隔热毯（方格缝线）、金色 MLI 褶皱箔、
 * 太阳电池片阵列、散热板肋条、五星红旗、舱名标识 —— 不依赖任何受版权限制的图片。
 *
 * 天宫官方数据（中国载人航天工程办公室 /《中国空间站设计与应用前景》）：
 *   天和核心舱  轴向 16.6 m，最大直径 4.2 m，资源舱小柱段 Ø2.8
 *   问天实验舱  轴向 17.9 m，最大直径 4.2 m，尾部柔性太阳翼单翼近 28 m
 *   梦天实验舱  轴向 17.9 m，最大直径 4.2 m，尾部太阳翼双自由度驱动
 *   大机械臂    10.2 m，7 自由度
 */
import * as THREE from 'three';

/* ============================ 程序化贴图 ============================ */
const _tex = {};
function canvasTex(key, w, h, draw, rx, ry) {
  if (_tex[key]) return _tex[key];
  const c = document.createElement('canvas');
  c.width = w; c.height = h;
  const g = c.getContext('2d');
  draw(g, w, h);
  const t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  t.wrapS = t.wrapT = THREE.RepeatWrapping;
  t.anisotropy = 8;
  if (rx || ry) t.repeat.set(rx || 1, ry || 1);
  _tex[key] = t;
  return t;
}

/* 白色多层隔热毯：米白底 + 细噪声 + 方格缝线 + 缝线阴影 */
function texQuilt() {
  return canvasTex('quilt', 512, 512, (g, w, h) => {
    g.fillStyle = '#e7eaee'; g.fillRect(0, 0, w, h);
    for (let i = 0; i < 14000; i++) {
      const a = Math.random() * 0.06;
      g.fillStyle = Math.random() > 0.5 ? `rgba(90,100,115,${a})` : `rgba(255,255,255,${a})`;
      g.fillRect(Math.random() * w, Math.random() * h, 2, 2);
    }
    const s = 64;
    for (let x = 0; x <= w; x += s) {
      g.strokeStyle = 'rgba(105,115,130,.42)'; g.lineWidth = 2;
      g.beginPath(); g.moveTo(x, 0); g.lineTo(x, h); g.stroke();
      g.strokeStyle = 'rgba(255,255,255,.55)'; g.lineWidth = 1;
      g.beginPath(); g.moveTo(x + 2, 0); g.lineTo(x + 2, h); g.stroke();
    }
    for (let y = 0; y <= h; y += s) {
      g.strokeStyle = 'rgba(105,115,130,.42)'; g.lineWidth = 2;
      g.beginPath(); g.moveTo(0, y); g.lineTo(w, y); g.stroke();
      g.strokeStyle = 'rgba(255,255,255,.55)'; g.lineWidth = 1;
      g.beginPath(); g.moveTo(0, y + 2); g.lineTo(w, y + 2); g.stroke();
    }
    // 局部鼓起的高光/暗部，模拟隔离毯的软起伏
    for (let i = 0; i < 26; i++) {
      const cx = Math.random() * w, cy = Math.random() * h, r = 30 + Math.random() * 70;
      const rg = g.createRadialGradient(cx, cy, 0, cx, cy, r);
      const dark = Math.random() > 0.5;
      rg.addColorStop(0, dark ? 'rgba(70,80,95,.10)' : 'rgba(255,255,255,.16)');
      rg.addColorStop(1, 'rgba(0,0,0,0)');
      g.fillStyle = rg; g.beginPath(); g.arc(cx, cy, r, 0, 7); g.fill();
    }
  }, 3, 1);
}

/* 金色多层隔热膜：金底 + 大片褶皱 + 高光条 */
function texGold() {
  return canvasTex('gold', 512, 512, (g, w, h) => {
    g.fillStyle = '#c19a4e'; g.fillRect(0, 0, w, h);
    for (let i = 0; i < 160; i++) {
      const x0 = Math.random() * w, y0 = Math.random() * h;
      const len = 40 + Math.random() * 220, ang = Math.random() * Math.PI * 2;
      const sh = Math.random();
      g.strokeStyle = sh > 0.55 ? `rgba(255,240,190,${0.10 + Math.random() * 0.22})`
        : `rgba(90,64,24,${0.10 + Math.random() * 0.20})`;
      g.lineWidth = 1 + Math.random() * 7;
      g.beginPath(); g.moveTo(x0, y0);
      g.quadraticCurveTo(x0 + Math.cos(ang) * len * 0.5, y0 + Math.sin(ang) * len * 0.5 + (Math.random() - 0.5) * 40,
        x0 + Math.cos(ang) * len, y0 + Math.sin(ang) * len);
      g.stroke();
    }
    for (let i = 0; i < 5000; i++) {
      g.fillStyle = `rgba(255,235,180,${Math.random() * 0.08})`;
      g.fillRect(Math.random() * w, Math.random() * h, 2, 2);
    }
  }, 2, 2);
}

/* 太阳电池片：深蓝片 + 银灰栅线 + 缝隙 */
function texSolar(light) {
  return canvasTex(light ? 'solar2' : 'solar', 512, 512, (g, w, h) => {
    g.fillStyle = light ? '#16233f' : '#0a1428'; g.fillRect(0, 0, w, h);
    const cw = 64, ch = 32;
    for (let y = 0; y < h; y += ch) {
      for (let x = 0; x < w; x += cw) {
        const v = Math.random() * 0.10;
        const base = light ? [30 + v * 60, 48 + v * 70, 88 + v * 80] : [14 + v * 40, 26 + v * 50, 62 + v * 60];
        g.fillStyle = `rgb(${base[0] | 0},${base[1] | 0},${base[2] | 0})`;
        g.fillRect(x + 1.5, y + 1.5, cw - 3, ch - 3);
        g.strokeStyle = 'rgba(190,205,225,.30)'; g.lineWidth = 0.9;
        g.beginPath(); g.moveTo(x + 1.5, y + ch * 0.34); g.lineTo(x + cw - 1.5, y + ch * 0.34); g.stroke();
        g.beginPath(); g.moveTo(x + 1.5, y + ch * 0.67); g.lineTo(x + cw - 1.5, y + ch * 0.67); g.stroke();
        g.beginPath(); g.moveTo(x + cw * 0.5, y + 1.5); g.lineTo(x + cw * 0.5, y + ch - 1.5); g.stroke();
      }
    }
    g.strokeStyle = 'rgba(210,220,235,.5)'; g.lineWidth = 4;
    g.strokeRect(2, 2, w - 4, h - 4);
  }, 3, 3);
}

/* 散热板：白色 + 细密肋条 */
function texRadiator() {
  return canvasTex('rad', 256, 256, (g, w, h) => {
    g.fillStyle = '#dfe4ea'; g.fillRect(0, 0, w, h);
    for (let x = 0; x < w; x += 12) {
      g.strokeStyle = 'rgba(120,130,145,.35)'; g.lineWidth = 2;
      g.beginPath(); g.moveTo(x, 0); g.lineTo(x, h); g.stroke();
      g.strokeStyle = 'rgba(255,255,255,.7)'; g.lineWidth = 1;
      g.beginPath(); g.moveTo(x + 3, 0); g.lineTo(x + 3, h); g.stroke();
    }
    g.strokeStyle = 'rgba(110,120,135,.5)'; g.lineWidth = 6;
    g.strokeRect(3, 3, w - 6, h - 6);
  }, 2, 1);
}

/* 五星红旗（简化比例，用于舱体贴花） */
function texFlagCN() {
  return canvasTex('flagcn', 300, 200, (g, w, h) => {
    g.fillStyle = '#de2910'; g.fillRect(0, 0, w, h);
    g.fillStyle = '#ffde00';
    const star = (cx, cy, r, rot) => {
      g.beginPath();
      for (let i = 0; i < 5; i++) {
        const a1 = rot + i * Math.PI * 2 / 5 - Math.PI / 2;
        const a2 = a1 + Math.PI / 5;
        g.lineTo(cx + Math.cos(a1) * r, cy + Math.sin(a1) * r);
        g.lineTo(cx + Math.cos(a2) * r * 0.382, cy + Math.sin(a2) * r * 0.382);
      }
      g.closePath(); g.fill();
    };
    star(w * 0.17, h * 0.5, h * 0.28, 0);
    const small = [[0.33, 0.16], [0.40, 0.30], [0.40, 0.56], [0.33, 0.74]];
    small.forEach(([px, py]) => star(w * px, h * py, h * 0.095, 0.35));
  });
}

/* 舱名标识：白底黑字（中文可用系统字体渲染） */
function texLabel(text, bg) {
  return canvasTex('lbl_' + text, 512, 128, (g, w, h) => {
    g.fillStyle = bg || 'rgba(0,0,0,0)'; g.fillRect(0, 0, w, h);
    g.fillStyle = '#1c2430';
    g.font = 'bold 74px "PingFang SC","Microsoft YaHei",sans-serif';
    g.textAlign = 'center'; g.textBaseline = 'middle';
    g.fillText(text, w / 2, h / 2 + 4);
  });
}

/* ============================ 材质 ============================ */
function materials() {
  const white = new THREE.MeshStandardMaterial({ map: texQuilt(), color: 0xffffff, roughness: 0.9, metalness: 0.05 });
  const whiteS = new THREE.MeshStandardMaterial({ map: texQuilt(), color: 0xf2f5f8, roughness: 0.86, metalness: 0.06 });
  const gold = new THREE.MeshStandardMaterial({ map: texGold(), color: 0xd8b46a, roughness: 0.42, metalness: 0.78 });
  const dark = new THREE.MeshStandardMaterial({ color: 0x14181f, roughness: 0.72, metalness: 0.3 });
  const solarA = new THREE.MeshStandardMaterial({ map: texSolar(false), color: 0xffffff, roughness: 0.33, metalness: 0.55, side: THREE.DoubleSide });
  const solarB = new THREE.MeshStandardMaterial({ map: texSolar(true), color: 0xffffff, roughness: 0.35, metalness: 0.5, side: THREE.DoubleSide });
  const frame = new THREE.MeshStandardMaterial({ color: 0xb6bdc6, roughness: 0.42, metalness: 0.72 });
  const rad = new THREE.MeshStandardMaterial({ map: texRadiator(), color: 0xffffff, roughness: 0.88, metalness: 0.04, side: THREE.DoubleSide });
  const win = new THREE.MeshStandardMaterial({ color: 0x0a1420, roughness: 0.12, metalness: 0.9, emissive: 0x0a1a2c, emissiveIntensity: 0.35 });
  const decal = new THREE.MeshBasicMaterial({ map: texFlagCN(), transparent: true });
  return { white, whiteS, gold, dark, solarA, solarB, frame, rad, win, decal };
}

/* ============================ 几何辅助 ============================ */
const V3 = THREE.Vector3;

/** 沿指定轴的圆柱；pos 为几何中心，r1 在正轴端 */
function cyl(axis, r1, r2, len, pos, mat, seg) {
  const m = new THREE.Mesh(new THREE.CylinderGeometry(r1, r2, len, seg || 28, 1), mat);
  if (axis === 'x') m.rotation.z = -Math.PI / 2;
  else if (axis === 'z') m.rotation.x = Math.PI / 2;
  m.position.copy(pos);
  return m;
}
function boxAt(w, h, d, pos, mat) {
  const m = new THREE.Mesh(new THREE.BoxGeometry(w, h, d), mat);
  m.position.copy(pos);
  return m;
}
function sphereAt(r, pos, mat, sx, sy, sz) {
  const m = new THREE.Mesh(new THREE.SphereGeometry(r, 22, 16), mat);
  m.position.copy(pos);
  if (sx || sy || sz) m.scale.set(sx || 1, sy || 1, sz || 1);
  return m;
}
/** 贴在圆柱侧面的贴花：pos 为贴花中心，normal 为朝外法线 */
function decalAt(pos, normal, w, h, mat) {
  const m = new THREE.Mesh(new THREE.PlaneGeometry(w, h), mat);
  m.position.copy(pos);
  m.lookAt(pos.clone().add(normal));
  return m;
}

/* ============================ 天宫 ============================ */
export function createCSSModel() {
  const g = new THREE.Group();
  const M = materials();
  const R = 2.1;        // 主舱段半径（Ø4.2）

  /* ---- 天和核心舱：资源舱(Ø2.8) + 大柱段(Ø4.2) + 节点舱 ---- */
  g.add(cyl('x', 1.4, 1.4, 5.0, new V3(-8.1, 0, 0), M.white));                    // 资源舱
  g.add(cyl('x', 0.62, 1.4, 1.3, new V3(-11.35, 0, 0), M.gold));                  // 尾锥（金箔）
  g.add(cyl('x', R, R, 7.0, new V3(-2.1, 0, 0), M.white));                        // 生活控制舱大柱段
  g.add(cyl('x', 1.92, R, 2.4, new V3(2.5, 0, 0), M.white));                      // 节点舱
  g.add(sphereAt(1.92, new V3(3.7, 0, 0), M.white, 0.62, 1, 1));                  // 前端球锥
  /* 黑热控带 */
  [-10.2, -5.7, -3.4, -0.9, 1.5, 2.35].forEach(x => {
    g.add(cyl('x', 2.14, 2.14, 0.2, new V3(x, 0, 0), M.dark, 28));
  });
  /* 前向对接口 */
  g.add(cyl('x', 0.55, 0.55, 0.75, new V3(4.45, 0, 0), M.frame));
  g.add(cyl('x', 0.95, 0.95, 0.22, new V3(4.05, 0, 0), M.dark));
  const dockRing = new THREE.Mesh(new THREE.TorusGeometry(0.56, 0.05, 8, 24), M.frame);
  dockRing.position.set(4.85, 0, 0);
  dockRing.rotation.y = Math.PI / 2;
  g.add(dockRing);
  /* 径向对接口（+Y）与两个侧向停泊口（±Z） */
  g.add(cyl('y', 0.55, 0.55, 0.7, new V3(2.6, 2.42, 0), M.frame));
  g.add(cyl('y', 0.92, 0.92, 0.2, new V3(2.6, 2.2, 0), M.dark));
  [1, -1].forEach(s => {
    g.add(cyl('z', 0.82, 0.82, 0.5, new V3(2.55, 0, s * 2.28), M.frame));
  });
  /* 舷窗（节点舱侧向） */
  [1, -1].forEach(s => {
    g.add(decalAt(new V3(2.55, 0, s * 2.15), new V3(0, 0, s), 0.5, 0.5, M.win));
  });
  /* 国旗与舱名 */
  const flagMat = new THREE.MeshBasicMaterial({ map: texFlagCN(), transparent: true });
  const flag = new THREE.Mesh(new THREE.PlaneGeometry(1.5, 1.0), flagMat);
  flag.position.set(-1.2, R + 0.02, 0);
  flag.rotation.x = -Math.PI / 2;
  g.add(flag);
  const nm = new THREE.Mesh(new THREE.PlaneGeometry(1.9, 0.48),
    new THREE.MeshBasicMaterial({ map: texLabel('天和'), transparent: true }));
  nm.position.set(-3.2, R + 0.02, 0);
  nm.rotation.x = -Math.PI / 2;
  g.add(nm);
  /* 核心舱太阳翼（两侧 ±Y，单翼约 22 m） */
  [1, -1].forEach(sy => {
    g.add(boxAt(0.08, 22, 3.6, new V3(-8.1, sy * 11.6, 0), M.solarA));
    g.add(boxAt(0.12, 22.4, 0.16, new V3(-8.1, sy * 11.6, 1.84), M.frame));
    g.add(boxAt(0.12, 22.4, 0.16, new V3(-8.1, sy * 11.6, -1.84), M.frame));
    g.add(cyl('y', 0.34, 0.34, 1.5, new V3(-8.1, sy * 0.95, 0), M.gold));
  });
  /* 大机械臂 10.2 m（沿舱体上方，三段 + 关节） */
  const armMat = new THREE.MeshStandardMaterial({ color: 0xdadfe5, roughness: 0.5, metalness: 0.4 });
  const jointMat = new THREE.MeshStandardMaterial({ color: 0x9aa2ad, roughness: 0.45, metalness: 0.6 });
  const armSpec = [
    [new V3(-1.4, 2.55, 1.5), new V3(-1.4, 4.6, 2.9)],
    [new V3(-1.4, 4.6, 2.9), new V3(1.1, 5.0, 5.4)],
    [new V3(1.1, 5.0, 5.4), new V3(3.4, 3.4, 6.6)]
  ];
  armSpec.forEach(([a, b]) => {
    const mid = a.clone().add(b).multiplyScalar(0.5);
    const len = a.distanceTo(b);
    const m = new THREE.Mesh(new THREE.CylinderGeometry(0.26, 0.26, len, 14), armMat);
    m.position.copy(mid);
    m.quaternion.setFromUnitVectors(new V3(0, 1, 0), b.clone().sub(a).normalize());
    g.add(m);
    g.add(sphereAt(0.34, a, jointMat));
    g.add(sphereAt(0.34, b, jointMat));
  });

  /* ---- 问天 / 梦天实验舱（沿 ±Z，各 17.9 m） ---- */
  function lab(sz) {
    const L = new THREE.Group();
    const z0 = sz;   // +1 问天 / -1 梦天
    /* 工作舱 Ø4.2 × 8 */
    L.add(cyl('z', R, R, 8.0, new V3(0, 0, z0 * 6.2), M.white));
    /* 气闸 / 货物气闸舱 Ø3.0 × 4 */
    L.add(cyl('z', 1.5, 1.5, 4.0, new V3(0, 0, z0 * 12.2), M.whiteS));
    L.add(cyl('z', R, 1.5, 0.9, new V3(0, 0, z0 * 10.2), M.white));
    /* 资源舱 Ø4.2 × 5.9 */
    L.add(cyl('z', R, R, 5.9, new V3(0, 0, z0 * 17.2), M.white));
    L.add(cyl('z', 1.9, R, 0.8, new V3(0, 0, z0 * 14.2), M.white));
    /* 黑热控带 */
    [2.6, 6.0, 9.6, 15.0, 19.4].forEach(z => {
      L.add(cyl('z', 2.14, 2.14, 0.18, new V3(0, 0, z0 * z), M.dark, 28));
    });
    /* 舱名 */
    const lb = new THREE.Mesh(new THREE.PlaneGeometry(1.9, 0.48),
      new THREE.MeshBasicMaterial({ map: texLabel(sz > 0 ? '问天' : '梦天'), transparent: true }));
    lb.position.set(0, R + 0.02, z0 * 6.0);
    lb.rotation.x = -Math.PI / 2;
    L.add(lb);
    /* 舷窗 */
    L.add(decalAt(new V3(2.15, 0, z0 * 4.6), new V3(1, 0, 0), 0.44, 0.44, M.win));
    /* 尾部柔性太阳翼：单翼 28 m，双翼共 56 m */
    [1, -1].forEach(sy => {
      L.add(boxAt(0.08, 28, 4.6, new V3(0, sy * 14.9, z0 * 21.4), sz > 0 ? M.solarA : M.solarB));
      L.add(boxAt(0.13, 28.5, 0.18, new V3(0, sy * 14.9, z0 * 21.4 + 2.34), M.frame));
      L.add(boxAt(0.13, 28.5, 0.18, new V3(0, sy * 14.9, z0 * 21.4 - 2.34), M.frame));
      L.add(cyl('y', 0.4, 0.4, 1.8, new V3(0, sy * 1.1, z0 * 21.4), M.gold));
    });
    /* 梦天可展开载荷平台 */
    if (sz < 0) {
      L.add(boxAt(4.4, 7.0, 0.14, new V3(2.9, 0, -13.0), M.rad));
      L.add(boxAt(0.16, 0.16, 3.0, new V3(1.0, 3.3, -13.0), M.frame));
    }
    /* 小机械臂（5 m，问天） */
    if (sz > 0) {
      const sMat = new THREE.MeshStandardMaterial({ color: 0xd4d9df, roughness: 0.5, metalness: 0.45 });
      const a = new V3(1.9, 1.6, 3.4), b = new V3(3.2, 3.4, 5.0);
      const m = new THREE.Mesh(new THREE.CylinderGeometry(0.18, 0.18, a.distanceTo(b), 12), sMat);
      m.position.copy(a.clone().add(b).multiplyScalar(0.5));
      m.quaternion.setFromUnitVectors(new V3(0, 1, 0), b.clone().sub(a).normalize());
      L.add(m, sphereAt(0.24, a, jointMat), sphereAt(0.24, b, jointMat));
    }
    return L;
  }
  g.add(lab(1));
  g.add(lab(-1));

  /* 天线（核心舱尾部） */
  g.add(cyl('x', 0.06, 0.06, 1.4, new V3(-12.0, 0.9, 0.9), M.frame));
  const dish = new THREE.Mesh(new THREE.SphereGeometry(0.55, 18, 12, 0, Math.PI * 2, 0, Math.PI * 0.42),
    new THREE.MeshStandardMaterial({ color: 0xe8ecf0, roughness: 0.6, metalness: 0.3, side: THREE.DoubleSide }));
  dish.position.set(-12.3, 1.4, 1.2);
  dish.rotation.z = Math.PI / 2;
  g.add(dish);

  return g;
}

/* ============================ ISS ============================ */
export function createISSModel() {
  const g = new THREE.Group();
  const M = materials();
  const TR = 2.3;   // 桁架半高/半宽（截面约 4.6 m）

  /* ---- 主桁架 108.5 m（沿 X）：四根纵梁 + 每 8.1 m 一道方框，还原真实镂空桁架 ---- */
  const TRH = 2.1;
  [[1, 1], [1, -1], [-1, 1], [-1, -1]].forEach(([sy, sz]) => {
    g.add(boxAt(108.5, 0.3, 0.3, new V3(0, sy * TRH, sz * TRH), M.frame));
  });
  for (let x = -52; x <= 52.1; x += 8.1) {
    g.add(boxAt(0.26, 4.4, 0.26, new V3(x, 0, TRH), M.frame));
    g.add(boxAt(0.26, 4.4, 0.26, new V3(x, 0, -TRH), M.frame));
    g.add(boxAt(0.26, 0.26, 4.4, new V3(x, TRH, 0), M.frame));
    g.add(boxAt(0.26, 0.26, 4.4, new V3(x, -TRH, 0), M.frame));
  }
  /* 桁架侧面白色隔热毯带（贴在纵梁外侧） */
  [-1, 1].forEach(sz => {
    g.add(boxAt(106, 1.2, 0.08, new V3(0, TRH - 0.7, sz * (TRH + 0.18)), M.whiteS));
  });
  /* 桁架上的设备箱：ORU、蓄电池、通信设备，让结构像真实 ISS 一样饱满 */
  const oruMat = new THREE.MeshStandardMaterial({ color: 0xdfe4ea, roughness: 0.72, metalness: 0.18 });
  const oruMat2 = new THREE.MeshStandardMaterial({ color: 0xa8b0ba, roughness: 0.55, metalness: 0.45 });
  for (let i = 0; i < 30; i++) {
    const x = -48.5 + i * 3.35;
    const sy = (i % 2 === 0) ? 1 : -1;
    const sz = (i % 3 === 0) ? 1 : -1;
    g.add(boxAt(1.9, 1.15, 1.3, new V3(x, sy * (TRH + 0.62), sz * 0.7), i % 4 ? oruMat : oruMat2));
  }
  /* 桁架端部的大型设备（S 波段/热控组件） */
  [-52.5, 52.5].forEach(x => {
    g.add(boxAt(2.4, 2.6, 2.6, new V3(x, 0, 0), oruMat2));
  });

  /* ---- 8 片太阳翼（4 对，单翼 34 × 11.6 m，沿 Z 展开，翼面朝 Y） ---- */
  const wingXs = [-45.5, -33.5, 33.5, 45.5];
  wingXs.forEach((x, i) => {
    [1, -1].forEach(sz => {
      const zc = sz * (2.6 + 17.0);
      g.add(boxAt(11.6, 0.1, 34, new V3(x, 0, zc), i % 2 ? M.solarA : M.solarB));
      g.add(boxAt(11.9, 0.16, 0.3, new V3(x, 0, zc + sz * 17.1), M.frame));
      g.add(boxAt(11.9, 0.16, 0.3, new V3(x, 0, zc - sz * 17.1), M.frame));
      g.add(boxAt(0.3, 0.16, 34.4, new V3(x - 5.8, 0, zc), M.frame));
      g.add(boxAt(0.3, 0.16, 34.4, new V3(x + 5.8, 0, zc), M.frame));
      /* 根部桁架 + 旋转关节 */
      g.add(boxAt(0.9, 0.9, 5.0, new V3(x, 0, sz * 2.8), M.frame));
      g.add(cyl('z', 0.45, 0.45, 2.0, new V3(x, 0, sz * 1.2), M.gold));
    });
  });

  /* ---- 散热器（3 组，白色带肋，向下展开） ---- */
  [-17, -3, 11].forEach(x => {
    g.add(boxAt(2.6, 0.12, 15.5, new V3(x, -4.6, 0), M.rad));
    g.add(boxAt(2.8, 0.3, 0.9, new V3(x, -4.2, 0), M.frame));
  });

  /* ---- 加压舱段（沿 X 排列） ---- */
  function mod(r, len, x, mat, band) {
    const m = cyl('x', r, r, len, new V3(x, 0, 0), mat || M.white, 24);
    g.add(m);
    if (band) {
      g.add(cyl('x', r + 0.05, r + 0.05, 0.22, new V3(x - len * 0.3, 0, 0), M.dark, 24));
      g.add(cyl('x', r + 0.05, r + 0.05, 0.22, new V3(x + len * 0.3, 0, 0), M.dark, 24));
    }
    return m;
  }
  mod(2.05, 13.1, -31.5, M.whiteS, true);      // Zvezda 星辰号
  mod(2.05, 12.6, -18.3, M.white, true);       // Zarya 曙光号
  mod(2.3, 5.5, -9.6, M.white, true);          // Unity 团结号节点舱
  mod(2.15, 8.5, -2.6, M.white, true);         // Destiny 命运号
  mod(2.2, 7.2, 5.6, M.white, true);           // Harmony 和谐号节点舱
  mod(2.2, 11.2, 14.6, M.whiteS, true);        // Kibo 希望号
  /* 侧向舱段：Columbus(-Z) / Tranquility(-Z) / Quest(+Z) */
  const col = cyl('z', 2.25, 2.25, 6.9, new V3(5.6, 0, -6.4), M.white, 22);
  g.add(col);
  g.add(cyl('z', 2.0, 2.0, 3.0, new V3(5.6, 0, -2.6), M.white, 20));
  const tran = cyl('z', 2.25, 2.25, 6.7, new V3(-9.6, 0, -6.2), M.white, 22);
  g.add(tran);
  g.add(cyl('z', 2.0, 2.0, 3.2, new V3(-9.6, 0, -2.4), M.white, 20));
  g.add(cyl('z', 2.0, 2.0, 5.5, new V3(-9.6, 0, 6.9), M.whiteS, 22));   // Quest 寻求号气闸
  /* 穹顶舱 Cupola（七面窗） */
  g.add(cyl('z', 1.6, 1.6, 1.5, new V3(-9.6, 0, -10.2), M.frame, 7));
  g.add(cyl('z', 1.25, 1.25, 0.3, new V3(-9.6, 0, -11.2), M.win, 7));
  /* 对接的联盟号（尾部） */
  g.add(cyl('x', 1.1, 1.1, 4.0, new V3(-39.0, 0, 0), new THREE.MeshStandardMaterial({ color: 0x9aa3ae, roughness: 0.55, metalness: 0.5 }), 18));
  g.add(cyl('x', 1.4, 1.1, 2.6, new V3(-42.2, 0, 0), M.dark, 18));
  g.add(cyl('x', 0.9, 1.4, 2.2, new V3(-35.9, 0, 0), M.whiteS, 18));

  /* ---- Canadarm2（17.6 m，两段 + 关节） ---- */
  const armMat = new THREE.MeshStandardMaterial({ color: 0xe3e8ee, roughness: 0.45, metalness: 0.4 });
  const jointMat = new THREE.MeshStandardMaterial({ color: 0x8f97a2, roughness: 0.4, metalness: 0.65 });
  const pts = [new V3(-6, 2.4, 2.4), new V3(-2.4, 6.2, 4.6), new V3(2.6, 5.0, 8.4), new V3(4.4, 2.9, 11.2)];
  for (let i = 0; i < pts.length - 1; i++) {
    const a = pts[i], b = pts[i + 1];
    const m = new THREE.Mesh(new THREE.CylinderGeometry(0.32, 0.32, a.distanceTo(b), 14), armMat);
    m.position.copy(a.clone().add(b).multiplyScalar(0.5));
    m.quaternion.setFromUnitVectors(new V3(0, 1, 0), b.clone().sub(a).normalize());
    g.add(m);
    g.add(sphereAt(0.46, a, jointMat));
    g.add(sphereAt(0.46, b, jointMat));
  }
  /* 移动基座 */
  g.add(boxAt(1.8, 1.2, 1.8, new V3(-6, 2.6, 2.4), jointMat));

  return g;
}
