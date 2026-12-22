# 墨水屏播放器（InkPlayer）

黑白墨水屏专用视频播放器：ExoPlayer 解码，OpenGL 着色器按曲线实时提亮暗部。
- 点开 MP4 / MKV 即可播放，也可注册为系统“打开视频”的候选播放器
- 预设：关闭 / 轻 / 中 / 强；滑块：黑位抬升、暗部提亮、高光保护、保护起点、灰阶抖动
- 黑白模式、对比原画、音轨切换、记住每个视频的播放位置、倍速、±10 秒
- 设置自动保存

## 一、用 GitHub 自动构建 APK（不需要安装任何软件）

1. 登录 github.com，右上角 **+ → New repository**，名称填 `InkPlayer`，选 **Private**，创建。
2. 先把本 ZIP 解压到电脑上，然后在新仓库页面点 **uploading an existing file**，
   把解压出来的**全部内容**拖进去（包括隐藏文件夹 `.github`；Mac 按 Cmd+Shift+. 可显示隐藏文件）。
   点 **Commit changes**。
3. 打开仓库的 **Actions** 标签页，会看到 **Build APK** 正在运行（约 5 分钟）。
   若没有自动运行：点 **Build APK → Run workflow**。
   若 Actions 里根本没有 **Build APK**（说明 `.github` 没传上去）：
   在仓库点 **Add file → Create new file**，文件名输入 `.github/workflows/build.yml`，
   把本包里 `ci/build.yml` 的内容粘贴进去并提交。
4. 构建成功后，点进该次运行，页面底部 **Artifacts** 里下载 `InkPlayer-apk`，解压得到 `app-debug.apk`。
5. 把 `app-debug.apk` 传到 BOOX（USB、邮件、网盘均可），点击安装，允许“安装未知来源应用”。

如果构建失败：打开红色的失败步骤，把报错文字完整复制发给我，我来修。

## 二、BOOX 上的建议设置

- 第一次点视频时选“墨水屏播放器”，再选“始终”，以后点 MP4 / MKV 就直接用它播放。
- BOOX 的 EinkWise（应用优化）里找到“墨水屏播放器”，刷新模式选最快的一档（名称因系统版本而异），视频才会流畅。
- 画面太暗或太灰：点“调节”，先试“中”，再用“暗部提亮”和“黑位抬升”微调；“对比原画”可随时对照。

## 三、限制

- 能否播放取决于设备解码器：H.264 基本没问题；HEVC 要看硬解；DTS / 部分 AC3 音轨可能没声音（多音轨文件可点“音轨”切换）。
- 不含：外挂/内嵌字幕、转码、播放列表、网络流、DRM 内容。
- 此 APK 使用 debug 签名，仅供自用。

## 四、在电脑上构建（可选）

用 Android Studio 打开本目录，等待 Gradle 同步后点 Build → Build APK(s)。
