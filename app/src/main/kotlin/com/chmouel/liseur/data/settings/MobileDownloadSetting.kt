package com.chmouel.liseur.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.mobileDownloadStore: DataStore<Preferences> by preferencesDataStore(name = "mobile_downloads")

/**
 * Whether downloads may use mobile data.
 *
 * Kept in its own store, and excluded from backup, so the answer never
 * travels to a new device: agreeing to spend this device's data says
 * nothing about the next phone.
 *
 * Null until the reader answers on cellular or sets the switch.
 */
class MobileDownloadSetting(private val store: DataStore<Preferences>) {

    constructor(context: Context) : this(context.mobileDownloadStore)

    val enabled: Flow<Boolean?> = store.data.map { it[KEY] }

    suspend fun current(): Boolean? = enabled.first()

    suspend fun set(enabled: Boolean) {
        store.edit { it[KEY] = enabled }
    }

    private companion object {
        val KEY = booleanPreferencesKey("allowed")
    }
}
