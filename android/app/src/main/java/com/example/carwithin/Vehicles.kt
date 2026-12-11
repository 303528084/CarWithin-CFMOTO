package com.example.carwithin

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 一辆车。画面尺寸、帧率、热点、上次连接的仪表都挂在车上——换车就是换一整套参数。
 *
 * 为什么要有它：现在「车型」是全局单选，仪表地址按车型分别记；以后多台车时
 * （同车型两台也很常见）会互相覆盖。车库把配置和车绑定，切换车辆只改 active id。
 *
 * 存储：SharedPreferences `vehicles` 里的 JSON 数组 + 一个 active id。
 * 旧版 `projection` 里的单份配置会在首次启动时迁移成第一辆车（旧键保留只读回退，
 * 见 [VehicleStore.migrate]）。
 */
data class Vehicle(
    val id: String,
    val name: String = "",
    /** InstrumentModel.name；空串表示沿用全局当前车型（迁移时才会出现）。 */
    val model: String = "",
    val fps: Int = 20,
    val fillMode: String = "FIT",
    /** 仪表热点/直连地址；空串表示自动发现（扫码或 /24 扫描）。 */
    val host: String = "",
    val targetName: String = "",
    val targetMac: String = "",
    /** 仪表热点（Android 10+ 可用 WifiNetworkSpecifier 自动加入）。 */
    val ssid: String = "",
    val password: String = "",
    val bindToBike: Boolean = true,
    /** 开关值原样保存；是否真的播放由 [ProjectionService.audioEnabled] 按 SDK 再判一次。 */
    val audioEnabled: Boolean = true,
    val audioSpeaker: Boolean = false,
) {
    /** 界面上显示的名字：没起名就退到车型/地址，再退到占位。 */
    val displayName: String
        get() = name.trim().ifBlank {
            host.trim().ifBlank { "我的车" }
        }

    /** 列表里的第二行：地址 + 热点，一眼能分清是哪台。 */
    val summary: String
        get() = buildString {
            append(host.trim().ifBlank { "自动发现" })
            if (ssid.isNotBlank()) append(" · ").append(ssid.trim())
            if (model.isNotBlank()) append(" · ").append(model)
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("model", model)
        put("fps", fps)
        put("fill", fillMode)
        put("host", host)
        put("targetName", targetName)
        put("targetMac", targetMac)
        put("ssid", ssid)
        put("pwd", password)
        put("bind", bindToBike)
        put("audio", audioEnabled)
        put("speaker", audioSpeaker)
    }

    companion object {
        fun from(json: JSONObject): Vehicle = Vehicle(
            id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = json.optString("name"),
            model = json.optString("model"),
            fps = json.optInt("fps", 20).coerceIn(15, 60),
            fillMode = json.optString("fill", "FIT").takeIf { it in setOf("FIT", "STRETCH") } ?: "FIT",
            host = json.optString("host"),
            targetName = json.optString("targetName"),
            targetMac = json.optString("targetMac"),
            ssid = json.optString("ssid"),
            password = json.optString("pwd"),
            bindToBike = json.optBoolean("bind", true),
            audioEnabled = json.optBoolean("audio", true),
            audioSpeaker = json.optBoolean("speaker", false),
        )

        /**
         * 旧版单份配置 → 第一辆车。
         *
         * 纯函数（不碰 Android），测试直接喂旧键值。`model` 为空时由调用方补当前车型。
         * 迁移不删除旧键：读路径仍以旧键兜底，写路径双写一段时间。
         */
        fun migrate(
            id: String,
            legacyModel: String?,
            legacyFps: Int,
            legacyFill: String?,
            legacyHost: String?,
            legacyTargetName: String?,
            legacyTargetMac: String?,
            audioEnabled: Boolean,
            audioSpeaker: Boolean,
        ): Vehicle = Vehicle(
            id = id,
            model = legacyModel.orEmpty(),
            fps = legacyFps.takeIf { it in listOf(20, 25, 30) } ?: 20,
            fillMode = legacyFill?.takeIf { it in setOf("FIT", "STRETCH") } ?: "FIT",
            host = legacyHost.orEmpty(),
            targetName = legacyTargetName.orEmpty(),
            targetMac = legacyTargetMac.orEmpty(),
            // 迁移只做值搬运，SDK 门禁留给 audioEnabled()（保持本函数是纯函数）。
            audioEnabled = audioEnabled,
            audioSpeaker = audioSpeaker,
        )
    }
}

/**
 * 车库存取。所有方法都只做 SharedPreferences 读写，不阻塞、不抛异常（JSON 坏了当空车库）。
 */
object VehicleStore {
    private const val FILE = "vehicles"
    private const val KEY_LIST = "list_v1"
    private const val KEY_ACTIVE = "active_v1"
    private const val FIRST_ID = "default"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun load(context: Context): List<Vehicle> {
        val text = prefs(context).getString(KEY_LIST, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(text)
            buildList {
                for (i in 0 until array.length()) {
                    runCatching { Vehicle.from(array.getJSONObject(i)) }.getOrNull()?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, list: List<Vehicle>) {
        val array = JSONArray()
        list.forEach { array.put(it.toJson()) }
        prefs(context).edit().putString(KEY_LIST, array.toString()).apply()
    }

    fun activeId(context: Context): String? = prefs(context).getString(KEY_ACTIVE, null)

    fun setActive(context: Context, id: String) {
        prefs(context).edit().putString(KEY_ACTIVE, id).apply()
    }

    fun active(context: Context): Vehicle? {
        val list = load(context)
        val id = activeId(context)
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    /** 首次启动/升级：车库为空时用旧单份配置建第一辆车，并把它设为当前。 */
    fun ensure(context: Context, legacy: SharedPreferences): Vehicle {
        val existing = load(context)
        if (existing.isNotEmpty()) {
            return active(context) ?: existing.first().also { setActive(context, it.id) }
        }
        val model = legacy.getString("model", null)
        val vehicle = Vehicle.migrate(
            id = FIRST_ID,
            legacyModel = model,
            legacyFps = legacy.getInt("fps", 20),
            legacyFill = legacy.getString("fill_mode", null),
            legacyHost = legacy.getString(ProjectionService.KEY_DIRECT_HOST, null),
            legacyTargetName = model?.let { legacy.getString("target_name_$it", null) },
            legacyTargetMac = model?.let { legacy.getString("target_mac_$it", null) },
            audioEnabled = legacy.getBoolean("audio_enabled", true),
            audioSpeaker = legacy.getBoolean("audio_speaker", false),
        )
        save(context, listOf(vehicle))
        setActive(context, vehicle.id)
        return vehicle
    }

    /** 覆盖/新增一辆车并落盘。 */
    fun update(context: Context, vehicle: Vehicle): Vehicle {
        val list = load(context).toMutableList()
        val index = list.indexOfFirst { it.id == vehicle.id }
        if (index >= 0) list[index] = vehicle else list.add(vehicle)
        save(context, list)
        return vehicle
    }

    fun delete(context: Context, id: String) {
        val list = load(context).filterNot { it.id == id }
        save(context, list)
        if (activeId(context) == id) list.firstOrNull()?.let { setActive(context, it.id) }
    }

    /** 新建一辆车的默认值：沿用当前车型与帧率，其余留空等扫码/手填。 */
    fun create(context: Context, model: String, fps: Int): Vehicle {
        val vehicle = Vehicle(
            id = UUID.randomUUID().toString(),
            model = model,
            fps = fps,
        )
        update(context, vehicle)
        return vehicle
    }
}
