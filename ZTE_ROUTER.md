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
