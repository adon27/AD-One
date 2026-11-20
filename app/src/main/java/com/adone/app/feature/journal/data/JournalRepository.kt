package com.adone.app.feature.journal.data

import com.adone.app.core.database.dao.JournalEntryDao
import com.adone.app.core.database.entity.JournalEntry
import com.adone.app.core.datastore.SettingsStore
import com.adone.app.core.di.AppContainer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class JournalRepository(
    private val entries: JournalEntryDao,
    private val settings: SettingsStore,
) {
    constructor(c: AppContainer) : this(c.db.journalEntryDao(), c.settings)

    fun observeEntries(): Flow<List<JournalEntry>> = entries.observeAll()
    fun observeLockEnabled(): Flow<Boolean> = settings.settings.map { it.journalLockEnabled }.distinctUntilChanged()

    suspend fun save(entry: JournalEntry) = entries.save(entry)
    suspend fun delete(id: String) = entries.softDelete(id)
    suspend fun setLock(enabled: Boolean) { settings.setJournalLock(enabled) }
}
