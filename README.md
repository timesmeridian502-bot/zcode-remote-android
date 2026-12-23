# ZCode Remote for Android

把 ZCode 桌面端的「移动端远程控制」网页，装进一个轻量的原生 Android 壳里。
扫描桌面端二维码即可在手机上打开当前工作区，不必每次手动找浏览器标签。

> 非官方项目。ZCode 桌面端、网页远程控制服务及其名称、标识均归其所有者。
> 本仓库只提供一个访问壳，不修改、不代理、不绕过官方登录与配对流程。

## 它解决什么问题

ZCode 桌面端的远程控制本质是一个网页（`zcode.z.ai/remote/v4`）。用手机浏览器打开有几个实际麻烦：

- 切到后台一会儿，标签页被系统回收，回来要重新加载整页
- 地址栏和浏览器工具栏占掉一块屏幕
- 每次都要回到聊天记录里翻那条链接

这个 App 做的事很小：一个持久化的 WebView、全屏显示、记住最近一次远程链接，并把桌面端的二维码直接扫进来。

## 功能

- **扫码连接**：调用系统相机扫描桌面端「移动端远程控制」面板中的二维码
- **粘贴链接**：手动粘贴桌面端「复制链接」得到的地址
- **分享进入**：在微信 / QQ 里把远程链接分享给本 App 直接打开
- **持久化会话**：WebView 使用独立数据目录，登录状态、网页缓存、Cookie 都保留
- **会话恢复**：被系统回收后恢复最后停留的页面与导航状态；渲染进程重建时回到当前连接
- **切回诊断**：菜单中查看最近 20 条本机前后台 / 重建事件，区分「App 重载」与「网页内部重连」
- **断线兜底**：网络错误显示重试页，支持一键重新连接
- **前台常亮**：运行任务时不因锁屏断开连接

## 环境要求

- Android 8.0（API 26）及以上
- 桌面端 ZCode 已登录，并在「移动端远程控制」中开启远程控制
- 手机与电脑登录同一账号

## 安装

1. 从 [Releases](../../releases) 下载最新的 `ZCode-remote-vX.Y.apk`
2. 在手机上安装。首次安装需要允许文件管理器 / 浏览器「安装未知来源应用」
3. APK 使用自签名证书，不是从应用商店分发的版本

## 使用

1. 电脑上打开 ZCode →「移动端远程控制」
2. 如果之前用浏览器连过，先点「停止」，否则同一个远程连接会被占用
3. 手机打开 App → 点右上角「扫码」→ 对准电脑上的二维码
4. 若相机不可用，点「粘贴链接」，把电脑上「复制链接」的内容粘进去

## 关于延迟

这个壳**不会降低网络往返延迟**。连接仍然经过 ZCode 官方中继：

- 它省掉的是「浏览器标签被回收 → 重新加载页面」和「手动找链接」的开销
- 真正的网络延迟取决于手机到中继服务器的链路质量
- 如果手机开着 VPN / 加速器，先关掉，绕路通常比直连慢得多

## 从源码构建

不需要 Gradle，直接调用 Android SDK 的命令行工具：

```bat
set ANDROID_SDK_ROOT=C:\path\to\android-sdk
set JAVA_HOME=C:\path\to\jdk-17
build.bat
```

依赖：

- JDK 17
- Android SDK Platform 34
- Android SDK Build-Tools 34.0.0

产物在 `build\ZCode-remote.apk`。

首次构建会自动生成 `keystore\zcode.keystore`（演示用口令，见 `build.bat`）。
**正式分发请换成你自己的密钥，并把口令从脚本里拿掉**——这个 keystore 只是为了让构建开箱即用。

## 链接校验

`RemoteLink.java` 只接受同时满足以下条件的地址：

- 协议为 `https`，主机名精确等于 `zcode.z.ai`，没有 userinfo，端口为默认 443
- 路径精确为 `/remote/v4` 或 `/remote/v3`（允许结尾斜杠）
- 查询串中存在且仅存在一个非空的 `sid` 参数

它**不检查** `hash`、`t` 这类参数是否有效——那是服务端和官方网页的职责。
早期版本曾自行要求这些参数，导致官方二维码被误判为非法，现已修正。

`tests/RemoteLinkTest.java` 覆盖了真实 v4 链接、缺少或重复 `sid`、伪造域名、端口异常等用例，可直接用 JDK 运行。

## 目录结构

```
AndroidManifest.xml          清单：权限、launcher、链接与分享入口
assets/scan.html             本地扫码页（摄像头预览 + 解码循环）
assets/jsqr.js               jsQR 1.4.0，Apache-2.0
src/.../MainActivity.java    WebView 壳、菜单、权限、错误重试
src/.../RemoteLink.java      远程链接校验
tests/RemoteLinkTest.java    校验规则回归测试
res/                         图标与主题
tools/IconGen.java           图标资源生成器
build.bat                    aapt2 + javac + d8 + apksigner 构建
```

## 隐私

- App 不收集、不上传任何数据，没有统计 SDK
- 远程链接、登录凭据只保存在本机应用私有目录
- 相机权限仅在主动扫码时申请，且只授予本地扫码页，不授予远程网页
- 明文流量被禁用，TLS 证书错误不会放行

## 许可

本仓库代码使用 MIT，见 [LICENSE](LICENSE)。
第三方组件见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)。
