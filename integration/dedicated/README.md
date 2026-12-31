# WebDisplay-KRKR 独立服回归

这组测试用于 Minecraft 1.21.1、NeoForge 21.1.268 和 WebDisplay-KRKR。请为每个角色指定同一候选版本。测试模组只放在隔离的 ModDevGradle 工程中。不要将它放进正式整合包。

## 独立服三客户端点击回归

使用 `integration/Run-Regression.ps1` 的 `-Trio -Preinstalled` 模式。在四个 PowerShell 窗口分别运行同一条命令，使用全新的轮次名。先启动 `server`，出现 `signals/boot-1` 后再分别启动 `host`、`guest` 和 `third`。四个角色共用同一份本地游戏包，省去传输时间。测试服只监听本机回环地址。游戏 ZIP、模组 JAR 和客户端的引擎文件都通过真正的文件符号链接复用。创建后检查链接类型、指向和可读性。普通游戏目录的链接不会被自动信任。

~~~powershell
./integration/Run-Regression.ps1 -Trio -Preinstalled -Round clicks01 -Role server -GalPackage $gameZip -Libraries $mcefLibraries -EngineFile $wasm -Offline
~~~

离线复测可以加 `-SharedArtifacts $dir`。指向同一集成测试工程生成的 `build/moddev/artifacts` 中四个普通 JAR 所在的只读目录。确认 NeoForge 版本、构建脚本和依赖一致，保留一份已核验的依赖，跨客户端和轮次用符号链接复用。启用后跳过 `createMinecraftArtifacts`，避免 Gradle 改写共享源文件。请始终把共用目录放在轮次目录外。不要把主模组工程中带访问转换的编译输出与测试依赖混用。源文件或链接不符合要求即终止。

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

## 旧版双客户端传输用例（历史记录）

下面的 2.6.3 传输测试会在接收端写入完整的游戏包，旧脚本还需要前台窗口。当前本机回归请用上面的后台三客户端预装流程。

1. 在 Windows 上准备 PowerShell 7、JDK 21、Node.js 22.17 或更高版本，以及能构建主项目的 Gradle 环境。准备已下载并解压的 MCEF 原生库父目录 `mods/mcef-libraries`，供两个客户端只读复用。
2. 在源码根目录运行。构建模组，或向脚本传入 `-WebDisplaysJar` 指定已有 JAR。
3. 准备自己已有的同版本《千恋万花》ZIP，包含根目录 `data.xp3`。脚本按该游戏的中文界面和第一处分支写断言。旧版要求包与测试工程在同一 NTFS 卷，使用硬链接，乙和服务器还会写入完整副本。该流程不适用于要求符号链接的环境。
4. 关闭可能争用鼠标的游戏，保持两个测试窗口运行。首次运行需让 Gradle 获取独立服的依赖。之后可加 `-Offline` 使用已缓存的依赖。

~~~powershell
./integration/Test-Dedicated.ps1 -Libraries 'D:\test\mcef-libraries' -GalPackage 'D:\test\LocalGame.zip' -WebDisplaysJar 'D:\test\WebDisplay-KRKR-2.6.3.jar'
~~~

## 断言

- 三端各只有同一份 WebDisplay-KRKR 模组。服务端用模组列表和 JVM 类加载日志检查浏览器隔离，并确认没有下载目录。两个客户端必须正常退出。

