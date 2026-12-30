# STZB 助手 · 系统交接文档（供其他模型/协作者阅读）

> 更新：2026-12-16。当前 App 版本 `10102 / 2.9.10`。
> 目的：让另一个模型在不读整个仓库的情况下，理解现有 **Android App + 服务器 + 管理页 + 悬浮窗** 的配置、连接方式、架构与悬浮窗逻辑，并能围绕“把现有系统改造成游戏小队的公告/指挥/交流工具”继续讨论或实现。
> 本文中的“已验证事实”来自代码与线上日志；“建议/未实现”会明确标注。

阅读顺序建议：§0 结论 → §1 现状与边界 → §3 服务器 → §4 连接方式 → §5 App 架构 → §6 悬浮窗逻辑 → §7 新方向讨论。更细的历史在 `docs/PROJECT-STATE.md`、`docs/REFERENCE-FLOW.md`。

---

## 0. 一页结论

- 现有产品是一个 **Android 本机抓包 + 战场数据 + 悬浮窗** 的《率土之滨》助手：
  - App：`com.local.stzb.random`（源码命名空间 `com.example.myapplication`），Kotlin + Jetpack Compose，minSdk 33，target/compile 35。
  - 服务器：Flask + SQLite，运行在 `39.106.188.50:8790`，systemd 服务 `stzb-server`，目录 `/opt/stzb-server`。
  - 数据链路：游戏 App → Android VpnService（`hev-socks5-tunnel`）→ App 内 SOCKS5 捕获器（`127.0.0.1:10808`）→ `StzbStreamParser` 解析 → 本地 SQLite → 悬浮窗/页面；战报和诊断再上传服务器。
  - 悬浮窗是核心差异化：`BattlefieldOverlayService` 用 `TYPE_APPLICATION_OVERLAY` 承载 Compose 面板，每 1.5 秒读内存里的行军快照并刷新。
- 2026-12-16 11:00 游戏更新后，5028 部队元组的字段 `[16]`（`army_hero_type`，兵种串）对所有部队变为空，兵种标签与“玩家+兵种”阵容匹配失效，且全平台类似软件已停。**用户的决定：停止抓包/阵容匹配这条线，保留服务器、App、悬浮窗，改做“小队公告 + 指挥交流”工具。**
- 本阶段只讨论新方向，不实施。讨论背景与建议见 §7；现有系统事实见 §2–§6。
- 用户协作硬约束：**不要在未要求时打包/发布 APK；不要动没让动的东西；改 UI 先讨论方案；结论要有证据；中文、简洁回复；不引入 PC 依赖（悬浮窗必须在手机上独立可用）。**

---

## 1. 当前决策与边界

1. **新方向**：用现有 App 和服务端做小队交流，便于公告和指挥。只讨论，暂不改代码。
2. **抓包/阵容匹配线冻结**：不再依赖 5028 兵种字段和“玩家+兵种”匹配；旧功能代码可以保留但不应作为新功能的基础。新方向原则上不需要 VPN、不需要读/发游戏包、不需要抓包权限。
3. **参考项目**：`F:\code\stzb-warroom`（率土战局，PC 薄客户端+服务端分析，只读抓包上传）。它**不是**小队交流项目，不适用于新方向；此前误用的 `stzb_headless_client_go` 也不是参考项目。
4. 旧产品是邀请制 APK 分发（下载链接带 key），不上应用商店；新功能也建议延续这一方式。

---

## 2. 仓库、路径、构建发布

| 项 | 路径/说明 |
|---|---|
| Android 工程 | `F:\code\stzb_watcher\astzb` |
| 服务端 | `F:\code\stzb_server` |
| 项目状态（最权威的现状） | `F:\code\stzb_watcher\docs\PROJECT-STATE.md` |
| 参考项目拆解 | `F:\code\stzb_watcher\docs\REFERENCE-FLOW.md`（warroom） |
| 构建脚本 | `F:\code\tools\build_apk_native.ps1`（固定 JDK17、SDK、Gradle 缓存、NDK 26.3.11579264；设置环境变量后 `assembleDebug`，检查 APK 内 native `.so`） |
| 发布脚本 | `F:\code\stzb_server\tools\publish_apk.ps1 -RemoteName stzb-NNNNN.apk -Alias app-debug.apk`（scp 到 VPS `/opt/stzb-server/data/apk`；下载路由 `/dl/<键>/<文件名>`） |
| 服务端部署 | `F:\code\stzb_server\tools\deploy_to_vps.ps1`（打包→scp→解压到 `/opt/stzb-server`→写 `stzb.env`→systemd 重启→health→backup）；日常也可 scp 改动文件到 `/opt/stzb-server/stzb_server/` 后 `systemctl restart stzb-server` |
| 远端脚本执行 | `F:\code\stzb_server\tools\ssh_run.ps1 -Script x.sh`（去 CRLF + `bash -n`） |
| 本地构建说明 | `F:\code\stzb_watcher\astzb\README.md`、`BUILD_RELEASE.md`（历史说明，部分界面描述已过时，以 PROJECT-STATE 为准） |

**构建/发布注意**：
- Windows 上 PowerShell 脚本执行策略是禁用的，需用 `powershell -NoProfile -ExecutionPolicy Bypass -File ...`。
- 构建输出：`astzb\app\build\outputs\apk\debug\app-debug.apk`（约 76 MB）。
- 版本号在 `astzb\app\build.gradle.kts` 的 `versionCode/versionName`；最新已发布 `10102 / 2.9.10`，曾在 10102 中加入 5028 兵种缺失诊断与兜底（当前抓包线冻结，不必继续跟进）。
- App 单测运行（约 1–2 分钟）：
  `cd F:\code\stzb_watcher\astzb; gradlew.bat :app:testDebugUnitTest --offline --console=plain -q`
  需要环境变量：`JAVA_HOME=F:\code\tools\jdk17`、`GRADLE_USER_HOME=F:\code\tools\gradle-home`、`ANDROID_HOME=F:\code\tools\Android\Sdk`、`ANDROID_USER_HOME=F:\code\tools\android-home`。
  10102 改动前的全量结果是 260 个测试、3 个既有失败（`BattleSimulatorViewModelTest` 1 个、`CompleteBattleSimulatorEngineTest` 2 个，原因是兵种特性配置缺失，与抓包无关）；随后新增的 3 个 `ArmyHeroTypeFallbackTest` 已单独跑通（合计 263 个，未再跑全量）。

