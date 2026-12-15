# omi-ai

<p align="center">
  <strong>面向 <a href="https://github.com/BasedHardware/omi">BasedHardware/omi</a> 的独立社区自托管版：彻底告别 Firebase 与 Pinecone，一条命令 Docker 部署的 Java 25 / ONNX 后端、Vue 3.5 三栏波形文档工作台与零 Firebase 轻量 Flutter BLE 伴生端（支持 Omi 吊坠与 Omi Glass）。</strong>
</p>

<p align="center">
  <a href="README.md">English</a> | <a href="README_CN.md">简体中文</a>
</p>

<p align="center">
  <a href="https://github.com/joey-zhou/omi-ai/releases"><img alt="Release" src="https://img.shields.io/github/v/release/joey-zhou/omi-ai?include_prereleases&color=1d63ed" /></a>
  <a href="https://github.com/joey-zhou/omi-ai/actions"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/joey-zhou/omi-ai/ci.yml?branch=main&label=CI" /></a>
  <img alt="Java 25" src="https://img.shields.io/badge/Java-25-orange?logo=openjdk" />
  <img alt="Spring Boot 4.2" src="https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?logo=springboot" />
  <img alt="Vue 3.5" src="https://img.shields.io/badge/Web-Vue%203.5-4FC08D?logo=vuedotjs" />
  <img alt="Flutter" src="https://img.shields.io/badge/伴生端-Flutter%20BLE-02569B?logo=flutter" />
  <img alt="Qdrant" src="https://img.shields.io/badge/Vector%20DB-Qdrant-DC244C" />
  <img alt="License MIT" src="https://img.shields.io/badge/License-MIT-blue" />
</p>

<p align="center">
  <img src="docs/assets/omi-ai-demo.gif" alt="omi-ai 15 秒功能演示：Docker 一键启动、零 Firebase Android BLE 伴生端、Vue 3.5 三栏波形工作台与 Qdrant 跨模态记忆检索" width="100%" />
</p>

---