- 首轮，独立服只绑定本机回环地址。甲乙分别通过 TCP 入服，乙和服务器必须空库。甲从 Gal 菜单上传，校验成功后点击启动。乙没有菜单动作。检查分块计数、完整传输、Boss 条和三份文件的 SHA-256、文件 ID。
- 甲乙各自启动引擎，等标题同步后进入新游戏。两端从聊天投票选择第一项。对比完整 StoryState，再断开客户端并停服。离线解析服务器世界目录里的 `data/webdisplay_krkr_rooms.dat`，核对房间键、书签摘要和完整的引擎状态。
- 第二轮沿用同一世界和所有游戏库，重新启动三个 JVM。测试端验证旧屏幕存在。甲在游戏库点击“继续”，乙无须选游戏。对比两个引擎与停服前的状态，验证没有再次传输 ZIP 或补放历史操作。乙再推进一句并对比两端。稳定停留超过 30 个刻后应保存这一句。停服后要求世界文件与这句对白一致，且书签哈希发生变化。
- 第三轮，验证恢复到第二轮保存的对白。乙继续推进一句，至少等待 34 秒，服务器在确认两位玩家在线时正常停机，并由两个客户端确认浏览器关闭。离线核对停机前两端状态、新书签及世界文件。
- 第四轮，验证现在读到的是新一句，并核对服务端书签摘要、房间和游戏包。最后正常断开并停服。
- `integration/run/dedicated/<轮次>` 下保留各端日志、截图、验证 JSON 和隔离世界。测试只在运行目录内创建测试游戏文件。该目录包含游戏资源与房间进度，请勿发布。单步运行可使用 `Run-Dedicated.ps1` 分别启动三个角色，向本次 `signals` 目录写入 `stop-1` 至 `stop-4` 可请求相应阶段的测试服正常停机。

## 通用 KAG 候选版的双游戏回归

使用本页的本机三客户端模式和同一候选 JAR，每款游戏各开一个新房间。准备合法取得的本机游戏。由测试人员根据实际画面操作，不读取游戏脚本或拆包。每个检查点保存三端屏幕画面、剧情状态和本机播放器启动次数。把测试记录放在隔离目录。

1. 《绽放★青春全力向前冲！》在标题页重选默认语言，切到简体，用激光笔和空手各重选一次。由访客切到繁体，再重选繁体，切回简体并进入剧情。切换时文字应实际改变，重选时应仅关闭菜单。检查三端标题文字、下一次操作和播放器启动次数。继续通过跳转、影片和图片选项进入路线，再让一名访客重新加入。
2. 《Clover Day’s》进入正文，使用下一选项，正常点击跳过影片。三人投给同一项，待服务器写入正文书签。只对 guest 执行恢复和重新加入，保持另外两端停在原句。对照读档前、重连后和连续推进两句的画面，覆盖不同宽度的对话框。再重复一次单人重连及两次推进。
3. 同时核对状态及可见文字、对话框位置和边界。跳过动画中的帧、鼠标指针和闪动的翻页图标。单有 `ROOM_OK` 或相同对白摘要不能证明画面正确。检查非预期重建、重复投票、恢复超时、异常和各进程退出码。
4. 在模组根目录运行 `node integration/regression/RoomStreams.cjs`，验证书签往返、过期及重复请求、遮挡、缩放和指针参数。Gradle 的 `checkRoomBookmarks` 另测点击顺序、按钮类型和超时边界。

## 30 轮联机与内存回归

每款游戏单独使用一台本机回环独立服和三个客户端，预装同一候选包。正式阶段不更换房间或主动重启播放器。每轮记录三端的跳转回执、到达页面与投票结果。每约两秒记录一次进程私有字节、工作集及可用内存。单独列出三个客户端的 Java、CEF 渲染进程及测试服。最后一轮保留页面静置至少两分钟，重新核对三端状态。

- 《千恋万花》从共同路线第七段出发，连续执行 30 次下一场景。每个正文和选择页以已有测试路线为准，其中 10 轮需三位玩家投票。
- 《少女领域》在指定存档处跳到下一选项，三票选第一项并核对正文。回读同一快存 29 次，共计 30 轮。开场准备步骤单独统计。
- 验收时逐端检查实际加载的 JAR 和引擎，确认无非预期重建、加载失败、投票分歧或缺失的采样。私有字节、工作集和 Java 堆是不同口径。渲染进程已包含在客户端合计中。

## 独立服目录检查

