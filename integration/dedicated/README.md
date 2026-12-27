# WebDisplay-KRKR 独立服回归

这组测试用于 Minecraft 1.21.1、NeoForge 21.1.268 和 WebDisplay-KRKR 2.6.2。测试模组只放在隔离的 ModDevGradle 工程中。不要将它放进正式整合包。

## 独立服三客户端点击回归

使用 `integration/Run-Regression.ps1` 的 `-Trio -Preinstalled` 模式。在四个 PowerShell 窗口分别运行同一条命令，使用全新的轮次名。先启动 `server`，出现 `signals/boot-1` 后再分别启动 `host`、`guest` 和 `third`。四个角色共用同一份本地游戏包，省去传输时间。测试服只监听本机回环地址。

~~~powershell
./integration/Run-Regression.ps1 -Trio -Preinstalled -Round clicks01 -Role server -GalPackage $gameZip -Libraries $mcefLibraries -EngineFile $wasm -Offline
~~~

首次进入会自动建屏并开局。在项目根目录通过下列命令操作测试端。坐标仅对应本次《千恋万花》中文版的 640×360 画面。空手经过方块命中和物品交互，激光笔经过按下、射线判定和松开。后台窗口由测试夹具临时模拟焦点。

~~~powershell
$drive='./integration/regression/Trio.ps1'
$round='clicks01'
& $drive -Round $round -Expect STOP -Timeout 60
& $drive -Round $round -Action 'hand 295 240 8 0'
& $drive -Round $round -Peer guest -Action 'laser 295 240 8 0'
Start-Sleep -Seconds 7
& $drive -Round $round -Peer guest -Action clearHand
& $drive -Round $round -Action 'hand 52 125' -Expect WAIT
& $drive -Round $round -Action 'hand 366 351' -Expect MENU
# 只在漏点场景运行下面两行
& $drive -Round $round -Peer third -Action missOne
Start-Sleep -Milliseconds 350
& $drive -Round $round -Action 'returnHand 490 342 521 351' -Expect MENU -Tag wd-dialog
& $drive -Round $round -Action 'hand 285 187' -Expect CHOICE
& $drive -Round $round -Peer all -Action 'vote 1' -Expect WAIT
& $drive -Round $round -Finish
~~~

复测激光笔时，将设置、返回和确认操作改成 `-Peer guest` 与 `laser`、`returnLaser`。返回命令在该端首次重新观察到 WAIT 的游戏刻发出下一次点击。可用 `hand 295 240 10 1` 测试剧情中每刻点一次，最后两项分别是次数与间隔刻数。连点要按 `server/phase-1.log` 的房间、点击编号和投递编号核对，区分换页拦截与超时。

`-Expect` 要求三端连续两次完整状态一致。确认跳转时同时传入 `-Action` 与 `-Expect CHOICE`，要求三端聊天都出现相同的新投票编号。核对选后路线、恢复端数量和服务端的恢复耗时。结束时检查四个进程正常退出。测试目录中的游戏包、画面、书签和日志只供本地排查。

### 另一种工具栏与首次提示

下面的坐标只用于本次《少女领域》640×360 测试画面。沿用上面的四端启动方法和 `$drive`、`$round`。全新测试档首次跳转会遇到一次性通知。

~~~powershell
& $drive -Round $round -Expect MOVIE -Timeout 35
& $drive -Round $round -Action 'hand 295 240 3 1' -Expect STOP -Timeout 42
& $drive -Round $round -Action 'hand 61 325' -Expect WAIT -Timeout 30
& $drive -Round $round -Action 'hand 385 349' -Expect MENU
& $drive -Round $round -Peer third -Action missOne
Start-Sleep -Milliseconds 380
& $drive -Round $round -Action 'returnHand 598 337 481 349' -Expect MENU -Tag wd-dialog
& $drive -Round $round -Action 'hand 270 187' -Expect NOTICE
& $drive -Round $round -Action 'hand 427 130' -Expect CHOICE -Timeout 25
& $drive -Round $round -Peer all -Action 'vote 1' -Expect WAIT
~~~

连续开局用 `menu` 打开屏幕管理页，等列表出现后发 `start`。看过通知后，直接用 `-Action 'hand 270 187' -Expect CHOICE` 代替上面两条确认命令。测试结束后执行 `& $drive -Round $round -Finish`。

混合已读状态时，用 `menu`、`stop` 结束一局，等各端记录 `VM closed`。只给需要模拟新玩家的测试端发 `freshProfile`，确认 `fresh origin ready` 后重新开局。测试端会换用新的本地端口来隔离浏览器存储，保留原数据。此命令只在三端测试夹具内生效，要求当前实例目录与测试目录一致，且本机已没有在用的游戏页面。