---

## 3. 服务器配置（已验证）

### 3.1 运行时与目录

| 项 | 值 |
|---|---|
| 主机/端口 | `39.106.188.50:8790`（阿里云 VPS，Ubuntu；安全组放行 8790） |
| 进程 | systemd 服务 `stzb-server`，`Type=simple`，`User=root`，`WorkingDirectory=/opt/stzb-server`，`Restart=always` |
| 启动命令 | `/usr/bin/python3 -m stzb_server.app --host 0.0.0.0 --port 8790` |
| 依赖 | 系统 Python3 + `python3-flask`（apt 安装），SQLite 标准库；**服务器上没有 sqlite3 命令行、没有 pytest** |
| 环境变量 | `Environment=STZB_SERVER_HOST=0.0.0.0`、`STZB_SERVER_PORT=8790`、`STZB_SERVER_DATA=/opt/stzb-server/data`；另有 `/opt/stzb-server/stzb.env`（`chmod 600`，变量包括 `STZB_INVITE_CODE`、`STZB_ADMIN_KEY`、`STZB_SERVER_TOKEN`、`STZB_DOWNLOAD_KEY`、`STZB_INVITE_SEASON`；**不把密钥内容写进文档/仓库**） |
| 数据库 | `/opt/stzb-server/data/stzb_server.db`（SQLite，`schema.sql` 导出 41 张表 + `gate.py` 自己建的 `gate_*` 表）；线上数据以当前磁盘为准 |
| 上传的客户端诊断 | `/opt/stzb-server/data/client_logs/<时间>_<机型>_<kind>.txt`（`capture-live` 每 60 秒、`capture-stop`、`diagnostics-export`、`journal`、`crash` 等） |
| APK 存放/下载 | `/opt/stzb-server/data/apk/stzb-NNNNN.apk`（另有别名 `app-debug.apk`）；`GET /dl/<DOWNLOAD_KEY>/<filename>` |
| 备份 | 每天 04:10 cron 执行 `/opt/stzb-server/tools/backup.sh`，输出 `/opt/stzb-backups/stzb-YYYYMMDD-HHMM.db`，保留 30 天；`restore.sh` 需显式 `--yes`/`--dry-run`；`deploy_to_vps.ps1` 每次部署后自测一次备份 |
| 代码部署方式 | 历史做法：本地 `scp` 修改的 `stzb_server/*.py` 到 `/opt/stzb-server/stzb_server/`，然后 `systemctl restart stzb-server`；完整部署走 `deploy_to_vps.ps1` |
| 密钥位置（不写内容） | 本机 SSH 私钥/known_hosts 在 `F:\code\sshkeys\`；线上管理密钥/通行证/下载键在 VPS `/opt/stzb-server/stzb.env` |

### 3.2 网络与安全现状

- 服务直接对公网 `0.0.0.0:8790` 提供 HTTP，**没有反向代理、没有 HTTPS/域名、没有 ICP 备案**；App 的 `AndroidManifest.xml` 设置了 `usesCleartextTraffic="true"`。
- `config.py` 明确：服务直连，所以 **不信任 `X-Forwarded-For`**（`STZB_TRUST_FORWARDED` 默认关），否则限速可以被绕过。
- 鉴权已有两套：
  - **设备令牌**：`Authorization: Bearer stg_...`（`SnapClient`/`CrashReporter` 都这样带），由邀请通行证激活后颁发；每个设备可持有多个赛季权限；设备只能访问被授权的赛季。
  - **静态 token**（PC 上传器/工具用）与 **管理密钥**（`X-STZB-Admin` 头，管理 API/管理页）。
- 限速：通行证激活 5 次失败（按客户端 IP + 设备指纹）→ 60 秒起、翻倍到 30 分；管理密钥 5 次失败（按 IP）→ 5 分钟起、翻倍到 1 小时；**限速记录在内存，重启即清**；可调 `STZB_ENROLL_*` / `STZB_ADMIN_*`。

### 3.3 鉴权与“通行证”模型（`gate.py`，可复用于小队）

- 一张**通行证 pass** = `code + season + label + union_name + capacity`（默认容量 30，可多张并行，一个赛季可多张）。通行证码格式 `STZB-` + 12 位十六进制（新码），输入容错（大小写/空格/缺横线）。
- 设备首次输入通行证调用 `POST /v1/gate/enroll`（`{code, deviceName, token?, deviceId?}`），得到**独立设备 token**、`deviceId`、`season`、`seasons`。设备 ID 由 App 用 `SHA-256(ANDROID_ID + "|" + packageName).take(16)` 生成并固定上报（见 `StzbApplication.deviceFingerprint()`）。
- 数据库只存 code/token 的 SHA-256 hash，明文只在创建/激活时返回一次。设备可追加多张通行证（同一 token 多赛季）。
- 设备记录：`gate_devices(device_id, token_hash, label, default_label, role, created_at, last_seen_at, revoked, season)`；角色 `admin|user`，可单独撤销/恢复；`gate_device_accounts` 记录设备上报过的账号名/uid（保留 30 天）。
- 管理页 `/admin` 和管理 API 可：建通行证、撤销/恢复通行证、设置本同盟（pass 的 union_name）、列出/撤销/恢复设备、改昵称/角色、清测试设备、看诊断。
- App 里通行证已承载“身份 + 赛季 + 本同盟”，可作为新方向“小队/赛季 + 成员准入”的基础（可能需从“一张通行证=设备”扩展为“设备↔小队/成员”）。

### 3.4 HTTP API 一览（服务端）

认证由 `auth.identity()` 统一判断：`X-STZB-Admin` 管理密钥 → `kind=admin`；`Authorization: Bearer` 或 `X-STZB-Token` → 静态 token（`kind=static`）或 `stg_` 设备 token（`kind=device`）。设备请求的 `season` 会被限制在自己的 `seasons` 内（`auth.scope_season`）。

**公开 / 无设备鉴权**：
| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/v1/health` | `{ok, battles, heroes, players, devices}` |
| POST | `/v1/gate/enroll` | 通行证激活（见上） |
| GET | `/dl/<key>/<file>` | APK 下载（key 为常量时间比较） |
| GET | `/admin` | 管理页（HTML，内含通行证/设备/诊断操作） |
| GET | `/web` | 分析页（HTML） |
| GET | `/v1/admin/*`（部分） | 实际要求 admin key 参数/头；代码里 PUBLIC_PATHS 含若干 admin 路径，但 handler 内再次校验密钥 |

