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
> **`v0.5.0` 现已发布**：新增 **Self-Hosted Profile 一键配置导出**（`GET /api/self-hosted/profile`）与**多设备本地重命名/标签**（`/v1/devices`，如“办公吊坠”“随身录音”），重构**结束优先流式增量摘要管线**（WebSocket + SSE `GET /v1/conversations/{id}/summary/stream` 边生成边推送摘要与待办，WAV/Qdrant/Sink 后置异步），并新增**可插拔 Memory Sink 开放记忆导出**（`/v1/memory-sinks`，支持带设备昵称与标签的 Obsidian Markdown 笔记包及带 SSRF 防护、HMAC 签名与指数退避重试的外部记忆 Webhook 分发器）。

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
| **语音识别与声纹** | Deepgram / Speechmatics 云服务 | **纯 CPU Sherpa-ONNX（Whisper-Tiny int8 / Zipformer 中英）或零显存 `--profile local-asr` 侧车（`speaches:latest-cpu`）+ 本地声纹（`NeMo TitaNet-Small` / `Whiten + AS-Norm`）** |
| **大模型生态** | 偏重 OpenAI | **原生支持 OpenAI 兼容接口、DeepSeek、通义百炼、火山方舟、Ollama / vLLM** |
| **移动端接入** | 绑定 Firebase 且硬编码 `api.omi.me` | **官方 Omi App Custom STT 直连（`/v1/custom-stt`）+ Developer Webhook（`/v1/webhooks/omi/{transcript,memory}`）+ 零 Firebase Flutter BLE 伴生端** |
| **Web 记忆工作台** | 极简界面 | **Vue 3.5 三栏工作台：时间轴/搜索 + WaveSurfer 点击跳原声 + 说话人改名回写 + 待办 + 纯 Apache-2.0 PDFBox/PDF.js 预览** |
| **Omi Glass 视觉帧** | 绑定云端图像流程 | **BLE `19b10005` / `19b10006` JPEG 分片重组 + `POST /v1/vision/frames` 落盘与 Qdrant 索引** |
| **会议室与团队协作** | 偏个人单机使用 | **`ReSpeaker XVF3800` 360° DOA 声纹融合、团队空间 RBAC、企微/飞书/钉钉/Slack 卡片、Obsidian 双向同步** |
| **AI 客户端生态** | 封闭云接口 | **内置标准 Streamable HTTP MCP Server（`POST /mcp` · 5 个记忆工具直连 Claude / Cursor / Antigravity / Cherry Studio）** |
| **零硬件开箱体验** | 依赖穿戴硬件或手机端 | **浏览器麦克风直录（`/v4/listen`）+ WAV/音频文件上传 + Web 热切 LLM/ASR 配置与每日/每周记忆周报** |
| **离线续传与部署** | 偶发卡在 `Uploaded · processing` | **`(deviceId, sequenceId)` 幂等队列 + 15 秒 GHCR 预编译拉起 + 内网离线一键打包脚本** |

---

## 实机效果预览

### Vue 3.5 三栏记忆、原声波形与 PDF 复盘工作台

<p align="center">
  <img src="docs/assets/web-workspace.png" alt="Vue 3.5 三栏记忆工作台：左侧时间轴检索、中间 WaveSurfer 原声波形与多说话人改名及 Omi Glass 视觉帧、右侧摘要待办与本地 PDF.js 预览" width="100%" />
</p>

### 空间会议室模式（360° DOA 标人 + 团队共享空间 + Obsidian 双向同步）

<p align="center">
  <img src="docs/assets/conference-workspace.png" alt="6 人环形会议室 360° DOA 声纹融合、团队空间权限切换、Webhook 推送与 Obsidian 双向同步实机界面" width="100%" />
</p>

### Android 优先零 Firebase Flutter BLE 伴生端（`mobile-ble/`）

<p align="center">
  <img src="docs/assets/mobile-companion.png" alt="零 Firebase Android BLE 伴生端：实时 /v4/listen 字幕流、后台锁屏保活与记忆记录列表" width="100%" />
</p>

---

## 15 秒极速开始（GHCR 预编译镜像或源码一键构建）

**方式 A — 直接拉取 GHCR 预编译镜像（推荐，15 秒启动，零本地编译）：**

```bash
git clone https://github.com/joey-zhou/omi-ai.git
cd omi-ai
cp .env.example .env
docker compose -f docker-compose.ghcr.yml up -d
```

**方式 B — 本地多阶段源码构建（无需宿主机安装 JDK / Maven / Node）：**

```bash
git clone https://github.com/joey-zhou/omi-ai.git
cd omi-ai
cp .env.example .env
docker compose up -d
```

