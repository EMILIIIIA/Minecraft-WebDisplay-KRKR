# 安装与构建

## 客户端安装与恢复

以下路径以 Minecraft 实例目录为准。独立服跳过这两项。浏览器首次安装需要网络，KRKR 引擎随 JAR 提供。

### 浏览器

Windows x64 使用 Chromium 158.0.8127.108。[上游发布页](https://github.com/anomalyco/cef-builds/releases/tag/158.0.7%2Bg8900448%2Bchromium-158.0.8127.108)上的 `cef_binary_158.0.7+g8900448+chromium-158.0.8127.108_windows64_minimal.tar.bz2` 约 174 MiB。下载后保持压缩状态，重命名为 `windows_amd64.tar.bz2`，放在以下位置并重启客户端。

```text
config/mcef/cef-158.0.7-108-jcef-2af1f761/windows_amd64.tar.bz2
SHA-256  c489f316efc1eab60e2d3c7b5af6b6431d1216581d21dfd0e54ff6e6248e32a7
```

解压后的内核由安装器管理，位于 `mods/mcef-libraries/`。更新模组 JAR 时保留缓存和浏览器用户数据。安装器会识别已淘汰的旧版本并按校验结果清理。

### KRKR 引擎

2.6.3 包含配套引擎（22,682,617 字节）。首次打开 Gal 时客户端校验缓存，必要时从 JAR 解包到同目录的临时文件，校验通过后替换旧文件。安装失败时检查磁盘空间、缓存目录权限以及 JAR 是否完整，再选择 Gal → 恢复 → 仅重连我。

```text
config/webdisplay-krkr/.runtime/index.wasm
SHA-256  60327d984d37f8b07b242830a71566fffcbeb895ff98c3d2fa466ff9232a3b6e
```

网页脚本与引擎版本配套，校验失败时客户端会中止加载。普通网页不依赖这个文件。PowerShell 可用 `Get-FileHash -Algorithm SHA256 -LiteralPath 文件路径` 复核。

## 从源码构建

在 [Releases](https://github.com/EMILIIIIA/Minecraft-WebDisplay-KRKR/releases) 下载匹配的源码包，或检出对应标签。准备 JDK 21。首次构建需要联网获取 Gradle 8.8、ModDevGradle 2.0.141 和 NeoForge 21.1.268 的开发依赖。

把 Minecraft 1.21.1 的 NeoForge 版 [Jade](https://www.curseforge.com/minecraft/mc-mods/jade) 15.11.0 和 [Sable](https://github.com/ryanhcode/sable) 2.0.6 分别放在 `libs/jade.jar` 和 `libs/sable.jar`，也可以使用下面的路径参数。构建会从 Sable 的嵌套 JAR 读取 Companion。两者仅用于编译可选适配，运行时可不装。在本次编译使用的模组元数据中，Jade 标为 CC-BY-NC-SA-4.0，Sable 标为 PolyForm Shield 1.0.0。请从相应项目获取依赖。

从 2.6.3 正式 JAR 中按 ZIP 格式取出 `krkr/index.wasm`，放在 `libs/index.wasm`，也可以指定 `-PkrkrEngine`。Git 中保留源码补丁，生成的 WASM 只随 JAR 提供。自行编译、修改或替换播放器请参阅[引擎构建说明](engine-patches/README.md)。

```powershell
.\gradlew.bat build
# 使用自定义依赖路径时
.\gradlew.bat "-PjadeJar=D:\deps\jade.jar" "-PsableJar=D:\deps\sable.jar" "-PkrkrEngine=D:\deps\index.wasm" build
```

Linux 和 macOS 可用 `./gradlew`。成品在 `build/libs/WebDisplay-KRKR-2.6.3.jar`。构建包含游戏库入口识别、书签、剧情状态、语言资源和贴图检查。正式更新实例时退出游戏，删除旧模组 JAR 后放入新文件，无需保留 `.disabled` 副本。

## 替换 MCEF

[库的修改说明](mcef/CHANGES.md)和[许可证](mcef/LICENSE)与对应源码同在 `mcef/`。可以修改 `mcef/src/` 或用兼容实现替换其中的库代码，保留模块接口和资源路径。运行 `./gradlew :mcef:jar :mcef:sourcesJar build` 即可生成新的库、源码和重新链接的外层模组。需要时与上面一样传入 Jade 和 Sable 路径。构建不需要发布者密钥。

嵌套库为普通游戏库，不声明独立模组。外层只在客户端应用 MCEF 混入。JCEF 桥接文件的来源及校验值见 [pin_windows_cef.py](mcef/tools/pin_windows_cef.py)。使用原有桥接文件构建时无需运行该脚本。修改 CEF 发行包时需同步复核版本、原生接口、校验值和许可。

## 验证

- 使用 `./gradlew :mcef:launcherChecks :mcef:runtimeChecks -PlauncherRuntime=<已展开的windows_amd64目录> -PwindowsArchive=<完整压缩包路径>` 验证 Windows 启动和安装。测试会使用隔离目录。
- `./gradlew checkEngineCache` 离线验证首次安装、缓存复用、旧版替换、截断、超长、哈希错误和临时文件清理。`node integration/regression/RoomStreams.cjs` 检查书签读写及异常输入。
- [独立服双客户端回归](integration/dedicated/README.md)会检查服务端类加载、游戏传输、多人同步和退出恢复。测试脚本只用于本地环境，游戏、存档和测试运行目录不随源码提供。
