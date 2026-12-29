package com.nexus.music.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.File
import java.io.IOException

/**
 * Small, platform-native PDF rendering adapter for the private reader branch.
 *
 * PdfRenderer is available below Nexus's minSdk (24). Pages are rendered on demand;
 * callers should invoke open/render/close from a worker dispatcher, not the UI thread.
 */
class PdfPageRenderer : Closeable {
    private var renderer: PdfRenderer? = null
    private var cachedSource: File? = null

    @Synchronized
    fun open(context: Context, uri: Uri) {
        close()

        val resolver = context.contentResolver
        val descriptor = resolver.openFileDescriptor(uri, "r")
            ?: throw IOException("Unable to open the selected PDF.")

        try {
            renderer = PdfRenderer(descriptor)
        } catch (error: IllegalArgumentException) {
            // Some cloud document providers expose a non-seekable descriptor.
            // PdfRenderer requires random access, so materialize a private cache copy.
            runCatching { descriptor.close() }
            val localCopy = File.createTempFile("nexus-reader-", ".pdf", context.cacheDir)
            try {
                val input = resolver.openInputStream(uri)
                    ?: throw IOException("Unable to read the selected PDF.")
                input.use { source ->
                    localCopy.outputStream().use { target -> source.copyTo(target) }
                }
                val localDescriptor = ParcelFileDescriptor.open(
                    localCopy,
                    ParcelFileDescriptor.MODE_READ_ONLY
                )
                try {
                    renderer = PdfRenderer(localDescriptor)
                    cachedSource = localCopy
                } catch (openError: Throwable) {
                    runCatching { localDescriptor.close() }
                    throw openError
                }
            } catch (copyError: Throwable) {
                localCopy.delete()
                throw copyError
            }
        } catch (error: Throwable) {
            // PdfRenderer takes ownership of the descriptor only on successful creation.
            runCatching { descriptor.close() }
            throw error
        }
    }

    @get:Synchronized
    val pageCount: Int
        get() = renderer?.pageCount ?: 0

    /**
     * Render one page at the requested width while preserving the PDF page aspect ratio.
     * The returned bitmap is owned by the caller and should be recycled when evicted.
     */
    @Synchronized
    fun renderPage(pageIndex: Int, targetWidth: Int): Bitmap {
        val document = renderer ?: throw IllegalStateException("No PDF is open.")
        require(pageIndex in 0 until document.pageCount) { "Page index is out of range." }
        require(targetWidth > 0) { "Target width must be positive." }

        val page = document.openPage(pageIndex)
        try {
            val outputWidth = targetWidth
            val outputHeight = (targetWidth.toFloat() * page.height / page.width)
                .toInt()
                .coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(
                outputWidth,
                outputHeight,
                Bitmap.Config.ARGB_8888
            )
            page.render(
                bitmap,
                null,
                null,
                PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
            )
            return bitmap
        } finally {
            page.close()
        }
    }

    @Synchronized
    override fun close() {
        renderer?.close()
        renderer = null
        cachedSource?.delete()
        cachedSource = null
    }
}