**方式 C — 同时拉起零显存纯 CPU 本地 ASR 侧车（OpenAI 兼容，免 Key）：**

```bash
OMI_ASR_PROVIDER=local-sidecar docker compose --profile local-asr up -d
```

也可一键拉取洁净许可 ONNX 模型（`Silero VAD v5`、`NeMo TitaNet-Small`、`Sherpa-ONNX Whisper-Tiny int8`）至 `./models/` 进行进程内纯 CPU 推理：

```bash
python scripts/download_clean_models.py --hf-endpoint https://hf-mirror.com
```

启动完成后访问：
- **Web 三栏记忆工作台**：`http://localhost:3000`（默认本地账号：`admin` / `omi123456`）
  - 顶栏点击 **「开始录音」** 即可用电脑麦克风直连 `/v4/listen` 实时跳字幕，或点 **「导入音频」** 上传 `.wav` 录音自动完成声纹标人与摘要——**无需硬件即可 10 秒体验**。
  - 点击 **「设置 / MCP」** 可直接热切换 DeepSeek / 通义百炼 / 火山方舟 / OpenAI / Ollama 配置（无需重启容器），并一键复制 MCP 客户端接入配置。
- **Self-Hosted Profile 配置导出**：`http://localhost:3000/api/self-hosted/profile`（一键复制/导出 Custom STT WS URL、Developer Webhook URL、鉴权头示例与配对设备元数据）
- **流式增量摘要 SSE**：`http://localhost:3000/v1/conversations/{id}/summary/stream`（录音结束优先流式推送标题、摘要片段与待办）
- **标准 MCP 接入端点**：`http://localhost:3000/mcp`（JSON-RPC 2.0 Streamable HTTP）
- **官方 Omi App Custom STT 端点**：`ws://localhost:3000/v1/custom-stt`（支持官方 iOS / Android App 实时转写与离线录音同步）
- **官方 Omi App Developer Webhook 接收端**：`http://localhost:3000/v1/webhooks/omi/transcript` 与 `http://localhost:3000/v1/webhooks/omi/memory`（Web「设置 / MCP」一键复制）
- **后端 REST 与实时音频流**：`http://localhost:8080`（`ws://localhost:8080/v4/listen`）
- **Qdrant 向量控制台**：`http://localhost:6333/dashboard`

### 将私人语音记忆库挂载到 Claude / Cursor / Antigravity（MCP）

内置标准 MCP Server（暴露 `search_memories`、`list_conversations`、`get_conversation`、`list_action_items`、`ask_memories` 5 个工具）：

```json
{
  "mcpServers": {
    "omi-ai-memory": {
      "type": "http",
      "url": "http://localhost:3000/mcp",
      "headers": {
        "Authorization": "Bearer <YOUR_LOCAL_JWT_TOKEN>"
      }
    }
  }
}
```

### 无硬件端到端回归脚本

仅依赖 Python 标准库，支持 `pcm16` / `pcm8` / `mulaw16` / `mulaw8` 及任意本地 WAV 音频验证实时转写、幂等离线同步与 Qdrant 问答：

```bash
# 个人穿戴 / 本地 WAV 音频端到端回归
python scripts/simulate_omi_ws.py --base-url http://127.0.0.1:8080 --codec pcm16

# 6 人 ReSpeaker XVF3800 360° DOA 空间会议室无硬件仿真
python scripts/respeaker_xvf3800_relay.py --base-url http://127.0.0.1:3000 --simulate-room 6

# 洁净 ONNX 模型合规校验与拉取 / 离线内网一键打包
python scripts/download_clean_models.py --dry-run
python scripts/package_offline_bundle.py --version v0.2.0
```

### 官方 Omi App（iOS / Android）零改码直连（Custom STT）

如果你已经在用官方 Omi iOS 或 Android App，无需重新编译或侧载，直接在 App 内进入 **Settings → Developer Settings → Transcription → Custom** 填入即可（Web 端「设置 / MCP」弹窗支持一键复制）：

- **WebSocket 地址**：`ws://<你的服务器>:3000/v1/custom-stt?language=zh`（公网建议配 `wss://`）
- **鉴权 Header**：`Authorization: Bearer <本地 JWT>`（同时兼容 `Authorization: Token <JWT>` 与 `X-API-Key`）
- **协议特性**：严格按官方规范推送 `{"type":"Results","segments":[...]}`，支持 `{"type":"CloseStream"}` 优雅收尾，并原生兼容上游离线录音同步协议（`source=offline`、`recording_id` 首连秒级查重 `duplicate: true`、`recorded_at` 原录制时间轴保留，以及落库成功后才回发 `{"type":"Done"}` 防止丢音）。
- **Developer Webhook 接收端**：在「设置 / MCP」一键复制转写/记忆 Webhook URL 粘贴至官方 Omi App Developer Webhook 即可。支持 `Authorization: Bearer <JWT>`、`?token=<JWT>` 或 `OMI_WEBHOOK_SECRET` 配合 `?uid=用户名&secret=密钥`；实时分段按 `session_id` 幂等追加去重，完整记忆按 `id` 去重并同步写入 **MySQL + Qdrant + Obsidian 本地 Vault（`./data/obsidian`）**。

