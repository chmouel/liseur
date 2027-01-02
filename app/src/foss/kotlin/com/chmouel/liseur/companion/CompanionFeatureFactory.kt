package com.chmouel.liseur.companion

import android.content.Context
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.ui.settings.AppLocales

/** The F-Droid build's reading companion asks a listed server, such as one the reader hosts. */
internal object CompanionFeatureFactory {
    fun create(context: Context, container: AppContainer): CompanionServer = CompanionServer(
        settings = container.appSettings,
        server = ServerCompanionService(container.serverConnections, container.appSettings),
        appLocale = { AppLocales.locale(context) },
    )
}
