package com.patronhubdevs.mobilecleaner.storage

import android.content.Context
import android.os.Build
import com.patronhubdevs.mobilecleaner.domain.model.FileEnumerator
import com.patronhubdevs.mobilecleaner.domain.repository.FileSourceProvider
import com.patronhubdevs.mobilecleaner.domain.repository.FolderRepository
import com.patronhubdevs.mobilecleaner.domain.repository.PermissionStateProvider

class FileSourceProviderImpl(
    context: Context,
    private val folders: FolderRepository,
    private val permissions: PermissionStateProvider,
) : FileSourceProvider {
    private val app = context.applicationContext

    override suspend fun enumerators(): List<FileEnumerator> {
        val list = ArrayList<FileEnumerator>()
        // Permission is checked per collection at scan time; missing ones are reported as not scanned.
        list.add(MediaStoreEnumerator({ MediaCollections.create(app.contentResolver, Build.VERSION.SDK_INT, permissions::granted) }))
        // Folders whose grant was revoked are skipped; Settings shows them as "access lost".
        folders.current().filter { it.accessible }.forEach { list.add(SafEnumerator(app, it)) }
        return list
    }
}
