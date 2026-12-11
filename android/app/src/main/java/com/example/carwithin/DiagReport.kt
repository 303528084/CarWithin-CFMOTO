package com.example.carwithin

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.example.carwithin.audio.AudioOut
import com.example.carwithin.vendor.carlife.CarLifeAddresses
import java.io.File
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

/**
 * 诊断报告：把「现场」一次性打包——设备、车辆、配置、音频、权限、网络、自检、链路、日志尾部。
 *
 * 现场联调最费时间的是反复问「现在到底哪一段断了」。有了这份报告，连不上时先跑一遍，
 * 症状基本能直接对上。**会话运行中跳过端口探测**：仪表侧 10930/10920 的探针会顶掉
 * 自己的连接，反而制造问题。
 *
 * 复用：[DirectProbe] 的地址判定（/24、点分文本）、[CarLifeAddresses] 的网卡白名单、
 * [DiagLogPolicy] 的行格式。不重复造探测代码。
 */
object DiagReport {

    internal fun build(context: Context, state: ProjectionState, vehicle: Vehicle?): String {
        // 每次调用局部创建：报告可能被连点并发触发，共享 SimpleDateFormat 会串数据。
        val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
        val running = state.carLifeRunning || state.outputRunning || state.connecting
        val builder = StringBuilder()
        builder.append("CarWithin 诊断报告\n")
        builder.append("生成时间：").append(clock.format(Date())).append('\n')
        builder.append("版本：").append(appVersion(context)).append('\n')

        builder.append("\n—— 设备 ——\n")
        builder.append("型号：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        builder.append("Android：").append(Build.VERSION.RELEASE).append("（SDK ").append(Build.VERSION.SDK_INT).append("）\n")
        builder.append("ABI：").append(Build.SUPPORTED_ABIS.joinToString(", ")).append('\n')

        builder.append("\n—— 车辆 ——\n")
        builder.append("名称：").append(vehicle?.displayName ?: "（未创建）").append('\n')
        builder.append("车型：").append(vehicle?.model?.ifBlank { state.model.name } ?: state.model.name).append('\n')
        builder.append("热点：").append(vehicle?.ssid?.ifBlank { "（未配置，使用当前网络）" } ?: "—").append('\n')
        builder.append("仪表 IP：").append(vehicle?.host?.ifBlank { "（自动发现）" } ?: "（自动发现）").append('\n')

        builder.append("\n—— 配置 ——\n")
        builder.append("画布：").append(state.width).append('×').append(state.height).append(" @ ").append(state.fps).append("fps\n")
        builder.append("画面铺满：").append(state.fillMode.title).append('\n')
        val audioLine = when {
            !stateAudioEnabled(context, vehicle) -> "静音"
            AudioOut.Stats.route.startsWith("蓝牙") -> "手机播放 · 蓝牙"
            else -> "手机播放"
        }
        builder.append("音频：").append(audioLine).append('\n')

        builder.append("\n—— 音频 ——\n")
        builder.append("格式：").append(AudioOut.Stats.format).append('\n')
        builder.append("出口：").append(AudioOut.Stats.route).append('\n')
        builder.append("已写：").append(AudioOut.Stats.writtenKb).append(" KB").append('\n')
        if (AudioOut.Stats.note.isNotBlank()) builder.append("备注：").append(AudioOut.Stats.note).append('\n')

        builder.append("\n—— 权限 ——\n")
        listOf(
            Manifest.permission.NEARBY_WIFI_DEVICES,
            Manifest.permission.CAMERA,
        ).forEach { name ->
            builder.append(if (granted(context, name)) "[OK] " else "[!!] ").append(shortName(name)).append('\n')
        }
        if (Build.VERSION.SDK_INT <= 32) {
            builder.append(if (granted(context, Manifest.permission.ACCESS_FINE_LOCATION)) "[OK] " else "[!!] ")
                .append("ACCESS_FINE_LOCATION（读 Wi-Fi 名/扫描需要）\n")
        }

        builder.append("\n—— 网络 ——\n")
        builder.append(networkBlock(context))

        builder.append("\n—— 自检 ——\n")
        if (running) {
            builder.append("[--] 会话运行中，跳过端口探测（避免顶掉当前连接）\n")
        } else {
            builder.append(probe("仪表 10930", vehicle?.host, DirectProbe.PORT)).append('\n')
            builder.append(probe("CarLife cmd 7240", "127.0.0.1", 7240)).append('\n')
            builder.append(probe("CarLife video 8240", "127.0.0.1", 8240)).append('\n')
        }

        builder.append("\n—— 链路 ——\n")
        builder.append("CarLife 运行：").append(state.carLifeRunning).append('\n')
        builder.append("仪表投屏：").append(state.outputRunning).append('\n')
        builder.append("状态：").append(state.source).append('\n')
        builder.append("连接：").append(state.connection).append('\n')
        builder.append("输出：").append(state.output).append('\n')

        builder.append("\n—— 最近日志 ——\n")
        builder.append(logTail(40))

        return builder.toString()
    }

    private fun appVersion(context: Context): String = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        info.versionName + "（" + code + "）"
    }.getOrDefault("未知")

