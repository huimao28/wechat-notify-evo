package com.huimao.wechatnotifyevo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.util.Log
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer

/** Small private persistent cache mapping an exact caller name to a safe bitmap avatar. */
internal object CallerAvatarCache {
    private const val TAG = "WNE.AvatarCache"
    private const val MAX_ENTRIES = 200
    private const val MAX_AGE_MS = 90L * 24 * 60 * 60 * 1000

    fun put(context: Context, userId: Int, name: String, source: Icon) {
        val normalized = normalize(name) ?: return
        val bitmap = AvatarIconProcessor.toCircularBitmap(context, source) ?: return
        putBitmap(context, userId, normalized, bitmap)
    }

    fun putBitmap(context: Context, userId: Int, name: String, bitmap: Bitmap) {
        val normalized = normalize(name) ?: return
        runCatching {
            val file = file(context, userId, normalized)
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            file.setLastModified(System.currentTimeMillis())
            trim(context)
            Log.i(TAG, "Stored caller avatar user=$userId name=$normalized")
        }.onFailure { Log.w(TAG, "Avatar store failed", it) }
    }

    fun get(context: Context, userId: Int, name: String): Icon? {
        val normalized = normalize(name) ?: return null
        val file = file(context, userId, normalized)
        if (!file.isFile || System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS) {
            if (file.exists()) file.delete()
            Log.i(TAG, "Cache miss user=$userId name=$normalized")
            return null
        }
        return runCatching {
            BitmapFactory.decodeFile(file.absolutePath)?.also { file.setLastModified(System.currentTimeMillis()) }
                ?.let(Icon::createWithBitmap)
        }.onFailure { Log.w(TAG, "Avatar load failed", it) }.getOrNull()
    }

    private fun normalize(value: String): String? = Normalizer.normalize(value.trim(), Normalizer.Form.NFKC)
        .replace('：', ':').trim().takeIf { it.isNotBlank() }

    private fun file(context: Context, userId: Int, normalized: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, "caller_avatars/$userId"), "$hash.png")
    }

    private fun trim(context: Context) {
        val root = File(context.filesDir, "caller_avatars")
        val now = System.currentTimeMillis()
        val files = root.walkTopDown().filter(File::isFile).filter { !it.name.endsWith(".tmp") }.toList()
        files.filter { now - it.lastModified() > MAX_AGE_MS }.forEach(File::delete)
        root.walkTopDown().filter(File::isFile).filter { !it.name.endsWith(".tmp") }
            .sortedByDescending(File::lastModified).drop(MAX_ENTRIES).forEach(File::delete)
    }
}
