package com.chmouel.liseur.data.calibre

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.library.BookRemoval
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class DeleteLocalBookTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var db: LiseurDatabase
    private lateinit var downloads: BookDownloadRepository

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Robolectric.buildContentProvider(FakeDocProvider::class.java).create(AUTHORITY)
        FakeDocProvider.mode = Mode.MISSING_FILE_NOT_FOUND
        FakeDocProvider.backingFile = null

        db = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val removal = BookRemoval(
            bookDao = db.bookDao(),
            sessionDao = db.readingSessionDao(),
            peerStateDao = db.syncPeerStateDao(),
            identityDao = db.workIdentityDao(),
            progressDao = db.readingProgressDao(),
            annotationDao = db.annotationDao(),
            annotationSyncDao = db.annotationSyncDao(),
            inTransaction = { work -> db.withTransaction { work() } },
        )
        runCatching {
            WorkManager.initialize(context, Configuration.Builder().setExecutor { it.run() }.build())
        }
        downloads = BookDownloadRepository(
            context = context,
            bookDao = db.bookDao(),
            bookRemoval = removal,
            scope = CoroutineScope(Dispatchers.Unconfined),
            inTransaction = { work -> db.withTransaction { work() } },
        )
    }

    @After
    fun close() {
        db.close()
    }

    @Test
    fun `deleting a book whose content document throws FileNotFoundException drops the row`() = runTest {
        FakeDocProvider.mode = Mode.MISSING_FILE_NOT_FOUND
        val uri = DocumentsContract.buildDocumentUri(AUTHORITY, "gone-fnf")
        val book = localBook(uri.toString())
        db.bookDao().upsert(book)

        assertTrue(downloads.deleteLocalBook(book))
        assertNull(db.bookDao().getByUrl(book.url))
    }

    @Test
    fun `deleting a book whose content document is unreadable after delete fails drops the row`() = runTest {
        FakeDocProvider.mode = Mode.MISSING_ILLEGAL_ARG
        val uri = DocumentsContract.buildDocumentUri(AUTHORITY, "gone-arg")
        val book = localBook(uri.toString())
        db.bookDao().upsert(book)

        assertTrue(downloads.deleteLocalBook(book))
        assertNull(db.bookDao().getByUrl(book.url))
    }

    @Test
    fun `deleting a book in a read-only folder keeps the row when the file is still readable`() = runTest {
        val existing = folder.newFile("still-here.epub").apply { writeText("epub") }
        FakeDocProvider.backingFile = existing
        FakeDocProvider.mode = Mode.READ_ONLY
        val uri = DocumentsContract.buildDocumentUri(AUTHORITY, "read-only")
        val book = localBook(uri.toString())
        db.bookDao().upsert(book)

        assertFalse(downloads.deleteLocalBook(book))
        assertNotNull(db.bookDao().getByUrl(book.url))
    }

    private fun localBook(url: String) = Book(
        url = url,
        title = "Vanished",
        author = "Author",
        coverPath = null,
        source = null,
        addedAt = 1L,
        lastOpenedAt = null,
        downloadState = DownloadState.DOWNLOADED,
    )

    internal enum class Mode {
        MISSING_FILE_NOT_FOUND,
        MISSING_ILLEGAL_ARG,
        READ_ONLY,
    }

    class FakeDocProvider : ContentProvider() {
        override fun onCreate() = true
        override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            if (method == "android:deleteDocument") {
                when (mode) {
                    Mode.MISSING_FILE_NOT_FOUND -> throw FileNotFoundException("deleted externally")
                    Mode.MISSING_ILLEGAL_ARG -> throw IllegalArgumentException("unknown document")
                    Mode.READ_ONLY -> throw SecurityException("read-only grant")
                }
            }
            return super.call(method, arg, extras)
        }

        override fun openFile(uri: Uri, modeStr: String): ParcelFileDescriptor {
            if (mode == Mode.READ_ONLY) {
                val file = checkNotNull(backingFile)
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            throw FileNotFoundException("gone")
        }

        companion object {
            internal var mode: Mode = Mode.MISSING_FILE_NOT_FOUND
            internal var backingFile: File? = null
        }
    }

    companion object {
        private const val AUTHORITY = "com.chmouel.liseur.test.deletelocal"
    }
}
