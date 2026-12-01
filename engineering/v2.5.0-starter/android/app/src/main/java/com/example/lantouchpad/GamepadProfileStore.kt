package com.example.lantouchpad

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** All positions are normalized to the gamepad surface (0..1), not physical screen pixels. */
data class GamepadButtonLayout(
    val id: String,
    val label: String,
    val x: Float,
    val y: Float,
    val size: Float,
    val mapping: String
)

data class GamepadStickLayout(
    val id: String,
    val x: Float,
    val y: Float,
    val size: Float,
    val axisX: String,
    val axisY: String
)

data class GamepadProfile(
    val id: String,
    val name: String,
    val game: String,
    val orientation: String,
    val deadzone: Float,
    val sensitivity: Float,
    val buttons: List<GamepadButtonLayout>,
    val sticks: List<GamepadStickLayout>
)

/**
 * Persistent JSON profile store. This is the data layer for the upcoming drag/resize editor;
 * the editor must use this store rather than keeping positions only in View layout params.
 */
class GamepadProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("gamepad_profiles_v3", Context.MODE_PRIVATE)

    fun save(profile: GamepadProfile) {
        validate(profile)
        val profiles = readAllJson()
        profiles.put(profile.id, encode(profile))
        check(prefs.edit().putString(KEY_PROFILES, profiles.toString()).commit()) {
            "无法保存手柄配置档"
        }
        prefs.edit().putString(KEY_ACTIVE, profile.id).apply()
    }

    fun load(id: String): GamepadProfile? = readAllJson().optJSONObject(id)?.let(::decode)

    fun all(): List<GamepadProfile> {
        val source = readAllJson()
        return buildList {
            val keys = source.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                source.optJSONObject(key)?.let { runCatching { decode(it) }.getOrNull() }?.let(::add)
            }
        }.sortedBy { it.name.lowercase() }
    }

    fun active(): GamepadProfile? = prefs.getString(KEY_ACTIVE, null)?.let(::load)

    fun exportJson(id: String): String = encode(load(id) ?: error("配置档不存在：$id")).toString(2)

    fun importJson(json: String, overwrite: Boolean = false): GamepadProfile {
        val profile = decode(JSONObject(json))
        require(overwrite || load(profile.id) == null) { "同名配置档已存在，请先改名或确认覆盖" }
        save(profile)
        return profile
    }

    fun activate(id: String) {
        require(load(id) != null) { "配置档不存在：$id" }
        prefs.edit().putString(KEY_ACTIVE, id).apply()
    }

    fun delete(id: String) {
        val profiles = readAllJson()
        profiles.remove(id)
        prefs.edit().putString(KEY_PROFILES, profiles.toString()).apply()
        if (prefs.getString(KEY_ACTIVE, null) == id) prefs.edit().remove(KEY_ACTIVE).apply()
    }

    private fun validate(profile: GamepadProfile) {
        require(profile.id.isNotBlank() && profile.id.length <= 80)
        require(profile.name.isNotBlank() && profile.name.length <= 80)
        require(profile.orientation in setOf("portrait", "landscape", "any"))
        require(profile.deadzone in 0f..0.5f)
        require(profile.sensitivity in 0.1f..3.0f)
        require(profile.buttons.size <= 64 && profile.sticks.size <= 4)
        require(profile.buttons.map { it.id }.distinct().size == profile.buttons.size)
        require(profile.sticks.map { it.id }.distinct().size == profile.sticks.size)
        profile.buttons.forEach {
            require(it.id.isNotBlank() && it.mapping in ALLOWED_BUTTONS)
            require(it.size in 0.025f..0.35f)
            require(it.x in it.size..(1f - it.size) && it.y in it.size..(1f - it.size))
        }
        profile.sticks.forEach {
            require(it.size in 0.08f..0.45f)
            require(it.x in it.size..(1f - it.size) && it.y in it.size..(1f - it.size))
            require(it.axisX in setOf("LX", "RX") && it.axisY in setOf("LY", "RY"))
        }
    }

    private fun encode(p: GamepadProfile) = JSONObject()
        .put("schema", 1).put("id", p.id).put("name", p.name).put("game", p.game)
        .put("orientation", p.orientation).put("deadzone", p.deadzone).put("sensitivity", p.sensitivity)
        .put("buttons", JSONArray().apply {
            p.buttons.forEach { b -> put(JSONObject().put("id", b.id).put("label", b.label)
                .put("x", b.x).put("y", b.y).put("size", b.size).put("mapping", b.mapping)) }
        }).put("sticks", JSONArray().apply {
            p.sticks.forEach { s -> put(JSONObject().put("id", s.id).put("x", s.x).put("y", s.y)
                .put("size", s.size).put("axis_x", s.axisX).put("axis_y", s.axisY)) }
        })

    private fun decode(o: JSONObject): GamepadProfile {
        require(o.optInt("schema", 0) == 1) { "不支持的手柄配置版本" }
        val buttons = o.optJSONArray("buttons") ?: JSONArray()
        val sticks = o.optJSONArray("sticks") ?: JSONArray()
        val result = GamepadProfile(
            id = o.getString("id"), name = o.getString("name"), game = o.optString("game"),
            orientation = o.optString("orientation", "any"), deadzone = o.optDouble("deadzone", 0.12).toFloat(),
            sensitivity = o.optDouble("sensitivity", 1.0).toFloat(),
            buttons = (0 until buttons.length()).map { i -> buttons.getJSONObject(i).let {
                GamepadButtonLayout(it.getString("id"), it.optString("label"), it.getDouble("x").toFloat(),
                    it.getDouble("y").toFloat(), it.getDouble("size").toFloat(), it.getString("mapping"))
            } },
            sticks = (0 until sticks.length()).map { i -> sticks.getJSONObject(i).let {
                GamepadStickLayout(it.getString("id"), it.getDouble("x").toFloat(), it.getDouble("y").toFloat(),
                    it.getDouble("size").toFloat(), it.getString("axis_x"), it.getString("axis_y"))
            } }
        )
        validate(result)
        return result
    }

    private fun readAllJson(): JSONObject = runCatching {
        JSONObject(prefs.getString(KEY_PROFILES, "{}") ?: "{}")
    }.getOrElse { JSONObject() }

    companion object {
        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_ACTIVE = "active_profile"
        private val ALLOWED_BUTTONS = setOf(
            "A", "B", "X", "Y", "LB", "RB", "LT", "RT", "BACK", "START", "L3", "R3",
            "DPAD_UP", "DPAD_DOWN", "DPAD_LEFT", "DPAD_RIGHT"
        )
    }
}
