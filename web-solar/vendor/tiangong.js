import * as THREE from 'three';

function fallbackModuleTexture() {
  var c = document.createElement('canvas');
  c.width = 256; c.height = 128;
  var x = c.getContext('2d');
  x.fillStyle = '#dfe5ec'; x.fillRect(0, 0, 256, 128);
  var g = x.createLinearGradient(0, 0, 0, 128);
  g.addColorStop(0, 'rgba(255,255,255,.55)');
  g.addColorStop(0.5, 'rgba(200,210,222,0)');
  g.addColorStop(1, 'rgba(120,135,152,.4)');
  x.fillStyle = g; x.fillRect(0, 0, 256, 128);
  x.strokeStyle = 'rgba(120,135,152,.55)'; x.lineWidth = 2;
  for (var i = 0; i <= 256; i += 42) {
    x.beginPath(); x.moveTo(i, 0); x.lineTo(i, 128); x.stroke();
  }
  x.fillStyle = 'rgba(90,105,125,.5)';
  for (var j = 0; j < 6; j++) x.fillRect(18 + j * 40, 54, 16, 12);
  var t = new THREE.CanvasTexture(c);
  t.wrapS = THREE.RepeatWrapping;
  t.wrapT = THREE.ClampToEdgeWrapping;
  return t;
}

function fallbackPanelTexture() {
  var c = document.createElement('canvas');
  c.width = 128; c.height = 128;
  var x = c.getContext('2d');
  x.fillStyle = '#0f1b36'; x.fillRect(0, 0, 128, 128);
  for (var row = 0; row < 4; row++) {
    for (var col = 0; col < 8; col++) {
      x.fillStyle = (row + col) % 2 ? '#16274d' : '#1a2d58';
      x.fillRect(col * 16 + 1, row * 32 + 1, 14, 30);
    }
  }
  x.strokeStyle = 'rgba(140,170,220,.4)'; x.lineWidth = 1;
  for (var i = 0; i <= 128; i += 16) {
    x.beginPath(); x.moveTo(i + 0.5, 0); x.lineTo(i + 0.5, 128); x.stroke();
  }
  for (var j = 0; j <= 128; j += 32) {
    x.beginPath(); x.moveTo(0, j + 0.5); x.lineTo(128, j + 0.5); x.stroke();
  }
  var t = new THREE.CanvasTexture(c);
  t.wrapS = THREE.RepeatWrapping;
  t.wrapT = THREE.RepeatWrapping;
  return t;
}

function cropTexture(img, sx, sy, sw, sh, tw, th, grid) {
  var c = document.createElement('canvas');
  c.width = tw; c.height = th;
  var x = c.getContext('2d');
  try { x.drawImage(img, sx, sy, sw, sh, 0, 0, tw, th); } catch (e) { /* ignore */ }
  if (grid) {
    x.strokeStyle = 'rgba(130,160,210,.35)'; x.lineWidth = 1;
    for (var i = 0; i <= tw; i += 16) {
      x.beginPath(); x.moveTo(i + 0.5, 0); x.lineTo(i + 0.5, th); x.stroke();
    }
    for (var j = 0; j <= th; j += 16) {
      x.beginPath(); x.moveTo(0, j + 0.5); x.lineTo(tw, j + 0.5); x.stroke();
    }
  }
  var t = new THREE.CanvasTexture(c);
  t.wrapS = THREE.RepeatWrapping;
  t.wrapT = THREE.RepeatWrapping;
  t.colorSpace = THREE.SRGBColorSpace;
  return t;
}

/** 加载图片并缩放到指定纹理尺寸，onload 后回调（失败保留程序化纹理） */
function loadTextureImage(url, apply, tw, th, grid) {
  var img = new Image();
  img.onload = function () {
    try {
      apply(img, cropTexture(img, 0, 0, img.width, img.height, tw, th, grid));
    } catch (e) { /* ignore */ }
  };
  img.src = url;
}

/* ---------- 天宫涂装用程序化贴图 ---------- */

function canvasTexture(w, h, draw, repeat) {
  var c = document.createElement('canvas');
  c.width = w; c.height = h;
  var x = c.getContext('2d');
  draw(x, w, h);
  var t = new THREE.CanvasTexture(c);
  t.wrapS = THREE.RepeatWrapping;
  t.wrapT = THREE.RepeatWrapping;
  t.colorSpace = THREE.SRGBColorSpace;
  if (repeat) t.repeat.set(repeat[0], repeat[1]);
  return t;
}