    private fun stateAudioEnabled(context: Context, vehicle: Vehicle?): Boolean =
        vehicle?.audioEnabled
            ?: runCatching {
                context.getSharedPreferences("projection", Context.MODE_PRIVATE)
                    .getBoolean("audio_enabled", Build.VERSION.SDK_INT >= 29)
            }.getOrDefault(false)

    private fun granted(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun shortName(name: String): String = name.substringAfterLast('.')

    private fun networkBlock(context: Context): String {
        val builder = StringBuilder()
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val active = manager?.activeNetwork
        val capabilities = active?.let { manager?.getNetworkCapabilities(it) }
        builder.append("默认网络：").append(
            when {
                capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true -> "有外网"
                capabilities != null -> "无外网（车机热点场景正常）"
                else -> "无"
            },
        ).append('\n')
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            for (iface in Collections.list(interfaces)) {
                if (!iface.isUp || iface.isLoopback) continue
                for (address in Collections.list(iface.inetAddresses)) {
                    val ipv4 = address as? Inet4Address ?: continue
                    if (ipv4.isLoopbackAddress || ipv4.isLinkLocalAddress) continue
                    val text = DirectProbe.text(ipv4)
                    if (!CarLifeAddresses.usableIpv4(text)) continue
                    builder.append(iface.name).append(": ").append(text)
                        .append(if (CarLifeAddresses.isWifiInterface(iface.name)) "（Wi-Fi）" else "").append('\n')
                }
            }
        }
        return builder.toString()
    }

    /** 端口探测：只连不发，500ms 超时；会话运行中不会走到这里。 */
    private fun probe(label: String, host: String?, port: Int): String {
        if (host.isNullOrBlank()) return "[--] $label：未记录仪表地址"
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 500)
            }
            "[OK] $label：$host:$port 可连接"
        } catch (error: Exception) {
            "[!!] $label：$host:$port 不可达（" + (error.message ?: error.javaClass.simpleName) + "）"
        }
    }

    private fun logTail(lines: Int): String {
        val file = DiagLog.currentFile() ?: return "（本进程还没有日志）"
        return runCatching {
            // 只读文件尾部 64KB：日志文件最大 8MB，整文件 readLines 会卡主线程。
            val limit = 64 * 1024L
            val start = (file.length() - limit).coerceAtLeast(0)
            java.io.RandomAccessFile(file, "r").use { random ->
                random.seek(start)
                val bytes = ByteArray((file.length() - start).toInt())
                random.readFully(bytes)
                String(bytes).lines().takeLast(lines).joinToString("\n")
            }
        }.getOrDefault("（读取失败）")
    }
}
