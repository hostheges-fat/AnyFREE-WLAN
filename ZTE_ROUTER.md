# 中兴路由器接口探查

2026-12-27 看中兴智慧生活 dex 字符串（只学功能，不抄代码）。没反编译看逻辑，以下是字符串线索，真机验证前都算待确认。

## 本地入口

- `http://zte.home`：dex 里出现的本地地址
- 巡天 BE3600 Pro（SR7011）默认网关 `192.168.5.1`（ZTEPlus 资料）；dex 里另有 `192.168.0.1`、`192.168.254.1`
- dex 里没有 SR7011 / BE3600 / 巡天字样，机型判断不在字符串层

## 本地页面（getpage.lua）

统一走 `/getpage.lua?pid=1005&nextpage=<页面>`，找到的页面：

- `Control_SSID_ByApp.lua`：App 控制 SSID
- `Internet_Wlan_Profile_lua.lua`：WLAN 配置
- `Internet_Wlan_ListAP_lua.lua`：AP 列表
- `Internet_Wlan_ScanAP_lua.lua`：扫描 AP
- `Internet_TFSD_Loc_lua.lua` / `Internet_TFSD_LocCfg_lua.lua`
- `CloseWizard_ByApp_lua.lua`：关闭向导

## 相关类名（只看名字推功能）

- `com.zte.router.logic.SmartAPI`
- `com.zte.ztelink.reserved.ahal.base.HttpApiWlan` / `HttpApiData`
- `com.zte.linkpro.remotetransferlib.ZteRemoteHttpApiWlanWeb60`（远程通道）
- `com.zte.homerouter.onekeyoptimize.OneKeyOptimizeActivity`
- `com.zte.homegatewayrouter.activity.OneKeyOptimizeWlan`

## 字段线索

- 信道：`getChannel_24` / `setChannel_24`、`getChannel_5` / `setChannel_5`、对应 `_list` 版本
- 带宽：`getWifi24GBandWidth`、`getWifi5GBandWidth`、`ChannelBandWidth`
- WLAN：`getWlanArray`、`setWlanJson`、`setWlanPowerJson`、`setWlanPower5GJson`、`getWlanSSIDPASS`、`trySetOneKeyOptimize`

## 云端（不用）

`smarthome.ztems.com`、`ossx-p.ztehome.com.cn:8443` 等是智慧生活云端，本地方案不走云。

## 现在做到哪

- `ZteRouter.probe()`：探网关候选地址和已知页面，只看状态码和标题，不带密码不试登录
- 路由器页点「巡天 BE3600 Pro」触发探查，结果直白列出
- 改信道：先用信道自动优选算推荐，复制后手动改

## 下一步

1. 真机连家里 WiFi 跑探查，确认网关和页面响应
2. 摸登录流程（页面表单或接口），再做一键切信道
3. 或接 ZTEPlus 免刷机开 SSH，绕开原厂登录

## 2026-12-27 追加
- `ZteRouter.probe()` 现在还会解析网关首页的登录表单：只报告提交地址、方法、字段名（隐藏字段也只记名），不存值、不试登录。真机跑一次探查就能确认登录走哪个表单，下一步再接当场输密码登录+改信道。
- 路由器页信道优选后有「复制并打开路由器」：复制双频推荐信道并打开网关管理页，登录后手动改一次；真一键切仍待登录流程确认。

## 2026-12-27 一键切信道已接
- 不猜私有参数，走路由器自己的网页表单：登录表单和无线设置表单都现解析，提交原样带回隐藏字段/其它设置，只改信道字段；推荐信道不在路由器下拉选项里就整单放弃；找不到信道选项停下如实说，不乱提交。
- 登录：用户当场输管理密码，只用一次，不存盘不进日志；会话 cookie 只活内存；用户名框空着才按常见默认 admin 填，预填的用预填。
- 切完读回同一页确认信道真变了才报成功；提交了读不回、读回没变分别如实说。
- 探查改跟跳转找登录表单（同主机才跟）。
- 待真机验：登录表单字段、无线页信道字段名（channel_24/channel_5g 之类猜测靠选项范围兜底）、提交后固件认不认。
