package com.chmouel.liseur.ui.library

internal enum class BookAction {
    CancelDownload,
    Download,
    UploadToServer,
    MarkAs,
    ToggleArchive,
    Details,
    EditDetails,
    Stats,
    Series,
    Translate,
    ShareFile,
    SaveCopy,
    ClearCache,
    RemoveCopy,
    RemoveFromLibrary,
    DeleteFile,
    DeleteFromServer,
    ServerDeleteNeedsReconnect,
}

internal enum class BookActionSectionId {
    Reading,
    Book,
}

internal enum class ManageBookSectionId {
    Translation,
    Export,
    Device,
    Server,
}

internal data class BookActionState(
    val downloading: Boolean = false,
    val downloadedCopy: Boolean = false,
    val canRemoveCopy: Boolean = downloadedCopy,
    val onServer: Boolean = false,
    val inLibrary: Boolean = false,
    val canTranslate: Boolean = false,
    val canUpload: Boolean = false,
    val canDeleteFromServer: Boolean = false,
    val serverDeleteNeedsReconnect: Boolean = false,
    val browsingServer: Boolean = false,
    val showSeriesAction: Boolean = false,
)

internal data class BookActionSection(
    val id: BookActionSectionId,
    val actions: List<BookAction>,
)

internal data class ManageBookSection(
    val id: ManageBookSectionId,
    val actions: List<BookAction>,
)

internal data class BookActionLayout(
    val primaryAction: BookAction? = null,
    val sections: List<BookActionSection>,
    val manageSections: List<ManageBookSection>,
) {
    val hasManageBook: Boolean
        get() = manageSections.isNotEmpty()
}

internal fun bookActionLayout(state: BookActionState): BookActionLayout {
    val primaryAction =
        when {
            state.downloading -> BookAction.CancelDownload
            state.onServer && !state.downloadedCopy -> BookAction.Download
            else -> null
        }

    val reading =
        BookActionSection(
            id = BookActionSectionId.Reading,
            actions = listOf(BookAction.MarkAs, BookAction.Stats),
        )

    val bookActions =
        listOfNotNull(
            BookAction.Details,
            BookAction.EditDetails,
            BookAction.Series.takeIf { state.showSeriesAction },
            BookAction.UploadToServer.takeIf { state.canUpload },
        )
    val book = BookActionSection(id = BookActionSectionId.Book, actions = bookActions)

    val exportActions =
        listOfNotNull(
            BookAction.ShareFile.takeIf { state.inLibrary && !state.downloading },
            BookAction.SaveCopy.takeIf { state.inLibrary && !state.downloading },
        )

    val deviceActions =
        listOfNotNull(
            BookAction.ToggleArchive,
            BookAction.ClearCache,
            // BookDownloadWorker marks the book downloaded before indexing finishes, so hide
            // remove-copy while downloading is still active
            BookAction.RemoveCopy.takeIf { state.downloadedCopy && state.canRemoveCopy && !state.downloading },
            BookAction.RemoveFromLibrary.takeIf { state.inLibrary },
            BookAction.DeleteFile.takeIf { !state.onServer },
        )

    val serverRemoval =
        when {
            !state.onServer || state.browsingServer -> emptyList()
            state.canDeleteFromServer -> listOf(BookAction.DeleteFromServer)
            state.serverDeleteNeedsReconnect -> listOf(BookAction.ServerDeleteNeedsReconnect)
            else -> emptyList()
        }

    val manageSections =
        listOf(
            ManageBookSection(ManageBookSectionId.Translation, listOfNotNull(
                BookAction.Translate.takeIf { state.canTranslate && state.inLibrary && !state.downloading },
            )),
            ManageBookSection(ManageBookSectionId.Export, exportActions),
            ManageBookSection(ManageBookSectionId.Device, deviceActions),
            ManageBookSection(ManageBookSectionId.Server, serverRemoval),
        ).filter { it.actions.isNotEmpty() }

    return BookActionLayout(
        primaryAction = primaryAction,
        sections = listOf(book, reading).filter { it.actions.isNotEmpty() },
        manageSections = manageSections,
    )
}

