# AnyFREE：WLAN

21 世纪的 WIFI 工具箱。仅简体中文，无广告。

版本：2026.1227.rag

## 构建

需要 JDK 17 与 Android SDK 35。

```bash
./gradlew assembleDebug
```

产物在 `app/build/outputs/apk/debug/`。

## 目录

- `PLAN.md` 功能目录
- `DESIGN.md` 设计规范
- `app/` 安卓工程（Kotlin + Jetpack Compose）

## 当前状态

本地通道已接：广告拦截、直连分流、抓包列表共用一条 DNS 通道。
WireGuard 真内核已接（官方 tunnel 库），与本地通道互斥；OpenVPN 未接。
路由器接口线索见 `ZTE_ROUTER.md`。
