# Techmomo

Android 原生新闻阅读器（无 WebView），聚焦科技与财经资讯，支持多语种海外新闻源、中文翻译、每日早报与可选的端侧大模型离线翻译。

> 本项目由早期的 PreRect / CameraPreview（摄像头人脸检测 Demo）重构而来，相机相关代码已全部移除。

## 功能特性

- **多源新闻**：左侧抽屉随时切换来源，当前来源记忆在本地
  - 科技/综合：Techmeme(EN)、Golem(DE)、Gigazine(JA)、Xataka(ES)、IT Chosun(KO)
  - 财经：CNBC、MarketWatch、Seeking Alpha、Fortune、Motley Fool、Financial Post(CA)、韩联社经济、Yahoo!日本财经、华尔街在线(DE)
- **文章阅读**：内置阅读页，自动抽取正文，一键开启中文翻译
- **标题翻译**：列表里的外文标题在后台逐个渐进显示中文译文
- **每日早报**：根据当日新闻生成的【头条】【要点】【趋势】摘要，支持系统 TTS 语音播报
- **离线可用**：新闻列表与翻译结果落盘缓存，断网冷启动也能看
- **夜间模式**：跟随系统 / 手动日间 / 夜间，长按按钮恢复跟随系统
- **思源宋体**：全应用统一使用 Source Han Serif SC 排版
- **端侧 Qwen3（可选）**：放入 GGUF 模型后启用离线翻译与早报生成；没有模型时静默走在线链路

翻译链路（无密钥）：端侧 `LocalLLM`（模型已加载时）→ MyMemory → 有道 → Google → 端侧兜底；全部失败时保留原文。

早报生成顺序：端侧 Qwen3 → Pollinations（匿名，通常不可用）→ 本地关键词整理。

## 构建

环境要求：

- JDK 17+
- Gradle 8.13 + Android Gradle Plugin 8.7.3
- Android SDK：compileSdk 34，buildTools 35.0.0，minSdk 21，targetSdk 34
- 端侧 LLM（可选）：NDK 27.2.12479018、CMake 3.22.1，以及仓库同级的 [llama.cpp](https://github.com/ggerganov/llama.cpp) 检出目录（`../llama.cpp`）。没有 llama.cpp 检出时可先绕过 `externalNativeBuild` 只编 Java 部分。

```bash
# Debug
gradle assembleDebug
# Release（R8 + 资源压缩，debug 签名，可直接安装）
gradle assembleRelease
```

产物路径：

- `app/build/outputs/apk/debug/app-debug.apk`

> 仅申请 `INTERNET` 权限。

## 端侧模型（可选）

把量化后的 Qwen3 GGUF（推荐 Qwen3-1.7B Q4_K_M，约 1.22GB）放到设备的 `models/` 目录即可自动加载：

```bash
MSYS_NO_PATHCONV=1 adb push C:/path/model.gguf /data/local/tmp/
adb shell run-as com.kongjing.techmomo mkdir -p files/models
adb shell run-as com.kongjing.techmomo cp /data/local/tmp/model.gguf files/models/
```

- 支持 ABI：`arm64-v8a`、`x86_64`
- 模型不会被打进 APK，无需卸载重装
- 模型文件不存在时自动降级为在线翻译

## 项目结构

```
app/src/main/java/com/kongjing/techmomo/
├── activity/     NewsActivity（列表）、ArticleActivity（阅读）、MorningBriefingActivity（早报）
├── model/        NewsItem、NewsSource
├── translate/    Translator（在线翻译链）、LocalLLM（端侧 JNI 封装）
└── util/         PageFetcher、各站点 Parser、NewsSources、NewsCache、BriefingGenerator、NightMode 等
app/src/main/cpp/ qwen_jni.cpp + CMakeLists.txt（静态编译 llama.cpp）
app/src/main/res/ 布局、夜间配色、思源宋体字体、启动图标
```

## 文档

更详细的架构与开发约定见 [AGENTS.md](AGENTS.md)。

## License

    Copyright 2017 Kong Jing

    Licensed under the Apache License, Version 2.0 (the "License");
    you may not use this file except in compliance with the License.
    You may obtain a copy of the License at

       http://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing, software
    distributed under the License is distributed on an "AS IS" BASIS,
    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
    See the License for the specific language governing permissions and
    limitations under the License.
