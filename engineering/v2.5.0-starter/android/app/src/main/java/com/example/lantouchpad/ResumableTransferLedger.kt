package com.example.lantouchpad

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Persistent receive-side staging for resumable transfers. SAF output is written only after verify. */
class ResumableTransferLedger(context: Context) {
    data class MissingRange(val first: Int, val lastInclusive: Int)

    private val root = File(context.filesDir, "transfer-resume").apply { mkdirs() }

    @Synchronized
    fun begin(id: String, name: String, size: Long, sha256: String, chunkSize: Int): File {
        require(ID_PATTERN.matches(id)) { "无效传输 ID" }
        require(size >= 0L && size <= MAX_FILE_SIZE)
        require(chunkSize in 16 * 1024..1024 * 1024)
        require(sha256.matches(Regex("[a-fA-F0-9]{64}")))
        val manifest = manifestFile(id)
        val part = partFile(id)
        if (manifest.exists()) {
            val old = JSONObject(manifest.readText())
            require(old.optInt("schema", 0) == 2) { "不支持的断点记录版本" }
            require(old.getLong("size") == size && old.getString("sha256").equals(sha256, true) &&
                old.getInt("chunk_size") == chunkSize) { "传输 ID 已被不同文件占用" }
            require(part.isFile && part.length() == size) { "已有断点数据缺失或长度不正确" }
            return part
        }
        RandomAccessFile(part, "rw").use { it.setLength(size) }
        saveManifest(id, JSONObject().put("schema", 2).put("id", id).put("name", safeName(name))
            .put("size", size).put("sha256", sha256.lowercase()).put("chunk_size", chunkSize)
            .put("received_bits", Base64.encodeToString(ByteArray((chunkCount(size, chunkSize) + 7) / 8), Base64.NO_WRAP)))
        return part
    }

    @Synchronized
    fun writeChunk(id: String, index: Int, bytes: ByteArray, chunkSha256: String): Boolean {
        val m = readManifest(id)
        val size = m.getLong("size")
        val chunkSize = m.getInt("chunk_size")
        val count = chunkCount(size, chunkSize)
        require(index in 0 until count) { "分块编号越界" }
        val offset = index.toLong() * chunkSize
        val expected = minOf(chunkSize.toLong(), size - offset).toInt()
        require(bytes.size == expected) { "分块长度不正确" }
        val actualChunkHash = sha256(bytes)
        require(actualChunkHash.equals(chunkSha256, true)) { "分块 SHA-256 不匹配" }

        val bits = receivedBits(m, count)
        if (isBitSet(bits, index)) {
            val existing = ByteArray(expected)
            RandomAccessFile(partFile(id), "r").use { file ->
                file.seek(offset)
                file.readFully(existing)
            }
            require(sha256(existing).equals(actualChunkHash, true)) { "重复分块内容不一致" }
            return false
        }
        RandomAccessFile(partFile(id), "rw").use { file ->
            file.seek(offset)
            file.write(bytes)
            file.fd.sync()
        }
        setBit(bits, index)
        m.put("received_bits", Base64.encodeToString(bits, Base64.NO_WRAP))
        saveManifest(id, m)
        return true
    }

    @Synchronized
    fun missingRanges(id: String): List<MissingRange> {
        val m = readManifest(id)
        val count = chunkCount(m.getLong("size"), m.getInt("chunk_size"))
        val received = receivedBits(m, count)
        val result = mutableListOf<MissingRange>()
        var start = -1
        for (i in 0 until count) {
            if (!isBitSet(received, i) && start < 0) start = i
            if (start >= 0 && (i == count - 1 || isBitSet(received, i + 1))) {
                result += MissingRange(start, i)
                start = -1
            }
        }
        return result
    }

    @Synchronized
    fun finalize(id: String, destinationDirectory: File): File {
        val m = readManifest(id)
        require(missingRanges(id).isEmpty()) { "仍有分块缺失" }
        val part = partFile(id)
        require(part.isFile && part.length() == m.getLong("size")) { "临时文件长度不匹配" }
        val expected = m.getString("sha256")
        val actual = sha256(part)
        require(actual.equals(expected, true)) { "完整文件 SHA-256 校验失败" }
        destinationDirectory.mkdirs()
        val output = uniqueTarget(destinationDirectory, safeName(m.getString("name")))
        check(part.renameTo(output)) { "无法完成文件原子移动" }
        manifestFile(id).delete()
        return output
    }

    @Synchronized
    fun discard(id: String) {
        partFile(id).delete()
        manifestFile(id).delete()
    }

    private fun readManifest(id: String): JSONObject {
        require(ID_PATTERN.matches(id))
        val file = manifestFile(id)
        require(file.isFile) { "找不到可恢复的传输" }
        return JSONObject(file.readText()).also { require(it.optInt("schema", 0) == 2) { "断点记录版本无效" } }
    }

    private fun saveManifest(id: String, value: JSONObject) {
        val temp = File(root, "$id.json.tmp")
        temp.writeText(value.toString())
        if (!temp.renameTo(manifestFile(id))) {
            manifestFile(id).delete()
            check(temp.renameTo(manifestFile(id))) { "无法保存分块清单" }
        }
    }

    private fun receivedBits(manifest: JSONObject, count: Int): ByteArray {
        val encoded = manifest.optString("received_bits", "")
        val bytes = if (encoded.isBlank()) ByteArray((count + 7) / 8) else Base64.decode(encoded, Base64.NO_WRAP)
        require(bytes.size == (count + 7) / 8) { "分块位图长度无效" }
        return bytes
    }

    private fun isBitSet(bits: ByteArray, index: Int): Boolean =
        (bits[index / 8].toInt() and (1 shl (index % 8))) != 0

    private fun setBit(bits: ByteArray, index: Int) {
        bits[index / 8] = (bits[index / 8].toInt() or (1 shl (index % 8))).toByte()
    }

    private fun partFile(id: String) = File(root, "$id.part")
    private fun manifestFile(id: String) = File(root, "$id.json")

    companion object {
        private const val MAX_FILE_SIZE = 20L * 1024L * 1024L * 1024L
        private val ID_PATTERN = Regex("[A-Za-z0-9_-]{8,80}")
        private fun chunkCount(size: Long, chunkSize: Int): Int =
            if (size == 0L) 0 else ((size + chunkSize - 1) / chunkSize).toInt()
        private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it) }
        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        private fun safeName(value: String): String = value.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\x00-\\x1f<>:\"/\\\\|?*]"), "_").trim().trim('.').take(180)
            .ifBlank { "received_file" }
        private fun uniqueTarget(directory: File, name: String): File {
            val original = File(directory, name)
            if (!original.exists()) return original
            val base = original.nameWithoutExtension
            val ext = original.extension.takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
            var index = 1
            while (true) {
                val candidate = File(directory, "$base ($index)$ext")
                if (!candidate.exists()) return candidate
                index++
            }
        }
    }
}
