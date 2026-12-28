# WebDisplay-KRKR 2.6.3 的 Web 播放器

[正式发布页](https://github.com/EMILIIIIA/Minecraft-WebDisplay-KRKR/releases/tag/v2.6.3)提供 `WebDisplay-KRKR-2.6.3-engine-sources.zip`。解压后，`engine/` 已包含本次 Web 构建使用的引擎、界面、插件和依赖配置，可以直接从该目录构建。包内没有游戏。上游部署站点的验证、robots 和 sitemap 文件只在网页构建后复制，在源码包内以空文件占位。

## 源码与改动

基于 [Kirikiroid2-Web 443ccb37](https://github.com/fenghengzhi/kirikiroid2-web/tree/443ccb37b181cebe2cdc4472f0aa8c58b88ed51e)，子模块 [layerExImage 23a9214f](https://github.com/fenghengzhi/layerExImage/tree/23a9214f9b6e9bc3267b964707efa269c041b919)。也可以从该上游提交和子模块重建，依次在引擎根目录用 `git apply` 应用下列两份补丁。使用发布页的引擎源码包时跳过此步。

1. `web-audio-0270225.patch` 将 Web 音频设备更新移到浏览器主线程，解码仍在工作线程。调整异步播放启动、回调持有期、停止与线程退出顺序。
2. `web-compat-5779b62.patch` 改进 Web 工具栏、设置界面点击与布局，及时回收已经停止使用的纹理。

模组从 `src/main/resources/krkr/` 加载自己的网页入口、虚拟文件系统、JS 和 TJS，适配层单独打包。`kirikiroid2-web-story.patch` 记录这部分脚本相对于上游的差异，编译 WASM 无需应用它。

## 构建与重新链接

使用无空格目录。正式构建使用 Emscripten 6.0.9（SDK 构建 f04ea239d533260dd1db760dd2d668d5f9a88d6b）、CMake 3.31.10、Ninja 1.13、Bison 3.8.2、Python 3 和 [vcpkg b1e15efe](https://github.com/microsoft/vcpkg/tree/b1e15efef6758eaa0beb0a8732cfa66f6a68a81d)。安装并激活 SDK，设置 EMSDK 和 VCPKG_ROOT，确保可执行 emcc、vcpkg、cmake、ninja 和 bison。初次构建需取得其余开源依赖。

- 引擎的 `vcpkg-configuration.json` 固定了依赖基线。引擎源码包的 `downloads/` 提供 FFmpeg、7-Zip、GLib、gettext、libiconv、libexif、libgdiplus、Cairo、unRAR、uchardet 的源码归档与 SHA-512 清单。可将归档复制到 vcpkg 下载缓存。使用的端口定义与补丁在 `engine/vcpkg/ports` 和 `vcpkg/ports`。其他端口按固定基线和 Emscripten 版本取得。
- Windows 构建用 LLVM-MinGW 20261215 和 WinBison，主机 triplet 为 `x64-mingw-static`。如使用同一套 MinGW 主机工具，将基线 `ports/gettext` 复制到独立 overlay 下的 `gettext` 目录，放入 `windows-host/gettext-mingw.patch`，在 portfile.cmake 的 PATCHES 列表中将它追加到 `0001-xgettext-Fix-some-test-failures-on-MSVC.patch` 后。用 VCPKG_OVERLAY_PORTS 指向该 overlay。该补丁只用于主机上的 gettext 工具。
- Windows 在 `engine` 下执行以下命令。其他平台应选用对应的主机 triplet 与 Bison。正式编译沿用了第一份引擎补丁的构建标识，完整版本由源码补丁和产物哈希确定。

```powershell
cmake --preset "Web Release Config" -DVCPKG_HOST_TRIPLET=x64-mingw-static -DKRKR2_WEB_ENABLE_SOURCE_MAP=ON -DKRKR2_BUILD_VERSION=02702253b5fc-webdisplay-local "-DBISON_EXECUTABLE=$((Get-Command win_bison.exe).Source)" "-DPython3_EXECUTABLE=$env:EMSDK_PYTHON"
cmake --build out/web/release --target krkr2 --parallel 10
```

替换依赖时，复制相应端口到本机 overlay，修改源码版本、校验值和补丁，保留其余上游配置。从新构建目录重新配置并链接。也可以直接修改引擎自带的 overlay。FFmpeg 3.3.9 本次使用 LGPL 2.1 或更高版本配置，GPL 与 nonfree 均关闭。参阅 [FFmpeg 项目](https://ffmpeg.org/)和[许可说明](https://ffmpeg.org/legal.html)。引擎许可见 `engine/LICENSE`，依赖声明见 `NOTICES.txt`。各源码保留原有许可。

## 在模组中使用自己的构建

取同一次构建的 `index.js`、`assets.zip` 和 `index.wasm`。将前两者放入模组的 `src/main/resources/krkr/`，后者放在 `libs/`。修改 ABI 或启动配置时也要同步调整网页入口。自行重编译的产物可能与正式版本的哈希不同。更新 `build.gradle` 的三个 SHA-256、`GalRuntime.java` 的 WASM 字节数和 SHA-256，按模组的 BUILDING.md 重建 JAR 并运行检查。无需发布者密钥。