/** 舱体冷白哑光蒙皮：细颗粒、低饱和、分块接缝与黑色热控带 */
function makeModuleSkinTexture() {
  return canvasTexture(512, 512, function (x, w, h) {
    x.fillStyle = '#d6dbe0';
    x.fillRect(0, 0, w, h);
    for (var i = 0; i < 1400; i++) {
      var g = 198 + Math.random() * 26;
      x.fillStyle = 'rgba(' + Math.round(g) + ',' + Math.round(g + 2) + ',' + Math.round(g + 5) + ',' + (0.05 + Math.random() * 0.08).toFixed(2) + ')';
      x.fillRect(Math.random() * w, Math.random() * h, 1 + Math.random() * 3, 1 + Math.random() * 3);
    }
    x.strokeStyle = 'rgba(122,134,148,.22)';
    x.lineWidth = 1;
    for (var y = 0; y <= h; y += 64) {
      x.beginPath(); x.moveTo(0, y + 0.5); x.lineTo(w, y + 0.5); x.stroke();
    }
    for (var xx = 0; xx <= w; xx += 128) {
      x.beginPath(); x.moveTo(xx + 0.5, 0); x.lineTo(xx + 0.5, h); x.stroke();
    }
    x.fillStyle = 'rgba(150,160,172,.26)';
    x.fillRect(340, 68, 62, 46);
    x.fillRect(176, 300, 54, 40);
    x.fillStyle = 'rgba(26,30,36,.82)';
    x.fillRect(0, 470, w, 10);
  }, [3, 1]);
}

/** 多层隔热膜 MLI：褶皱铝箔质感（银 / 金） */
function makeMliTexture(gold) {
  return canvasTexture(256, 256, function (x, w, h) {
    var base = gold ? [186, 152, 82] : [196, 204, 212];
    x.fillStyle = 'rgb(' + base.join(',') + ')';
    x.fillRect(0, 0, w, h);
    for (var i = 0; i < 300; i++) {
      var cx = Math.random() * w, cy = Math.random() * h, r = 5 + Math.random() * 17;
      var d = (Math.random() - 0.5) * 78;
      var c = [
        Math.max(30, Math.min(255, Math.round(base[0] + d))),
        Math.max(30, Math.min(255, Math.round(base[1] + d))),
        Math.max(30, Math.min(255, Math.round(base[2] + d)))
      ];
      x.beginPath();
      x.moveTo(cx + r, cy);
      x.lineTo(cx - r * 0.62, cy + r * 0.82);
      x.lineTo(cx - r * 0.4, cy - r * 0.9);
      x.closePath();
      x.fillStyle = 'rgba(' + c.join(',') + ',.58)';
      x.fill();
      x.strokeStyle = 'rgba(255,255,255,.11)';
      x.lineWidth = 0.6;
      x.stroke();
    }
    x.strokeStyle = 'rgba(52,54,58,.18)';
    for (var j = 0; j < 46; j++) {
      x.beginPath();
      x.moveTo(Math.random() * w, Math.random() * h);
      x.lineTo(Math.random() * w, Math.random() * h);
      x.stroke();
    }
  }, [2, 1]);
}

/** 太阳翼电池片：深蓝近黑 + 细密栅线；warm 仅叠加淡橙反光，不是固定橙色底 */
function makeSolarTexture(warm) {
  return canvasTexture(512, 512, function (x, w, h) {
    x.fillStyle = '#060b18';
    x.fillRect(0, 0, w, h);
    var cols = 8, rows = 16;
    var cw = w / cols, ch = h / rows;
    for (var r = 0; r < rows; r++) {
      for (var c = 0; c < cols; c++) {
        var v = (r + c) % 2 ? 12 : -3;
        x.fillStyle = 'rgb(' + (10 + Math.max(0, v)) + ',' + (20 + Math.max(0, v)) + ',' + (50 + Math.max(0, v)) + ')';
        x.fillRect(c * cw + 2, r * ch + 2, cw - 4, ch - 4);
        x.strokeStyle = 'rgba(118,150,204,.16)';
        x.lineWidth = 0.6;
        for (var k = 1; k < 6; k++) {
          var fy = r * ch + 2 + (ch - 4) * k / 6;
          x.beginPath(); x.moveTo(c * cw + 2, fy); x.lineTo(c * cw + cw - 2, fy); x.stroke();
        }
      }
    }
    x.strokeStyle = 'rgba(110,140,190,.4)';
    x.lineWidth = 1.2;
    for (var c2 = 0; c2 <= cols; c2++) {
      x.beginPath(); x.moveTo(c2 * cw, 0); x.lineTo(c2 * cw, h); x.stroke();
    }
    for (var r2 = 0; r2 <= rows; r2++) {
      x.beginPath(); x.moveTo(0, r2 * ch); x.lineTo(w, r2 * ch); x.stroke();
    }
    if (warm) {
      // 薄膜叠加的暖色反光，仅薄薄一层
      x.fillStyle = 'rgba(196,120,36,.08)';
      x.fillRect(0, 0, w, h);
    }
  });
}

