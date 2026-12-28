# SNS Video

原生 Android 多平台社交视频解析与下载客户端（Kotlin + Jetpack Compose + Material 3）。
UI/UX 设计参考开源项目 **Seal**（Material 3 圆角卡片、多套主题配色、AMOLED 纯黑模式）与 **Cobalt**（极简直觉输入与一键解析体验）。

## 支持平台

| 平台 | 支持类型 | 说明 |
| --- | --- | --- |
| X / Twitter | 视频、真 GIF 动图、原图 | `api.fxtwitter.com` + `api.vxtwitter.com` + Syndication 三重策略（免登录）；图片强制 `name=orig` 原图；支持将 X 动态 MP4 转为真 GIF 动图保存；国内网络可在设置中配置 HTTP/SOCKS5 代理 |
| 抖音 (Douyin) | 无水印视频、图集、实况照片、仅音频 | 免 Cookie `api.amemv.com` + `aweme.snssdk.com` 原画 1080P 直链 + 过滤 `playwm`/`logo_type`/`tplv-dy-water` + `api.bugpk.com` 公益 API 兜底 |
| 快手 (Kuaishou) | 无水印视频、图集、音频 | 分享页 `INIT_STATE` + 移动端 REST + `watermark=0` 归一化 + `api.bugpk.com/api/kuaishou` 公益 API 兜底 |
| 微博 (Weibo) | 多画质视频、无水印原图、实况照片 | 自动 `genvisitor2` 访客 Cookie + `ajax/statuses/show` + 图片自动重写为 `/oslarge/` 无角标原图（旧图 404/403 自动回退 `/large/`） |
| B站 (Bilibili) | 视频直链、动态/专栏原图 | 自动 `finger/spi` 游客凭证；支持 `BV`/`av` 视频与 `opus`/`t.bilibili.com` 图文动态并自动去除 `@...` 压缩后缀 |
| 小红书 (Xiaohongshu) | 无水印视频、原图、实况照片 | `window.__INITIAL_STATE__` + 3-UA 重试 + 优先提取上传者原始 `originVideoKey` 视频流 + 全格式 `traceId` 去水印原图 |
| 通用/扩展 | GET `{url}` 模板 / Cobalt API v10 | 可在设置中填入自建接口作为备用解析源 |

## 主要功能

