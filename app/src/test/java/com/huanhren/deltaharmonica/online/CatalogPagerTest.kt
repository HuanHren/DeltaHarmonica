package com.huanhren.deltaharmonica.online

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogPagerTest {
    private fun page(range: IntRange, cursor: String? = null): OnlineCatalog {
        val entries = range.map { OnlineEntry("song_$it", "Score $it", "", "", emptyList(), 0, 120.0, 500, 1, 0) }
        return OnlineCatalog(entries, false, OnlineIndex(1, entries.size, 0, emptyMap()), nextCursor = cursor)
    }

    @Test fun reopeningOnlyRetriesFailedPageWithSameQueryAndCursor() = runTest {
        val calls = mutableListOf<CatalogRequest>()
        val pager = CatalogPager(this) { request, _ ->
            calls += request
            when (calls.size) {
                1 -> page(1..50, "next")
                2 -> throw OnlineLibraryException(OnlineLibraryException.Kind.NETWORK, "offline", reconnectHydra = true)
                else -> page(51..100, "last")
            }
        }
        pager.select(HydraFeed.LATEST, "piano")
        advanceUntilIdle()
        pager.more()
        advanceUntilIdle()
        assertEquals(50, pager.state.value.catalog?.entries?.size)
        repeat(2) { pager.retryAfterReopen() }
        advanceUntilIdle()
        pager.retryAfterReopen()
        advanceUntilIdle()
        val first = CatalogRequest(query = "piano")
        assertEquals(listOf(first, first.copy(cursor = "next"), first.copy(cursor = "next")), calls)
        assertEquals(100, pager.state.value.catalog?.entries?.size)
    }

    @Test fun duplicatePullDoesNotCancelARefreshOrAPageInFlight() = runTest {
        val requests = mutableListOf<Pair<String?, Boolean>>()
        val gate = CompletableDeferred<Unit>()
        val pager = CatalogPager(this) { request, force ->
            requests += request.cursor to force
            if (request.cursor != null || force) gate.await()
            page(1..5, "next")
        }
        pager.select(HydraFeed.LATEST, "piano")
        advanceUntilIdle()
        pager.more()
        runCurrent()
        pager.select(HydraFeed.LATEST, "piano", force = true)
        runCurrent()
        assertTrue(pager.state.value.appending)
        pager.clear()
        pager.select(HydraFeed.LATEST, "piano", force = true)
        runCurrent()
        pager.select(HydraFeed.LATEST, "piano", force = true)
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(null to false, "next" to false, null to true), requests)
        assertEquals("piano", pager.state.value.request.query)
    }

    @Test fun oneGestureOnePageWithOverlapAndNoUnsolicitedFetch() = runTest {
        val calls = mutableListOf<CatalogRequest>()
        val blocked = CompletableDeferred<Unit>()
        val pager = CatalogPager(this) { request, _ ->
            calls += request
            when (request.cursor) {
                null -> page(1..50, "b")
                "b" -> { blocked.await(); page(50..99, "c") }
                else -> page(100..103)
            }
        }
        pager.select(HydraFeed.LATEST, "")
        advanceUntilIdle()
        assertEquals(1, calls.size)
        assertEquals(50, pager.state.value.catalog?.entries?.size)
        repeat(5) { pager.more() }
        runCurrent()
        assertEquals(2, calls.size)
        assertTrue(pager.state.value.appending)
        assertEquals(50, pager.state.value.catalog?.entries?.size)
        blocked.complete(Unit)
        advanceUntilIdle()
        assertEquals(99, pager.state.value.catalog?.entries?.size)
        assertEquals(2, calls.size)
        pager.more()
        advanceUntilIdle()
        pager.more()
        advanceUntilIdle()
        assertEquals(listOf(null, "b", "c"), calls.map { it.cursor })
        assertEquals(103, pager.state.value.catalog?.index?.count)
    }

    @Test fun failedPageRequiresRetryAndRepeatedCursorStops() = runTest {
        var count = 0
        val pager = CatalogPager(this) { _, _ ->
            when (++count) {
                1 -> page(1..50, "a")
                2 -> error("offline")
                3 -> page(51..100, "b")
                else -> page(101..150, "a")
            }
        }
        pager.select(HydraFeed.LATEST, "")
        advanceUntilIdle()
        repeat(2) { pager.more(); advanceUntilIdle() }
        assertEquals(2, count)
        assertEquals(50, pager.state.value.catalog?.entries?.size)
        pager.more(retry = true)
        advanceUntilIdle()
        pager.more()
        advanceUntilIdle()
        assertEquals(100, pager.state.value.catalog?.entries?.size)
        assertTrue(pager.state.value.error is OnlineLibraryException)
    }

    @Test fun newQueryAndChartCancelOlderRequestsWithoutSharingCursors() = runTest {
        val calls = mutableListOf<CatalogRequest>()
        val pending = CompletableDeferred<Unit>()
        val pager = CatalogPager(this) { req, _ ->
            calls += req
            if (req.cursor != null) pending.await()
            if (req.feed == HydraFeed.DAY) page(200..201) else page(1..50, "next")
        }
        pager.select(HydraFeed.LATEST, "a", debounce = true)
        pager.select(HydraFeed.LATEST, "moon", debounce = true)
        advanceUntilIdle()
        pager.more()
        runCurrent()
        pager.select(HydraFeed.DAY, "moon")
        pending.complete(Unit)
        advanceUntilIdle()
        pager.select(HydraFeed.DAY, "song")
        pager.more()
        advanceUntilIdle()
        assertEquals(listOf(CatalogRequest(query = "moon"), CatalogRequest(query = "moon", cursor = "next"),
            CatalogRequest(HydraFeed.DAY)), calls)
        assertEquals("song_200", pager.state.value.catalog?.entries?.first()?.id)
    }
}
