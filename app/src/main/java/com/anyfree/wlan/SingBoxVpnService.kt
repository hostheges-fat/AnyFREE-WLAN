package com.anyfree.wlan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification as LibboxNotification
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.RoutePrefix
import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.libbox.SetupOptions
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import java.io.File
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface

/**
 * sing-box 三合一通道：一个 TUN 同时做内地直连、国际 WireGuard、广告拦截。
 *
 * 平台层只做安卓的事：建 TUN 把 fd 给 libbox、出站 socket protect 防套娃、
 * 默认网络变化通知内核、枚举网卡。路由/分流/拦截全在 sing-box 配置里
 * （core/SingBoxConfig 生成，含私钥，只落私有目录）。
 *
 * 参考官方 sing-box-for-android 的 VPNService/BoxService 形态改写，
 * 按本机 libbox.aar（singbox-android/libbox 1.14.10）的 gomobile 接口实现。
 */
class SingBoxVpnService : VpnService(), PlatformInterface, CommandServerHandler {

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "anyfree-singbox").apply { isDaemon = true }
    }

    @Volatile
    private var commandServer: CommandServer? = null

    @Volatile
    private var tunFd: ParcelFileDescriptor? = null

    @Volatile
    private var runningConfigName: String = ""

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var interfaceListener: InterfaceUpdateListener? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            EnginePrefs.clearLastEngineIf(this, LastEngine.SINGBOX)
            executor.execute { shutdown(manual = true) }
            return START_NOT_STICKY
        }
        val configName = intent?.getStringExtra(EXTRA_CONFIG_NAME).orEmpty()
        startForegroundWithNotice(configName)
        SingBoxEngine.setStatus(EngineStatus.STARTING)
        executor.execute { startCore(configName) }
        return START_STICKY
    }

    override fun onRevoke() {
        // 被其他 VPN 顶掉：清恢复记录，免得开机又抢回来
        EnginePrefs.clearLastEngineIf(this, LastEngine.SINGBOX)
        executor.execute { shutdown(manual = false) }
        super.onRevoke()
    }

    override fun onDestroy() {
        executor.execute { shutdown(manual = false) }
        super.onDestroy()
    }

    private fun startCore(configName: String) {
        try {
            val configFile = File(filesDir, "sing-box/config.json")
            if (!configFile.exists()) error("分流配置还没生成")
            val content = configFile.readText()
            // 配置先过内核校验，错了直接说，不等 TUN 建起来才断网
            Libbox.checkConfig(content)
            setupLibboxOnce()
            val server = commandServer ?: Libbox.newCommandServer(this, this).also {
                it.start()
                commandServer = it
            }
            val override = OverrideOptions().apply {
                // 自己的流量不进通道，防回环（规则集下载、Proton 入口都直连）
                excludePackage = stringIterator(listOf(packageName))
            }
            server.startOrReloadService(content, override)
            runningConfigName = configName
            SingBoxEngine.setRunning(configName)
            EnginePrefs.setLastEngine(this, LastEngine.SINGBOX)
        } catch (e: Exception) {
            EnginePrefs.clearLastEngineIf(this, LastEngine.SINGBOX)
            SingBoxEngine.setFailed(friendlyError(e))
            runCatching { commandServer?.closeService() }
            runCatching { tunFd?.close() }
            tunFd = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun shutdown(manual: Boolean) {
        runCatching { commandServer?.closeService() }
        runCatching { commandServer?.close() }
        commandServer = null
        runCatching { tunFd?.close() }
        tunFd = null
        runningConfigName = ""
        SingBoxEngine.setStatus(EngineStatus.STOPPED)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun friendlyError(e: Exception): String {
        val message = e.message.orEmpty()
        return when {
            message.contains("missing vpn permission") ||
                message.contains("not prepared") -> "没授权，三合一开不了"
            message.contains("rule-set") || message.contains("download") ->
                "分流规则下载失败，检查网络再试"
            message.contains("parse") || message.contains("decode") ||
                message.contains("invalid") -> "这份配置分流内核认不了，换一份试试"
            else -> "三合一没开起来，换一份配置或重启 app 再试"
        }
    }

    // ---- CommandServerHandler ----

    override fun serviceStop() {
        executor.execute { shutdown(manual = false) }
    }

    override fun serviceReload() {
        // 配置文件已由 SingBoxEngine 重新生成，这里重载即可
        executor.execute { startCore(runningConfigName) }
    }

    override fun getSystemProxyStatus(): SystemProxyStatus =
        SystemProxyStatus().apply {
            available = false
            enabled = false
        }

    override fun setSystemProxyEnabled(enabled: Boolean) = Unit

    override fun writeDebugMessage(message: String) = Unit

    override fun connectSSHAgent(): Int = error("不支持")

    override fun triggerNativeCrash() = Unit

    // ---- PlatformInterface ----

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        protect(fd)
    }

    override fun openTun(options: TunOptions): Int {
        if (prepare(this) != null) error("android: missing vpn permission")
        val builder = Builder()
            .setSession("AnyFREE：WLAN")
            .setMtu(options.mtu)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }
        val inet4Address = options.inet4Address.toPrefixList()
        val inet6Address = options.inet6Address.toPrefixList()
        inet4Address.forEach { builder.addAddress(it.address(), it.prefix()) }
        inet6Address.forEach { builder.addAddress(it.address(), it.prefix()) }
        if (options.autoRoute) {
            if (options.dnsMode.value != Libbox.DNSModeDisabled) {
                options.dnsServerAddress.forEachString { builder.addDnsServer(it) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val route4 = options.inet4RouteAddress.toPrefixList()
                if (route4.isNotEmpty()) {
                    route4.forEach { builder.addRoute(it.toIpPrefix()) }
                } else if (inet4Address.isNotEmpty()) {
                    builder.addRoute("0.0.0.0", 0)
                }
                val route6 = options.inet6RouteAddress.toPrefixList()
                if (route6.isNotEmpty()) {
                    route6.forEach { builder.addRoute(it.toIpPrefix()) }
                } else if (inet6Address.isNotEmpty()) {
                    builder.addRoute("::", 0)
                }
                options.inet4RouteExcludeAddress.forEachPrefix {
                    builder.excludeRoute(it.toIpPrefix())
                }
                options.inet6RouteExcludeAddress.forEachPrefix {
                    builder.excludeRoute(it.toIpPrefix())
                }
            } else {
                options.inet4RouteRange.forEachPrefix {
                    builder.addRoute(it.address(), it.prefix())
                }
                options.inet6RouteRange.forEachPrefix {
                    builder.addRoute(it.address(), it.prefix())
                }
            }
            options.includePackage.forEachString { pkg ->
                runCatching { builder.addAllowedApplication(pkg) }
            }
            options.excludePackage.forEachString { pkg ->
                runCatching { builder.addDisallowedApplication(pkg) }
            }
            // 双保险：自己永不进通道
            runCatching { builder.addDisallowedApplication(packageName) }
        }
        val pfd = builder.establish()
            ?: error("android: the application is not prepared or is revoked")
        runCatching { tunFd?.close() }
        tunFd = pfd
        return pfd.fd
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        interfaceListener = listener
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return
        // 先报一次当前默认网（跳过 VPN 自己），再监听变化
        reportDefaultInterface(connectivity.activeNetwork)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = reportDefaultInterface(network)
            override fun onLost(network: Network) {
                interfaceListener?.updateDefaultInterface("", -1, false, false)
            }
            override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) =
                reportDefaultInterface(network)
        }
        networkCallback = callback
        runCatching {
            connectivity.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build(),
                callback
            )
        }
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        interfaceListener = null
        val connectivity = getSystemService(ConnectivityManager::class.java)
        networkCallback?.let { runCatching { connectivity?.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    private fun reportDefaultInterface(network: Network?) {
        val listener = interfaceListener ?: return
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return
        if (network == null) {
            listener.updateDefaultInterface("", -1, false, false)
            return
        }
        val capabilities = connectivity.getNetworkCapabilities(network)
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) return
        val name = connectivity.getLinkProperties(network)?.interfaceName ?: return
        val index = runCatching { NetworkInterface.getByName(name).index }.getOrDefault(-1)
        if (index >= 0) listener.updateDefaultInterface(name, index, false, false)
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val result = mutableListOf<LibboxNetworkInterface>()
        if (connectivity != null) {
            val javaInterfaces = runCatching {
                NetworkInterface.getNetworkInterfaces().toList()
            }.getOrDefault(emptyList())
            for (network in connectivity.allNetworks) {
                val link = connectivity.getLinkProperties(network) ?: continue
                val capabilities = connectivity.getNetworkCapabilities(network) ?: continue
                val name = link.interfaceName ?: continue
                val javaInterface = javaInterfaces.find { it.name == name } ?: continue
                var flags = 0
                if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    flags = flags or OsConstants.IFF_UP or OsConstants.IFF_RUNNING
                }
                if (javaInterface.isLoopback) flags = flags or OsConstants.IFF_LOOPBACK
                if (javaInterface.isPointToPoint) flags = flags or OsConstants.IFF_POINTOPOINT
                if (runCatching { javaInterface.supportsMulticast() }.getOrDefault(false)) {
                    flags = flags or OsConstants.IFF_MULTICAST
                }
                result += LibboxNetworkInterface().apply {
                    index = javaInterface.index
                    mtu = runCatching { javaInterface.mtu }.getOrDefault(0)
                    this.name = name
                    addresses = stringIterator(
                        javaInterface.interfaceAddresses.map {
                            "${it.address.hostAddress}/${it.networkPrefixLength}"
                        }
                    )
                    this.flags = flags
                    type = when {
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                            Libbox.InterfaceTypeWIFI
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                            Libbox.InterfaceTypeCellular
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                            Libbox.InterfaceTypeEthernet
                        else -> Libbox.InterfaceTypeOther
                    }
                    dnsServer = stringIterator(link.dnsServers.mapNotNull { it.hostAddress })
                    gateway = stringIterator(
                        link.routes.filter { it.destination.prefixLength == 0 }
                            .mapNotNull { it.gateway }
                            .filterNot { it.isAnyLocalAddress }
                            .mapNotNull { it.hostAddress }
                    )
                    metered = !capabilities.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_NOT_METERED
                    )
                }
            }
        }
        val iterator = result.iterator()
        return object : NetworkInterfaceIterator {
            override fun hasNext(): Boolean = iterator.hasNext()
            override fun next(): LibboxNetworkInterface = iterator.next()
        }
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int
    ): ConnectionOwner {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) error("不支持")
        val connectivity = getSystemService(ConnectivityManager::class.java)
            ?: error("不支持")
        val uid = connectivity.getConnectionOwnerUid(
            ipProtocol,
            java.net.InetSocketAddress(sourceAddress, sourcePort),
            java.net.InetSocketAddress(destinationAddress, destinationPort)
        )
        if (uid == android.os.Process.INVALID_UID) error("找不到连接所属")
        val packages = runCatching {
            packageManager.getPackagesForUid(uid)?.toList().orEmpty()
        }.getOrDefault(emptyList())
        return ConnectionOwner().apply {
            userId = uid
            userName = packages.firstOrNull().orEmpty()
            processPath = ""
            setAndroidPackageNames(stringIterator(packages))
        }
    }

    override fun readWIFIState(): WIFIState {
        val wifiManager = applicationContext
            .getSystemService(android.net.wifi.WifiManager::class.java)
        @Suppress("DEPRECATION")
        val info = wifiManager?.connectionInfo ?: return WIFIState("", "")
        var ssid = info.ssid.orEmpty()
        if (ssid == "<unknown ssid>") return WIFIState("", "")
        if (ssid.startsWith("\"") && ssid.endsWith("\"") && ssid.length >= 2) {
            ssid = ssid.substring(1, ssid.length - 1)
        }
        return WIFIState(ssid, info.bssid.orEmpty())
    }

    // DNS 已在配置里写死直连/国际两条，不用系统本地解析器
    override fun localDNSTransport(): LocalDNSTransport? = null

    override fun underNetworkExtension(): Boolean = false
    override fun underAppStore(): Boolean = false
    override fun includeAllNetworks(): Boolean = false
    override fun clearDNSCache() = Unit
    override fun registerMyInterface(name: String) = Unit
    override fun tailscaleHostname(): String = ""
    override fun usePlatformBridge(): Boolean = false
    override fun usePlatformShell(): Boolean = false
    override fun checkPlatformShell(): Unit = error("不支持")
    override fun lookupSFTPServer(): String = error("不支持")
    override fun readSystemSSHHostKey(): String = error("不支持")
    override fun lookupUser(username: String): PlatformUser = error("不支持")
    override fun createBridge(options: BridgeOptions): BridgeSession = error("不支持")
    override fun startNeighborMonitor(listener: NeighborUpdateListener) = Unit
    override fun closeNeighborMonitor(listener: NeighborUpdateListener) = Unit
    override fun openShellSession(
        user: PlatformUser,
        command: String,
        environ: StringIterator,
        term: String,
        rows: Int,
        cols: Int
    ): ShellSession = error("不支持")

    override fun sendNotification(notification: LibboxNotification) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(manager)
        val built = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(notification.title.ifBlank { "AnyFREE：WLAN" })
            .setContentText(notification.body)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(notification.typeID + 100, built) }
    }

    override fun cancelNotification(identifier: String, typeID: Int) {
        getSystemService(NotificationManager::class.java)?.cancel(typeID + 100)
    }

    // ---- 通知 ----

    private fun ensureChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "三合一通道", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun startForegroundWithNotice(configName: String) {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager != null) ensureChannel(manager)
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 2,
            Intent(this, SingBoxVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (configName.isNotBlank()) {
            "内地直连 · 国际 VPN · 拦截（$configName）"
        } else {
            "内地直连 · 国际 VPN · 拦截"
        }
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("AnyFREE：WLAN")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "关闭", stopIntent).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTICE_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTICE_ID, notification)
        }
    }

    private fun setupLibboxOnce() {
        synchronized(SingBoxVpnService::class.java) {
            if (libboxSetupDone) return
            val base = File(filesDir, "sing-box").apply { mkdirs() }
            Libbox.setup(SetupOptions().apply {
                basePath = base.absolutePath
                workingPath = base.absolutePath
                tempPath = cacheDir.absolutePath
                fixAndroidStack = true
            })
            libboxSetupDone = true
        }
    }

    companion object {
        const val ACTION_STOP = "com.anyfree.wlan.STOP_SINGBOX"
        const val EXTRA_CONFIG_NAME = "config_name"
        private const val CHANNEL_ID = "anyfree_singbox"
        private const val NOTICE_ID = 3

        @Volatile
        private var libboxSetupDone = false

        fun start(context: Context, configName: String) {
            val intent = Intent(context, SingBoxVpnService::class.java)
                .putExtra(EXTRA_CONFIG_NAME, configName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(
                    Intent(context, SingBoxVpnService::class.java).setAction(ACTION_STOP)
                )
            }
        }
    }
}

// gomobile 迭代器小工具
internal fun stringIterator(values: List<String>): StringIterator {
    val iterator = values.iterator()
    return object : StringIterator {
        override fun hasNext(): Boolean = iterator.hasNext()
        override fun len(): Int = values.size
        override fun next(): String = iterator.next()
    }
}

private fun StringIterator.forEachString(action: (String) -> Unit) {
    while (hasNext()) action(next())
}

private fun RoutePrefixIterator.forEachPrefix(action: (RoutePrefix) -> Unit) {
    while (hasNext()) action(next())
}

private fun RoutePrefixIterator.toPrefixList(): List<RoutePrefix> {
    val list = mutableListOf<RoutePrefix>()
    while (hasNext()) list += next()
    return list
}

private fun RoutePrefix.toIpPrefix(): IpPrefix =
    IpPrefix(InetAddress.getByName(address()), prefix())
