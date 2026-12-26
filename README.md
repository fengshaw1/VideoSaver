<p align="center">
  <img src="docs/touch-icon.png" width="88" height="88" alt="双叶下载图标">
</p>

<h1 align="center">青禾视频下载助手 · VideoSaver</h1>

<p align="center">
  <a href="https://fengshaw1.github.io/VideoSaver/">下载与使用说明</a> ·
  <a href="https://github.com/fengshaw1/VideoSaver/releases/download/v1.2.1/VideoSaver-v1.2.1.apk">下载 v1.2.1 APK</a> ·
  <a href="https://github.com/fengshaw1/VideoSaver/releases">所有版本</a>
</p>

复制抖音分享链接或整段文案，批量保存公开视频，或从图文作品中逐张挑选照片。应用使用 Kotlin、Jetpack Compose 和 Material 3 开发，支持 Android 10 及以上版本，无需登录。

> [!IMPORTANT]
> **已安装 v1.2.0 的用户可直接升级到 v1.2.1，无需卸载。** 应用更名为「青禾视频下载助手」，签名和包名保持不变，下载队列和选图记录会保留。
>
> **v1.1.5 及更早版本签名不同，无法直接覆盖安装。** 请先完成未保存的任务，另存需要保留的链接，再卸载旧版并安装新版。卸载会清空应用内的队列记录、选图状态和临时文件，已保存到系统相册的视频和图片会保留。

<p align="center">
  <img src="docs/screenshot.webp" width="30%" alt="浅色首页">
  <img src="docs/gallery.webp" width="30%" alt="图文选图示例">
  <img src="docs/dark.webp" width="30%" alt="深色首页">
</p>

## 安装

1. 在 Android 10（API 29）或更高版本的手机上打开 [v1.2.1 发布页](https://github.com/fengshaw1/VideoSaver/releases/tag/v1.2.1)，下载 `VideoSaver-v1.2.1.apk`（约 2.6 MB）。
2. 打开 APK。若系统询问，允许当前浏览器或文件管理器安装此应用，然后确认安装。
3. 打开「青禾视频下载助手」。新版采用双叶图标和青绿色界面，随系统切换浅色与深色。

此版本的 `versionCode` 为 9，使用本机 Android 调试密钥签名，供个人侧载。APK 的 SHA-256 为 `1955d91527486b6e38a3e7feecb6d4efcdb235559097759a3e50d922c74f9551`。

## 使用

1. 在抖音复制一条或多条分享链接，也可以在系统分享菜单中选择「青禾视频下载助手」。
2. 粘贴或检查分享过来的文字，点「开始下载」。视频会自动保存到 `Movies/Douyin/`。
3. 图文作品会先显示缩略图。图片默认全选，轻点缩略图可切换勾选状态。点「保存所选」后，在 `Pictures/Douyin/` 查看照片。
4. 下载期间请保持应用在前台。有任务正在处理时，屏幕会保持点亮。

### 下载队列

- **处理顺序**　最新加入的任务排在最上面，优先处理。同一时间加入的任务按输入顺序处理。等待选图时，其他任务可以继续。重试或重新选图不会改变任务的加入时间。
- **任务状态**　队列汇总进行中、待选图、失败、已取消和已完成的数量。视频显示字节进度，图文显示处理张数。蓝色代表正在写入相册，红色表示失败。
- **恢复与重试**　队列和选图状态保存在应用私有目录的 `filesDir/queue.json`。重新打开应用后，被中断的任务会重新排队。视频会重新解析，在条件允许时续传。图文任务保留图片清单和选择，已保存且能查询到的同名文件会跳过。
- **清理**　可单独移除未在处理的记录，或点「清理记录」批量清除已完成、失败和已取消的任务。清理会删除相关记录和临时文件，保留相册里的文件。

## 隐私与使用范围

- 应用只申请 `INTERNET` 权限，通过 MediaStore 写入相册，无需整个相册的访问权限。无广告、账号、自建服务端或第三方统计。应用已禁用系统备份，队列可能包含标题、作者和有时效的媒体地址。
- 本项目是非官方工具。仅保存你有权使用的公开作品，遵守平台规则和版权要求。应用依赖公开分享页的 `_ROUTER_DATA`。页面改版、作品删除或访问限制可能导致解析失败。清晰度和水印以源站返回的媒体为准。
- 图文只处理静态图片。纯文字作品和仅含实况视频的作品暂不支持。如果待选图片的地址过期，可移除该记录并重新粘贴分享链接。
- 应用没有前台服务和通知栏进度，切到后台后系统可能暂停任务。媒体会先写入应用私有临时目录，校验后再复制到相册。请为临时文件和相册文件留出足够空间。

## 从源码构建

使用 JDK 17、Android SDK Platform 35 和 Gradle Wrapper 8.9。通过环境变量 `ANDROID_HOME` 或 `local.properties` 中的 `sdk.dir` 指定 Android SDK 路径。

```powershell
.\gradlew.bat testDebugUnitTest testReleaseUnitTest lintDebug lintRelease assembleRelease
```

输出文件为 `app/build/outputs/apk/release/app-release.apk`。Release 构建启用 R8 和资源压缩，使用构建机的 Android 调试密钥签名。自行构建的 APK 只有在签名相同且版本允许时才能覆盖安装。请妥善保留本机签名文件，避免将私钥提交到仓库。

### 解析、下载与测试

`app/src/test` 下的 JVM 测试使用固定样本和本地 MockWebServer，不依赖抖音线上服务。

- 提取分享链接和数字 ID，限制分享域名。解析器能处理 JSON 字符串中的花括号、引号和 `</script>`，支持 `videoInfoRes.item_list` 与直接的 `item_list`。
- 识别 `images[].url_list`、`image_post_info.images`、`image_list` 等图集结构，结合 `aweme_type` 和视频字段判断作品类型，优先尝试原图和显示图。
- 视频续传会校验 `206` 响应、分段起点和 ETag 或 Last-Modified。服务器忽略 Range、资源变化或断点失效时会重新下载，拒绝把 HTML 和 JSON 等非视频响应写入相册。
- 图片逐张下载，单张上限为 96 MiB。通过文件头识别 JPEG、PNG、WebP、GIF、BMP、HEIC/HEIF 和 AVIF，实际预览能力取决于系统。
- 队列测试覆盖 JSON 读写、损坏文件容错、中断恢复、选图状态、时间排序和旧记录迁移。

## 代码结构

Android 源码位于 `app/src/main/java/com/personal/videosaver/`。

| 位置 | 作用 |
|---|---|
| `MainActivity.kt` | 系统栏、ACTION_SEND 分享文本接收 |
| `AppViewModel.kt` | 任务队列、选图、取消、重试和相册保存 |
| `data/DouyinParser.kt`、`data/DouyinRepository.kt` | 公开分享页请求、短链校验、作品解析 |
| `data/MediaDownloader.kt`、`data/ImageDownloader.kt` | 分段续传、候选回退、媒体类型检查 |
| `data/TaskStore.kt`、`data/MediaStorePublisher.kt` | 队列持久化和系统相册写入 |
| `ui/AppScreen.kt`、`ui/Theme.kt` | 首页、任务卡片、选图、弹窗和明暗配色 |
| 仓库根目录的 `docs/` | GitHub Pages 静态下载页、图标与界面截图 |
