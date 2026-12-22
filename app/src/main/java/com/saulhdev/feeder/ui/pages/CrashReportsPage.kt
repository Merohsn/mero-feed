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

package com.saulhdev.feeder.ui.pages

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saulhdev.feeder.R
import com.saulhdev.feeder.manager.localrss.SourceHealth
import com.saulhdev.feeder.ui.components.ViewWithActionBar
import com.saulhdev.feeder.utils.crash.CrashLog
import com.saulhdev.feeder.utils.crash.CrashLogs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Report a problem: the crashes the app has caught, newest first, each with Copy and Share, and
 * the sources that failed on the last sync. Everything here is read from the app's own files, so
 * it works with no network and nothing leaves the phone unless the user shares it.
 */
@Composable
fun CrashReportsPage(navigateUp: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var logs by remember { mutableStateOf<List<CrashLog>>(emptyList()) }
    var failures by remember { mutableStateOf<List<SourceHealth.Failure>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            val read =
                withContext(Dispatchers.IO) {
                    CrashLogs.list(context) to SourceHealth.failures(context)
                }
            logs = read.first
            failures = read.second
            loaded = true
        }
    }

    LaunchedEffect(Unit) { reload() }

    ViewWithActionBar(
        title = stringResource(id = R.string.crash_reports_title),
        onBackAction = navigateUp,
    ) { paddingValues ->
        LazyColumn(
            modifier =
                Modifier.fillMaxSize()
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = paddingValues.calculateTopPadding(),
                        bottom = paddingValues.calculateBottomPadding(),
                    ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "failing_header") {
                Text(
                    text = stringResource(id = R.string.crash_reports_failing_sources),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            if (failures.isEmpty()) {
                item(key = "failing_none") {
                    Text(
                        text =
                            if (loaded) {
                                stringResource(id = R.string.crash_reports_none_failing)
                            } else {
                                ""
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(failures, key = { it.url }) { failure ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = failure.title,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text =
                                stringResource(
                                    R.string.crash_reports_failing_detail,
                                    failure.reason,
                                    failure.count,
                                ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            item(key = "crashes_header") {
                Column {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text(
                        text = stringResource(id = R.string.crash_reports_crashes),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }

            if (loaded && logs.isEmpty()) {
                item(key = "crashes_empty") {
                    Text(
                        text = stringResource(id = R.string.crash_reports_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            items(logs, key = { it.name }) { log ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = log.headline,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                onClick = {
                                    val clipboard =
                                        context.getSystemService(Context.CLIPBOARD_SERVICE)
                                            as? ClipboardManager
                                    clipboard?.setPrimaryClip(
                                        ClipData.newPlainText(log.name, log.body)
                                    )
                                }
                            ) {
                                Text(text = stringResource(id = R.string.crash_action_copy))
                            }
                            TextButton(
                                onClick = {
                                    val send =
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, log.name)
                                            putExtra(Intent.EXTRA_TEXT, log.body)
                                        }
                                    runCatching {
                                        context.startActivity(
                                            Intent.createChooser(send, log.name)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                }
                            ) {
                                Text(text = stringResource(id = R.string.crash_action_share))
                            }
                        }
                    }
                }
            }

            if (logs.isNotEmpty()) {
                item(key = "crashes_clear") {
                    TextButton(onClick = { confirmClear = true }) {
                        Text(text = stringResource(id = R.string.crash_reports_clear))
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(text = stringResource(id = R.string.crash_reports_clear)) },
            text = { Text(text = stringResource(id = R.string.crash_reports_clear_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { CrashLogs.clear(context) }
                            confirmClear = false
                            reload()
                        }
                    }
                ) {
                    Text(text = stringResource(id = R.string.crash_reports_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(text = stringResource(id = android.R.string.cancel))
                }
            },
        )
    }
}
