package com.chmouel.liseur.data.library

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns

// CREATE_DOCUMENT can return an existing file when the reader confirms replacement.
internal fun ContentResolver.isEmptyDocument(uri: Uri): Boolean =
    uri.scheme == ContentResolver.SCHEME_CONTENT && runCatching {
        query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            cursor.moveToFirst() && !cursor.isNull(0) && cursor.getLong(0) == 0L
        } == true
    }.getOrDefault(false)