`2.6.3-universal.3` 的路径修复使用两个新目录分别启动独立服。第一处不提供 `wd_next.txt`，第二处预置带空白和前导零的编号。停服后检查各自 `server/run/wd_next.txt` 的值为 0 与 417，原有路径警告消失。只对新建的隔离测试世界使用这些步骤。实际执行 `integration/Run-Regression.ps1` 时应显式传入 `-WebDisplaysJar` 指向候选包。

## 新客、弱网和长时间测试

这些可选开关仅用于新的本机三端轮次。保持后台模式，省略 `-Interactive`。四个角色都传入 `-Trio -Preinstalled -GalPackage $gameZip -WebDisplaysJar $jar -EngineFile $wasm -Libraries $mcefLibraries`。使用标准游戏 ZIP 原件与同一次编译的 WASM 原件。脚本检查符号链接目标，不要把四个角色的目录合并，配置、浏览器资料和存档需要分离。

1. 在服务端启动前创建 `integration/run/dedicated/<轮次>/signals`。若要长测，将 52 到 240 之间的整数分钟写到 `signals/duration-minutes`，外部驱动另行控制实际结束时间。未指定时保持原超时。
2. 要等房间已有存档后再加入，在启动前创建 `signals/late-guest`。启动三个测试端后，用 `Trio.ps1 -Round <轮次> -BeforeGuest -Expect STOP -Timeout 120` 等待房主和第三端到达标题。只操作房主，等两端进入 WAIT 并在服务端日志看到房间保存成功，再创建 `signals/release-guest`。后续命令去掉 `-BeforeGuest`。不要向未加入的新客排队发送输入。
3. 要模拟弱网，在轮次根目录准备 UTF-8 的 `run.json`，至少包含与目录同名的字符串字段 `round` 和整数分钟 `minutes`。独立服写出 `signals/boot-1` 后、客户端启动前，另起后台进程运行 `python -I -B integration/regression/LoopbackLatency.py <轮次根目录>`，等待 `signals/network-ready`。需要 Python 3.11 或更新版本。仅对当前夹具的 127.0.0.1 测试连接生效，不改变操作系统网络设置。
4. 房主直连。访客每个方向增加 75 ± 20 毫秒延迟，限速 2 MB/s。第三端每个方向增加 145 ± 45 毫秒延迟，限速 1 MB/s，持续有流量时约每 13 秒再阻塞 600 毫秒。数据仍按序转发。轮次根目录的 `network.json` 仅记录连接次数、字节统计与排队耗时，不保存内容。运行前创建 `signals/retry-join-third` 可额外让第三端第一次连接在进入世界前中断。仅此测试端收到断开界面后重试一次。检查首次中断、第二次入服和首次房间恢复各自的记录。若在一次跳转前创建 `signals/delay-third-up`，第三端上行会在基础延迟上额外排队 900 毫秒，期间暂停周期性阻塞。创建 `signals/resume-third-up` 或经过 20 秒后自动恢复。用 `extra_delay_chunks` 核对实际覆盖。
5. `Trio.ps1 -Round <轮次> -Peer guest -Action reconnect` 使后台访客断开并重新连接 Minecraft。与只重建播放器的 rejoin 分开统计。核对再入服、原步骤的书签回执和实际画面。投票中断线时，先检查重新发出的邀请编号与原编号相同，再核对每人只投一票、结果一致、下一页正常。用 `-Finish` 结束时检查三个 PASS、独立服干净退出与弱网进程退出。

## 帧缓冲比对

用 `Trio.ps1 -Round <轮次> -Peer all -Action 'surface first'` 请求三份同名快照。等三张 PNG 写完。选取静止区域，避开持续闪动的翻页提示。正文需要覆盖末行下缘，底框、标题和选项分开核对。空正文页还需要对比后续操作前后的画面变化。

