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

/** One saved crash, ready to show, copy or share. */
data class CrashLog(
    val name: String,
    val headline: String,
    val body: String,
)

/** Reads and clears what [CrashReporter] wrote. Newest first. */
object CrashLogs {

    fun list(context: Context): List<CrashLog> {
        val files =
            CrashReporter.dir(context).listFiles()?.sortedByDescending { it.name } ?: emptyList()
        return files.mapNotNull { file ->
            val body = runCatching { file.readText() }.getOrNull() ?: return@mapNotNull null
            CrashLog(name = file.name, headline = headline(body, file.name), body = body)
        }
    }

    fun clear(context: Context) {
        CrashReporter.dir(context).listFiles()?.forEach { file ->
            runCatching { file.delete() }
        }
    }

    private fun headline(body: String, fallback: String): String {
        val lines = body.lines()
        val whenText =
            lines.firstOrNull { it.startsWith("When: ") }?.removePrefix("When: ") ?: fallback
        val blank = lines.indexOfFirst { it.isBlank() }
        val exception =
            if (blank >= 0) lines.drop(blank + 1).firstOrNull { it.isNotBlank() } else null
        return when {
            exception != null -> "$whenText · $exception"
            else -> whenText
        }
    }
}
