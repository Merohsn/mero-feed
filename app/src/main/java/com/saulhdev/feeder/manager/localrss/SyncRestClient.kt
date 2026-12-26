/*
 * This file is part of Neo Feed
 * Copyright (c) 2022   Saul Henriquez <henriquez.saul@gmail.com>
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

package com.saulhdev.feeder.manager.localrss

import android.content.Context
import com.saulhdev.feeder.data.db.ID_ALL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SyncRestClient(private val context: Context) {

    /**
     * A pass over every source, handed to WorkManager.
     *
     * It outlives the page on purpose: he can close the pane while his sources refresh. Nothing
     * on screen waits for it, so it does not hold a spinner.
     */
    suspend fun syncAllFeeds(forceNetwork: Boolean = true) = withContext(Dispatchers.IO) {
        requestFeedSync(feedId = ID_ALL, forceNetwork = forceNetwork)
    }

    /** Refreshes the sources named and returns when they are done, for a pull to wait on. */
    suspend fun syncVisibleFeeds(feedIds: Collection<Long>): Boolean = withContext(Dispatchers.IO) {
        syncFeedsNow(context = context, feedIds = feedIds)
    }
}