**设备/管理令牌**：
| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/v1/session?model=` | 返回 `{ok, kind, role, deviceId, label, season, seasons, inviteSeason, unionName, unions}`；同时记录设备型号名（`model`） |
| POST | `/v1/session/season` | 设备自行绑定赛季；普通设备仅一次，admin 设备可改 |
| POST | `/v1/ingest` | 上传战报 JSON（`items` 数组），写入 `battles_v2/battle_heroes...`；设备只能写自己赛季 |
| GET | `/v1/mobile/snapshot?season=` | 手机端全量“阵容快照”（当前约 395 KB / 几百名玩家），支持 `ETag`/`If-None-Match` → 304 |
| GET | `/v1/web/counters?season=&min=` | 阵容克制矩阵 |
| GET | `/v1/web/seasons`、`/v1/web/battles` | Web 分析用赛季/战报列表 |
| GET | `/v1/lineups?season=&player=&sort=exchange|battles|player&limit=` | 购买的阵容库（按玩家分组返回武将/战法/宝物/交换比等） |
| GET | `/v1/army-lineups?season=&ids=` | 按部队 ID 查最近战报阵容（≤50 个；当前不在主线） |
| POST | `/v1/device/accounts` | 设备上报账号名/uid（`items`），用于设备-角色对应，供管理员判断撤销谁 |
| POST | `/v1/client/log` | 上传诊断文本：`{kind, appVersion, device, body}`，写 `client_logs/` |
| GET | `/v1/admin/requests?limit=` | 最近请求环形缓冲（诊断） |
| GET | `/v1/admin/client-logs?limit=` | 最近客户端日志列表 |
| GET/POST | `/v1/admin/passes`、`/passes/revoke`、`/passes/restore`、`/passes/union` | 通行证管理 |
| GET/POST | `/v1/admin/devices`、`/devices/revoke`、`/devices/restore`、`/devices/purge`、`/devices/label`、`/devices/role` | 设备管理（purge 默认 `dryRun=true`） |
| GET | `/v1/admin/unions` | 从战报统计同盟候选（给“本同盟”选择框） |
| GET | `/v1/admin/diagnostics` | 诊断列表 |
| POST | `/v1/admin/rebuild` | 重建缓存快照 |

管理页为 `adminapi.py` 中内嵌的 HTML/JS（单文件字符串），不是独立前端工程。

### 3.5 数据表（与旧功能相关，新方向大多不用）

`schema.sql` 41 张表（`battles_v2`、`battle_heroes`、`battle_skills`、`battle_field`、`wuxun`/`wuxun_log`、`team_users`、`unions`、`union_list`、`world_*` 系列等）由早期 PC 项目迁移而来；实际手机相关是 `battles_v2`（战报事实）、`vendor_teams`（购买阵容）、`battle_field_samples`（手机战报字段探针，最近 30 条）。App 端本地 SQLite 另有 `stzb_packets`、`battle_monitor_moves`、`battles_v2`、`battle_heroes`、`battle_notices`、`chat_messages`、`team_users`、`map_cells`、`world_scene_slots` 等（见 §5.5）。

---

## 4. 连接方式

### 4.1 App → 服务器

- App 里服务器地址是硬编码常量：`StzbApplication.SERVER_BASE_URL = "http://39.106.188.50:8790"`（`AUTH_BASE_URL` 同值）。
- HTTP 明文；OkHttp 客户端；`EnrollScreen` → `SnapshotClient.enroll()` → 保存 token（SharedPreferences `stzb.sync` 的 `deviceToken` 明文）→ `StzbAppActivity` 判断 `hasDeviceToken()` 决定进 App 还是激活页。
- 身份核实：`SnapshotClient.session()` 每次启动/抓包前调用 `GET /v1/session?model=`，把结果写入全局 `SessionInfo`（`session/role/deviceId/label/season/seasons/unionName/unions`）。
- 自动同步：`StzbApplication.startSnapshotSync()` 后台线程拉 `/v1/mobile/snapshot`（带 ETag 缓存到 `filesDir/sync/snapshot.json`）与 `/v1/lineups`（`vendor_teams`）；`startBattleUploader()` 每 5 分钟及停止时上传待发战报；`startCaptureDigest()` 抓包期间每 60 秒上传 `capture-live`；`CrashReporter` 在启动/崩溃/上传诊断时 POST `/v1/client/log`。
- 失败处理：`SnapshotClient` 60 秒超时（快照约 400 KB），`Session` 用 `model` 上报机型；全量同步使用 304 省流量。
- 服务器端没有推送通道（无 FCM/WebSocket/SSE 目前）；App 侧也没有长连接，只有线程轮询/定时任务。

### 4.2 抓包链路（旧功能，冻结）

```
目标游戏 App（com.netease.stzb.netease）
  → Android VpnService（CaptureVpnService + hev.sockstun.TProxyService / hev-socks5-tunnel，按目标 App 分应用 VPN）
  → LocalSocksCaptureServer（127.0.0.1:10808，捕获 TCP payload 并转发）
  → StzbStreamParser（识别 STZB 帧，解 plain/zlib/xor）
  → LocalStzbPacketStore / LocalStzbDatabase（stzb_packets）
  → LocalBattleMonitorParser / LocalAuxiliaryParser / LocalBattleNoticeParser / LocalFullBattleParser
  → LocalBattleMonitorStore（内存最新场景 + 历史）→ 悬浮窗/页面
