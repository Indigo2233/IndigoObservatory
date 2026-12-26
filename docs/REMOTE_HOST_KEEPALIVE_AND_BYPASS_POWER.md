# 远程机头（手机控手机）防杀常驻与旁路供电设计说明

> **当前状态：未上真机实测（仅完成代码接入与本地单元测试，Draft）**
>
> 这套改动目前还没拿已解 BL / Root 的真机和外接供电 USB Hub 跑过整晚实测，先把完整代码和防护逻辑推上来对齐思路，后续上真机核对各机型内核充电节点后再去掉实验性标记。

---

## 一、为什么要搞这个？（目前远程模式在野外的真实痛点）

用“一台旧手机绑在望远镜上当机头（Host），手拿另一台手机或平板远程控制”在野外整晚挂机时，安卓系统有三个绕不开的坑：

1. **一按电源键锁屏，国产系统就开始搞事情**
   - 之前远程服务只拿了 CPU 唤醒锁（`PARTIAL_WAKE_LOCK`），没拿低延迟 `WifiLock`——手机一息屏，Wi-Fi 芯片就会进省电休眠，局域网轮询和画面隔一会儿就卡顿掉线。
   - 之前的静音防冻结补丁只判断了三星（`samsung`），小米澎湃（`Millet` / `PowerKeeper`）、OPPO/一加（`Hans`）、vivo 等国产系统在息屏后台一样会冻住进程；而且安卓 12 之后的“幻影进程杀手（Phantom Process Killer）”会在半夜自动中天翻转调 `astap_cli` 子进程解析星图时直接把子进程杀掉。
   - 很多手机只要进入系统的真息屏状态（`Display.STATE_OFF`），过十几分钟就会自动关掉本地热点或者挂起 USB OTG 口。

2. **既要插充电宝/电源，又要接相机 USB Hub，电池整晚满电浮充烫得降频**
   - 机头手机一边跑相机收图、实时叠加、局域网推流，一边插着快充头维持 100% 满电涓流充电，电池发热很容易冲上 42°C+，轻则触发热保护把图传帧率砍到几秒一帧，重则长期挂机电池鼓包。
   - 廉价的一线通 PD 扩展坞在电压波动重新握手时，经常让手机 Type-C 口瞬间重置数据角色，把正在长曝光的 ZWO / 尼康相机踢掉线。

---

## 二、权限实话实说：哪些靠 Shizuku 就够，哪些必须 Root？

我们把机头驻守做成了**三级自动适配**（普通无权限 / Shizuku / Root），有多少权限干多少事：

| 想要解决的事 | 普通模式（免权限） | Shizuku（免解锁 / 无线 ADB `UID 2000`） | 解 BL + Root（`UID 0`） |
| :--- | :---: | :---: | :---: |
| 低延迟 `WifiLock` + 全品牌静音音轨防墓碑冻结 | 支持 | 支持 | 支持 |
| **纯黑假息屏**（不触发系统息屏断网/断 OTG，OLED 几乎不耗电） | 支持 | 支持 | 支持 |
| **屏幕面板物理断电灭屏**（`scrcpy -S` 同原理，LCD 背光也彻底关黑 0mW，但系统以为还亮着屏不杀后台） | 不行 | **支持** | **支持** |
| 免弹窗刷 Doze 白名单 + 关掉安卓 12+ 幻影进程杀手 + 可选冻结小米 `PowerKeeper` | 不行 | **支持** | **支持** |
| 内核级 `oom_score_adj = -900` 免死金牌 + 强制关闭 USB 设备 `autosuspend` | 不行 | 不行（SELinux 拦） | **支持** |
| **强行激活硬件旁路供电（充电分离，电池 0mA 不发热）** | 不行 | **不行（内核节点只认 Root）** | **支持** |

> **避坑说明**：网上常有人说免 Root 执行 `adb shell dumpsys battery unplug` 可以停充，那个命令只是骗安卓状态栏图标“假装拔了线”，底层充电芯片照样往电池里灌电，**不是真旁路供电**。真旁路必须改内核 `/sys/class/power_supply` 或 `/sys/class/xm_power` / `/sys/class/qcom-battery` 节点，只有 Root 能写。如果不想 Root，唯一能蹭到类似效果的办法是开手机系统自带的“充电保护（充到 80% 停充）”。

---

## 三、这套代码具体做了什么保护？（尤其是防把手机电耗光的保底机制）

