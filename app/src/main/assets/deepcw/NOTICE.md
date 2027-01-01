CW 解码器（CW AI Decoder for Android）
Copyright (C) 2026 BG4ICC

本软件包含以下第三方组件：

1. DeepCW 神经网络模型（权重）
   https://github.com/e04/deepcw-engine
   License: MIT License（Copyright (c) 2026 e04）
   本目录 model.onnx、model.onnx.json 来自该项目。
   上游另有可选的 ednet.onnx（影子纠错网络），本产品未集成、未随包分发。

1b. 引擎移植脚本与 Worker
   https://github.com/BI1GHP/cw-decoder-android
   License: AGPL-3.0-only（Copyright (C) 2026 BG4ICC）
   本目录 dcwpre.js / dcwlm.js / dcwworker.js 为该项目实现的移植与扩展。

2. ONNX Runtime Web
   https://github.com/microsoft/onnxruntime
   License: MIT
   本仓库 deepcw/ 目录下的 ort.wasm.min.js、ort-wasm-simd-threaded.mjs、
   ort-wasm-simd-threaded.wasm 来自该项目。

3. CWNET / KEYNET 键控/纠错网络权重（内嵌于 dcwlm.js）
   为 CW AI Decoder for Android 作者 BG4ICC 训练，随该项目以 AGPL-3.0-only 发布。

---

## 本产品分发说明（蛤蟆HAM宝典 · CW解码器）

本目录中的 DeepCW 模型与引擎脚本来自：
- CW AI Decoder for Android：https://github.com/BI1GHP/cw-decoder-android （Copyright (C) 2026 BG4ICC，AGPL-3.0-only）
- DeepCW 引擎上游：https://github.com/e04/deepcw-engine （MIT License，Copyright (c) 2026 e04）
- ONNX Runtime Web：https://github.com/microsoft/onnxruntime （MIT License）

本产品（蛤蟆HAM宝典）完整对应源码公开于：
- https://github.com/BI1GHP/wuxiandianbaibaoxiang
- https://gitee.com/BI1GHP/wuxiandianbaibaoxiang

本目录文件按 GNU AGPL-3.0-only 提供，许可证全文见 LICENSE.AGPL。音频与解码均在本地完成，不上传任何音频数据。
