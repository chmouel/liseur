package com.chmouel.liseur.data.remote

import android.util.Log
import java.io.File

/** Shared by startup and all upload workers in this process. */
internal class UploadSpools(private val cacheDir: File) {
    private var swept = false

    // A worker can beat the startup coroutine. Finish the sweep before
    // creating the first copy, then leave all live workers' files alone.
    @Synchronized
    fun sweepOnce() {
        if (swept) return
        swept = true
        val spoolName = Regex("""upload-?[0-9]+\.epub""")
        cacheDir.listFiles()?.forEach { file ->
            if (spoolName.matches(file.name) && file.isFile) remove(file)
        }
    }

    inline fun <T> withFile(original: File?, use: (File) -> T): T {
        if (original != null) return use(original)
        sweepOnce()
        val copy = File.createTempFile("upload", ".epub", cacheDir)
        try {
            return use(copy)
        } finally {
            remove(copy)
        }
    }

    private fun remove(file: File) {
        if (!file.delete() && file.exists()) Log.w(BookUploadRepository.TAG, "Could not delete ${file.name}")
    }
}