~~~powershell
$signals = "./integration/run/dedicated/$round/signals"
$compare = './integration/regression/FrameConsensus.java'
java '-Djava.awt.headless=true' $compare --self-test
java '-Djava.awt.headless=true' $compare $signals full first restored
java '-Djava.awt.headless=true' $compare $signals "$x,$y,$width,$height" first=restored --strict
~~~

单个标签比较同一时刻的房主和两名访客。`first=restored` 将恢复前的房主画面与恢复后三端分别比较。输出 CSV 中，`different` 是任意通道有差异的像素数，`strong` 统计 RGB 绝对差之和大于 42 或透明度有变的像素，`mae` 是 RGB 每通道平均绝对差。`--strict` 在出现明显差异时返回非零。动态区域另查同时刻画面和连续采样，不可用整帧均值代替文字末行检查。截图只作本机取证，游戏内容不随代码发布。

## 2.6.3-universal.4 片头与冷恢复

1. 用同一 JAR 启动一个本地独立服和三个全新的客户端。在第一次标题 STOP 前只请求状态和截图，不发送游戏输入。从各端播放器创建到首次观测 STOP 分别计时。手动开始后的等候另计。
2. 用正常按钮进入正文，等三端稳定，记录书签。只重建一名玩家的播放器。核对恢复前后完整状态、实际可见文本与对话框。服务端记录的 checkpoint 起止步应相等。对照回执确认快速读档实际使用了布局校验，不能仅凭速度判断。
3. 覆盖剧情影片停留、投票后冷恢复、宽窄框切换、第二次恢复及连续翻页。另测语言切换和图片选项。若多个页面报告相同的等待状态，另查三份翻页回执、下一步书签和实际画面变化。
4. 检查三端与服务端 JAR、三端 WASM、异常消息、恢复次数及退出状态。夹具只在客户端声明能力且服务器确认后接受扩展布局，并检查字段的长度和范围。固定的图像采样区域和手动操作记录仅用于回归。
5. 在项目根目录运行 `node integration/regression/RoomStreams.cjs` 和已有的本地 Gradle 构建。脚本中的损坏书签用例预期会记录四次拒绝。附带的引擎补丁与内置适配脚本同步。

### 片头跳过的时机

已进入标题后，同一进度连续恢复三次。分别记录建立新播放器、引擎连接、首次标题状态、本机确认及服务端收到书签的时间。遇到影片时由本机适配脚本等待稳定信号，避免在第一条状态上提前发送控制键。复查三端正常入场和冷恢复。跳转中途的剧情影片仍应等待玩家操作。用 `RoomStreams.cjs` 检查过早请求、重复请求和手动跳过，用 `RestoreWait.tjs` 检查按钮、菜单、自动播放以及书签状态。

### 通知后的临时空页

1. 使用全新隔离存档，选择首次查找下一个选项会出现单按钮通知的流程。分别在直连和回环弱网下运行，记录通知确认、临时空页、正式停页与选项出现的相对时间。三端都能看到短暂的空页，仍可能随后自动恢复演出。
2. 只由玩家确认通知一次。临时空页保持时间若不足 100 个服务器刻，不能在此处固定恢复点并续跳。检查后续三端回执、同一轮投票、投票后的完整状态和快存再读。排查 `local recovery`、`rollback unconfirmed`、旧票重复或第三端独自停留。另测无正文且持续停留的自绘页面，确保仍能建立书签。
3. 合成用例分别覆盖演出中、绘字中、自动和跳读状态下才收到的指令。核对带页面编号的过期跳转只回报保护结果，同一序号不会重复执行。无编号的历史跳转与普通翻页保留原有行为。首次通知会额外等待页面稳定，计时应分开列出初次操作与后续不再出现通知的操作。

### 校准与直接跳转重合