/** 五星红旗：标准红底黄星，用作耐辐照特种涂层标识 */
function makeFlagTexture() {
  var c = document.createElement('canvas');
  c.width = 300; c.height = 200;
  var x = c.getContext('2d');
  x.fillStyle = '#de2910';
  x.fillRect(0, 0, 300, 200);
  function star(cx, cy, r) {
    x.beginPath();
    for (var i = 0; i < 5; i++) {
      var a = -Math.PI / 2 + i * 2 * Math.PI / 5;
      var b = a + Math.PI / 5;
      x.lineTo(cx + Math.cos(a) * r, cy + Math.sin(a) * r);
      x.lineTo(cx + Math.cos(b) * r * 0.42, cy + Math.sin(b) * r * 0.42);
    }
    x.closePath();
    x.fillStyle = '#ffde00';
    x.fill();
  }
  star(50, 50, 30);
  star(100, 20, 10);
  star(120, 45, 10);
  star(120, 75, 10);
  star(100, 100, 10);
  var t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  return t;
}

/** 中国载人航天工程标识：航天蓝「中」字图形 + CMS */
function makeCmsTexture() {
  var c = document.createElement('canvas');
  c.width = 320; c.height = 190;
  var x = c.getContext('2d');
  x.clearRect(0, 0, 320, 190);
  x.strokeStyle = '#1f5fbf';
  x.lineWidth = 11;
  x.lineCap = 'round';
  x.beginPath();
  x.arc(160, 78, 48, Math.PI * 0.12, Math.PI * 1.82);
  x.stroke();
  x.fillStyle = '#1f5fbf';
  x.textAlign = 'center';
  x.textBaseline = 'middle';
  x.font = '700 52px "Microsoft YaHei","PingFang SC",sans-serif';
  x.fillText('中', 160, 80);
  x.font = '700 26px Arial,sans-serif';
  x.fillText('CMS', 160, 158);
  x.font = '500 15px "Microsoft YaHei",sans-serif';
  x.fillText('中国载人航天', 160, 182);
  var t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  return t;
}

/** 舱名文字（天和 / 问天 / 梦天） */
function makeNameTexture(text) {
  var c = document.createElement('canvas');
  c.width = 512; c.height = 128;
  var x = c.getContext('2d');
  x.clearRect(0, 0, 512, 128);
  x.font = '700 88px "Microsoft YaHei","PingFang SC",sans-serif';
  x.textAlign = 'center';
  x.textBaseline = 'middle';
  x.fillStyle = 'rgba(43,54,68,.92)';
  x.fillText(text, 256, 66);
  var t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  return t;
}

/** 舷窗：深色透光玻璃 + 金属灰边框 */
function makeWindowTexture() {
  var c = document.createElement('canvas');
  c.width = 160; c.height = 120;
  var x = c.getContext('2d');
  x.clearRect(0, 0, 160, 120);
  x.fillStyle = '#9aa3ad';
  x.beginPath();
  if (x.roundRect) x.roundRect(4, 4, 152, 112, 18);
  else x.rect(4, 4, 152, 112);
  x.fill();
  var g = x.createLinearGradient(20, 20, 140, 100);
  g.addColorStop(0, '#0b1826');
  g.addColorStop(0.55, '#0f2236');
  g.addColorStop(1, '#1d3a52');
  x.fillStyle = g;
  x.beginPath();
  if (x.roundRect) x.roundRect(13, 13, 134, 94, 12);
  else x.rect(13, 13, 134, 94);
  x.fill();
  x.strokeStyle = 'rgba(180,210,235,.28)';
  x.lineWidth = 3;
  x.beginPath();
  x.moveTo(26, 92); x.lineTo(80, 28);
  x.stroke();
  var t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  return t;
}

