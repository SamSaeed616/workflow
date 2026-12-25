package com.samsaeed.catbot.bot.core

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Timestamped log kept in two files of at most [maxBytes] each. */
class RollingLog(private val file: File, private val maxBytes: Long = 256 * 1024) {
    @Volatile var listener: ((String) -> Unit)? = null
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    private val old get() = File(file.path + ".1")

    @Synchronized
    fun add(tag: String, message: String) {
        val line = "${LocalDateTime.now().format(stamp)} [$tag] ${message.replace('\n', ' ')}"
        try {
            file.parentFile?.mkdirs()
            if (file.length() > maxBytes) { old.delete(); file.renameTo(old) }
            file.appendText(line + "\n")
        } catch (e: java.io.IOException) {
            // Logging must never stop the bot.
        }
        listener?.invoke(line)
    }

    @Synchronized
    fun tail(limit: Int = 500): List<String> =
        listOf(old, file).filter { it.exists() }.flatMap { it.readLines() }.takeLast(limit)

    @Synchronized
    fun clear() { old.delete(); file.delete() }
}