```

- 帧格式（`StzbStreamParser.kt`）：服务器下行 `length(4) msg_id(4) hash(4) encoding(1) body`（msg@4, encoding@12, body@13）；客户端上行 `length(4) …(8) session(32) msg_id(4) seq(4) …(3) key(1) encoding(1) body`（session@12, msg@44, seq@48, key@55, enc@56, body@57）。编码 `2=plain 3=zlib 5=xor`（客户端 key=body[55]、header[7]；服务端 0x98 / frame[7]）。
- 入口 UI：`MainActivity`（旧抓包控制台）、`DashboardActivity`（旧模块）；当前 Compose 主界面入口是 `StzbAppActivity` → `StzbApp`（底部三栏：战报 / 我的 / 帮助；旧功能收在 我的→高级）。`AndroidCaptureConsoleController` 负责启动：`LocalSocksCaptureServer.start()` → 写入 `Preferences`（socks 地址/端口/目标 App）→ 启动 `TProxyService`，并维护会话状态/诊断导出。
- 抓包消息速查（已验证）：
  - `21` 上行 `[row,col]` 点地块；下行地块详情 `[地块名, 归属玩家, 归属同盟, "", 耐久, 耐久上限, …, uid]`。点自己的地块不发 `21`。
  - `4155 [wid]` 要塞查询 → 下行 `[wid, ownerUid, name, 耐久, 耐久Max, 类型, ownerName, [], [每将一行]]`；每将行 `[0]armyId [1]groupId [2]ownerId [3]玩家名 [4]武将ID [5]等级 [8]状态 [13]红度 [15]战法串 [16]兵种 [22]目的地`。
  - `5025` 上行请求视野；`5026` 全量场景（下行，31 个以上槽位，手机端 34 槽）；`5028` 增量场景。槽位：1 users、6 armies、7 删除部队、14 地图块、15 clear chunks、16 地块驻军 roster、17 观测区域、18 marker、20 blockInfo、21 blockArmies、29 realMarch。
  - `5042 [wid]` 上行 RequestArmyAssistData；下行 `[{armyId: 32+ 字段部队元组}]`（与槽 6 同形）。手机端是否发 5042 未验证。
  - `90005` `Tb_*` 表同步（`Tb_user_*` 用来识别自身身份；`Tb_army` 同步自家部队）；`0x2B6`（694）游戏时间同步 `[millis]`；`10` 个人完整战报、`92` 同盟完整战报；`90009` 为更新后大量出现的上行小包（未验证含义）。
  - 部队元组（32+ 字段）：`[0]state [1]ownerUserId [2]fromWid [3]toWid [4]begin [5]arrive [6]group [7]centerWid [9]targetType [10]resideWid [11]stayWid [14]invitedUserId [15]facade [16]army_hero_type [17]emotion [21]seriousInjury [22]fortArmyGroup [23]resideTime [27]morale [28]marchId [29]buffIds [30] [31]battleShow [32]stateId`。旧兵种格式 `base,adv;…`，`adv % 10` ∈ {1弓,2步,3骑}，`-1,-1` 为空位。
- 2026-12-16 11:00 更新：`heroType`（字段 16）全部为空——包括自己的部队；`Tb_army` 83 列经查是 `plan_setting`，不是兵种；服务端战报 `attack_hero_type` 仍在，但补不了实时地图部队。10102 加了“字段 16 空时扫描旧格式兵种串”的兜底与原始元组诊断，但未确认新格式；这条线已冻结。

---

## 5. App 架构

### 5.1 构建与依赖

- 模块：`:app`（`com.local.stzb.random`，namespace `com.example.myapplication`）+ `:battle-engine-android`（战斗引擎/模拟器）；native 只用于 `hev-socks5-tunnel`/sockstun（`third_party/`，NDK `26.3.11579264`，仅 armeabi-v7a/arm64-v8a）。
- Kotlin 1.9/Compose（BOM，Material3，material-icons-extended）、Navigation Compose、Lifecycle/ViewModel Compose、Coroutines、OkHttp；本机存储是手写 SQLite（`LocalStzbDatabase`，不是 Room）；JSON 用 `org.json`。
- release 签名走 `keystore.properties`（文件不在仓库时应不配置）；当前线上分发的是 **debug APK**（`app-debug.apk`，约 76 MB，含 native `.so` 与调试信息）。
- 数据库/数据文件在 App 私有目录（`files/`）：`databases/stzb_local.db`（按档案分库）、`files/sync/`、`files/capture_new/`、`files/exports/`、`files/diag/`。档案（`profileManager`）可在 App 内注册/切换。

### 5.2 AndroidManifest 与权限

- 权限：`INTERNET`、`ACCESS_NETWORK_STATE`、`QUERY_ALL_PACKAGES`（列已安装 App 给抓包启动台用）、`FOREGROUND_SERVICE`、`POST_NOTIFICATIONS`、`SYSTEM_ALERT_WINDOW`（悬浮窗）、`FOREGROUND_SERVICE_SPECIAL_USE`（API 34+）。
- 组件：
  - Activity：`StzbAppActivity`（LAUNCHER，Compose 主界面）、`MainActivity`（旧抓包控制台）、`DashboardActivity`（旧模块页）、`BattleDetailActivity`（旧战报详情）。
  - Service：`CaptureVpnService`（VpnService）、`hev.sockstun.TProxyService`（native VPN，`specialUse`）、`BattlefieldOverlayService`（悬浮窗，`specialUse`）。
- `usesCleartextTraffic="true"`。`allowBackup="true"`。

### 5.3 启动流程与导航

1. `StzbApplication.onCreate()`：初始化档案 → SQLite（`LocalStzbRepository.init`）→ 武将/战法名称表 → 战斗模拟器 → `startSnapshotSync()`（后台拉 `/v1/session`、`/v1/mobile/snapshot`、`/v1/lineups`）→ `CrashReporter.install()` → `startBattleUploader()` → `startCaptureDigest()` → 清理旧迁移数据。
2. `StzbAppActivity`：若 `hasDeviceToken()` 为真直接 `StzbApp(...)`；否则显示 `EnrollScreen`（输入通行证激活）。
3. `StzbApp`：Compose Navigation，底部三栏 `战报 (battlefield)` / `我的 (mine)` / `帮助 (help)`；旧的分析/模拟器/抓包/工具页从「我的 → 高级」进入。`StzbApp` 同时负责：赛季状态、启动/停止抓包（`captureController`）、启动悬浮窗（`BattlefieldOverlayService` + `SYSTEM_ALERT_WINDOW` 权限）、导出文件、退出登录等。

### 5.4 分层与关键文件（`app/src/main/java`）

- 入口与全局：`com/local/stzb/StzbApplication.kt`、`StzbAppActivity.kt`、`core/navigation/StzbApp.kt`、`AppDestination.kt`。
- Compose 主界面：`feature/battlefield/*`（实时事件/战报 Feed）、`feature/battles/*`（战报详情）、`feature/alliance/*`、`feature/teams/*`、`feature/rankings/*`、`feature/teamreport/*`、`feature/attendance/*`、`feature/score/*`、`feature/simulator/*`、`feature/lineup/*`、`feature/livearmy/*`、`feature/account/*`、`feature/auth/*`。
- 抓包与控制台：`com/example/myapplication/LocalSocksCaptureServer.kt`、`StzbStreamParser.kt`、`LocalBattleMonitorParser.kt`、`LocalAuxiliaryParser.kt`、`LocalBattleNoticeParser.kt`、`LocalFullBattleParser.kt`、`LocalStzbDatabase.kt`、`LocalStzbRepository`（在 `LocalStzbDatabase.kt` 内）、`MainActivity.kt`、`DashboardActivity.kt`、`CaptureVpnService.kt`、`Tun2SocksBridge.kt`、`StzbStreamParser.kt`、`LocalBattleMonitorStore`（在 `LocalBattleMonitorParser.kt` 内）。
- 同步/网络：`com/local/stzb/sync/SnapshotClient.kt`、`SnapshotModels.kt`（含 `SnapshotCache`）、`VendorLineupClient.kt`、`BattleUploader.kt`、`SessionInfo.kt`、`SelfAccount.kt`、`GameClock.kt`。
- 认证：`com/local/stzb/auth/*`。当前界面入口用 `hasDeviceToken()` 判断，激活走 `EnrollScreen` → `SnapshotClient.enroll()`（邀请通行证）；`AuthRepository`/`AuthViewModel` 是作者旧登录后端的遗留代码，`StzbAppActivity` 启动时仍会调用 `authViewModel.start()`（尝试用本地旧 token 校验，服务端没有这些 `/v1/login` 等路由，结果被界面忽略），新功能不要沿用这套登录。
- 档案：`com/local/stzb/profile/*`（`ProfileManager`、`AndroidProfileStorage`）。
- 设备身份：`StzbApplication.deviceTokenOrEmpty()`（SharedPreferences）、`deviceFingerprint()`、`addPass(code)`、`pinSeason`、`seasonLabel`、`refreshSessionAsync()`。
- 服务端地址/常量和启动任务都在 `StzbApplication` 的 companion object/成员函数里（最近改动）。
- 旧版数据层保留 `domain/*` 接口 + `data/*` 的 `Legacy*Repository` 实现（读取本机 SQLite）；新功能建议用新的干净模块，不要依赖旧战报表。

### 5.5 本地存储与网络同步

- 本地 SQLite（`LocalStzbDatabase`/`LocalStzbRepository`）：`stzb_packets`（原始/解码包，含 `preview` 180 字、`decoded_text` 全文、`raw_hex`）、`battle_monitor_moves`（5028 队伍，含 `army_hero_type`）、`battles_v2`/`battle_heroes`/`battle_notices`、`chat_messages`、`team_users`（103 同盟成员）、`map_cells`、`world_scene_slots`（按槽位存场景 JSON，供诊断取原始元组）、`local_records` 等。
- 文件缓存：`files/sync/snapshot.json` + `snapshot.etag`（全量阵容快照）、`vendor_lineups`（购买阵容库）；`files/capture_new/<profile>/<msg_id>/cap_*.txt`（每个 STZB 包的完整 `decoded_text`/`raw_hex`，本地导出用）；`files/exports/`、`files/diag/`。
- 共享偏好 `stzb.sync`：`deviceToken`、`season`。
- 全局状态单例：`SessionInfo`（StateFlow 赛季/Union；普通字段 `kind/role/deviceId/label/inviteSeason`）、`OverlayFocus`（最近点选地块/输入过滤/坐标）、`OverlayServiceState`、`PacketLogStore`（内存日志）、`LocalBattleMonitorStore`（最新场景 + 历史 10 帧）、`SnapshotCache`、`VendorLineupCache`、`WorldForts`。
- 注意：当前客户端没有任何长连接；所有状态刷新靠定时器/轮询（悬浮窗 1.5s、控制台 1s、同步任务 5 分钟等）。

### 5.6 诊断与上传

- `CrashReporter`：崩溃栈写 `files/diag/crash-*.txt`；`journal.log` 记录关键步骤；启动时 `flush()` 用 `POST /v1/client/log` 上传（`Authorization: Bearer <device token>`，`X-STZB-Device` 机型头）；`uploadText(kind,text)` 用于 `capture-live`/`capture-stop`/`diagnostics-export`。
- `CaptureLiveDigest`：抓包期间每 60 秒（`StzbApplication` 线程）上传运行快照（`generated_at`、app 版本、机型、`tapping`、`capture-live` 的 monitor moves、上行时间线；10102 加了场景 slot 原始 JSON 用于排查兵种字段），要求上行有变化才传。
- `LocalMigrationDiagnostics`：本地生成“真机迁移诊断”文本（计数、msg 分布、monitor store、最近包预览、槽位/地块原始数据、时间线等），导出按钮同时上传 kind=`diagnostics-export`。
- `LocalStzbCaptureWriter.exportSummary()`：导出内存中完整包文本（`decoded_text`/`raw_hex`）。

---

## 6. 悬浮窗逻辑（重点，`feature/overlay/`）

### 6.1 启动/生命周期（`BattlefieldOverlayService.kt`）

- 前台服务，`android:foregroundServiceType="specialUse"`，`onCreate` 第一步 `startForegroundCompat()`（通知渠道 `battlefield_overlay`，`IMPORTANCE_LOW`，标题“战场悬浮监控运行中”，有“停止”动作与点击打开 App 的 `PendingIntent`）。`ACTION_START`/`ACTION_STOP`；`BattlefieldOverlayService.start(context)` / `.stop(context)`；运行状态同步到 `OverlayServiceState.running`（Compose `StateFlow`）。
- 实现 `LifecycleOwner`/`SavedStateRegistryOwner`/`ViewModelStoreOwner`（ComposeView 在 Service 中运行所必需，手动 attach/restore）；`scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)`；`onDestroy` 取消 scope、移除 Window、置状态、停前台。
- 启动前检查：`hasDeviceToken()` 或 `AuthEntryGuard`；`Settings.canDrawOverlays` 必须为真，否则 `stopSelf()`。当前 UI 侧负责请求悬浮窗/通知权限。
- 关闭按钮（`onClose`）：停止抓包控制器并 `stopSelf()` → 即“关面板=结束观看/抓包”。新方向应改为只停面板、不停其他功能。

### 6.2 窗口与手势（`addOverlay` / `moveBy` / `resize` / `applySearchFocus`）

- `WindowManager.LayoutParams`：`TYPE_APPLICATION_OVERLAY`，初始 `370dp × WRAP_CONTENT`，`gravity=TOP|START`，`x=24, y=180`，flags=`FLAG_NOT_FOCUSABLE | FLAG_LAYOUT_IN_SCREEN`，`PixelFormat.TRANSLUCENT`；内容 `ComposeView`（设置三个 owner + `AstzbTheme`）。
- 折叠态：`72dp × 72dp` 圆角气泡，显示“战场”和数量 `teams/其他`，点击 `onExpand` 展开。
- 展开态：`compact=true` 时 `resize` 宽 `240dp`，否则 `370dp`；内容 `Surface` 宽度 `if (compact) 250.dp else 370.dp`（历史遗留的 370/250 不一致，别照抄）。`BattlefieldOverlayContent` 内部使用 `LazyColumn`，行展开战法/宝物只允许一个展开行。
- 手势：标题行 `pointerInput(collapsed)` + `detectDragGestures` 更新 `layout.x/y`，`clampOverlayPosition` 限制在屏幕内；拖动期间面板宽度非折叠且接近左右边缘（24px）自动折叠。触摸事件尾部 `PointerEventPass.Final` 观察用于 `onUserInteraction`（幂等，无淡出；曾有的 45% 淡出已删除）。
- 键盘/焦点：常规 `FLAG_NOT_FOCUSABLE` 保证游戏可操作；点搜索按钮进入 `searchActive`：去除 `FLAG_NOT_FOCUSABLE`、加上 `FLAG_NOT_TOUCH_MODAL`（面板外点击仍给游戏），隐藏键盘时恢复；搜索 15 秒无操作自动收起（`SEARCH_IDLE_MS`，通过 `searchIdleJob`）。`applySearchFocus` 里会 `PacketLogStore.add("UI search=...")`（诊断日志，非必须）。
- 位置/尺寸/常量：`EDGE_SNAP_PX=24`、`BATTLE_ROWS=20` 等；旧的 `IDLE_FADE_MS`/`IDLE_FADED_ALPHA` 仍在 companion 但当前未使用（`pingIdle` 始终 `alpha=1f`）。

### 6.3 数据刷新（当前）

- `onCreate` 中启动 `Dispatchers.Default` 协程循环：
  ```kotlin
  while (isActive) {
      runCatching {
          val moves = LocalBattleMonitorStore.latest()?.moves.orEmpty()
          val running = Preferences(service).enable || LocalSocksCaptureServer.isRunning()
          store.acceptMoves(moves, running)
      }.onFailure { store.reportError(it.message ?: "刷新失败") }
      delay(1_500)
  }
  ```
- 没有事件流/Repository 订阅；每 1.5 秒从内存 `LocalBattleMonitorStore` 取全量 moves，由 `OverlayTeamStore.acceptMoves()` 重算 `StateFlow<OverlayMonitorState>`。旧的战报/阵容 tab 及 5s/30s 循环已在 2026-12-10 移除。
- 因此新方向要接“小队消息”：把循环/数据源替换成通信仓库（轮询或事件流），保留同样的 `StateFlow` → Compose 刷新模式。

### 6.4 状态模型与中心格规则（`OverlayTeamStore.kt` / `BattlefieldOverlayModels.kt`）

- `OverlayMonitorState` 关键字段：`teams`、`arriving`、`stationed`、`stay`、`standby`、`garrison`、`battles`、`players`、`tileLine`、`viewCenterXy`、`viewCenterLabel`、`hasCentre`、`rangeMode`（1=九宫，0=单格）、`filterText`、`season`、`syncStatus`、`captureRunning`、`dataAgeSeconds`/`dataStale`（>120s 清空并红字提示）、`friendlyKnown`、`error`。
- 中心格优先级：点选（`OverlayFocus.lastTappedWid/lastTappedAt/lastTappedSeenAt`，只在选中格变化时更新 `lastTappedAt`，每次 `21` 更新 `lastTappedSeenAt` 保活/5 分钟过期）vs 手输坐标（`OverlayTeamStore` 的 `pinnedCentre` + `typedCentreAt`）；`tapWins = tappedCentre != null && typedCentre != null && lastTappedAt > typedCentreAt`，点选晚于输入则清输入；搜索框“完成”调 `store.clearFilter()` 只清文字、保留 `pinnedCentre`；点选中心 5 分钟过期后清除，不回落到视野中心。
- 过滤：搜索框同时承担坐标与文字过滤（坐标 → 中心格，其他文字 → 目的地/玩家名过滤）；`全/友/敌` 基于 `SessionInfo.union()`；兵种 chips（旧功能，依赖 `armyHeroType`）；`单格/九宫`；空中心时列表为空（不会显示未过滤的全部队伍）。
- 兵种解析：`String.troopSlots()` 取 `base,adv;…` 的 `adv % 10` ∈ 1..3，否则 `base`，`-1,-1` 是空位；2 将斯巴达等按非空位计数。2026-12-16 更新后此字段为空（10102 兜底见 §4.2）。

### 6.5 悬浮窗 UI 结构（`BattlefieldOverlayContent.kt`）

- 折叠：小气泡（见 §6.2）。
- 展开：`Column`：标题行（拖动手柄）+ 搜索按钮/刷新/更多/折叠/关闭；中心坐标/范围/筛选 chips；`驻守` tab（默认）/`行军` tab；列表行 `OverlayTeamRow` / `OverlayPlayerRow` / `OverlayBattleRow`；行内容两行布局：`名字 状态 兵种chips` / `目的地 · 到达 · 速度`，点击展开战法/宝物；顶部有 `tileLine`/`garrison`（4155 驻军）等信息。数据过期显示红色提示、空列表可能因为“无中心/无帧”，这个交互逻辑在新悬浮窗要重新设计（新方向不能依赖游戏帧）。
- 重要：**当前悬浮窗完全围绕抓包场景**（无抓包则无数据、无中心即空列表）；新方向需要换数据源和空状态文案，且移除 `LocalSocksCaptureServer`/VPN 依赖。

### 6.6 对外入口/权限

- 启动入口在 Compose 里（`StzbApp`）用 `OverlayServiceState.running` 展示悬浮窗开关，启动前检查/申请 `Settings.ACTION_MANAGE_OVERLAY_PERMISSION`、通知权限；`BattlefieldOverlayService.start/stop` 为静态入口。
- 维护清单权限时注意：新方向只保留 `INTERNET`、`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`SYSTEM_ALERT_WINDOW`、`FOREGROUND_SERVICE_SPECIAL_USE` 等；VPN/QUERY_ALL_PACKAGES 只在旧抓包模式保留（最好从主线拆除）。

---

## 7. 新方向：小队公告/指挥/交流（未实现，讨论稿）

> 以下是 2026-12-16 与用户的讨论共识/建议，**还没有代码、没有定稿**。给另一个模型的任务可以是继续评审/细化/实现。

### 7.1 产品原则

- 不做通用群聊；做“**指挥板**”：公告（置顶/过期/已读）、指令（坐标 + 类型 + 时间窗 + 指派 + 一键收到 + 未读名单）、聊天（回复/@，次要）。
- 悬浮窗只做“看 + 快速回应”（最新置顶、待确认指令、未读徽标、收到按钮、紧急提醒/震动/TTS 播报）；长文本/发指令/聊天回 App。避免在悬浮窗里处理复杂键盘输入。
- 手机优先、无 PC 依赖（指挥也主要在手机发）；可选后续做网页指挥台（现成 `/admin` 可改造）。
- 邀请制：沿用通行证/邀请码思路，一个小队（团/同盟）一个码或管理员分配；只给一个小圈子用，不上应用商店。

### 7.2 可直接复用的资产

| 资产 | 位置 | 用法 |
|---|---|---|
| 通行证/设备 token/撤销/限速/设备记录 | `gate.py`、`auth.py`、`StzbApplication` 身份流程 | 小队邀请码、成员准入、可撤销设备、管理员角色 |
| 赛季 + 本同盟字段 | `gate_passes.season/union_name`、`/v1/session` 的 `season/unionName/unions` | 赛季/势力/同盟归属；`union_name` 可作为“默认小队” |
| 管理页 `/admin` | `adminapi.py` | 小队管理、发公告、看回执、设备/成员管理（需扩展） |
| 设备 ID、安装识别 | `StzbApplication.deviceFingerprint()` | 成员设备绑定；防止重装刷码（已有 revoked 语义） |
| 诊断上传 `/v1/client/log` 和管理端查看 | `CrashReporter`、`api` | 新功能出问题时的远程排查通道 |
| 悬浮窗 Service/ComposeVIEW/窗口 flags | `BattlefieldOverlayService.kt`、`BattlefieldOverlayContent.kt` | 换数据源/UI，不要重写 Window 层 |
| App 的 Compose 导航与 Glass 风格 | `core/navigation/StzbApp.kt`、`core/designsystem` | 加“小队”页/聊天页 |
| 服务器 Flask/SQLite/限速/备份 | `app.py`、`schema.sql`、`tools/backup.sh`、`deploy_to_vps.ps1` | 新表 + 新路由；备份/部署沿用 |

**不要复用/不要带入新方向**：5028/21/4155/5042 解析、VPN/socks 链路、阵容快照/阵容匹配、战斗模拟器的抓包数据、`battle_field_samples` 探针、`Tb_army` 同步等。`gate`/`admin`/`client_log` 可以留。

### 7.3 数据模型建议（新表，独立于旧战报表）

| 表 | 关键字段（建议） |
|---|---|
| `squads` | `id, name, season, union_name, invite_code_hash, owner_device_id, created_at, archived` |
| `squad_members` | `squad_id, device_id, display_name, role (leader/commander/member), status(active/pending/removed), joined_at, last_seen_at` |
| `messages` | `id (客户端 UUID), squad_id, sender_device_id, sender_name, kind (announcement/command/chat), body, target_wid/坐标文本, scope (all/group/member), priority(normal/urgent), pinned, expires_at, reply_to, created_at, revoked_at` |
| `message_acks` | `message_id, device_id, acked_at`（主键 `message_id+device_id`） |
| `read_cursors` | `squad_id, device_id, last_read_message_id/created_at` |
| 可选 `squad_groups` / `group_members` | 分组/小队内小队指派 |
| 可选 `squad_templates` | 常用指令/公告模板 |

- 独立消息 ID（客户端生成 UUID）保证重试幂等；`ack`/已读以游标/记录存在服务端。
- 角色：`leader`（盟主/团长）、`commander`（可发紧急指令）、`member`。权限：公告/指令/踢人/禁言按角色。
- 保留期：消息 30–90 天可配；指令/公告按赛季归档；提供导出/删除。

### 7.4 API 草案（未实现）

- 小队：`POST /v1/squads`（建队/发邀请码）、`POST /v1/squads/join`（`{code}`，返回 `squadId`/角色）、`GET /v1/squads/me`、`GET/POST /v1/squads/{id}/members`、成员角色/移除。
- 消息：`GET /v1/squads/{id}/messages?after=<cursor>&limit=`、`POST /v1/squads/{id}/messages`（支持公告/指令/聊天、pinned/expires/priority/scope）、`POST .../messages/{id}/ack`、`POST .../read`（游标）、`POST .../messages/{id}/revoke`。
- 回执：`GET .../messages/{id}/acks`（指挥看谁没确认）、未读数/待确认数（可合并到 `GET /v1/squads/{id}/summary`，供悬浮窗轮询）。
- 沿用 `Authorization: Bearer <设备 token>`；管理端扩展 `/admin` 或复用 admin API 发公告/指令。
- 线上旧路由继续保留（`/v1/mobile/snapshot`、`/v1/lineups`、`/v1/ingest` 等）但不作为新功能依赖；可在管理页隐藏/停用相关入口。

### 7.5 实时性与客户端策略

- 当前无推送服务；国内设备无法依赖 Google FCM。建议 **悬浮窗前台服务内轮询**：展开 2–3 秒/次，收起 10–30 秒/次；或后续升级为 SSE/WebSocket（服务端 Flask 需相应支持/部署）。短轮询对几十到几百人小队足够，SQLite 只需按 `(squad_id, created_at)` 建索引。
- 通知：悬浮窗/前台服务存活期间可用系统通知 + 震动 + TTS；App 被系统杀死后无法保证实时，需要引导用户保持前台服务或加入省电白名单（小米/华为/OPPO 等需引导）。
- 新悬浮窗与抓包解耦：不能因为关闭面板就停 VPN/抓包（抓包线冻结/移除后自然消失），也不能要求 VPN 权限。

### 7.6 风险/合规

- 停止抓包后，App 不再是“读游戏包/改流量”的工具，风险显著降低；但仍属于第三方悬浮窗工具，建议：
  - 移除 VPN、抓包、包解析相关权限与默认流程；不读取游戏数据、不自动化操作；
  - 悬浮窗 UI/文案与游戏区分，不模仿官方界面；
  - 邀请制小范围分发 APK（不上应用商店，避免聊天类应用的上架/内容审核/备案要求）；
  - 服务器目前是 **HTTP 明文无域名**；聊天/指令内容建议后续上 HTTPS/域名（需解决备案/证书），至少在过渡期保持邀请制并避免传敏感信息；
  - 若开放多队/SaaS，需要内容管理/删除/举报/隐私政策等考虑；当前先单/少团队邀请制可暂缓。

### 7.7 用户尚未决定的问题（给其他模型讨论时先确认）

1. 只给自己一个同盟/团用，还是多个同盟用（多租户）？
2. 抓包/阵容功能彻底删除，还是留在隐藏的“调试模式”？
3. 指挥主要在 App 内发，还是还需要电脑网页指挥台？
4. 小队规模、是否有 iOS 用户（iOS 无法系统级悬浮窗，只能通知/网页）？
5. 是否继续用现有 VPS；是否有可备案域名/愿意做 HTTPS？
6. 首页信息架构：把现有“战报”页整体替换为“小队指挥板”，还是新增独立入口并保留旧功能？

---

## 8. 已有资料与未验证项

- 参考资料：
  - `docs/PROJECT-STATE.md`（最新现状与计划、版本记录）
  - `docs/REFERENCE-FLOW.md`（warroom 参考流程，和抓包线相关，新方向可忽略）
  - `stzb_server/README.md`（服务端布局/部署/备份/防滥用）
  - `astzb/README.md`（Android 历史功能说明，部分界面已变）
- 未验证/已知不确定：
  - 手机端是否会上行 `5042`、是否下发槽 16（新方向不再需要，记录备查）。
  - 2026-12-16 更新后 5028 兵种字段 16 为何为空、新格式在哪（10102 的诊断/兜底尚未用真机验证）。
  - 服务器容量/延迟未压测；SQLite 写入并发、备份保留策略对大群聊的适用性未验证。
  - iOS 无方案；Android 后台保活/各家 ROM 限制需真机验证。
  - HTTPS/域名/备案情况未定。

---

## 9. 协作约定与踩坑提醒

- **先读 `PROJECT-STATE.md` 再动手**；改 UI 先给方案；不要擅自打包/发布 APK（只在明确要求时 build+publish，输出 sha256 与下载地址）；不要做“我让你做了吗”的额外工作。
- 验证结论要用数据（日志/查询/测试），不要猜；中文、简洁回复。
- Windows/PowerShell 坑：无 BOM UTF-8 脚本按 GBK 读；脚本执行策略用 `-ExecutionPolicy Bypass`；PowerShell 管道会加 CRLF，远端脚本用 `ssh_run.ps1` 或去 CRLF；管理页 JS 在 Python 三引号字符串里，改完用 `node --check`/`tools/test_admin_page.py`。
- 服务端坑：服务器没有 `sqlite3`/`pytest`；真库是 `/opt/stzb-server/data/stzb_server.db`；部署后 `systemctl restart stzb-server`；`backup.sh` 是热备，别用 cp WAL。
- Android/测试坑：单测里不要调 `android.util.Log`；只有顶层 `internal fun` 能直接单测；`MockContext` 不在类路径；JUnit 3 已知 3 个失败（兵种特性配置），别误以为是新功能导致。
- 旧数据坑（新方向基本不需要，但读旧库时会碰到）：`21` 是地块详情不是“当前角色”；`-1,-1` 是空武将位；观测区域是订阅窗口不是可见范围；超过 120s 的帧显示为过期；点自己的地块不发 21；4155 只在查要塞时来。
- 安全：不要把 `stzb.env` 里的通行证、token、管理密钥、下载 key 写进仓库/文档/日志；共享文档时注意已存在的密钥位置只在 VPS `stzb.env`。

---

## 10. 关键文件索引

- 服务端：`stzb_server/stzb_server/app.py`（主路由）、`auth.py`（鉴权）、`gate.py`（通行证/设备）、`adminapi.py`（管理页/API）、`webapi.py`（Web 分析页）、`config.py`（环境变量）、`snapshot.py`/`lineup.py`/`store.py`/`ingest.py`/`parser/`（旧数据分析）、`schema.sql`；`stzb_server/deploy/stzb-server.service`；`stzb_server/tools/deploy_to_vps.ps1`、`publish_apk.ps1`、`backup.sh`。
- App 入口/全局：`astzb/app/src/main/java/com/local/stzb/StzbApplication.kt`、`StzbAppActivity.kt`、`core/navigation/StzbApp.kt`、`AndroidManifest.xml`、`app/build.gradle.kts`。
- App 网络/身份：`sync/SnapshotClient.kt`、`sync/SessionInfo.kt`、`feature/auth/EnrollScreen.kt`、`diagnostics/CrashReporter.kt`。
- App 抓包（历史）：`com/example/myapplication/CaptureVpnService.kt`、`LocalSocksCaptureServer.kt`、`StzbStreamParser.kt`、`LocalBattleMonitorParser.kt`、`LocalBattleMonitorStore`（同文件）、`LocalAuxiliaryParser.kt`、`LocalStzbDatabase.kt`（含 `LocalStzbRepository`）、`data/capture/AndroidCaptureConsoleController.kt`、`MainActivity.kt`、`DashboardActivity.kt`。
- 悬浮窗：`feature/overlay/BattlefieldOverlayService.kt`、`BattlefieldOverlayContent.kt`、`OverlayTeamStore.kt`、`BattlefieldOverlayModels.kt`、`ArmyStates.kt`、`diagnostics/OverlayFocus.kt`、`feature/overlay/OverlayServiceState.kt`。
- 诊断/本地导出：`CaptureLiveDigest.kt`、`LocalMigrationDiagnostics.kt`、`LocalStzbCaptureWriter.kt`。
- 测试：`astzb/app/src/test/java/...`（悬浮窗/解析/去重/阵容匹配/兜底等）；服务端 `stzb_server/tests/`（本地运行 `python -B -m unittest discover -s tests`；VPS 上没有 pytest）。
