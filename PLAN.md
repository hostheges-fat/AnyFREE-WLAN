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
- Watt 选路已接：WattRoute 多 DNS（阿里/腾讯/114）收集候选 IP→TCP 443 测速→选最快缓存 10 分钟；本地通道直连域名 A 查询命中缓存直接用优选 IP 应答（TTL 60），未命中照常转发+后台测速；私网/保留 IP 拒绝（防劫持回指内网）；连接页「直连选路测速」一键测 GitHub/Steam 代表域名并列 IP/延迟
- 抓包完善：每条记耗时和应答 IP（DnsPacket.parseAnswers 处理压缩指针/CNAME 链/AAAA）；搜索域名、按全部/已拦截/直连/优选/失败筛选、问得最多域名、复制记录；修 bug：关抓包时拦截计数不计（计数与列表分离）
- DnsPacket 新增 buildQuery/aRecordResponse/parseAnswers；单元测试 DnsAndRouteTest（junit 已加依赖），本地无 JDK 用 Python 镜像验了拼包/解析（含 CNAME 链、AAAA）
- 待办：WireGuard/OpenVPN 内核（需引入原生库并真机验证，本地无 JDK/SDK 不盲接）、路由器一键切信道（待登录流程/ZTEPlus）、真机编译验证；未推 GitHub
- WireGuard 真内核已接：官方 tunnel 库 1.0.20250531（Apache-2.0）GoBackend，WireGuardEngine 后台线程 setState，配置只从私有目录读进 Config 不进 UI/日志；与本地通道互斥（开 VPN 自动关拦截/抓包，界面明说）；运行中可切配置、显示 ↓↑ 流量；OpenVPN 仍未接，界面如实标注
- 本地构建打通：装了 JDK17+SDK35+Gradle8.9 在 ~/workspace/tools（build.sh 一键编，含代理垫层 fwdproxy.py；Java 需 preferIPv4Stack+出口 CA）；assembleDebug 成功出 21MB APK（AnyFREE-WLAN-2026.1227.rag-debug.apk），testDebugUnitTest 通过；APK 清单含 GoBackend$VpnService、含 libwg-go.so 四架构、无私人配置
- 顺手修了从没编译暴露的问题：抓包复制记录字符串真换行语法错误、底栏/回滚图标用了 extended 包才有的（换 Lock/List/Settings/Refresh）、buildToolsVersion 指定 35.0.0
- 待办：真机验证 WireGuard 连接（导入 Proton 配置连一次看握手/流量）、OpenVPN 内核、路由器一键切信道（待登录流程/ZTEPlus）、UI 打磨；未推 GitHub

## 拦截实用原则（2026-12-27用户）
- 肉眼可见才算数：加载变快、广告变少、视觉干净；无感拦截，不用GKD无障碍。
- 重点：淘宝、支付宝、各大软件、主流内地直连平台的无意义广告，AdGuard付费级体验。
- 底层语言定好，未来适配Windows 11（核心逻辑可移植）。
- 首页一键优化接真引擎（去掉 900ms 假延时）：直连模式启本地通道+Watt 选路预热，VPN 模式连所选 WireGuard 配置（无配置/OpenVPN 如实提示），系统授权走 VpnService.prepare；按钮/回滚状态只认引擎真状态，回滚真停通道/VPN；状态行显示已拦截条数/已优选线路数/VPN 名/失败原因
- 24 小时评分曲线：ScoreHistory 真实采样落盘（10 分钟一点、只留 24h、不补假点），攒够 2 点才显示曲线；新增单元测试，手动 JUnitCore 跑 5 测试全过（Gradle test 执行器 NPE、随后代理断连无法重跑 assemble，但首轮已编译打包出含新代码的 APK 并覆盖根目录 debug APK）
- 待办：真机验证首页优化全流程、OpenVPN 内核、路由器一键切信道（待登录流程/ZTEPlus）、UI 打磨；未推 GitHub

