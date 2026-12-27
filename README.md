# WebDisplay-KRKR

> **AI 开发提示**　项目发起人 EMILIIIIA 只提供了实现思路和方法。本分支新增功能和修复的具体代码由 OpenAI Codex 编写。上游代码和资源归原作者所有。介意 AI 编写模组的玩家，请在安装前留意。

在 Minecraft 的方块屏幕上浏览网页、同步看视频，或和朋友一起玩 KRKR 游戏。基于 WebDisplays REMASTER 2.1.0，沿用 `webdisplays` 模组 ID。

## 做了什么

- **联机 Gal**　每位玩家在本机运行游戏，服务器同步剧情进度和操作。支持上传、缺包下载、哈希校验、聊天投票、断线追赶和房间存档。个人存档独立保存。
- **网页屏幕**　改进 B 站和 YouTube 播放同步，支持音量记忆、激光笔指向和远程键盘。修复键盘崩溃、离屏后仍有声音等问题。
- **单 JAR**　内置修改版 MCEF，只有客户端启动浏览器。可选适配 Sable / 机械动力航空学、Jade 和 Punchy。

## 安装

**2.6.2 沿用协议 13。** 修复近距离看向大屏边缘时画面变黑的问题。安装和联机时请使用配套版本。详见[近距离显示修复](RELEASE-2.6.2.md)、[入口识别说明](RELEASE-2.6.1.md)、[已知问题](RELEASE-2.6.0.md)和[验证记录](REQUIREMENTS.md)。

1. 使用 Minecraft Java 1.21.1、Java 21 和 NeoForge。验证环境为 NeoForge 21.1.268、Windows x64。
2. 在 [GitHub Releases](https://github.com/EMILIIIIA/Minecraft-WebDisplay-KRKR/releases/tag/v2.6.2) 下载 `WebDisplay-KRKR-2.6.2.jar`。退出游戏和服务端，移出旧版 WebDisplays、WebDisplay-KRKR 和独立 MCEF。客户端和独立服的 `mods/` 都只放一份同版本 JAR。依赖独立 MCEF 模组 ID 的其他模组可能不兼容。
3. 客户端首次启动按需下载浏览器内核。玩 Gal 时优先复用本机缓存，缺少有效引擎时先从固定构建下载，再尝试主站。下载失败后，聊天栏会显示两个下载链接和本机保存路径。[手动安装与构建说明](BUILDING.md)

## 开始使用

- 将屏幕方块铺成实心矩形，例如 5×3。空手右键启用，**Shift + 右键**打开设置。要拆屏，先选“停用整屏”，再逐块挖掉。
- 将每款游戏的 XP3 放在 `config/webdisplay-krkr/游戏名/`，也可放入根目录直接含 XP3 的 ZIP。入口可以使用原来的文件名。多个启动包的特殊情况见[手动指定入口](RELEASE-2.6.1.md)。打开设置里的 **Gal** 页，选择“本机上传”或从“服务器游戏”启动。附近玩家会自动同步。
- 手持远程键盘对准屏幕右键开始输入，再次右键退出。激光笔直接指向屏幕即可移动光标。
- 首次下载 KRKR 引擎时，顶部 Boss 条显示来源、进度与速度。多人剧情发生偏差时会自动尝试校准。需要手动处理时进入 **Gal → 恢复**，可以跟随基准玩家或仅重连本机。管理者可以切换基准玩家。
- 若有人仍在 Gal 自带设置里，请先关闭设置。聊天中可以提前投票，选项对齐后再结算。

本项目不附带游戏。请只使用可信且有权分享的游戏包。移植版、加密包或依赖特殊插件的作品可能无法运行。

WebDisplays 和本分支独立新增的代码均采用 [MIT](LICENSE)。MCEF 及其修改沿用 [LGPL-2.1 或更高版本](mcef/LICENSE)。[完整许可与来源](THIRD_PARTY_NOTICES.md)

[需求与历史记录](REQUIREMENTS.md) · [双客户端测试](integration/dedicated/README.md)
