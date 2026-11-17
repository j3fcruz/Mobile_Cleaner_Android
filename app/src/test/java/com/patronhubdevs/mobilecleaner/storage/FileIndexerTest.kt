package com.patronhubdevs.mobilecleaner.storage

import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileEnumerator
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.ScanDiagnostics
import com.patronhubdevs.mobilecleaner.domain.repository.FileSourceProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileIndexerTest {
    private class Source(override val label: String, private val items: List<FileItem>, private val fail: Boolean = false) : FileEnumerator {
        override fun enumerate(diagnostics: ScanDiagnostics): Flow<FileItem> = flow {
            items.forEach { emit(it) }
            if (fail) throw SecurityException("revoked")
        }
    }

    private class Provider(private val sources: List<FileEnumerator>) : FileSourceProvider {
        override suspend fun enumerators() = sources
    }

    @Test fun mergesSourcesDedupesAndReportsFailures() = runBlocking {
        val a = fileItem("DCIM/a.jpg", 10, id = "ms:1")
        val aAgain = fileItem("DCIM/a.jpg", 10, id = "saf:1")
        val b = fileItem("Download/b.pdf", 20)
        val indexer = FileIndexer(Provider(listOf(Source("media", listOf(a)), Source("saf", listOf(aAgain, b), fail = true))), clock = { 5L })
        indexer.refresh()
        val ready = indexer.state.value as IndexState.Ready
        assertEquals(listOf("ms:1", b.id), ready.items.map { it.id })
        assertEquals(listOf("saf"), ready.failedSources)
        assertEquals(5L, ready.finishedAtMillis)
    }

    @Test fun removeDropsItemsFromReadyState() = runBlocking {
        val a = fileItem("a.txt", 1)
        val b = fileItem("b.txt", 2)
        val indexer = FileIndexer(Provider(listOf(Source("m", listOf(a, b)))))
        indexer.refresh()
        indexer.remove(setOf(a.id))
        assertEquals(listOf(b.id), (indexer.state.value as IndexState.Ready).items.map { it.id })
    }

    @Test fun startsIdleAndRemoveIsNoopBeforeRefresh() {
        val indexer = FileIndexer(Provider(emptyList()))
        assertTrue(indexer.state.value is IndexState.Idle)
        indexer.remove(setOf("x"))
        assertTrue(indexer.state.value is IndexState.Idle)
    }
}
