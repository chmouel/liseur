package com.chmouel.liseur.providers

import com.chmouel.liseur.R
import com.chmouel.liseur.ui.navigation.Route
import com.chmouel.liseur.ui.settings.search.SettingsEntry

/** The Play build's own rows, for the settings search. */
internal object PlaySettingsEntries {
    val Reporting = SettingsEntry(
        key = "usage_reporting",
        page = Route.Settings,
        title = R.string.reporting_title,
        summary = R.string.reporting_detail,
        section = R.string.settings_advanced,
        advanced = true,
    )
    val GeminiKey = SettingsEntry(
        key = "gemini_key",
        page = Route.Services,
        title = R.string.services_gemini_key,
        section = R.string.read_aloud_provider_gemini,
    )
    val Hardcover = SettingsEntry(
        key = "hardcover",
        page = Route.Hardcover,
        title = R.string.hardcover_title,
        summary = R.string.hardcover_search_summary,
        section = R.string.settings_library,
    )
    val HardcoverAutoSync = SettingsEntry(
        key = "hardcover_auto_sync",
        page = Route.Hardcover,
        title = R.string.hardcover_auto_sync,
        summary = R.string.hardcover_auto_sync_detail,
        section = R.string.hardcover_title,
        shown = { it.hardcoverConnected },
    )
    val GoogleDrive = SettingsEntry(
        key = "google_drive",
        page = Route.GoogleDrive,
        title = R.string.drive_sync_title,
        summary = R.string.drive_sync_search_summary,
        section = R.string.settings_library,
    )
}

internal val flavorSettingsEntries: List<SettingsEntry> = listOf(
    PlaySettingsEntries.GeminiKey,
    PlaySettingsEntries.GoogleDrive,
    PlaySettingsEntries.Hardcover,
    PlaySettingsEntries.HardcoverAutoSync,
    PlaySettingsEntries.Reporting,
)
