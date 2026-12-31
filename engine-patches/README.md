# WebDisplay-KRKR 2.6.6 的 Web 播放器

[正式发布页](https://github.com/EMILIIIIA/Minecraft-WebDisplay-KRKR/releases/tag/v2.6.6)提供 `WebDisplay-KRKR-2.6.6-engine-sources.zip`。解压后，`engine/` 已包含本次 Web 构建使用的引擎、界面、插件和依赖配置，可以直接从该目录构建。包内没有游戏。上游部署站点的验证、robots 和 sitemap 文件只在网页构建后复制，在源码包内以空文件占位。

## 从旧版源码应用补丁

从 2.6.5 引擎源码包构建时，进入引擎根目录，依次应用本目录的 `web-engine-lifecycle.patch` 和 `web-restore-isolation.patch`。对每个文件先执行 `git apply --ignore-space-change --check <补丁路径>`，再执行 `git apply --ignore-space-change <补丁路径>`。该选项兼容压缩包里混用的 CRLF 和 LF 换行。若从 2.6.4 引擎源码或提交 5779b62 开始，先依次应用 `web-motion-still.patch`、`web-restore-transition.patch`。已包含这些改动的研究工作树可以直接构建。

只有本机获得恢复许可后，适配层才调用 `System.wdStepPresentation`，推进脚本读取的演出时钟、连续演出和转场。标题预热和读档等待各有 96 个 600 毫秒的推进额度。两次调用至少间隔 50 毫秒。仅当主 Conductor 处于有效的定时等待，且能确认正在使用的原生计时器时，才在计时器锁内同时提前这一次的到期时间。剩余时间足够时一次最多扣除 3 个额度。计时器到点后仍经正常队列触发，既不修改间隔也不补发回调。识别不了计时器时只推进演出时钟。普通计时器、原生音频、输入、系统时钟和其他实例沿用实时时间。

恢复许可不适用于正常开局、手动翻页或普通游戏等待。新客缺少标题操作记录时，适配层只对上下文明确且入口唯一的标题按钮执行本机初始化。菜单、歧义入口和过场中间状态不会被用作读档完成的依据。空正文停页需要额外的连续采样，验收时还应对照三端实际画面。

查找下一个选项时，若玩家确认单按钮通知后出现短暂的空正文停页，房间会继续观察，暂缓自动存档和续跳。当页面自然离开时，仍须同一组玩家在同一路线重新达成一致。确实停留在空白页时，连续稳定 100 个服务器刻后才允许继续。窗口变化、其它输入、成员变动以及原请求超时仍受已有校验限制。带有当前页核验编号的跳转若在播放中才到达，脚本回报 `guarded`，防止它留到下一页或触发等待回执超时。旧记录的追赶操作和普通翻页使用原有规则。

快速读档确认后，房间先等在场玩家的页面稳定，再发出本次跳转的核验请求。带正文的确认页至少保持 12 个服务器刻，空白页至少保持 100 个刻。若要重建播放器，带正文的受保护恢复仍保留 70 个刻。实际跳转前，本机还会复核窗口、主控制器、分支、读档编号、脚本位置、调用深度、路线和正文。只有同一非空停页已经观察到 `p` 或 `l`，随后出现 `quake` 或 `stopquake`，才沿用之前的停页标签。此规则与网页上报时识别演出标签的逻辑一致。离开停页、切换窗口、出现菜单或选项会立即撤销本次跳转许可。旧记录回放和单页纠偏保持原来的核对规则。

Web 版 Layer.loadImages、Bitmap.load 和 Bitmap.loadAsync 遇到无法识别且未注册专用处理器的 .mtn 时，会查找同名静态图。原文件缺失、已识别图片解码失败、其他未知扩展名和没有替代图的情况仍按错误处理。静态图不会替代动画播放器。D3D 动画接口会检查可见性和已加载状态，变量与关键帧读取已有元数据。缓存按键核算并在写入时执行上限。

转场的完成事件由引擎同步调用。结束时先把本次转场保留的两张图层引用和计时回调移交给局部对象，再发出事件。事件里立即新建的转场拥有独立的引用。插件拒绝转场参数时，未采用的计时回调由局部变量释放。该用例可用自制空白图层稳定复现，尚未建立它与历史 WASM 报错之间的因果关系。

本版沿用 2.6.5 的 assets.zip。已按内部文件名和每个文件的 SHA-256 比对重新生成的资源，内容相同。index.js 和 index.wasm 必须使用同一构建。

## 源码与改动

基于 [Kirikiroid2-Web 443ccb37](https://github.com/fenghengzhi/kirikiroid2-web/tree/443ccb37b181cebe2cdc4472f0aa8c58b88ed51e)，子模块 [layerExImage 23a9214f](https://github.com/fenghengzhi/layerExImage/tree/23a9214f9b6e9bc3267b964707efa269c041b919)。也可以从该上游提交和子模块重建，依次在引擎根目录用 `git apply --ignore-space-change` 应用下列补丁。使用发布页的引擎源码包时跳过此步。

1. `web-audio-0270225.patch` 将 Web 音频设备更新移到浏览器主线程，解码仍在工作线程。调整异步播放启动、回调持有期、停止与线程退出顺序。
2. `web-compat-5779b62.patch` 改进 Web 工具栏、设置界面点击与布局，及时回收已经停止使用的纹理。
3. 依次应用 `web-motion-still.patch`、`web-restore-transition.patch`、`web-engine-lifecycle.patch`、`web-restore-isolation.patch`，包含图片回退、恢复时钟、事件及转场修复。

模组从 `src/main/resources/krkr/` 加载自己的网页入口、虚拟文件系统、JS 和 TJS，适配层单独打包。`kirikiroid2-web-story.patch` 记录这部分脚本相对于上游的差异，编译 WASM 无需应用它。

## 构建与重新链接

使用无空格目录。正式构建使用 Emscripten 6.0.9（SDK 构建 f04ea239d533260dd1db760dd2d668d5f9a88d6b）、CMake 3.31.10、Ninja 1.13、Bison 3.8.2、Python 3 和 [vcpkg b1e15efe](https://github.com/microsoft/vcpkg/tree/b1e15efef6758eaa0beb0a8732cfa66f6a68a81d)。安装并激活 SDK，设置 EMSDK 和 VCPKG_ROOT，确保可执行 emcc、vcpkg、cmake、ninja 和 bison。初次构建需取得其余开源依赖。

- 引擎的 `vcpkg-configuration.json` 固定了依赖基线。引擎源码包的 `downloads/` 提供 FFmpeg、7-Zip、GLib、gettext、libiconv、libexif、libgdiplus、Cairo、unRAR、uchardet 的源码归档与 SHA-512 清单。可将归档复制到 vcpkg 下载缓存。使用的端口定义与补丁在 `engine/vcpkg/ports` 和 `vcpkg/ports`。其他端口按固定基线和 Emscripten 版本取得。
- Windows 构建用 LLVM-MinGW 20261215 和 WinBison，主机 triplet 为 `x64-mingw-static`。如使用同一套 MinGW 主机工具，将基线 `ports/gettext` 复制到独立 overlay 下的 `gettext` 目录，放入 `windows-host/gettext-mingw.patch`，在 portfile.cmake 的 PATCHES 列表中将它追加到 `0001-xgettext-Fix-some-test-failures-on-MSVC.patch` 后。用 VCPKG_OVERLAY_PORTS 指向该 overlay。该补丁只用于主机上的 gettext 工具。
- Windows 在 `engine` 下执行以下命令。其他平台应选用对应的主机 triplet 与 Bison。正式编译沿用了第一份引擎补丁的构建标识，完整版本由源码补丁和产物哈希确定。

```powershell
cmake --preset "Web Release Config" -DVCPKG_HOST_TRIPLET=x64-mingw-static -DKRKR2_WEB_ENABLE_SOURCE_MAP=ON -DKRKR2_BUILD_VERSION=webdisplay-266u5 "-DBISON_EXECUTABLE=$((Get-Command win_bison.exe).Source)" "-DPython3_EXECUTABLE=$env:EMSDK_PYTHON"
cmake --build out/web/release --target krkr2 --parallel 10
```

替换依赖时，复制相应端口到本机 overlay，修改源码版本、校验值和补丁，保留其余上游配置。从新构建目录重新配置并链接。也可以直接修改引擎自带的 overlay。FFmpeg 3.3.9 本次使用 LGPL 2.1 或更高版本配置，GPL 与 nonfree 均关闭。参阅 [FFmpeg 项目](https://ffmpeg.org/)和[许可说明](https://ffmpeg.org/legal.html)。引擎许可见 `engine/LICENSE`，依赖声明见 `NOTICES.txt`。各源码保留原有许可。

## 在模组中使用自己的构建

取同一次构建的 `index.js`、`assets.zip` 和 `index.wasm`。将前两者放入模组的 `src/main/resources/krkr/`，后者放在 `libs/`。修改 ABI 或启动配置时也要同步调整网页入口。自行重编译的产物可能与正式版本的哈希不同。更新 `build.gradle` 的三个 SHA-256、`GalRuntime.java` 的 WASM 字节数和 SHA-256，按模组的 BUILDING.md 重建 JAR 并运行检查。无需发布者密钥。
