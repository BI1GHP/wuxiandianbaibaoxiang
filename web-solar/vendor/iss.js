import * as THREE from 'three';

/* 国际空间站精细模型（真实米制）
 * 主桁架 ITS + 8 片太阳翼 + 3 组散热器 + 加压舱段（曙光/星辰/团结/命运/和谐/哥伦布/希望/宁静/寻求）
 * + 机械臂 Canadarm2 + 对接飞船，配色与天宫模型一致
 */

function canvasTex(w, h, draw, rep) {
  const c = document.createElement('canvas');
  c.width = w; c.height = h;
  const x = c.getContext('2d');
  draw(x, w, h);
  const t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  t.wrapS = THREE.RepeatWrapping;
  t.wrapT = THREE.RepeatWrapping;
  if (rep) t.repeat.set(rep[0], rep[1]);
  return t;
}

function skinTex() {
  return canvasTex(256, 256, (x, w, h) => {
    x.fillStyle = '#e7ebf0'; x.fillRect(0, 0, w, h);
    for (let i = 0; i < 2800; i++) {
      const v = 165 + (Math.random() * 70 | 0);
      x.fillStyle = `rgba(${v},${v + 4},${v + 10},.15)`;
      x.fillRect(Math.random() * w, Math.random() * h, 2, 2);
    }
    x.strokeStyle = 'rgba(142,152,164,.45)'; x.lineWidth = 1.5;
    for (let i = 0; i <= w; i += 32) { x.beginPath(); x.moveTo(i + .5, 0); x.lineTo(i + .5, h); x.stroke(); }
    for (let j = 0; j <= h; j += 64) { x.beginPath(); x.moveTo(0, j + .5); x.lineTo(w, j + .5); x.stroke(); }
    x.fillStyle = 'rgba(30,34,40,.9)'; x.fillRect(0, 38, w, 9);
    x.fillStyle = 'rgba(30,34,40,.75)'; x.fillRect(0, 150, w, 6);
  });
}

function solarTex() {
  return canvasTex(256, 128, (x, w, h) => {
    x.fillStyle = '#0c1830'; x.fillRect(0, 0, w, h);
    for (let r = 0; r < 4; r++) for (let c = 0; c < 16; c++) {
      x.fillStyle = (r + c) % 2 ? '#152a52' : '#1b3268';
      x.fillRect(c * 16 + 1, r * 32 + 1, 14, 30);
    }
    x.strokeStyle = 'rgba(150,180,230,.32)'; x.lineWidth = 1;
    for (let i = 0; i <= w; i += 16) { x.beginPath(); x.moveTo(i + .5, 0); x.lineTo(i + .5, h); x.stroke(); }
    for (let j = 0; j <= h; j += 32) { x.beginPath(); x.moveTo(0, j + .5); x.lineTo(w, j + .5); x.stroke(); }
  }, [3, 3]);
}

function mliTex(gold) {
  return canvasTex(128, 128, (x, w, h) => {
    x.fillStyle = gold ? '#c69a4d' : '#c2cad2'; x.fillRect(0, 0, w, h);
    for (let i = 0; i < 1100; i++) {
      x.fillStyle = gold ? 'rgba(232,204,140,.16)' : 'rgba(230,236,242,.16)';
      x.fillRect(Math.random() * w, Math.random() * h, 5, 2);
    }
    x.strokeStyle = 'rgba(120,112,92,.3)'; x.lineWidth = 1;
    for (let i = 0; i < 16; i++) {
      const px = Math.random() * w;
      x.beginPath(); x.moveTo(px, 0); x.lineTo(px + (Math.random() - .5) * 20, h); x.stroke();
    }
  });
}

function radTex() {
  return canvasTex(128, 128, (x, w, h) => {
    x.fillStyle = '#dfe4e9'; x.fillRect(0, 0, w, h);
    x.strokeStyle = 'rgba(150,158,170,.5)'; x.lineWidth = 1;
    for (let i = 0; i <= w; i += 9) { x.beginPath(); x.moveTo(i + .5, 0); x.lineTo(i + .5, h); x.stroke(); }
    x.strokeStyle = 'rgba(150,158,170,.3)';
    for (let j = 0; j <= h; j += 22) { x.beginPath(); x.moveTo(0, j + .5); x.lineTo(w, j + .5); x.stroke(); }
  });
}

