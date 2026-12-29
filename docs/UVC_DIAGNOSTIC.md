# 在 Android 上使用 UVC 主相机

将支持 USB 视频类（UVC）的相机接入支持 USB 主机模式的 Android 设备。供电不足时可使用带独立电源的 USB 集线器。当前仅支持主相机，辅助相机和双光轴偏移校准不在本次范围内。

## 拍摄

1. 在设备页刷新主相机列表，选择对应的 USB 相机。按系统提示授予相机权限和 USB 设备访问权限。若设备断开，请重新扫描并选择。
2. 选择视频模式。模式中的时间是相机声明的帧间隔，曝光时间在拍摄页单独设置。可用的曝光、增益和读出模式取决于相机固件。
3. 默认使用 `MONO16`。先用短曝光检查对焦和取景，再增加曝光时间。预览、保存和解析使用同一张完成的曝光图像。可用原有的拉伸功能查看暗部。
4. 若需彩色预览、JPEG 或 MP4，先将曝光缩短到相机的单帧范围，再在原有像素格式选择器中选 `RGB24`。该选项仅适用于 YUYV 和 MJPEG 输入。纯单色输入和长曝光叠加均使用 `MONO16`。
5. 进行星图解析时，请选用单色模式，核对实际镜头的焦距和视场。精确 GoTo 使用主相机的视场中心。若取景镜与主镜光轴有偏差，主镜目标仍可能偏离中心。

## 单色曝光如何计算

驱动将视频亮度样本线性化后输出 16 位单色图像。输入来自相机处理过的 8 位视频，输出位深不能用来推断传感器的原始位深。

- 单帧范围内，驱动按硬件步长设置曝光，并检查回读值。
- 超出单帧范围时，驱动用最高可写曝光拍摄足够多的整帧，剔除重复图像，按像素浮点累加，最后限幅到 0–65535。没有配准或取平均，亮部可能饱和，运动会留下拖影。
- 请求时长和按整帧计算的累计时长均以 30 秒为上限，每组最多 120 帧，收帧预算为 60 秒。硬件步长未知、帧数超限或交付速度过低都可能使请求失败。停止、断开或变更设置时丢弃未完成的一组。

例如，相机最大单帧曝光为 1 秒时，请求 1.5 秒将累加两帧各 1 秒的图像。应用与 FITS 的 `EXPOSURE` 记录请求值 1.5 秒。首张曝光日志的 `plan` 中，`hardwareUs` 为 1000000，`frames` 为 2，`appliedUs` 为 2000000。需要比较曝光量时请同时保存日志。上述字段无法证明相机内部的实际积分时长。

## 实机复核

先断开赤道仪，分别测试以下场景，并记录手机型号、Android 版本、相机固件、视频模式、增益和运行时长。

- 在固定光照和增益下拍摄有细节的暗景。比较短曝光、最长单帧和超出单帧范围的曝光。检查完成图像、FITS 头和首张曝光日志。叠加期间停止、拔插并重连，确认下一次拍摄没有混入旧帧。
- 拍摄带颜色和方向标记的目标，切换到 `RGB24`，录制并回放 MP4，核对方向、色彩与连续性，再切回单色。
- 将另一台厂商相机或串口设备接入同一集线器，核对设备列表、授权和断开行为。确认 USB 视频设备没有被误选为串口。
- 晴夜先保存同一星场的单帧和叠加 FITS，比较 ASTAP 解析结果和耗时。确认解析正常后，再单独进行有人值守的同步和精确 GoTo 测试，记录最终中心误差。

### 调试版单帧诊断

退出主相机连接后，从调试版的独立入口「UVC 检测」开始。刷新并选择设备，先用「保持原值」开始检测，收到首帧后停止。选择视频模式和手动曝光，再次开始。界面保留首帧，计数器持续更新。停止后可用「保存图像和设置」导出 ZIP。公开分享前请检查图像、日志和设备标识。

以下数据来自早期室内弱光测试，手机为 Galaxy S26 Ultra，通过 USB OTG 连接。Android 版本、固件版本和连续运行总时长未记录。表中 USB ID 仅对应这两台样机。

| 样机 | USB ID | 视频模式 | 曝光回读 | 增益 | 收到帧数 | 平均到帧间隔 |
| --- | --- | --- | ---: | ---: | ---: | ---: |
| IMX290 | `0C45:6366` | MJPEG 640 × 480 | 0.5 秒 | 0 | 7 | 1003.80 毫秒 |
| IMX662 | `05E3:F12B` | YUYV 1280 × 720 | 1 秒 | 64 | 5 | 2017.71 毫秒 |

到帧间隔包含设备处理与传输时间。这些样本只验证了控制回读和收帧，无法区分传感器连续积分与固件内部合成。当前版本的长曝光、手机视频编码和夜空指向仍需实测。

## 构建与自动化检查

按仓库说明运行 `.\Build.ps1 -NonCommercial`。[UVC 构建配置](../app/src/main/cpp/uvc/CMakeLists.txt) 在首次配置时下载[固定版本的 libuvc](https://github.com/libuvc/libuvc/tree/b1d1516f63dc0a77998553567c26ee4e613e23f4)，以 SHA-256 校验源码包。驱动通过独立的 USB 上下文使用 QHY 随附的 `libusb1.0.so`，沿用 Android 已授权的文件描述符。无需替换任何厂商库。该预编译库的 ELF 段按 4 KiB 对齐，16 KiB 页设备的兼容性需要实测。许可信息见[第三方声明](../app/src/main/assets/THIRD_PARTY_UVC.txt)。

在已配置 Android 和 Rust 工具链的 Linux 环境下，可在仓库根目录分开执行以下检查。最后一项依赖 ARM64 调试 APK 和对应的 CMake 构建目录。

```bash
manifest=app/src/main/rust/uvc_diagnostic/Cargo.toml
cargo fmt --manifest-path "$manifest" -- --check
cargo clippy --manifest-path "$manifest" --all-targets -- -D warnings
cargo test --manifest-path "$manifest" --locked
./gradlew -PstellariumNonCommercial=true :remote-shared:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
./gradlew -PstellariumNonCommercial=true :app:assembleDebugAndroidTest
./gradlew -PstellariumNonCommercial=true :app:lintDebug
bash scripts/tests/check_uvc_transport.sh
```
