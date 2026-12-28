# 许可与来源

## 适用范围

WebDisplays 和本分支有权单独授权的新增代码均采用 [MIT 许可](LICENSE)，包括联机逻辑、测试和工具。下列第三方组件及其修改保留各自的许可。分发时请保留相应声明。

- [WebDisplays](https://github.com/CinemaMod/webdisplays)、[NeoForge 移植](https://github.com/brother-bill/webdisplays-mc) 和 [WebDisplays REMASTER](https://www.curseforge.com/minecraft/mc-mods/webdisplays-remaster) 使用 MIT。基于 REMASTER 2.1.0 发布包还原的部分沿用其授权和署名，见 [NOTICE](NOTICE)。
- [CinemaMod MCEF](https://github.com/CinemaMod/mcef/tree/4cecd7b1f009280694a42c255398a3e3d2ca417c) 及本分支的 MCEF 修改适用 [LGPL-2.1-or-later](mcef/LICENSE)。组件独立封装于 `META-INF/jarjar/`。同一发布页提供完整对应源码、[修改记录](mcef/CHANGES.md)和[替换方法](BUILDING.md)。允许用户为自己修改及为调试这些修改进行逆向工程。
- [CCBlueX/java-cef](https://github.com/CCBlueX/java-cef/tree/2af1f7618b6923f14ccb0e54e93c63edd49635cb) 的 Java 绑定、Windows x64 的 `jcef.dll` 和 `jcef_helper.exe` 采用 BSD 风格许可，保留 [JCEF、CEF 和 Chromium 声明](mcef/licenses)。这些声明也在嵌套 JAR 的 `META-INF/licenses/`。
- [Kirikiroid2-Web](https://github.com/fenghengzhi/kirikiroid2-web/tree/443ccb37b181cebe2cdc4472f0aa8c58b88ed51e) 的 WebAssembly、脚本、界面及修改保留[上游各项许可](src/main/resources/krkr/LICENSE-Kirikiroid2-Web.txt)。本版修改了音频调度、线程退出、渲染资源回收和工具栏。模组另有本机加载、虚拟文件系统、存档隔离和剧情同步适配。见[引擎构建与替换](engine-patches/README.md)和[依赖许可](LICENSES/Kirikiroid2-Web-Dependencies.txt)。[Emscripten](LICENSES/Emscripten.txt) 生成代码采用 MIT 选项，Droid Sans Fallback 的 [Apache 2.0 许可](LICENSES/DroidSansFallback.txt)也在 `krkr/assets.zip` 内。
- 播放器使用 [FFmpeg](https://ffmpeg.org/) 3.3.9 的库，适用 [LGPL 2.1 或更高版本](mcef/LICENSE)。请参阅 [FFmpeg 许可说明](https://ffmpeg.org/legal.html)。同一发布页的 `WebDisplay-KRKR-2.6.3-engine-sources.zip` 提供修改后的引擎源码、依赖源码、构建脚本和补丁。用户可以自行修改、重新链接并替换这些库，也可以为调试这些修改进行逆向工程。其他组件保留各自许可，包括 7-Zip 和 unRAR 的使用限制。
- [JSZip 与 pako](src/main/resources/krkr/LICENSE-JSZip-pako.txt) 和 [jQuery 3.3.1](LICENSES/jQuery.txt) 使用 MIT。源码仓库含 Gradle Wrapper，适用 [Apache 2.0](LICENSES/Apache-2.0.txt)。

## 单独取得的组件

- Minecraft、NeoForge、Jade、Sable、Create 和 Punchy 由使用者按需安装，各自的代码和模组包不随本项目分发。
- 客户端单独获取 [Windows x64 的 CEF 发行包](https://github.com/anomalyco/cef-builds/releases/tag/158.0.7%2Bg8900448%2Bchromium-158.0.8127.108)或其他平台对应的运行库。完整浏览器内核和游戏包需另行取得。
- 游戏数据及其再分发权归相应权利人。上传前请确认具有向服务器和其他玩家分享的授权。
