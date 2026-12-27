# AnyFREE：WLAN 项目目录
版本：2026.1227.rag，仅简体中文，无广告，个人方案
仓库：hostheges-fat/AnyFREE-WLAN，构建走公开仓构建一切

## 理念
直白：用户要的是4K为什么加载不出来、文件下载好慢。评分+直白诊断+一键修。
UI不好看就是Bug，动画不优美体验不自然就是Bug（见DESIGN.md）

## 底栏（悬浮圆润胶囊）
首页 / 连接 / 抓包 / 路由器

## 首页
评分大数字、直白诊断、数据四格（延迟/下载/已拦截/累计节省）、直连VPN分段、左圆球回滚箭头+右长胶囊一键优化、24小时评分曲线
状态：无连接/弱信号/VPN断开/扫描中/空/错误重试全做

## 连接（直连+VPN合并）
- Watt式直连：DNS优选、IP测速选路、Steam/GitHub规则（GitHub整合Watt Toolkit）
- OpenVPN导入连接、WireGuard导入连接（二维码）
- Proton免费配置文件下载入口，下载自动导入（需登录官网，绕不过）
- VPN评分：延迟抖动丢包测速DNS/IPv6泄漏
- 广告拦截AdGuard式：内置规则默认生效；与直连/VPN合并同一本地VPN通道分流（安卓只能一个VPN）
- DNS切换降级保留

## WiFi工具
扫描信道图、测速、局域网扫描、Ping/Traceroute/DNS查询、WiFi评分（信号信道干扰协商速率网关延迟）

## 抓包
小黄鸟式复刻，界面优化，拓展以后再说

## 路由器
中兴巡天BE3600 Pro（SR7011）：状态设备重启WiFi设置；破解增强对接ZTEPlus免刷机开SSH一键还原不成砖；参考中兴智慧生活dex/res

## 参考APK（已存~/workspace/wifi-app/）
网络工具4.8.12、OpenVPN 0.7.69、WiFi工具1.1.3（重复取舍）、WireGuard、中兴智慧生活dex+res zip
只学功能不抄代码

## 阶段
1骨架+首页+WiFi 2连接直连VPN拦截 3抓包 4路由器
动效系统级手感：弹簧跟手、共享转场、悬浮底栏

## 进度 2026-12-27
- 连接页：WireGuard/OpenVPN 配置导入解析（存应用私有目录，私钥不进代码/UI/日志，allowBackup 关）、配置列表选择、Proton 官网下载入口（登录后下载再导入）
- 广告拦截：最优组合 662610 条（HaGeZi Pro++ 276525 + HaGeZi TIF Medium 265118 + OISD Big 218668 + AdGuard DNS 208424，合并去重剔子域名，均为 GPL-3.0）+ AdGuard 例外白名单 184 条优先；assets 13MB，AdBlock 排序数组二分后缀匹配；不用 Ultimate（误杀 Facebook/WhatsApp 等）不用 TIF 全量（85 万误杀高）
- WiFi 扫描+信道图+最佳信道推荐（2.4GHz 1/6/11、5GHz 非 DFS，按邻居功率加权干扰）
- 路由器页：信道自动优选入口（扫描→推荐→复制信道手动改；一键应用待接中兴接口/ZTEPlus）
- 待办：VPN 连接引擎（WireGuard/OpenVPN 内核）、本地 VPN 分流通道、路由器一键切信道、抓包真功能
- 本地通道引擎：LocalVpnService 只接管 DNS（10.8.0.1），广告拦截生效（NXDOMAIN）、直连名单分流（GitHub/Steam 等走 223.5.5.5）、抓包列表（域名/类型/动作/上游，最近 500 条）；连接页和抓包页共用启停，系统授权后启动
- VPN 模式暂用所选配置的 DNS 做上游，真内核（WireGuard/OpenVPN）未接，界面已标注不加密
- 路由器探查：ZteRouter 探网关和 getpage.lua 已知页面，线索见 ZTE_ROUTER.md；一键切信道待登录流程或 ZTEPlus
- 图标：眼罩图裁切，mipmap 全密度加自适应图标
- 待办：WireGuard/OpenVPN 内核、Watt IP 测速选路、路由器一键切信道、真机编译验证（本地无 JDK/SDK）