export function createISSModel() {
  const g = new THREE.Group();
  const M = o => new THREE.MeshStandardMaterial(o);
  const skin = M({ map: skinTex(), color: 0xffffff, roughness: 0.85, metalness: 0.12 });
  const solar = M({ map: solarTex(), color: 0xffffff, roughness: 0.42, metalness: 0.45 });
  const gold = M({ map: mliTex(true), color: 0xffffff, roughness: 0.38, metalness: 0.7 });
  const silver = M({ map: mliTex(false), color: 0xffffff, roughness: 0.34, metalness: 0.68 });
  const frame = M({ color: 0xc4ccd4, roughness: 0.42, metalness: 0.58 });
  const rad = M({ map: radTex(), color: 0xffffff, roughness: 0.7, metalness: 0.1 });
  const dark = M({ color: 0x2a2f37, roughness: 0.6, metalness: 0.45 });
  const tape = M({ color: 0x171a1f, roughness: 0.85, metalness: 0.12 });

  const box = (w, h, d, x, y, z, m) => {
    const s = new THREE.Mesh(new THREE.BoxGeometry(w, h, d), m);
    s.position.set(x, y, z);
    g.add(s);
    return s;
  };
  const cyl = (r, len, axis, x, y, z, m, seg) => {
    const s = new THREE.Mesh(new THREE.CylinderGeometry(r, r, len, seg || 26), m);
    if (axis === 'x') s.rotation.z = Math.PI / 2;
    else if (axis === 'z') s.rotation.x = Math.PI / 2;
    s.position.set(x, y, z);
    g.add(s);
    return s;
  };
  const sph = (r, x, y, z, m, sx, sy, sz) => {
    const s = new THREE.Mesh(new THREE.SphereGeometry(r, 22, 16), m);
    s.position.set(x, y, z);
    if (sx != null) s.scale.set(sx, sy, sz);
    g.add(s);
    return s;
  };

  /* ---------- 主桁架 ITS（沿 X） ---------- */
  box(88, 4.6, 4.6, 0, 0, 0, frame);
  for (let x = -40; x <= 40; x += 8) box(0.8, 4.72, 4.72, x, 0, 0, silver);
  box(14, 3.4, 3.4, -51, 0, 0, frame);
  box(14, 3.4, 3.4, 51, 0, 0, frame);
  box(1, 3.5, 3.5, -58.5, 0, 0, silver);
  box(1, 3.5, 3.5, 58.5, 0, 0, silver);

  /* ---------- 太阳翼：4 对 8 片（沿 Z 展开） ---------- */
  function wing(x, sz) {
    const zc = sz * 19.3;
    box(11, 0.35, 34, x, 0, zc, solar);
    box(11.6, 0.5, 0.5, x, 0, zc + sz * 17, frame);
    box(11.6, 0.5, 0.5, x, 0, zc - sz * 17, frame);
    box(0.5, 0.5, 34.4, x - 5.6, 0, zc, frame);
    box(0.5, 0.5, 34.4, x + 5.6, 0, zc, frame);
    cyl(0.22, 2.4, 'z', x, 0, sz * 2.6, gold, 12);
  }
  [-44, -30, 30, 44].forEach(x => { wing(x, 1); wing(x, -1); });

  /* ---------- 散热器 ---------- */
  [-14, 0, 14].forEach(x => {
    box(10, 0.32, 13, x, -3.5, 0, rad);
    box(10.4, 0.5, 0.5, x, -3.5, 6.6, frame);
    box(10.4, 0.5, 0.5, x, -3.5, -6.6, frame);
  });

  /* ---------- 加压舱段（挂在桁架下方） ---------- */
  const y0 = -6.4;
  cyl(2.05, 8.4, 'x', -33, y0, 0, gold);        // 星辰号服务舱（金色 MLI）
  cyl(2.05, 1.0, 'x', -37.8, y0, 0, silver);
  cyl(2.05, 8.0, 'x', -24, y0, 0, skin);        // 曙光号功能货舱
  cyl(2.1, 0.9, 'x', -28.2, y0, 0, tape);
  cyl(2.15, 5.6, 'x', -16, y0, 0, skin);        // 团结号节点舱
  cyl(2.2, 8.6, 'x', -4.5, y0, 0, skin);        // 命运号实验舱
  cyl(2.24, 0.9, 'x', -8.8, y0, 0, tape);
  cyl(2.24, 0.9, 'x', -0.2, y0, 0, tape);
  cyl(2.15, 6.2, 'x', 5.5, y0, 0, skin);        // 和谐号节点舱
  cyl(2.1, 5.4, 'x', 12.5, y0, 0, skin);        // 宁静号节点舱
  sph(1.5, 12.5, y0 - 2.4, 0, silver, 1, 0.85, 1);   // 穹顶舱
  cyl(2.2, 7.0, 'z', 5.5, y0, 6.0, skin);       // 哥伦布舱
  sph(2.2, 5.5, y0, 9.6, skin, 1, 1, 0.55);
  cyl(2.2, 11.0, 'z', 5.5, y0, -9.0, skin);     // 希望号实验舱
  sph(2.2, 5.5, y0, -14.6, skin, 1, 1, 0.5);
  cyl(1.9, 5.6, 'z', -16, y0, 5.0, silver);     // 寻求号气闸
  cyl(1.35, 7.2, 'x', -41.5, y0, 0, dark);      // 联盟号飞船
  cyl(1.42, 0.8, 'x', -38.2, y0, 0, gold);

  /* 桁架—舱段连接梁 */
  [-16, -4.5, 5.5, 12.5].forEach(x => box(1.0, 1.6, 1.0, x, -2.4, 0, frame));

  /* ---------- 机械臂 Canadarm2 ---------- */
  sph(0.55, -6, 2.7, 1.6, frame);
  box(8, 0.42, 0.42, -1.6, 2.7, 1.6, frame);
  sph(0.44, 2.6, 2.7, 1.6, frame);
  box(0.4, 6.2, 0.4, 2.6, 5.6, 1.6, frame);
  sph(0.4, 2.6, 8.8, 1.6, frame);
  box(5.4, 0.36, 0.36, 5.2, 8.8, 1.6, frame);

  /* ---------- 细节：天线 / 扶手 ---------- */
  const dish = new THREE.Mesh(new THREE.ConeGeometry(0.9, 0.5, 18, 1, true), frame);
  dish.rotation.x = Math.PI / 2;
  dish.position.set(20, 3.0, 0);
  g.add(dish);
  for (let x = -34; x <= 34; x += 12) box(0.12, 0.12, 5.2, x, 2.42, 0, silver);

  return g;
}
