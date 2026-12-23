/*
 * This file is part of Mero Feed, a fork of Neo Feed.
 * Copyright (c) 2026   Mero Feed contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.saulhdev.feeder.utils.crash

import android.content.Context
import android.os.Build
import com.saulhdev.feeder.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the last launch died of, written down before the process goes and left where the next
 * launch can find it.
 *
 * The app already keeps crashes for the report list in Settings, but that list is inside the app:
 * when the app cannot open, its own report is unreachable. This writes a second copy that needs
 * nothing to be working, plus a marker file. The next launch sees the marker before it builds any
 * of the app and shows the text on a plain screen instead of walking into the same crash again.
 *
 * The write is synced to disk, so a process killed immediately afterwards still leaves the file.
 */
object DeathReport {

    /** The copy that stays after the marker is cleared. */
    private const val REPORT = "death-report.txt"

    /** Present only while nobody has read the report on screen. */
    private const val UNREAD = "death-unread"

    /** A stack larger than this is cut, so one report cannot fill the phone. */
    private const val MAX_CHARS = 512 * 1024

    /**
     * Takes over from whatever handler is there now and keeps it, so the app still dies the way it
     * did before: the report is written first, then the previous handler runs.
     */
    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { save(context.applicationContext, thread, throwable) }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            }
        }
    }

    private fun save(context: Context, thread: Thread, throwable: Throwable) {
        val stack = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
        val text =
            buildString {
                appendLine("Mero Feed stopped")
                appendLine("When: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
                appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("Build: ${Build.DISPLAY}")
                appendLine("Thread: ${thread.name}")
                appendLine()
                append(stack.take(MAX_CHARS))
            }
        // The marker carries the same text, so the screen reads one file and cannot disagree with
        // the copy that stays behind.
        write(File(context.filesDir, UNREAD), text)
        write(File(context.filesDir, REPORT), text)
    }

    private fun write(file: File, text: String) {
        FileOutputStream(file).use { out ->
            out.write(text.toByteArray())
            out.flush()
            out.fd.sync()
        }
    }

    /** True when the last launch died and nobody has read the report yet. */
    fun hasUnread(context: Context): Boolean = File(context.filesDir, UNREAD).exists()

    /** The text of the unread report, or empty when there is none. */
    fun read(context: Context): String =
        runCatching { File(context.filesDir, UNREAD).readText() }.getOrNull().orEmpty()

    /** Called when he has copied it or closed it. */
    fun clear(context: Context) {
        runCatching { File(context.filesDir, UNREAD).delete() }
    }
}
