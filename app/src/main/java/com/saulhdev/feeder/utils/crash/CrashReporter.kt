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
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the crash the app would otherwise lose.
 *
 * Android prints an uncaught exception to logcat and closes the app, which is why a crash on the
 * phone leaves nothing to read afterwards. This writes the same thing to a file the app owns
 * before the process goes: version, build, device, the thread, what the app was doing at the
 * time, and the whole stack trace. It then hands the throwable to the handler that was there
 * before, so the system still shows its own "Mero Feed has stopped" dialog. Nothing is swallowed.
 */
object CrashReporter {

    /** How many reports are kept; older ones are deleted as new ones land. */
    private const val MAX_KEPT = 20

    /** A stack trace larger than this is cut, so one report cannot fill the phone. */
    private const val MAX_CHARS = 256 * 1024

    @Volatile private var appContext: Context? = null

    /** What the app is doing on the crashing thread, named in the report. */
    @Volatile private var doing: String? = null

    fun install(context: Context) {
        appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { write(thread, throwable) }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    /** Names the work in flight, so a crash inside a sync says which feed it was on. */
    fun note(step: String) {
        doing = step
    }

    /**
     * Writes a throwable the app caught and carried on from.
     *
     * A failure the app survives still has to be readable afterwards, so it lands in the same
     * folder as a crash and appears in the same list in Settings, where it can be copied. Nothing
     * is rethrown: the caller has already decided to keep going.
     */
    fun record(where: String, throwable: Throwable) {
        if (appContext == null) return
        runCatching { write(Thread.currentThread(), throwable, where) }
    }

    fun dir(context: Context): File = File(context.filesDir, "crash-logs")

    private fun write(thread: Thread, throwable: Throwable, caught: String? = null) {
        val context = appContext ?: return
        val now = Date()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        val whenText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(now)
        val stack = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()

        val report =
            buildString {
                appendLine("Mero Feed crash report")
                appendLine("When: $whenText")
                appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("Build: ${Build.DISPLAY}")
                appendLine("Locale: ${Locale.getDefault()}")
                appendLine("Thread: ${thread.name}")
                if (caught != null) {
                    appendLine("Caught: $caught")
                } else {
                    doing?.let { appendLine("Doing: $it") }
                }
                appendLine()
                append(stack.take(MAX_CHARS))
            }

        val directory = dir(context)
        directory.mkdirs()
        File(directory, "crash-$stamp.txt").writeText(report)
        prune(directory)
    }

    private fun prune(directory: File) {
        val files = directory.listFiles()?.sortedByDescending { it.name } ?: return
        files.drop(MAX_KEPT).forEach { old -> runCatching { old.delete() } }
    }
}