1. 在弱网三端快速读档，等三端分别报告相同正文停页两次。出现自动校准的第一轮只读探测时，由原操作者在控制菜单点一次“下一选项”。记录请求、校准以及新探测的先后顺序。
2. 原组自行对齐时，应先看到一次 `outcome=waiting`，随后为 `outcome=recheck`。须重新向原有三端发出同一编号的跳转探测，不能复用校准时的各端独立编号。检查新的跳转回执、实际选项和投票结果。
3. 若校准时有新分支、不同页、离场、重连、恢复或真实追赶，应撤销请求。重复发起不能累计执行。另测菜单、空页和连续播放不进入待处理请求。原始失败和独立时序对照分开记录。

### 通知确认的分发范围

1. 让访客在房主到达首句后加入，正常推进一页，打开菜单并返回。让同一组玩家查找下一选项。保留第三端的上行延迟，确认三端连续两次显示同一单按钮通知后，再让房主确认一次。
2. 在测试目录的 `signals` 下先创建 `delay-notice-report`，再创建 `delay-third-up`，此时第三端单向附加延迟为 2,350 毫秒。仅有后一个文件时保持原有的 900 毫秒。附加延迟在 20 秒内自动结束，也可以用 `resume-third-up` 提前结束。另测通知按钮已经显示一段时间的情况，先多等约 1.2 秒，再核对一次三端停页，仍一致后才确认。
3. 检查同一条操作只占用一个新步骤，按原参与者每人送达一次，有三个不同的送达编号，随后三端到达同一组选项并各投一票。若只向房主送达、重复续跳或未出现选项则失败。在合成检查中另外覆盖个人通知、延迟的旧页、未完成的淡入、不同菜单和已形成的分支。

### 快速读档确认后的跳转

1. 直连和弱网都以同一位置快存、跳到选项、投票、读档再跳转。每次核对三端的开始、选项和投票后状态，分别统计新回执与快读次数。三端在原页都回报 `guarded` 且没有进入下一目标时，本轮失败。不能仅依据三端一致或操作序号递增判定通过。
2. 在 `RestoreWait.tjs` 里对已确认的非空停页分别组合 `p`、`l` 与 `quake`、`stopquake`。位置和页面保持不变时，跳转只执行一次。反向测试替换窗口或主控制器、改动正文与路线、菜单、选项、离页后返回、自动播放、迟到及重复指令。未见停页的演出标签不能单独取得新许可。
3. 服务器在确认后先等待所有在场玩家页面稳定。验证期间保持原请求截止时间。回放、单页纠偏、提示框确认、玩家主动翻页分别测试。如果使用额外诊断包，单列其结果，正式组重新使用未经插桩的同一候选包。

### 冷读档后演出与后续窗口

1. 从标题手动开始，记录到首个非空页末的用时。此时不应出现 `KRKR loaded bookmark wait`。依次执行单端重连、三端一起重连、再单端重连，用服务端每条 `trackingMs` 计时。三端同时重连时分别统计，不能把三条时间相加。
2. 只有本次书签的冷读档可推进当前位置的计时等待。检查恢复端的 `KRKR loaded bookmark wait`、`KRKR local restore` 和服务端 checkpoint。对比手动开始、完成恢复后正常翻页和投票的操作记录，确保没有多出点击。准备阶段若无法识别开始按钮，不要按屏幕位置猜测。
3. 首句核对后，继续推进至分支。投票结束后，先等画面稳定，连续采集两次三端对白框再重连。若先重连再截图，下一次校正可能掩盖缺失窗口。继续翻页、重连并再次翻页，对比文字、底框、位置和完整剧情状态。动态背景、光标和角色动画应与固定对白区域分开核对。
4. 多行正文要单独核对末行下缘，重连后约四秒和八秒再次取样，然后打开设置并核对三端均处于菜单。若界面相同但一端仍上报普通停页，不能判为通过。另测首次加入、重连后再次重连和同一房间中没有前序点击记录的情况。
5. 浏览器合成检查见 [构建说明](../../BUILDING.md)。覆盖空白过渡、过期许可、位置改变、真实输入、菜单、选项、影片及标题控件的名称和位置发生改变。
