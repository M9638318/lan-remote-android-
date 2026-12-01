package org.json
class JSONObject {
    constructor()
    constructor(value: String)
    fun put(key: String, value: Any?): JSONObject = this
    fun optJSONObject(key: String): JSONObject? = null
    fun keys(): MutableIterator<String> = mutableListOf<String>().iterator()
    fun optJSONArray(key: String): JSONArray? = null
    fun optInt(key: String, fallback: Int = 0): Int = fallback
    fun optDouble(key: String, fallback: Double = 0.0): Double = fallback
    fun optString(key: String, fallback: String = ""): String = fallback
    fun optBoolean(key: String, fallback: Boolean = false): Boolean = fallback
    fun getString(key: String): String = ""
    fun getLong(key: String): Long = 0
    fun getInt(key: String): Int = 0
    fun getDouble(key: String): Double = 0.0
    fun getJSONObject(key: String): JSONObject = this
    fun getJSONArray(key: String): JSONArray = JSONArray()
    fun remove(key: String): Any? = null
    override fun toString(): String = "{}"
    fun toString(indentSpaces: Int): String = "{}"
}
class JSONArray {
    constructor()
    fun put(value: Any?): JSONArray = this
    fun length(): Int = 0
    fun getJSONObject(index: Int): JSONObject = JSONObject()
}