检查两端已经到达同组选项、另一端仍在通知时，三端是否已经收到同一投票。在有通知的一端先投票再关闭通知，另两端等三端一致后再投。若只有一端到达分支，先让一名玩家确认通知，检查第二人到达后才发邀请。通过 `KRKR choice retry`、`local=true` 和玩家编号确认补跳及点击只发给相应玩家。

每局只投一次且三人全票一致的回归，结束后可用下列命令检查日志。将 `-Rooms` 设为实际开局次数。脚本要求三端邀请编号顺序一致，逐局核对聊天记录里的投票回执和三票胜出项。每个共享点击应有三份回执，私人点击仅回到操作者，失效坐标没有下发。另用 `Trio.ps1` 检查每一步的实时剧情状态。

~~~powershell
./integration/regression/Verify-Trio.ps1 -Round $round -Rooms 7
~~~

要单测工作线程的错误上报，可在已对齐的对白页给一个测试端发送 `workerNoise`，再发 `workerFault`。二者分别在临时 Worker 中抛出普通 TypeError 和 WebAssembly.RuntimeError，再按引擎的处理方式转抛事件。检查前者不会重建播放器，后者仅触发一次 `reason=1`。另两端的 VM 编号应保持不变。对比故障前后三端完整状态，随后再开关一次设置检查输入。此步骤验证上报与恢复，不复现底层 WASM 内部的错误调用。

首份书签晚到的场景，在标题点击开始后约 1.6 秒向一端发 `workerFault`。确认服务端先记录故障，后记录首份 `WAIT` 书签。若故障端已错过片头，允许一次 `KRKR missed intro` 重新载入。等三端对齐后再执行连点、开关设置、跳转及投票，检查设置不能退回标题。

## 双客户端运行环境

1. 在 Windows 上准备 PowerShell 7、JDK 21、Node.js 22.17 或更高版本，以及能构建主项目的 Gradle 环境。准备已下载并解压的 MCEF 原生库父目录 `mods/mcef-libraries`，供两个客户端只读复用。
2. 在源码根目录运行。构建模组，或向脚本传入 `-WebDisplaysJar` 指定已有 JAR。
3. 准备自己已有的同版本《千恋万花》ZIP，包含根目录 `data.xp3`。脚本按该游戏的中文界面和第一处分支写断言。包与测试工程放在同一 NTFS 卷，供甲以只读方式使用硬链接。乙和服务器分别需要约 1.14 GiB 的独立游戏包空间，另需为三个开发环境留出空间。
4. 关闭可能争用鼠标的游戏，保持两个测试窗口运行。首次运行需让 Gradle 获取独立服的依赖。之后可加 `-Offline` 使用已缓存的依赖。

~~~powershell
./integration/Test-Dedicated.ps1 -Libraries 'D:\test\mcef-libraries' -GalPackage 'D:\test\LocalGame.zip' -WebDisplaysJar 'D:\test\WebDisplay-KRKR-2.6.2.jar'
~~~

## 断言

- 三端各只有同一份 WebDisplay-KRKR 模组。服务端用模组列表和 JVM 类加载日志检查浏览器隔离，并确认没有下载目录。两个客户端必须正常退出。

- 首轮，独立服只绑定本机回环地址。甲乙分别通过 TCP 入服，乙和服务器必须空库。甲从 Gal 菜单上传，校验成功后点击启动。乙没有菜单动作。检查分块计数、完整传输、Boss 条和三份文件的 SHA-256、文件 ID。
- 甲乙各自启动引擎，等标题同步后进入新游戏。两端从聊天投票选择第一项。对比完整 StoryState，再断开客户端并停服。离线解析服务器世界目录里的 `data/webdisplay_krkr_rooms.dat`，核对房间键、书签摘要和完整的引擎状态。
- 第二轮沿用同一世界和所有游戏库，重新启动三个 JVM。测试端验证旧屏幕存在。甲在游戏库点击“继续”，乙无须选游戏。对比两个引擎与停服前的状态，验证没有再次传输 ZIP 或补放历史操作。乙再推进一句并对比两端。稳定停留超过 30 个刻后应保存这一句。停服后要求世界文件与这句对白一致，且书签哈希发生变化。
- 第三轮，验证恢复到第二轮保存的对白。乙继续推进一句，至少等待 34 秒，服务器在确认两位玩家在线时正常停机，并由两个客户端确认浏览器关闭。离线核对停机前两端状态、新书签及世界文件。
- 第四轮，验证现在读到的是新一句，并核对服务端书签摘要、房间和游戏包。最后正常断开并停服。
- `integration/run/dedicated/<轮次>` 下保留各端日志、截图、验证 JSON 和隔离世界。测试只在运行目录内创建测试游戏文件。该目录包含游戏资源与房间进度，请勿发布。单步运行可使用 `Run-Dedicated.ps1` 分别启动三个角色，向本次 `signals` 目录写入 `stop-1` 至 `stop-4` 可请求相应阶段的测试服正常停机。
