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

package com.saulhdev.feeder.ui.crash

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.saulhdev.feeder.utils.crash.DeathReport

/**
 * What the last launch died of, on a screen that cannot fail for the same reason the app did.
 *
 * Everything here is built in code from framework views only: no layout file to inflate, no
 * Material, no app theme, no view model, no injection. The activity's own theme is the platform's
 * (see the manifest), so nothing of the app's styling is loaded to draw it. The text is literal
 * rather than a string resource for the same reason: this screen must survive a broken app.
 */
class CrashScreenActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = DeathReport.read(this).ifEmpty { "No report was kept." }
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val heading = TextView(this).apply {
            text = "Mero Feed stopped on the last launch"
            textSize = 18f
            setPadding(pad, (24 * density).toInt(), pad, (8 * density).toInt())
        }

        val body = TextView(this).apply {
            text = report
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(pad, 0, pad, pad)
        }

        val scroll = ScrollView(this).apply { addView(body) }

        val copy = Button(this).apply { text = "Copy" }
        val close = Button(this).apply { text = "Close" }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(close, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                heading,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                scroll,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
            )
            addView(
                buttons,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        setContentView(root)

        copy.setOnClickListener {
            runCatching {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Mero Feed crash", report))
            }
            DeathReport.clear(this)
            finish()
        }
        close.setOnClickListener {
            DeathReport.clear(this)
            finish()
        }
    }
}