## 初衷与逻辑（2026-12-27用户直说）
- 日常不再焦虑WLAN速度，浏览不受广告担忧，户外流量省几个GB，不用GKD，不用官方OpenVPN/WireGuard软件（开启麻烦看状态麻烦）。
- 记住上一次选择，后台保活。内地可直连完美直连+完美拦截，X等完美用VPN。
- 理想：分流+免费VPN文件+无感拦截外网桌面app广告同时。
- 拦截规则用别人高质量整合，不必全程独立。
- HTTPS过滤骨架：core纯Kotlin模块（FilterEngine AdGuard语法子集||域名^/路径/@@例外/$important、DomainIndex、PinningRegistry，零安卓依赖，Win11 Kotlin/JVM复用；AdBlock已改用core）；cn-platform-rules.txt内地平台规则（阿里妈妈/腾讯/百度/穿山甲/快手/京东等，支付静态例外）；HttpsFilter本地CA生成（BC 1.77，私钥只存私有目录）+KeyChain安装引导+用户CA检测+叶子证书签发；MitmProxy 127.0.0.1:8899（固定/支付盲隧道、命中204、其余解密转发骨架）；连接页HTTPS过滤组。如实标注：淘宝支付宝微信证书固定+安卓7+不信任用户CA，解密拦不了只走DNS拦截，HTTPS过滤对浏览器/未固定App有效。未接TUN分流（需tun2socks），手动设WiFi代理可验。编译assembleDebug成功（25MB，BC增大），core单测3个手动JUnit通过（Gradle test执行器NPE，环境问题）；未推GitHub
- 路由器推进：探查新增登录表单识别（只记提交地址/方法/字段名，不存任何值、不试登录，ZteRouter.parseLoginForm 纯函数+3 单测）；信道优选后「复制并打开路由器」一键复制双频推荐信道并打开网关管理页（真一键切待真机确认登录表单后用当场密码走表单）；当前信道已最空时明说
- UI 打磨：底栏选中胶囊/图标颜色弹簧过渡+标签展开动画，直连/VPN 分段改滑动胶囊（spring 跟手，不闪切）
- 修 MitmProxy 编译错误（setUseServerMode 不存在，改 useClientMode=false）；assembleDebug 成功 26MB APK 覆盖根目录，手动 JUnitCore 8 测试全过（Gradle test 执行器仍崩，环境问题）；APK 无私人配置；未推 GitHub
- 待办：真机验证（WireGuard 握手、路由器探查登录表单长什么样、首页优化全流程）、OpenVPN 内核、路由器真一键切信道、后台保活；未推 GitHub
- 拦截目录补充：拼多多、X、酷安、易校园、各家地图（高德百度腾讯）
- 确认：内地直连+国际VPN同时，拦截开启全软件全地域拦截，强度净化省流量，后台保活，24小时不停性能优化，目标替代GKD和VPN软件。
- 拦截目录一一核对（2026-12-27）：对照 AdGuard中文/EasyListChina/CJX/乘风/anti-AD/AWAvenue/rssvcn/酷安插件，cn-platform-rules 重写为每家一节（整域139+路径16+例外27）。关键补漏：tanx.com 原66万表没有、穿山甲备用域-b/2-5/dsp/playable、快手 kuaishouzt/kwaiad、拼多多 dspsdk+开屏路径、酷安/易校园靠聚合SDK全家桶（Sigmob/TopOn/Beizi/ADN+/HubCloud/厂商广告）、高德 optimus-ads、百度地图 itsdata/ulog、X ads-api.x。图源误杀修复：images.pinduoduo/gvideo.qpic/wxsnsdy/baichuan-sdk 原在66万表被拦，已例外放行。cn整域规则接进DNS层（AdBlock），证书固定App也生效；冲突按具体程度（路径>整域、长域>父域），放行整域不误放广告子域。域名层拦不掉的如实标注：X推广帖、酷安信息流推广卡、淘宝支付宝同域信息流广告。未推GitHub。
- sing-box 研究+骨架：libbox.aar 官方约85MB四架构（裁tags自编需Go+NDK才能压），GPL-3.0-or-later静态链接后整app按GPL分发（个人自用无碍，公开分发给源码，仓库本就公开，需用户点头）。core新增SingBoxConfig生成器+parseWgParams（纯Kotlin可移植Win11）：TUN入站、WG endpoint(1.11+形态,detour direct防套娃)、geosite-cn/geoip-cn直连、final wg-out、广告geosite-category-ads-all+cn-platform本地域名DNS reject+路由reject双层、私网直连、DNS内地223.5.5.5直连/国际1.1.1.1走WG。app新增SingBoxEngine骨架：配置生成写私有目录files/sing-box/config.json（含私钥不进日志/UI），libbox未引时start如实失败不假装。单测9个手动JUnit全过（Gradle test执行器仍崩，环境问题），assembleDebug成功25MB。下一步：引libbox（预编译AAR或自编裁剪）+PlatformInterface openTun/protect接线+与现有双引擎合并成一个开关。
- 后台保活已由并行推进完成：EngineRestore+BootReceiver+EnginePrefs.lastEngine（记住上次引擎、开机恢复、手动关清记录、未授权不弹框），Manifest已有RECEIVE_BOOT_COMPLETED+前台服务权限。
- 后台保活：记住上次开着的引擎（本地通道/WireGuard，成功开启才记，手动关闭/被其他 VPN 顶掉/开启失败清，clearIf 防互斥切换异步误清）；开机广播 BootReceiver + 重开 app 自动恢复（已授权才恢复，未授权不弹框等用户点，WireGuard 配置被删自动清记录）；本地通道改 startForegroundService 启动（后台/开机恢复不被系统拦）、通知栏加「关闭」按钮、stop 没在跑不发（防后台 startService 异常）；新增 EngineRestoreTest 6 个，手动 JUnitCore 14 测试全过（Gradle test 执行器仍崩，环境问题）；assembleDebug 成功，APK 清单含 BootReceiver、无私人配置，覆盖根目录 debug APK；未推 GitHub
- 待办：真机验证（WireGuard 握手、开机自动恢复、路由器探查登录表单、首页优化全流程）、OpenVPN 内核、路由器真一键切信道；未推 GitHub
- sing-box libbox 已接（2026-12-27）：预编译 AAR 取 singbox-android/libbox 1.14.10（115MB 四架构，sha256 31151e36…，scripts/fetch-libbox.sh 固定版本下载，AAR 不进仓库 .gitignore 已排）。新增 SingBoxVpnService（VpnService+PlatformInterface+CommandServerHandler）：openTun 按 TunOptions 建 TUN（地址/路由/DNS/排除自己）、autoDetectInterfaceControl protect、默认网络监听、getInterfaces、findConnectionOwner、readWIFIState、通知；shell/bridge/tailscale 等不用的一律如实不支持。SingBoxEngine 真启停+拦截开关重载，三引擎互斥（开一个关另两个），LastEngine.SINGBOX 开机/重开恢复。界面三合一一个开关：连接页 VPN 改名三合一、首页分段直连/三合一、一键优化 VPN 模式走 sing-box、抓包页提示暂停。只打 arm64-v8a，APK 26MB→50MB（libbox.so 82MB 未压缩）。配置经官方 sing-box 1.14.11 二进制 check 通过（补 route.default_domain_resolver、删 independent_cache）。assembleDebug 成功。待真机验：授权、三合一握手分流、规则集首次下载、拦截生效、保活恢复。GPL-3.0-or-later，个人自用，公开分发给源码。
- UI全自检（用户角度）：首页5秒刷新不再是标本；户外流量能开优化不被WiFi卡；没定位权限ssid unknown不误报未连接；切模式回滚不死；模式已选/未选不再误写已开启；拦截开关开但通道没开明说；Proton失败文案不被覆盖；删配置入口+二次确认；路由器假入口删除；抓包按钮叫开始抓包；首次授权先提示；评分采样同分不写盘。assembleDebug成功50MB。
- 路由器一键切信道已接（2026-12-27）：不猜中兴私有参数，走路由器自己的网页表单。ZteRouter 新增一次性内存会话（手动跟同主机跳转、cookie 只活内存、带 Referer）、通用表单解析（input/select/textarea）、信道字段识别（名字 channel/chan 排除带宽/模式，按 24/5 标记或下拉选项范围定频段）、提交体原样带回隐藏字段和其它设置只换信道（推荐值不在路由器下拉里整单放弃、密码框不回传）、登录后读回同一页确认真改了才报成功。探查也改跟跳转找登录表单。路由器页：优选后输管理密码（只用一次不保存，成功即清空）点「一键切到推荐信道」，复制打开降为兜底。密码不存盘不进日志不进文案。ZteRouterTest 增至 8 个手动 JUnit 全过，assembleDebug 成功，APK 50MB 覆盖根目录。待真机验：巡天登录表单长什么样、无线页信道字段名、切完读回。未推 GitHub。
- 待办：真机验证（sing-box 三合一握手分流、路由器一键切信道、开机恢复、首页优化全流程）、OpenVPN 内核（sing-box 已覆盖 WG 分流，OpenVPN 优先级降）、UI 打磨；未推 GitHub