/** 舱外活动路径箭头 */
function makeEvaTexture() {
  var c = document.createElement('canvas');
  c.width = 128; c.height = 128;
  var x = c.getContext('2d');
  x.clearRect(0, 0, 128, 128);
  x.strokeStyle = 'rgba(245,248,252,.92)';
  x.fillStyle = 'rgba(245,248,252,.92)';
  x.lineWidth = 7;
  x.setLineDash([12, 9]);
  x.beginPath();
  x.moveTo(64, 112);
  x.lineTo(64, 46);
  x.stroke();
  x.setLineDash([]);
  x.beginPath();
  x.moveTo(64, 16);
  x.lineTo(94, 54);
  x.lineTo(34, 54);
  x.closePath();
  x.fill();
  x.font = '700 16px Arial';
  x.textAlign = 'center';
  x.fillText('EVA', 64, 128);
  var t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  return t;
}

/** 依据官方实拍涂装建模：冷白舱体 + 深灰资源舱 + MLI 隔热膜 + 太阳翼 + 标识 */
function createTiangongModel() {
  var g = new THREE.Group();
  var std = !!THREE.MeshStandardMaterial;
  function mat(opts) {
    return std ? new THREE.MeshStandardMaterial(opts) : new THREE.MeshPhongMaterial({
      color: opts.color != null ? opts.color : 0xffffff,
      map: opts.map || null,
      shininess: 20
    });
  }
  var moduleMat = mat({ map: makeModuleSkinTexture(), color: 0xffffff, roughness: 0.94, metalness: 0.04 });
  var panelMat = mat({ map: makeSolarTexture(false), color: 0xffffff, roughness: 0.42, metalness: 0.46 });
  var panelWarmMat = mat({ map: makeSolarTexture(true), color: 0xffffff, roughness: 0.4, metalness: 0.55, emissive: 0x2a1200, emissiveIntensity: 0.2 });
  var frameMat = mat({ color: 0xc3cbd3, roughness: 0.4, metalness: 0.55 });
  var silverMat = mat({ color: 0xb7c0c8, roughness: 0.34, metalness: 0.72 });
  var mliGoldMat = mat({ map: makeMliTexture(true), color: 0xffffff, roughness: 0.36, metalness: 0.72 });
  var mliSilverMat = mat({ map: makeMliTexture(false), color: 0xffffff, roughness: 0.32, metalness: 0.7 });
  var darkMat = mat({ color: 0x2d333b, roughness: 0.62, metalness: 0.5 });
  var blackTapeMat = mat({ color: 0x15181c, roughness: 0.86, metalness: 0.12 });
  var windowTex = makeWindowTexture();
  var flagTex = makeFlagTexture();
  var cmsTex = makeCmsTexture();

  function addCyl(r1, r2, len, axis, px, py, pz, m, seg) {
    var mesh = new THREE.Mesh(new THREE.CylinderGeometry(r1, r2, len, seg || 32, 1, false), m);
    if (axis === 'x') mesh.rotation.z = Math.PI / 2;
    else if (axis === 'z') mesh.rotation.x = Math.PI / 2;
    mesh.position.set(px, py, pz);
    g.add(mesh);
    return mesh;
  }
  function addBox(w, h, d, px, py, pz, m) {
    var mesh = new THREE.Mesh(new THREE.BoxGeometry(w, h, d), m);
    mesh.position.set(px, py, pz);
    g.add(mesh);
    return mesh;
  }
  function addSphere(r, px, py, pz, m, sx, sy, sz) {
    var mesh = new THREE.Mesh(new THREE.SphereGeometry(r, 26, 18), m);
    mesh.position.set(px, py, pz);
    if (sx != null) mesh.scale.set(sx, sy, sz);
    g.add(mesh);
    return mesh;
  }

  function addDecal(tex, w, h, px, py, pz, ry) {
    var mesh = new THREE.Mesh(new THREE.PlaneGeometry(w, h), new THREE.MeshStandardMaterial({
      map: tex, transparent: true, roughness: 0.55, metalness: 0.12,
      depthWrite: false, polygonOffset: true, polygonOffsetFactor: -2
    }));
    mesh.position.set(px, py, pz);
    if (ry) mesh.rotation.y = ry;
    g.add(mesh);
    return mesh;
  }

  // 天和核心舱：冷白哑光筒段 + 黑色热控带
  addCyl(2.1, 2.1, 12.6, 'x', -0.8, 0, 0, moduleMat, 40);
  addCyl(2.106, 2.106, 0.16, 'x', -5.2, 0, 0, blackTapeMat, 36);
  addCyl(2.106, 2.106, 0.16, 'x', -1.0, 0, 0, blackTapeMat, 36);
  addCyl(2.106, 2.106, 0.16, 'x', 3.0, 0, 0, blackTapeMat, 36);
  addCyl(2.02, 2.02, 0.9, 'x', -7.35, 0, 0, mliGoldMat, 36);
  // 资源舱：深灰金属 + 银/金 MLI 包覆 + 黑热控带
  addCyl(2.0, 2.0, 4.6, 'x', -10.1, 0, 0, darkMat, 36);
  addCyl(2.045, 2.045, 0.95, 'x', -9.2, 0, 0, mliSilverMat, 36);
  addCyl(2.045, 2.045, 0.85, 'x', -10.95, 0, 0, mliGoldMat, 36);
  addCyl(2.035, 2.035, 0.16, 'x', -8.1, 0, 0, blackTapeMat, 36);
  addCyl(2.035, 2.035, 0.16, 'x', -11.95, 0, 0, blackTapeMat, 36);
  addCyl(1.85, 1.35, 1.6, 'x', -13.2, 0, 0, darkMat, 32);
  addCyl(0.7, 0.7, 0.7, 'x', -14.2, 0, 0, blackTapeMat, 20);
  // 资源舱外挂管路 / 设备（MLI 包覆）
  addBox(2.6, 0.62, 0.62, -10.0, 1.55, 1.0, mliSilverMat);
  addBox(2.2, 0.55, 0.55, -10.2, -1.5, -1.0, mliGoldMat);
  addBox(0.72, 0.72, 2.2, -8.7, 1.35, 0, mliSilverMat);
  addBox(0.55, 0.55, 1.8, -11.6, -1.35, 0.6, mliGoldMat);
  // 尾部姿控喷口
  [[1.25, 0], [-1.25, 0], [0, 1.25], [0, -1.25]].forEach(function (o) {
    var t = new THREE.Mesh(new THREE.ConeGeometry(0.24, 0.7, 12), darkMat);
    t.rotation.z = Math.PI / 2;
    t.position.set(-14.7, o[0], o[1]);
    g.add(t);
  });

  // 节点舱 + 前对接口
  addSphere(2.32, 7.6, 0, 0, moduleMat);
  addCyl(1.5, 1.05, 2.2, 'x', 10.2, 0, 0, moduleMat, 30);
  addCyl(1.08, 1.08, 0.5, 'x', 11.4, 0, 0, mliGoldMat, 24);
  addCyl(0.86, 0.86, 1.0, 'x', 12.0, 0, 0, blackTapeMat, 20);

  // 问天 / 梦天实验舱
  [1, -1].forEach(function (sign) {
    addCyl(2.05, 2.05, 16.4, 'y', 2.4, 10.5 * sign, 0, moduleMat, 38);
    addCyl(2.06, 2.06, 0.7, 'y', 2.4, 2.6 * sign, 0, sign > 0 ? mliGoldMat : mliSilverMat, 32);
    addCyl(2.064, 2.064, 0.16, 'y', 2.4, 4.15 * sign, 0, blackTapeMat, 32);
    addSphere(2.05, 2.4, 18.75 * sign, 0, moduleMat, 1, 0.62, 1);
    addCyl(1.25, 1.25, 0.9, 'y', 2.4, 19.55 * sign, 0, frameMat, 26);
    // 实验舱侧向散热板
    addBox(0.12, 5.2, 2.8, 4.55, 10.5 * sign, 0, silverMat);
    // 舱外载荷小天线
    var dish = new THREE.Mesh(new THREE.ConeGeometry(0.55, 0.4, 18, 1, true), frameMat);
    dish.rotation.x = Math.PI / 2;
    dish.position.set(2.4, 16.6 * sign, 2.2);
    g.add(dish);
  });

  // 太阳翼：深蓝近黑电池片 + 银灰边框
  function wing(cx, cy, w, h, vertical, pm) {
    addBox(w, h, 0.14, cx, cy, 0, pm || panelMat);
    addBox(w * 1.015, 0.14, 0.2, cx, cy + h / 2, 0, frameMat);
    addBox(w * 1.015, 0.14, 0.2, cx, cy - h / 2, 0, frameMat);
    addBox(0.2, h * 1.015, 0.18, cx - w / 2, cy, 0, frameMat);
    addBox(0.2, h * 1.015, 0.18, cx + w / 2, cy, 0, frameMat);
    // 根部铰链
    if (vertical) {
      addCyl(0.16, 0.16, 0.9, 'y', cx, cy - h / 2 - 0.45, 0, mliGoldMat, 12);
    } else {
      addCyl(0.16, 0.16, 0.9, 'x', cx + w / 2 + 0.45, cy, 0, mliGoldMat, 12);
    }
  }
  // 上下实验舱太阳翼（梦天侧带橙色反光）
  [[2.4, 20.6], [2.4, -20.6]].forEach(function (pt) {
    var pm = pt[1] < 0 ? panelWarmMat : panelMat;
    wing(pt[0] - 7.7, pt[1], 11.6, 7.0, false, pm);
    wing(pt[0] + 7.7, pt[1], 11.6, 7.0, false, pm);
    addBox(4.4, 0.3, 0.3, pt[0], pt[1], 0, frameMat);
  });
  // 核心舱两端太阳翼（上下各一片）
  [[-14.8, 0], [13.4, 0]].forEach(function (pt) {
    wing(pt[0], pt[1] + 7.9, 7.0, 11.6, true);
    wing(pt[0], pt[1] - 7.9, 7.0, 11.6, true);
    addBox(0.3, 4.4, 0.3, pt[0], pt[1], 0, frameMat);
  });

  // 机械臂（两段 + 关节）
  addSphere(0.42, -3.2, 2.15, 1.2, frameMat);
  addBox(4.6, 0.3, 0.3, -5.4, 2.35, 1.2, frameMat);
  addSphere(0.36, -7.7, 2.55, 1.2, frameMat);
  addBox(0.3, 3.0, 0.3, -7.7, 4.05, 1.2, frameMat);
  addSphere(0.3, -7.7, 5.55, 1.2, frameMat);
  addBox(2.4, 0.28, 0.28, -6.5, 5.7, 1.2, frameMat);

  // 耐辐照标识涂层：五星红旗 / 载人航天标识 / 舱名 / 舷窗 / 出舱路径
  var nameTH = makeNameTexture('天和');
  var nameWT = makeNameTexture('问天');
  var nameMT = makeNameTexture('梦天');
  var evaTex = makeEvaTexture();
  addDecal(flagTex, 1.5, 1.0, -2.3, 0.8, 2.118, 0);
  addDecal(flagTex, 1.5, 1.0, -2.3, 0.8, -2.118, Math.PI);
  addDecal(cmsTex, 1.45, 0.86, 0.6, -0.85, 2.118, 0);
  addDecal(cmsTex, 1.45, 0.86, 0.6, -0.85, -2.118, Math.PI);
  addDecal(nameTH, 1.8, 0.45, 3.6, 1.05, 2.118, 0);
  addDecal(nameTH, 1.8, 0.45, 3.6, 1.05, -2.118, Math.PI);
  addDecal(windowTex, 0.8, 0.6, 4.4, -0.35, 2.118, 0);
  addDecal(windowTex, 0.8, 0.6, 4.4, -0.35, -2.118, Math.PI);
  addDecal(evaTex, 0.9, 0.9, 4.9, -1.35, 2.118, 0);
  // 实验舱舱名 / 舷窗 / 路径标记
  addDecal(nameWT, 1.9, 0.48, 2.4, 12.6, 2.068, 0);
  addDecal(nameWT, 1.9, 0.48, 2.4, 12.6, -2.068, Math.PI);
  addDecal(nameMT, 1.9, 0.48, 2.4, -12.6, 2.068, 0);
  addDecal(nameMT, 1.9, 0.48, 2.4, -12.6, -2.068, Math.PI);
  addDecal(windowTex, 0.7, 0.52, 2.4, 15.2, 2.068, 0);
  addDecal(windowTex, 0.7, 0.52, 2.4, -15.2, 2.068, 0);
  addDecal(evaTex, 0.8, 0.8, 2.4, 8.6, 2.068, 0);

  return g;
}

export { createTiangongModel };