- **全平台统一无水印净化管线**：无论是原生解析还是公益/自定义 API 兜底，所有视频、图集、实况与封面出口均统一经过 `WatermarkSanitizer` 清洗（注：仅去除平台/CDN 动态水印，不处理创作者硬编码进画面的文字/Logo）
- **OPPO / vivo / 小米实况照片深度兼容**：按本机品牌自动识别（亦可在设置中手动切换）并精准写入厂商 EXIF + XMP（OPPO 系 `Oplus_8388608` + `OpCamera`、小米系 `0x8897` + `MVIMG_` + `MicroVideo/MotionPhoto`、vivo 系标准 `MotionPhoto` + 可选旧版 OriginOS 双文件配对），默认直存 `DCIM/Camera`，并补齐抖音/小红书/微博/B站动态全平台实况提取
- **快捷分享底部弹窗**：在任意 App 点击「分享 -> SNS Video」弹出半屏透明卡片，点选即可后台静默下载，不打断浏览
- **前台保活服务 + 通知栏进度 + 断点续传**：大文件下载切后台或失败重试自动从 `.part` 断点 `Range` 续传
- **预览播放器与缩略图全局代理**：Media3 ExoPlayer（`OkHttpDataSource`）与 Coil 全局复用代理配置及微博 `oslarge` -> `large` 自动回退
- **B站 DASH 高画质无损混流 + 多 P 选集**：零 FFmpeg 原生 `MediaExtractor + MediaMuxer` 合成音视频与提取纯 `.m4a` 音轨，支持多 P 一键全部入队
- **图集全屏双指缩放预览**：`HorizontalPager` 滑动切换、双击/双指缩放、实况动态预览、大图页直接勾选
- **多链接批量解析 + 重复下载提醒 + 复制文案 + 按平台分目录 + 自定义命名模板**
- **GIF 微信表情体积优化（< 5 MB）**：Floyd-Steinberg 抖动优化渐变画质，自动适配分辨率与帧率
- **R8 代码混淆与资源裁剪瘦身**：Release 包显著减小体积且完整保留 `kotlinx.serialization` 反射序列化
- 剪贴板链接自动检测与横幅一键解析
- 实况照片合成：自动合成 Google Motion Photo 双标 `MVIMG_*.jpg`，兼容小米/OPPO/vivo/三星/荣耀相册，并可选同时另存独立 MP4
- X 平台真 GIF 转换：纯 Kotlin GIF89a 本地编码（中位切分 256 色量化 + LZW 压缩），可直接作为表情包发送
- 多选与批量保存：结果页 3 列宫格支持全选 / 反选 / 清空 / 保存所选 / 全部保存
- 应用内 **Media3 ExoPlayer** 实时预览（自动附带平台 `Referer` / `User-Agent` 请求头）
- 通过 **Android MediaStore** 直接保存至系统相册（`Movies/SNS_Video`、`Pictures/SNS_Video`、`Music/SNS_Video`）
- **应用内自动更新**：基于 GitHub Releases 检测新版本、展示更新日志、下载进度条、自动拉起安装，并内置国内加速镜像回退（`gh-proxy` / `ghfast`）与自定义镜像前缀设置
- 4 套 Material 3 主题配色、Android 12+ 动态取色、AMOLED 纯黑深色模式
- 内置 HTTP / SOCKS5 代理配置与各平台 Cookie 一键管理（游客 Cookie 自动获取 + 应用内 WebView 网页登录自动捕获保存）

## 目录结构

- `app/src/main/java/com/snsvideo/app/model/` 数据模型与工具函数
- `app/src/main/java/com/snsvideo/app/network/` OkHttp 动态代理、短链重定向与游客会话管理
- `app/src/main/java/com/snsvideo/app/parser/` 各平台原生解析器与总调度引擎
- `app/src/main/java/com/snsvideo/app/media/` 纯 Kotlin Motion Photo 合成与 GIF89a 编码引擎
- `app/src/main/java/com/snsvideo/app/update/` GitHub Releases 自动更新与镜像回退引擎
- `app/src/main/java/com/snsvideo/app/data/` DataStore 设置、历史记录与 MediaStore 下载器
- `app/src/main/java/com/snsvideo/app/ui/` Material 3 主题、组件与三大主页面
- `app/src/test/java/com/snsvideo/app/` 链接提取、解析器、媒体合成与自动更新单元测试

## 本地构建

在 Windows PowerShell 中执行（使用项目 `.toolchain/` 下的 JDK 17 / Android SDK 35 / Gradle 8.11.1）：

```powershell
# 运行单元测试并构建 Debug APK
powershell -ExecutionPolicy Bypass -File .\build_apk.ps1

# 运行单元测试并构建已签名 Release APK（需配置 signing.properties 或环境变量）
powershell -ExecutionPolicy Bypass -File .\build_apk.ps1 -Release
```

Release 签名支持以下两种方式（密钥文件与 `signing.properties` 均已加入 `.gitignore`，切勿提交至仓库）：

1. 环境变量：`ANDROID_KEYSTORE_PATH`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`
2. 项目根目录 `signing.properties`（字段：`storeFile`、`storePassword`、`keyAlias`、`keyPassword`）

## 自动发布（GitHub Actions）

仓库已配置 `.github/workflows/release.yml`（配合 GitHub Secrets 中的签名凭据）：

```bash
git tag -a v1.0.1 -m "SNS Video v1.0.1"
git push origin v1.0.1
```

推送 `v*` 标签后将自动运行单元测试、构建固定签名的 Release APK 并发布至 GitHub Releases，已安装旧版本的用户会通过应用内自动更新收到提示并无缝覆盖安装。
