<p align="center">
  <img src="images/icon.png" width="104" alt="OPush 应用图标">
</p>

<h1 align="center">OPush</h1>

<p align="center">为非 ColorOS 系统接入 OPPO / HeyTap 推送，让接入欢太推送的应用接收推送。</p>

<p align="center">
  <a href="https://github.com/walkonbothsides/OPush/releases/latest"><img src="https://img.shields.io/github/v/release/walkonbothsides/OPush?label=Release&amp;color=4285f4" alt="最新版本"></a>
  <img src="https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&amp;logoColor=white" alt="Android 12 及以上">
  <a href="https://github.com/walkonbothsides/OPush/releases"><img src="https://img.shields.io/github/downloads/walkonbothsides/OPush/total?color=7357c9" alt="发布文件总下载量"></a>
</p>

<p align="center">
  <strong><a href="https://github.com/walkonbothsides/OPush/releases/latest">下载最新版 APK</a></strong> ·
  <a href="#支持说明">系统支持</a> ·
  <a href="#开始使用">开始使用</a> ·
  <a href="#故障排查">故障排查</a> ·
  <a href="#致谢">致谢</a>
</p>

<p align="center">
  <img src="images/opush-home.png" width="24%" alt="状态页的连接状态与通知统计">
  <img src="images/opush-apps.png" width="24%" alt="应用注册状态">
  <img src="images/opush-logs.png" width="24%" alt="运行日志中的长连接与心跳记录">
  <img src="images/opush-settings.png" width="24%" alt="推送服务与通知设置">
</p>

## 支持说明

本项目面向**非 ColorOS** 系统，已在 LineageOS / Flyme / OneUI 上经过测试，用于接入 OPPO / HeyTap 推送服务。

> [!IMPORTANT]
> - **ColorOS**：暂不支持本项目。
> - **OxygenOS**：仅需刷入本项目的 [OPush 伪装模块（Zygisk）](zygisk/README.md)，即可启用官方推送。

## 开始使用

基础推送无需 Root。若要让通知以原应用的名义显示，可在取得 Root 权限后开启通知委托。

1. **登记设备**。安装并打开 OPush，在「状态」页完成设备登记，等待长连接上线。
2. **注册应用**。打开需要接收推送的应用，让它发起注册。部分应用需要伪装机型，卸载重装等操作。
3. **确认状态**。回到 OPush 的「应用」页，找到该应用，查看状态是否为「已注册」或「活跃」。

设备登记和应用注册均成功即表示工作正常。

## 故障排查

| 现象 | 检查步骤 |
| --- | --- |
| 无法登记设备 / 长连接失败 | 检查去广告模块、`hosts` 或自定义 DNS（如 AdGuard、私人 DNS）是否屏蔽了下方 OPPO Push 相关地址（尤其是 HTTPDNS 域名），如被拦截请加入白名单。 |
| 应用无法注册 / 列表里找不到应用 | 优先尝试**卸载并重装对应应用**，重新触发注册；同时排查其他模块影响（如**一键隐藏环境模块**、在 **HMA 中隐藏了 OPush** 等）。 |
| 所有应用都收不到通知 | 在「状态」页确认设备已登记、长连接已上线，可用 Notifyme 进行测试 |

### 需放行的 OPPO Push 地址

如使用去广告模块、`hosts` 或拦截规则，请确保以下域名（含 HTTPDNS）未被屏蔽：

| 区域 | 用途 | 域名 |
| --- | --- | --- |
| 中国大陆（CN） | HTTPDNS | `httpdns-push-cn.heytapmobi.com` |
| 中国大陆（CN） | 短连接 / 登记 | `short.push.heytapmobi.com` |
| 中国大陆（CN） | 长连接 | `long.push.heytapmobi.com` |
| 欧洲（EUEX） | HTTPDNS | `httpdns-euex-push.heytapmobile.com` |
| 其他海外地区 | HTTPDNS | `httpdns-push.heytapmobile.com` |
| 欧洲 / 其他海外地区 | 短连接 / 登记 | `short-push.heytapmobile.com` |
| 欧洲 / 其他海外地区 | 长连接 | `long-push.heytapmobile.com` |

> 若规则支持通配符，也可直接放行 `*.heytapmobi.com` 与 `*.heytapmobile.com` 中的 push / httpdns 相关子域。


## 致谢

- [Android Notification Icon Project（ANIP）](https://github.com/BetterAndroid/android-notification-icon-project) 
- [COUI](https://github.com/suqi8/coui)
- [OPPO Sans](https://www.coloros.com/article/A00000074/)：应用界面使用 OPPO Sans 字体，随软件保留原授权声明。
- [Geist-font](https://github.com/vercel/geist-font) 
- [HMSPush](https://github.com/fei-ke/HMSPush) 
- [Material Components for Android](https://github.com/material-components/material-components-android) 
- [MiPushFramework](https://github.com/MiPushFramework/MiPushFramework)
- [magisk317/MiPushFramework](https://github.com/magisk317/MiPushFramework) 
- [Mangi-11](https://github.com/Mangi-11)
- [wzn556/NotifyMe](https://github.com/wzn556/NotifyMe-Tutorials/wiki) 
- [toorux](https://github.com/toorux?tab=repositories) 绘制了应用图标。

### 可选 APK 体积优化

使用项目要求的 Android SDK、NDK 和 vendor 子模块构建时，可通过 `./gradlew :app:assembleRelease -PopushShrinkRelease=true` 启用保守 R8 shrink-only。此模式不混淆、不优化代码、不裁剪资源，保留应用入口、JNI、通知委托及原版字体。默认关闭；首次构建需正常获取 Compose mapping 工具依赖，发布前请验证实际设备上的注册、推送与 Root 委托功能。