### Android 伴生端 3 步连接指南

1. 前往 [GitHub Releases](https://github.com/joey-zhou/omi-ai/releases) 下载预编译 **`omi-ai-companion-v0.5.0.apk`** 并安装到手机。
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

## 已交付特性（`v0.5.0`）

- [x] **Self-Hosted Profile 导出与多设备本地重命名**：`GET /api/self-hosted/profile` 一键导出标准自托管接入配置（不含真实密钥）；`/v1/devices` 为每个配对设备设置本地昵称（如“办公吊坠”）、默认语言与绑定标签（如“随身录音”）。
- [x] **结束优先流式增量摘要管线**：收到录音结束信号时优先落库转写并流式推送 `summary_title`、`summary_delta`、`action_item`、`summary_done`（同时支持 WebSocket 与 SSE `/v1/conversations/{id}/summary/stream`），WAV 写入、Qdrant 向量索引与外部 Sink 异步后置。
- [x] **可插拔 Memory Sink 与 SSRF 防护分发器**：`/v1/memory-sinks` 支持 Obsidian Vault 自动同步（YAML frontmatter 含 `device_name` 与标签，`.zip` 支持按设备导出）及外部记忆 Webhook 规则转发，默认拦截回环/内网/云元数据/重定向（可通过 `OMI_MEMORY_SINK_ALLOW_PRIVATE_URLS=true` 显式放行家庭内网），支持 HMAC-SHA256 签名与 `5xx`/`429`/IO 指数退避重试。
- [x] **真实纯 CPU Sherpa-ONNX ASR 与零显存侧车**：彻底移除占位假文本，接入真实 `com.k2fsa.sherpa.onnx` 纯 CPU 推理（Whisper-Tiny int8 MIT / 流式 Zipformer 中英 Apache-2.0），新增 `docker compose --profile local-asr` OpenAI 兼容 CPU 侧车（`speaches:latest-cpu`），填实 [docs/models.manifest.example.json](docs/models.manifest.example.json) 洁净模型直链，未挂载权重/Key 时 Web 端显式提示一键拉取或配置 Key。
- [x] **官方 Omi App Developer Webhook 接收端**：新增 `POST /v1/webhooks/omi/transcript`（实时分段幂等入库）与 `POST /v1/webhooks/omi/memory`（完整记忆入 MySQL + Qdrant + Obsidian Vault 自动落盘），支持 JWT / `OMI_WEBHOOK_SECRET + uid` 鉴权，并在 Web「设置 / MCP」提供一键复制 Webhook URL。

- [x] **零云依赖核心栈 + GHCR 极速拉起**：MySQL 8.4 + Flyway 迁移 + Redis 7.4 + Qdrant + 本地 HS256 JWT + GHCR 自动构建预编译镜像。
- [x] **浏览器实时麦克风直录与音频文件上传**：支持网页端麦克风直连 `/v4/listen` 实时字幕流，以及 `.wav`/`.pcm`/`.mp3`/`.m4a` 录音上传（纯 Java 多采样率重采样 + 自动声纹标人 + 波形联动）。
- [x] **标准 MCP Server（`POST /mcp`）**：内置 JSON-RPC 2.0 Streamable HTTP 服务端，让 Claude Desktop / Cursor / Antigravity / Cherry Studio 直接调用 `search_memories`、`list_conversations`、`get_conversation`、`list_action_items`、`ask_memories`。
- [x] **Web 端热配置与每日/每周记忆复盘**：可视化热切 DeepSeek / 通义百炼 / 火山方舟 / OpenAI / Ollama 无需重启服务，一键生成跨会话记忆日报/周报并可选推送 Webhook。
- [x] **兼容 Omi `/v4/listen` 实时流协议**：支持 `pcm16`、`pcm8`、`mulaw16`、`mulaw8` 及纯 Java `opus`（Concentus）解码归一化。
- [x] **洁净许可 ONNX 模型注册表与本地声纹标人**：仅允许 `Apache-2.0` / `MIT` / `CC0` 洁净模型（启动与拉取双端拒绝 NC-ND/AGPL，见 [docs/MODELS.md](docs/MODELS.md)），内置声纹 `Whiten + AS-Norm` 校准与改名批量回写。
- [x] **空间会议室模式（`ReSpeaker XVF3800`）**：接入 360° DOA 方位帧与本地声纹融合，精准区分 6–10 人会议室说话人（配套 [respeaker_xvf3800_relay.py](scripts/respeaker_xvf3800_relay.py)）。
- [x] **多平台 Webhook 待办卡片**：会议归档后自动推送结构化摘要与待办卡片至 **企业微信**、**飞书（含 HMAC 验签）**、**钉钉**、**Slack** 与通用签名 Webhook。
- [x] **团队共享知识空间 RBAC 与 Obsidian 双向同步**：支持 `OWNER`/`EDITOR`/`VIEWER` 角色隔离与空间级 Qdrant 检索、整库 Obsidian Vault `.zip` / 单篇 `.md` 导出、修改回写同步及离线一键打包（[package_offline_bundle.py](scripts/package_offline_bundle.py)）。
- [x] **Vue 3.5 三栏记忆与文档工作台（`web/`）**：时间轴与语义检索、`wavesurfer.js` 点击跳原声、多说话人 360° DOA 徽章、Omi Glass 灯箱、待办清单与纯 Apache-2.0 **Apache PDFBox + PDF.js** 本地预览。
- [x] **Android 优先零 Firebase Flutter BLE 伴生端（`mobile-ble/`）**：直连 GATT 音频与 Omi Glass JPEG 分片重组、Android 前台服务锁屏保活、断网环形缓存幂等续传、Release APK 直发与 iOS `--no-codesign` CI 校验。

---

## 硬件兼容列表

| 设备型号 | 主控芯片 | 传输协议 | 支持状态 |
|---|---|---|---|
| **Omi 吊坠 / DevKit / CV1** | Nordic nRF52840 (Zephyr) | BLE GATT (`19b10000-...`, Opus / PCM / Mu-law) | 已支持 (`v0.1.0`) |
| **Omi Glass / ESP32-S3** | ESP32-S3（可选摄像头） | BLE 音频 + JPEG (`19b10005` / `19b10006`) | 已支持 (`v0.1.0`) |
| **百元 DIY 吊坠 (Seeed XIAO BLE Sense)** | nRF52840 | BLE GATT (`19b10000-...`) | 已支持 (`v0.1.0`) |
| **ReSpeaker XVF3800 USB 麦阵** | XMOS XVF3800 (4 麦环形) | USB 16 kHz PCM + 360° DOA (`respeaker_xvf3800_relay.py`) | 已支持 (`v0.2.0`) |
| **无硬件模拟 / 本地 WAV 输入** | 全平台 | 直连 WebSocket `/v4/listen` (`scripts/simulate_omi_ws.py`) | 已验证 (`v0.1.0`+) |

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
- **`v0.2.0`（已发布）**：洁净许可 ONNX 模型注册表与 HuggingFace 互链指南（[docs/MODELS.md](docs/MODELS.md)）、`ReSpeaker XVF3800` 360° DOA 空间会议室模式、企微/飞书/钉钉/Slack 待办卡片、团队共享知识空间 RBAC、Obsidian 双向同步与内网离线一键打包。
- **`v0.3.0` / `v0.3.1`（已发布）**：浏览器麦克风直录（`/v4/listen`）与音频文件上传转写、标准 Streamable HTTP MCP Server（`POST /mcp` · 5 个记忆工具）、Web 端 LLM/ASR 不重启热配置、AI 每日/每周记忆复盘周报、GHCR 预编译镜像发布与官方 Omi App Custom STT 直连（`WS /v1/custom-stt`）。
- **`v0.4.0`（已发布）**：真实纯 CPU Sherpa-ONNX ASR（零假占位文本）、零显存 `docker compose --profile local-asr` CPU 侧车、洁净模型清单真实可下载直链（`Silero VAD v5`、`NeMo TitaNet-Small`、`Whisper-Tiny int8`）、Web 端未就绪显式提示与官方 Omi App Developer Webhook 接收端。
- **`v0.5.0`（已发布）**：Self-Hosted Profile 一键配置导出（`GET /api/self-hosted/profile`）、多设备本地重命名与标签（`/v1/devices`）、结束优先流式增量摘要管线（`WS` + `SSE /v1/conversations/{id}/summary/stream`）与可插拔 Memory Sink 开放记忆导出（Obsidian 笔记包 + SSRF 防护与失败重试外部 Webhook）。
- **`v0.6`（规划中）**：移动端团队空间切换、实时双语字幕翻译与自动化发版打包。

---

## 致谢与开源协议

- 致敬上游开源穿戴硬件与固件社区 [BasedHardware/omi](https://github.com/BasedHardware/omi)。
- 本项目基于 [MIT License](LICENSE) 开源。
