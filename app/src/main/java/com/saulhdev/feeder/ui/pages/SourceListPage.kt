/*
 * This file is part of Neo Feed
 * Copyright (c) 2022   Neo Feed Team <saulhdev@hotmail.com>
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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FabPosition
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import android.widget.Toast
import com.saulhdev.feeder.R
import com.saulhdev.feeder.ui.components.SourceItem
import com.saulhdev.feeder.ui.components.preferences.PreferenceGroupHeading
import com.saulhdev.feeder.ui.icons.Phosphor
import com.saulhdev.feeder.ui.icons.phosphor.Plus
import com.saulhdev.feeder.ui.navigation.NavRoute
import com.saulhdev.feeder.utils.extensions.koinNeoViewModel
import com.saulhdev.feeder.viewmodels.SourceListViewModel
import kotlinx.coroutines.launch
import okhttp3.internal.toLongOrDefault

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun SourceListPage(
    viewModel: SourceListViewModel = koinNeoViewModel(),
    onNavigate: (NavKey) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    val paneNavigator = rememberListDetailPaneScaffoldNavigator<Any>()
    val sourceId = remember { mutableLongStateOf(-1L) }

    // Selection mode, so 176 sources can go in one go instead of one edit page at a time.
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingDelete by remember { mutableStateOf<List<Long>>(emptyList()) }

    NavigableListDetailPaneScaffold(
        navigator = paneNavigator,
        listPane = {
            AnimatedPane {
                Scaffold(
                    floatingActionButtonPosition = FabPosition.Center,
                    floatingActionButton = {
                        ExtendedFloatingActionButton(
                            onClick = {
                                onNavigate(NavRoute.SourceAdd)
                            },
                            modifier = Modifier.padding(16.dp),
                            shape = MaterialTheme.shapes.extraLarge,
                            expanded = true,
                            icon = {
                                Icon(
                                    imageVector = Phosphor.Plus,
                                    contentDescription = stringResource(id = R.string.add_source),
                                )
                            },
                            text = {
                                Text(text = stringResource(id = R.string.add_source))
                            },
                        )
                    },
                ) { _ ->
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(all = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        item(key = "sources_select_bar") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(
                                    onClick = {
                                        if (selecting) {
                                            selecting = false
                                            selectedIds = emptySet()
                                        } else {
                                            selecting = true
                                        }
                                    }
                                ) {
                                    Text(
                                        text =
                                            stringResource(
                                                if (selecting) {
                                                    R.string.sources_selection_done
                                                } else {
                                                    R.string.sources_select
                                                }
                                            )
                                    )
                                }
                                if (selecting) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(
                                            onClick = {
                                                selectedIds =
                                                    state.allSources.map { it.id }.toSet()
                                            }
                                        ) {
                                            Text(text = stringResource(R.string.sources_select_all))
                                        }
                                        TextButton(
                                            enabled = selectedIds.isNotEmpty(),
                                            onClick = { pendingDelete = selectedIds.toList() },
                                        ) {
                                            Text(
                                                text =
                                                    stringResource(
                                                        R.string.sources_delete_selected,
                                                        selectedIds.size,
                                                    )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            PreferenceGroupHeading(heading = stringResource(id = R.string.enabled))
                        }
                        items(state.enabledSources, key = { it.id }) { item ->
                            SourceItem(
                                modifier = Modifier.animateItem(),
                                source = item,
                                selected = if (selecting) selectedIds.contains(item.id) else null,
                                onDelete = { feed -> pendingDelete = listOf(feed.id) },
                                onClick = {
                                    if (selecting) {
                                        selectedIds =
                                            if (selectedIds.contains(item.id)) {
                                                selectedIds - item.id
                                            } else {
                                                selectedIds + item.id
                                            }
                                    } else {
                                        scope.launch {
                                            paneNavigator.navigateTo(
                                                ListDetailPaneScaffoldRole.Detail,
                                                item.id,
                                            )
                                        }
                                    }
                                },
                                onSwitch = {
                                    viewModel.updateFeed(
                                        it.copy(isEnabled = false),
                                        false,
                                    )
                                },
                            )
                        }
                        item {
                            PreferenceGroupHeading(heading = stringResource(id = R.string.disabled))
                        }
                        items(state.disabledSources, key = { it.id }) { item ->
                            SourceItem(
                                modifier = Modifier.animateItem(),
                                source = item,
                                selected = if (selecting) selectedIds.contains(item.id) else null,
                                onDelete = { feed -> pendingDelete = listOf(feed.id) },
                                onClick = {
                                    if (selecting) {
                                        selectedIds =
                                            if (selectedIds.contains(item.id)) {
                                                selectedIds - item.id
                                            } else {
                                                selectedIds + item.id
                                            }
                                    } else {
                                        scope.launch {
                                            paneNavigator.navigateTo(
                                                ListDetailPaneScaffoldRole.Detail,
                                                item.id,
                                            )
                                        }
                                    }
                                },
                                onSwitch = {
                                    viewModel.updateFeed(
                                        it.copy(isEnabled = true),
                                        true,
                                    )
                                },
                            )
                        }
                        item {
                            Spacer(modifier = Modifier.height(64.dp))
                        }
                    }
                }
            }
        },
        detailPane = {
            sourceId.longValue =
                paneNavigator.currentDestination
                    ?.takeIf { it.pane == this.paneRole }
                    ?.contentKey
                    .toString()
                    .toLongOrDefault(-1L)

            sourceId.longValue
                .takeIf { it != -1L }
                ?.let { id ->
                    AnimatedPane {
                        SourceEditPage(id) {
                            scope.launch {
                                paneNavigator.navigateBack()
                            }
                        }
                    }
                }
        },
    )

    if (pendingDelete.isNotEmpty()) {
        val count = pendingDelete.size
        AlertDialog(
            onDismissRequest = { pendingDelete = emptyList() },
            title = {
                Text(
                    text =
                        if (count == 1) {
                            stringResource(R.string.delete_source_title)
                        } else {
                            stringResource(R.string.delete_sources_title, count)
                        }
                )
            },
            // The same sentence every time, so what happens to the articles is never a surprise.
            text = { Text(text = stringResource(R.string.delete_sources_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val ids = pendingDelete
                        pendingDelete = emptyList()
                        selecting = false
                        selectedIds = emptySet()
                        viewModel.deleteFeeds(ids, context.filesDir)
                        Toast.makeText(
                                context,
                                context.getString(R.string.sources_deleted, ids.size),
                                Toast.LENGTH_SHORT,
                            )
                            .show()
                    }
                ) {
                    Text(text = stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = emptyList() }) {
                    Text(text = stringResource(id = android.R.string.cancel))
                }
            },
        )
    }
}
