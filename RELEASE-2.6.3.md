# WebDisplay-KRKR 2.6.3

适用于 Minecraft Java 1.21.1、NeoForge 和 Java 21。**客户端和独立服都用同一个 `WebDisplay-KRKR-2.6.3.jar`**。沿用协议 13，建议所有参与者同时升级。旧版本可能无法读取新版支持的无缩略图书签。

## 更新内容

- **连续跳转**　将 Web 音频设备更新放回主线程，调整解码线程退出、异步回调和纹理回收时机，降低卡死和内存持续增长的风险。默认关闭定期重载播放器的选项。
- **多人同步**　错开各客户端的跳转请求。恢复时多次核对剧情状态，减少重复操作和投票后的错位。识别长片头，减少“长时间未推进”的误报。
- **房间书签**　支持宽高都为零的无缩略图书签，继续校验数据长度和格式。
- **引擎工具栏**　修复部分按钮文字、点击区域和横屏设置页布局。游戏本身支持哪些语言仍取决于游戏包。
- **首次运行**　JAR 内置配套的 Kirikiroid2-Web 引擎，进入 Gal 时从本机解包并校验，自动更新旧引擎缓存。浏览器内核仍按需下载。无需更换游戏包或清空存档。

## 已知限制

- 《绽放青春全力向前冲》在标题页重复选择当前语言仍可能报错。切换语言后如需关闭列表，请用展开按钮收起。
- 《Clover Day’s》访客从标题页直接恢复投票后的书签时，对话框仍可能偏移或消失。这两个按游戏包识别的专用处理暂留实验分支。
- 这次在隔离独立服和三个客户端上验证了上述两款游戏的正常跳转及同步，另测了前者的工具栏和访客书签恢复、后者的投票。未在本轮观察到 WASM 异常。本轮没有重新执行 30 轮长时间压力测试，其他游戏仍可能存在兼容性问题。

## 发布文件

普通玩家只需下载 JAR。更换前请退出游戏并备份存档，移出旧版 WebDisplays、WebDisplay-KRKR 和独立 MCEF。请勿同时安装多个版本。

- `WebDisplay-KRKR-2.6.3-source.zip` 提供模组、适配层、MCEF 源码和引擎补丁。
- `WebDisplay-KRKR-2.6.3-engine-sources.zip` 提供引擎、依赖源码、补丁及重建说明。
- `SHA256SUMS.txt` 可用于核对这三个文件。

本项目不包含游戏。参阅[安装与构建](https://github.com/EMILIIIIA/Minecraft-WebDisplay-KRKR/blob/v2.6.3/BUILDING.md)、[引擎构建与替换](https://github.com/EMILIIIIA/Minecraft-WebDisplay-KRKR/blob/v2.6.3/engine-patches/README.md)和[第三方许可](https://github.com/EMILIIIIA/Minecraft-WebDisplay-KRKR/blob/v2.6.3/THIRD_PARTY_NOTICES.md)。
