# omi-ai

<p align="center">
  <strong>面向 <a href="https://github.com/BasedHardware/omi">BasedHardware/omi</a> 的独立社区自托管版：彻底告别 Firebase 与 Pinecone，一键 Docker 部署的 Java 25 / ONNX 后端与零 Firebase 轻量 Flutter BLE 伴生端（支持 Omi 吊坠与 Omi Glass）。</strong>
</p>

<p align="center">
  <a href="README.md">English</a> | <a href="README_CN.md">简体中文</a>
</p>

<p align="center">
  <img alt="Java 25" src="https://img.shields.io/badge/Java-25-orange?logo=openjdk" />
  <img alt="Spring Boot 4.2" src="https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?logo=springboot" />
  <img alt="Flutter" src="https://img.shields.io/badge/伴生端-Flutter%20BLE-02569B?logo=flutter" />
  <img alt="Qdrant" src="https://img.shields.io/badge/Vector%20DB-Qdrant-DC244C" />
  <img alt="License MIT" src="https://img.shields.io/badge/License-MIT-blue" />
</p>

---

> **社区独立版声明**：`omi-ai` 是面向 [BasedHardware/omi](https://github.com/BasedHardware/omi) 开源穿戴硬件与协议打造的**独立社区自托管版（Community / Independent Self-Hosted Edition）**，非官方隶属项目。  
> **项目状态**：当前处于仓库骨架与协议对齐阶段，后端与 Flutter 伴生端代码正在持续构建中，欢迎 Star / Watch 关注后续版本发布。

## 为什么需要 `omi-ai`？

[BasedHardware/omi](https://github.com/BasedHardware/omi) 构建了极其优秀的开源 AI 穿戴硬件生态（Omi 吊坠、ESP32-S3 Omi Glass 及百元 DIY 硬件）。但在国内网络环境、家庭私有服务器或注重数据主权的团队中自托管官方 Python 后端时，长期存在三大痛点：

1. **云服务强绑定**：官方默认后端深度依赖 **Firebase Auth / Firestore**、仅支持云端托管的 **Pinecone** 向量库，以及海外云 ASR（**Deepgram**），国内网络极难直接跑通，海外极客也面临多套云账号与账单负担。
2. **官方客户端硬编码地址且依赖沉重**：官方移动端默认强绑 `api.omi.me` 与 Firebase，切换私有地址往往需要自行修改庞大客户端源码并重新签名打包。
3. **缺少生产级多用户与复盘工作台**：缺少开箱即用的离线 ONNX 语音/声纹识别、国产大模型与本地 Ollama 无缝接入，以及带波形回放和文档对照的桌面 Web 记忆工作台。

`omi-ai` 基于 **Java 25 + Spring Boot 4.2 + ONNX Runtime + Qdrant + Vue 3** 打造 **100% 独立自包含、本地可控的自托管后端**（单仓零私有依赖，克隆即可直接编译部署），并配套 **Android 优先、零 Firebase 的轻量 Flutter BLE 伴生 App（`mobile-ble/`）**——在 Android 真机与 ESP32-S3 硬件上实测锁屏后台 BLE 音频流保活、自由填写私有服务端 URL，并在 GitHub Releases 直接分发预编译 Android APK（iOS 侧通过开源 GitHub Actions CI 保持编译校验，社区可自行签名构建）。

### 与官方后端核心对比

| 对比维度 | 官方 Omi Python 后端 | `omi-ai`（独立社区自托管版） |
|---|---|---|
| **鉴权与主数据库** | Firebase Auth + Firestore | **MySQL 8.4 / PostgreSQL + 自建 JWT**（零 Google Cloud 依赖） |
| **向量记忆检索** | Pinecone（仅云托管） | **Qdrant**（纯本地 Docker 容器） |
| **语音识别与声纹** | Deepgram / Speechmatics 云服务 | **本地 Sherpa-ONNX / 国内及 OpenAI 兼容云 ASR + 本地 ONNX 声纹标人** |
| **大模型生态** | 偏重 OpenAI | **原生支持 OpenAI 兼容接口、DeepSeek、通义百炼、火山方舟、Ollama / vLLM** |
| **移动端伴生端** | 绑定 Firebase 且硬编码 `api.omi.me` | **Android 优先零 Firebase Flutter BLE 伴生端（锁屏保活 + Release 预编译 APK；iOS 提供 CI 编译校验）** |
| **Web 记忆工作台** | 极简界面 | **三栏工作台：时间轴 + 波形联动转写 + 待办与文档参考面板** |
| **编译与部署** | 多云密钥 + Firebase 模拟器 | **单仓 100% 独立自包含编译 + 单条 `docker compose up -d`（国内直连与局域网离线友好）** |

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
        BLE["mobile-ble (零 Firebase Flutter BLE)\n锁屏后台保活 + 自定义 WS 地址"]
    end

    subgraph Backend["omi-ai (Java 25 + Spring Boot 4.2)"]
        WS["/v4/listen WebSocket 接入层\nOpus/PCM16 解码与缓冲"]
        AUDIO["本地 ONNX 语音管线\nVAD + 流式 ASR + 声纹标人"]
        MEM["记忆与待办抽取引擎\n大模型 (国产云 / Ollama) + Qdrant"]
        VIS["Omi Glass 图像接收器\nJPEG 分片重组 + 场景标注"]
        WEB["Vue 3.5 三栏工作台\n原声波形定位 + 语义检索 + 文档对照"]
    end

    subgraph Storage["100% 本地数据存储"]
        DB[("MySQL 8.4")]
        RD[("Redis 7.4")]
        QD[("Qdrant")]
    end

    P & G & DIY -->|BLE GATT 通知| BLE
    BLE -->|WSS /v4/listen 与 REST| WS
    BLE -->|JPEG 图像帧| VIS
    WS --> AUDIO --> MEM
    VIS --> MEM
    MEM <--> DB & RD & QD
    WEB <--> Backend
```

完整协议规范（BLE GATT UUID、音频编码 ID、锁屏后台 BLE 保活、Omi Glass JPEG 分片格式与 `/v4/listen` 接口契约）请参阅 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

---

## 规划特性

- [ ] **零云依赖核心栈**：用 MySQL 8.4 + Redis 7.4 + Qdrant + JWT 完整替代 Firebase Auth、Firestore 与 Pinecone。
- [ ] **兼容 Omi `/v4/listen` 协议**：原生支持 `pcm16`、`pcm8`、`mulaw`、`opus`（16 kHz 单声道）实时流式接入。
- [ ] **Android 优先零 Firebase 轻量 Flutter BLE 伴生端（`mobile-ble/`）**：基于 Android 真机与 ESP32-S3 硬件实测，支持 Android Foreground Service 锁屏后台保活、自定义私有地址、本地 JWT 登录、断网环形缓存续传，并在 GitHub Releases 分发预编译 Android APK（iOS 侧保留开源 GitHub Actions 无签名编译校验）。
- [ ] **本地优先语音与声纹管线**：纯 CPU ONNX VAD、流式 ASR（Sherpa-ONNX 或国内外云厂商切换）与声纹识别（匿名说话人自动聚类与一键改真名）。
- [ ] **三栏记忆与会议工作台（`web/`）**：左侧时间轴、中间带说话人标签的转写文本与 `wavesurfer.js` 点击回听原声、右侧待办清单与 PDF 文档对照，支持跨会话语义问答。
- [ ] **Omi Glass 视觉记忆接入**：支持 BLE 图像分片重组（`19b10005` / `19b10006`）与多模态场景检索。
- [ ] **幂等离线同步恢复队列**：针对弱网与蓝牙断连后的离线录音回传，避免任务卡死在待处理状态。

---

## 硬件兼容列表

| 设备型号 | 主控芯片 | 传输协议 | 规划阶段 |
|---|---|---|---|
| **Omi 吊坠 / DevKit / CV1** | Nordic nRF52840 (Zephyr) | BLE GATT (`19b10000-...`) | v0.1 |
| **Omi Glass / ESP32-S3** | ESP32-S3（可选摄像头） | BLE 音频 + JPEG (`19b10005`) | 主力实测目标 (v0.1/v0.2) |
| **百元 DIY 吊坠 (Seeed XIAO BLE Sense)** | nRF52840 | BLE GATT (`19b10000-...`) | v0.1 |
| **浏览器 / 桌面麦克风** | 全平台 | 直连 WebSocket `/v4/listen` | v0.1 |

---

## 快速开始（Docker Compose）

> 说明：以下为自托管编排模板，首个可运行镜像与预编译 Flutter 伴生端 APK 将于 `v0.1.0` 同步发布。

```bash
git clone https://github.com/joey-zhou/omi-ai.git
cd omi-ai
cp .env.example .env
# 编辑 .env 配置大模型与语音服务商（或开启纯本地 Ollama / Sherpa-ONNX）
docker compose up -d
```

启动后访问：
- Web 记忆工作台：`http://localhost:8080`
- 实时音频流接入地址：`ws://localhost:8080/v4/listen`
- Qdrant 向量控制台：`http://localhost:6333/dashboard`

---

## 目录结构

```text
omi-ai/
├── server/                 # 独立自包含 Java 25 + Spring Boot 4.2 后端（零私有依赖）
├── mobile-ble/             # Android 优先零 Firebase Flutter BLE 伴生端（Release APK + iOS CI 校验）
├── web/                    # Vue 3.5 + TypeScript 三栏记忆工作台
├── docs/
│   └── ARCHITECTURE.md     # 协议规范、GATT UUID 与系统架构说明
├── docker-compose.yml      # 一键自托管编排（MySQL + Redis + Qdrant + omi-ai）
├── .env.example            # 环境变量配置模板
└── LICENSE                 # MIT 开源协议
```

---

## 路线图

- **v0.1（核心自托管闭环）**：单仓自包含零云依赖鉴权/数据库/Qdrant、`/v4/listen` Opus/PCM 流式转写、国内外模型接入，以及 Android 优先零 Firebase Flutter BLE 伴生端（Android + ESP32-S3 真机实测 + Release 预编译 APK + iOS CI 编译校验）。
- **v0.2（声纹与三栏工作台）**：本地声纹识别与聚类、三栏原声波形复盘台、待办抽取以及 Omi Glass 视觉帧接入。
- **v0.3（弱网恢复与会议室扩展）**：幂等离线录音同步队列、多用户团队空间，以及可选的桌面 USB 多麦阵列（如 ReSpeaker XVF3800）会议室远场接入模式。

---

## 致谢与协议

- 致敬上游开源穿戴硬件与固件社区 [BasedHardware/omi](https://github.com/BasedHardware/omi)。
- 本项目基于 [MIT License](LICENSE) 开源。
