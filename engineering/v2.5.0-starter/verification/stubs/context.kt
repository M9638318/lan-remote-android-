package android.content
import java.io.File
open class Context {
    val filesDir: File = File(".")
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = error("stub")
    companion object { const val MODE_PRIVATE = 0 }
}
interface SharedPreferences {
    fun getString(key: String, defValue: String?): String?
    fun edit(): Editor
    interface Editor {
        fun putString(key: String, value: String): Editor
        fun remove(key: String): Editor
        fun commit(): Boolean
        fun apply()
    }
}