### 1. 基础层补漏（所有手机生效）
- **`RemoteObservatoryService`**：补上了 `WIFI_MODE_FULL_LOW_LATENCY` 低延迟 Wi-Fi 锁；把服务存活策略从 `START_NOT_STICKY` 改为运行期 `START_STICKY`；把防冻结静音 `AudioTrack` 放开到所有品牌可开关。
- **纯黑假息屏遮罩（`MainActivity`）**：默认开启远程后不再清掉 `FLAG_KEEP_SCREEN_ON` 去诱导用户按电源键真锁屏，而是盖一层 `#000000` 全黑防误触遮罩并把窗口亮度压到 `0.001f`（双击或长按唤醒）。如果有 Shizuku 或 Root，进一步选“屏幕面板物理断电”，直接调 `SurfaceControl.setDisplayPowerMode(POWER_MODE_OFF)` 把屏幕硬件电源掐掉。

### 2. Shizuku / Root 驻守层（`HostKeepAliveEnhancer` + `ObservatoryShizukuUserService`）
- 接入官方 `ShizukuProvider` 与 `UserService`（不依赖早已废弃的 `Shizuku.newProcess`），在 `UID 2000 / UID 0` 独立进程中下发：
  - `deviceidle whitelist`、`appops RUN_ANY_IN_BACKGROUND allow`、`standby-bucket active`
  - `device_config put activity_manager max_phantom_processes 2147483647`（保住 `astap_cli` 解析子进程）
  - Root 下写 `/proc/<pid>/oom_score_adj = -900`，并把 `/sys/bus/usb/devices/*/power/control` 全部设为 `on` 禁止内核自动挂起相机 USB 口。

### 3. Root 旁路供电与“电流闭环自动回退”（`BypassChargingController`）
不同手机内核暴露的充电开关不一样，甚至有些老内核写 `input_suspend = 1` 不是旁路直供，而是彻底切断外部供电改成纯耗电池！为了绝不在半夜把机头手机的电耗光，代码做了三道保险：

1. **按优先级探测节点**：依次尝试小米澎湃 Surge 框架（`xm_power/.../charge_enable` `bypass all 0`）、高通显式旁路（`qcom-battery/bypass_charging_enable`）、`smart_night`、`battery_charging_enabled`、最后才试通用 `input_suspend`。
2. **电池电流闭环校验（核心保命逻辑）**：
   - 写完开关后每 5 秒读一次 `/sys/class/power_supply/battery/current_now`（自动兼容微安 `µA` 和毫安 `mA` 单位）与电池状态。
   - 只有电流稳定落在 `±65 mA` 以内且不掉电，才标记 **“旁路供电已生效”**。
   - 一旦连续两次检测到插着电源却出现 `>120 mA` 的放电电流，或者电量掉了 `2%`，说明这个节点在当前内核上是“假旁路真断电”，**立刻自动写回原值恢复正常充电，并把该节点拉黑不再乱试**。
3. **高低电量回血迟滞 + 崩溃还原日志（`HostUndoJournal`）**：
   - 默认充到 `≥60%` 才切旁路；万一野外电源线松了或者电量跌到 `≤45%`，立刻自动恢复充电。
   - 每次改任何系统节点或冻结 `PowerKeeper` 之前，先把“还原命令”同步 `commit()` 进本地 `SharedPreferences` 日志。不管是正常点停止远程、服务被销毁，还是手机直接死机重启，下次打开 App 第一件事就是把所有改过的节点原样恢复，绝不会出现“第二天拍完发现手机充不进电”的事故。

---

## 四、给野外观测接线的实用建议（解决充电 + USB Hub 冲突）

软件锁死之外，物理接线建议不要用便宜的笔记本多合一 Type-C 扩展坞直接插满天文器材，最稳的组合是：
- **机头手机 Type-C 口** $\rightarrow$ 插一个 **AR 眼镜专用“边充边玩”PD 供电+数据一分二转接头**（内部带独立 PD 协议维持芯片，外接电源波动不会重置 USB 数据通路） $\rightarrow$ 数据口再进望远镜上的 **12V 独立供电天文 USB 3.0 Hub**。
- 在靛空台远程设置的【机头驻守与旁路供电】卡片里可以直接看到当前读取到的 Type-C 角色：确认显示 **`数据=host · 供电=sink`**，就代表“相机走 OTG 主机 + 手机吃外部 PD 供电”同时握手成功了。

---

## 五、后续上真机联调要测的清单

1. 拿已 Root 的高通/小米机头插上 PD 分离头 + USB 相机，打开旁路开关，核对界面显示的 `实时电池电流` 是否在 10 秒内从几千 mA 降到 `0 mA` 附近且不掉电量百分比。
2. 拔掉外部 PD 电源线，确认 5 秒内自动跳回 `等待接入外部 PD 电源`、重新插回电源能正常恢复充电或旁路。
3. 分别测试 Shizuku 与 Root 下的【屏幕面板物理断电】，确认屏幕彻底不亮背光、手里的控制端手机连续拉流/拍序列 30 分钟以上 Wi-Fi 延迟平稳无断流，双击机头黑屏能瞬间恢复亮屏。