> **社区独立版声明**：`omi-ai` 是面向 [BasedHardware/omi](https://github.com/BasedHardware/omi) 开源穿戴硬件与协议打造的**独立社区自托管版（Community / Independent Self-Hosted Edition）**，非官方隶属项目。  
> **`v0.1.0` 现已发布**：开箱即用的多阶段 Docker Compose 全栈编排（MySQL 8.4 + Redis 7.4 + Qdrant + Java 25 后端 + Vue 3.5 三栏工作台）与预编译零 Firebase Android APK 均可在 [GitHub Releases](https://github.com/joey-zhou/omi-ai/releases) 直接获取。

## 为什么需要 `omi-ai`？

[BasedHardware/omi](https://github.com/BasedHardware/omi) 构建了极佳的开源 AI 穿戴硬件生态（Omi 吊坠、ESP32-S3 Omi Glass 及百元 DIY 硬件）。但在国内网络环境、家庭私有服务器或注重数据主权的团队中自托管官方 Python 后端时，长期存在三大痛点：

1. **云服务强绑定**：官方后端强依赖 **Firebase Auth / Firestore**、仅云端托管的 **Pinecone** 以及海外云 ASR（**Deepgram**），国内网络极难直接跑通，海外极客也面临多套云账号与账单负担。
2. **官方客户端硬编码地址且体积沉重**：官方移动端默认绑定 `api.omi.me` 与 Firebase，切换私有节点需要修改庞大工程并重新签名构建。
3. **缺少本地声纹与桌面复盘工作台**：缺少开箱即用的纯 CPU 本地声纹标人、点击转写跳转原声波形、会议 PDF 预览与联合检索，以及弱网断连后的幂等续传恢复机制。

`omi-ai` 用 **100% 单仓独立自包含的 MIT 开源方案** 一次解决上述痛点——零私有依赖、零 Firebase、零 Pinecone、零 AGPL 模型。

### 与官方后端核心对比

| 对比维度 | 官方 Omi Python 后端 | `omi-ai`（独立社区自托管版） |
|---|---|---|
| **鉴权与主数据库** | Firebase Auth + Firestore | **MySQL 8.4 + 自建 HS256 JWT**（零 Google Cloud 依赖） |
| **向量记忆检索** | Pinecone（仅云托管） | **Qdrant**（100% 本地 Docker 容器） |
| **语音识别与声纹** | Deepgram / Speechmatics 云服务 | **纯 CPU 本地 Sherpa-ONNX / 云 ASR SPI + 本地声纹标人（`Whiten + AS-Norm`）** |
| **大模型生态** | 偏重 OpenAI | **原生支持 OpenAI 兼容接口、DeepSeek、通义百炼、火山方舟、Ollama / vLLM** |
| **移动端伴生端** | 绑定 Firebase 且硬编码 `api.omi.me` | **Android 优先零 Firebase Flutter BLE 伴生端（锁屏保活 + Release 预编译 APK；iOS CI 编检）** |
| **Web 记忆工作台** | 极简界面 | **Vue 3.5 三栏工作台：时间轴/搜索 + WaveSurfer 点击跳原声 + 说话人改名回写 + 待办 + 纯 Apache-2.0 PDFBox/PDF.js 预览** |
| **Omi Glass 视觉帧** | 绑定云端图像流程 | **BLE `19b10005` / `19b10006` JPEG 分片重组 + `POST /v1/vision/frames` 落盘与 Qdrant 索引** |
| **离线录音续传** | 偶发卡在 `Uploaded · processing` | **`(deviceId, sequenceId)` 幂等队列 + Redis 租约自动恢复状态机** |

---

## 实机效果预览

### Vue 3.5 三栏记忆、原声波形与 PDF 复盘工作台

<p align="center">
  <img src="docs/assets/web-workspace.png" alt="Vue 3.5 三栏记忆工作台：左侧时间轴检索、中间 WaveSurfer 原声波形与多说话人改名及 Omi Glass 视觉帧、右侧摘要待办与本地 PDF.js 预览" width="100%" />
</p>

### Android 优先零 Firebase Flutter BLE 伴生端（`mobile-ble/`）

<p align="center">
  <img src="docs/assets/mobile-companion.png" alt="零 Firebase Android BLE 伴生端：实时 /v4/listen 字幕流、后台锁屏保活与记忆记录列表" width="100%" />
</p>

---

## 30 秒快速开始（Docker Compose 一键部署）

无需在宿主机预装 JDK、Maven 或 Node，后端与前端均采用多阶段容器化自动构建：

```bash
git clone https://github.com/joey-zhou/omi-ai.git
cd omi-ai
cp .env.example .env
# 按需编辑 .env 配置大模型 / 语音服务 API Key，或直接零配置本地运行
docker compose up -d
```

启动完成后访问：
- **Web 三栏记忆工作台**：`http://localhost:3000`（默认本地账号：`admin` / `omi123456`）
- **后端 REST 与实时音频流**：`http://localhost:8080`（`ws://localhost:8080/v4/listen`）
- **Qdrant 向量控制台**：`http://localhost:6333/dashboard`

### 无硬件端到端回归脚本

仅依赖 Python 标准库，支持 `pcm16` / `pcm8` / `mulaw16` / `mulaw8` 及任意本地 WAV 音频验证实时转写、幂等离线同步与 Qdrant 问答：

```bash
python scripts/simulate_omi_ws.py --base-url http://127.0.0.1:8080 --codec pcm16
```

### Android 伴生端 3 步连接指南

1. 前往 [GitHub Releases](https://github.com/joey-zhou/omi-ai/releases) 下载预编译 **`omi-ai-companion-v0.1.0.apk`** 并安装到手机。
2. 打开「我的」页，填写私有后端地址（如 `http://192.168.x.x:8080`），用 `admin` / `omi123456` 登录或注册新账号。
3. 切回「设备」页扫描连接 Omi 吊坠 / Omi Glass / ESP32-S3（BLE GATT `19b10000-...`），或点击「模拟录制」无硬件体验全流程。

---

## 系统架构

```mermaid
flowchart LR
    subgraph Hardware["Omi 兼容硬件"]
        P["Omi 吊坠 / CV1 (nRF)"]
        G["Omi Glass (ESP32-S3)"]
        DIY["DIY Seeed XIAO BLE Sense"]
    end

    subgraph Relay["手机 / 边缘中继端"]
        BLE["mobile-ble (零 Firebase Flutter BLE)\nAndroid 前台服务保活 + 自定义 WS 地址"]
    end

    subgraph Backend["omi-ai (Java 25 + Spring Boot 4.2)"]
        WS["/v4/listen WebSocket 接入层\nPCM / Mu-law / Opus -> 16kHz PCM"]
        AUDIO["本地 CPU ONNX 管线\nSilero VAD + ASR SPI + 声纹标人 (Whiten + AS-Norm)"]
        MEM["记忆与待办抽取引擎\nSpring AI 2.1 (国产云 / Ollama) + Qdrant"]
        VIS["Omi Glass 与文档引擎\nJPEG 视觉帧 + Apache PDFBox (Apache-2.0)"]
        WEB["Vue 3.5 三栏工作台 (:3000)\n原声波形定位 + 改名回写 + PDF.js"]
    end

    subgraph Storage["100% 本地数据存储"]
        DB[("MySQL 8.4")]
        RD[("Redis 7.4")]
        QD[("Qdrant")]
    end

    P & G & DIY -->|BLE GATT 19b10001 / 19b10005| BLE
    BLE -->|WS /v4/listen 与 REST| WS
    BLE -->|POST /v1/vision/frames| VIS
    WS --> AUDIO --> MEM
    VIS --> MEM
    MEM <--> DB & RD & QD
    WEB <--> Backend
```

完整协议细节（BLE GATT UUID、编码 ID `0/1/10/11/20`、Omi Glass `0xFF 0xFF` 图像分片与 `/v4/listen` 协议契约）请参阅 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

---

## 已交付特性（`v0.1.0`）

- [x] **零云依赖核心栈**：MySQL 8.4 + Flyway 迁移 + Redis 7.4 + Qdrant + 本地 HS256 JWT（彻底移除 Firebase 与 Pinecone）。
- [x] **兼容 Omi `/v4/listen` 实时流协议**：支持 `pcm16`、`pcm8`、`mulaw16`、`mulaw8` 及纯 Java `opus`（Concentus）解码归一化。
- [x] **本地 CPU 声纹标人与历史回写**：有界推理线程池运行洁净许可 ONNX 声纹模型（`ERes2NetV2` 兼容）与 `Whiten + AS-Norm` 校准打分，自动区分已知声纹与匿名聚类（`Speaker A/B`），一键改名自动回写本会话、历史匿名片段与 Qdrant 向量标签。
- [x] **Vue 3.5 三栏记忆与文档工作台（`web/`）**：日期/设备/关键词时间轴筛选 + Qdrant 全局语义搜索；`wavesurfer.js` HTTP 206 分片原声波形点击跳转；多说话人区分配色改名弹窗；Omi Glass 视觉帧缩略图与灯箱；底部跨会话 Qdrant 问答；交互式待办清单；纯 Apache-2.0 **Apache PDFBox + PDF.js** 本地预览与索引（零 AGPL 模型）。
- [x] **Android 优先零 Firebase Flutter BLE 伴生端（`mobile-ble/`）**：直连 `flutter_blue_plus` GATT 音频与 Omi Glass `19b10005`/`19b10006` 图像分片重组、Android 前台服务锁屏保活、断网环形缓存幂等续传、Release 预编译 APK 直发及 iOS `--no-codesign` CI 编译校验。
- [x] **防卡死离线同步恢复队列**：基于 `(deviceId, sequenceId)` 幂等去重与 Redis 租约超时自动恢复，根治离线录音卡在 `Uploaded · processing` 状态。

---

## 硬件兼容列表

| 设备型号 | 主控芯片 | 传输协议 | 支持状态 |
|---|---|---|---|
| **Omi 吊坠 / DevKit / CV1** | Nordic nRF52840 (Zephyr) | BLE GATT (`19b10000-...`, Opus / PCM / Mu-law) | 已支持 (`v0.1.0`) |
| **Omi Glass / ESP32-S3** | ESP32-S3（可选摄像头） | BLE 音频 + JPEG (`19b10005` / `19b10006`) | 已支持 (`v0.1.0`) |
| **百元 DIY 吊坠 (Seeed XIAO BLE Sense)** | nRF52840 | BLE GATT (`19b10000-...`) | 已支持 (`v0.1.0`) |
| **无硬件模拟 / 本地 WAV 输入** | 全平台 | 直连 WebSocket `/v4/listen` (`scripts/simulate_omi_ws.py`) | 已验证 (`v0.1.0`) |

---

## 目录结构

```text
omi-ai/
├── server/                 # 独立自包含 Java 25 + Spring Boot 4.2 + Spring AI 2.1 后端
│   └── src/main/java/.../
│       ├── adapter/omi/    # 隔离 /v4/listen WS、音频编解码归一化与 Omi Glass 视觉接口
│       ├── audio/          # VAD、ASR SPI、本地 CPU 声纹引擎（Whiten + AS-Norm）
│       ├── memory/         # MySQL/Qdrant 落库、RAG 网关与幂等离线同步队列
│       ├── workspace/      # 三栏时间轴、HTTP 206 音频流与 Apache PDFBox 附件抽取
│       └── security/       # 本地 HS256 JWT 与多用户隔离
├── web/                    # Vue 3.5 + TypeScript + Ant Design Vue + WaveSurfer.js + PDF.js
├── mobile-ble/             # Android 优先零 Firebase Flutter BLE 伴生端（MIT / BSD-3 依赖）
├── scripts/                # 零依赖 Python /v4/listen 端到端音频模拟脚本
├── docs/
│   ├── ARCHITECTURE.md     # 协议规范、GATT UUID 与模块边界说明
│   └── assets/             # 首屏演示 GIF 与实机界面预览图
├── docker-compose.yml      # 一键自托管编排（MySQL + Redis + Qdrant + 后端 + Web）
├── .env.example            # 环境变量配置模板
└── LICENSE                 # MIT 开源协议
```

---

## 路线图

- **`v0.1.0`（已发布）**：零云依赖后端、`/v4/listen` 多编码流式转写、幂等离线同步、本地 CPU 声纹聚类与历史回写、Vue 3.5 三栏波形与 PDF 工作台、Omi Glass 视觉帧及零 Firebase Android Release APK。
- **`v0.2`（洁净许可开源小模型增强）**：一键挂载 Apache-2.0 双语声学判停、洁净叠声分离与多信道声纹 ONNX 权重包。
- **`v0.3`（会议室空间音频与团队协作）**：现货 USB 多麦阵列（如 `ReSpeaker XVF3800` 360° DOA 方位角与声纹融合）、团队共享记忆空间与 Markdown / Obsidian 同步导出。

---

## 致谢与开源协议

- 致敬上游开源穿戴硬件与固件社区 [BasedHardware/omi](https://github.com/BasedHardware/omi)。
- 本项目基于 [MIT License](LICENSE) 开源。
