# 夜序 · NIGHT ORDER

> 纯本地、零联网的 Android 夜间专注与早睡守护应用。

![Version](https://img.shields.io/badge/Version-v2.6.1-E4C590?style=flat-square&labelColor=111318)
![License](https://img.shields.io/badge/License-Apache--2.0-47CFA0?style=flat-square&labelColor=111318)
![Android](https://img.shields.io/badge/Android-API%2026%2B%20(Target%2035)-8FA8C8?style=flat-square&labelColor=111318)
![Network](https://img.shields.io/badge/Network-Zero%20Internet%20Permission-6B6760?style=flat-square&labelColor=111318)

**夜序（NIGHT ORDER）** 是一款专为减少睡前刷手机、建立规律作息而设计的 Android 原生守护工具。不申请 `INTERNET` 权限、无广告、无第三方跟踪 SDK，所有定时排程、作息统计与离线声景合成均在设备本地运行。

---

## 核心特性

### 1. 精密月相指针表盘与极简床头态
- **月环星轨指针时钟**（`LockMoonDialView`）：外圈显示暖香槟呼吸光晕、星尘微粒与当晚守护进度光弧；内盘为哑光黑曜石 60 刻度腕表盘、剑形时/分针、暖香槟扫秒针与 6 点位等宽数字副窗。
- **夜光极简床头模式**：轻点表盘或底部「床头时钟」即可将画面渐暗收敛，隐藏次要控件与秒针，只留低亮度夜光时/分针；轻触屏幕任意位置即可恢复。

### 2. 离线算法白噪音 & 系统媒体卡片联动
- **4 种离线 DSP 实时合成声景**（无需外置音频文件）：`细雨轻落`、`夜间海浪`、`粉红暖噪`、`林间微风`。
- **标准 `MediaSession` 系统音乐卡片控制**：完整接入系统控制中心与锁屏媒体卡片，可直接配合智能手表的**「入睡自动暂停媒体」**功能，在检测到睡着后由手表或系统自动停播白噪音；支持「手表托管 / 15 / 30 / 60 分钟」定时模式。
- **4-7-8 睡前呼吸引导**：可折叠光点呼吸引导条，辅助入眠放松。

### 3. 系统锁屏覆盖伴侣页（`showWhenLocked`）
- 锁机期间熄屏后再亮屏，直接在系统锁屏上方呈现夜序指针表盘与白噪音控制；免解锁即可看时、切换声景与进入床头极简模式。
- 通过指纹、人脸或密码解锁后无缝关闭并交由悬浮窗锁机页接管；可在「规律 → 守护强度与安全」中随时开关。

### 4. 可靠防反悔与安全兜底机制
- **白名单与单次限时**：锁机期间除白名单应用以及系统电话、系统设置外，非授权应用与桌面（可选）均会被柔和但可靠地拦截；支持为白名单应用设置单次锁期限时配额。
- **夜间临时放行 & 月度额度**：支持配置每晚限量临时放行（结束后自动复锁），彻底解锁受月度额度与防反悔规则保护；同时保留独立签名级 **紧急恢复通道（`RecoveryActivity`）** 与 **12 小时看门狗**，重启设备或触发恢复即可彻底解除任何严格模式限制。
- **防掉线与双主题体验**：内置「暗夜月影 / 晨雾凝光」双主题切换、全应用丝滑转场与 Tab 横滑交叉淡入、无障碍服务保活与 `WRITE_SECURE_SETTINGS` 自愈、以及面向高版本系统（如 ColorOS）的 **5 步开局守护配置向导**。

---

## 下载与权限配置

前往 [GitHub Releases](https://github.com/z040810c-ui/night-order/releases) 下载最新安装包（如 `NightOrder-v2.6.1-release.apk`）。

首次打开应用时，首页会弹出 **5 步守护配置向导**，按提示依次开启即可：

1. **悬浮窗权限**：显示全屏入眠锁屏界面。
2. **无障碍服务**：秒级识别前台应用切换，防止绕过。
3. **电池优化设为不受限制**：防止系统夜间清理后台保活进程。
4. **允许精确闹钟**：保证每晚入睡上锁与次日准点解锁。
5. **锁屏显示与后台弹出**（ColorOS / 部分国产 ROM）：允许在熄屏亮屏后覆盖系统锁屏并响应定时弹出。

*(若设备已开启 Root，向导还支持一键配置核心权限；也可配合 `adb shell pm grant cn.deepseek.rumian android.permission.WRITE_SECURE_SETTINGS` 获得无障碍异常掉线自动恢复能力。)*

---

## 从源码构建

### 环境要求
- JDK 17 或 JDK 21
- Android SDK（`compileSdk 35`，`minSdk 26`）

### 编译与测试

```bash
# 克隆仓库
git clone https://github.com/z040810c-ui/night-order.git
cd night-order

# 运行全量 Release 单元测试（142 项纯 JVM 逻辑与 DSP 测试）
./gradlew testReleaseUnitTest

# 构建 Release APK
./gradlew assembleRelease
```

> **依赖说明**：[app/build.gradle](app/build.gradle) 中的 `compileOnly 'com.oplus.animation:viewseamless:1.0.0@aar'` 仅在编译期用于适配 ColorOS 16.1+ View 无缝过渡动画接口，不会打包进 APK；运行时通过 [SeamlessTransition.java](app/src/main/java/cn/deepseek/rumian/ui/SeamlessTransition.java) 反射检测，在原生 Android 与其他机型上自动安全回退标准转场。

---

## 隐私与应急恢复

- **零联网收集**：`AndroidManifest.xml` 未声明 `INTERNET` 权限，不存在任何云端统计、日志上传或账号体系。
- **应急解除**：如误配置需紧急解除锁定，可通过锁屏页底部「临时解除锁定 → 紧急恢复通道」退出；若启用了 Root 严格模式并忘记恢复，**重启手机**或执行 `adb shell pm unsuspend --user 0 <包名>` 即可恢复全部应用。

---

## 更新日志

详见 [CHANGELOG.md](CHANGELOG.md)。

## 开源协议

本项目基于 [Apache License 2.0](LICENSE) 开源。
