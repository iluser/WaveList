package com.ilwanlabs.wavelist

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.IOException

/**
 * DataSource HTTP yang mengambil stream dalam potongan Range terbatas
 * (512 KB per request), bukan satu Range terbuka sampai akhir file.
 *
 * Kenapa: googlevideo men-throttle request panjang. Terbukti probe
 * wkmserver 16 Des 2026 (Beautiful As You, itag 251, 3,54 MB):
 * GET penuh satu koneksi 101,9 dtk (35 KB/s, ±separuh durasi lagu —
 * pacing proporsional bitrate), sedangkan chunk Range 512 KB
 * berurutan 3,5 dtk (1,00 MB/s). Di jaringan pengguna yang lambat,
 * throttle ini menumpuk dengan batas jaringan: buffer tidak pernah
 * terisi cukup dan lagu terasa tidak bisa diputar. Dengan chunk,
 * buffer terisi secepat jaringan mengizinkan.
 *
 * Transparan untuk ExoPlayer/extractor: seek dan panjang total
 * berperilaku seperti DataSource biasa; potongan berikutnya dibuka
 * otomatis saat potongan berjalan habis.
 */
class ChunkedHttpDataSource(
    private val upstreamFactory: DataSource.Factory,
    private val chunkBytes: Long = CHUNK_BYTES,
) : BaseDataSource(/* isNetwork = */ true) {

    private var upstream: DataSource? = null
    private var spec: DataSpec? = null
    private var nextPosition: Long = 0
    /** Sisa byte dari posisi awal open; -1 = tidak diketahui. */
    private var remaining: Long = -1
    private var chunkRemaining: Long = 0
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        spec = dataSpec
        nextPosition = dataSpec.position
        remaining = dataSpec.length
        chunkRemaining = 0
        openChunk()
        opened = true
        transferStarted(dataSpec)
        return if (remaining >= 0) remaining else C.LENGTH_UNSET.toLong()
    }

    /** Buka potongan berikutnya; false bila sudah benar-benar EOF. */
    private fun openChunk(): Boolean {
        val base = spec ?: return false
        if (remaining == 0L) return false
        val length = if (remaining > 0) minOf(chunkBytes, remaining) else chunkBytes
        val sub = base.buildUpon()
            .setPosition(nextPosition)
            .setLength(length)
            .build()
        val ds = upstreamFactory.createDataSource()
        val openedLength = try {
            ds.open(sub)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            runCatching { ds.close() }
            // 416 = posisi di luar file: itu EOF, bukan error putar.
            if (e.responseCode == 416) return false
            throw e
        } catch (e: IOException) {
            runCatching { ds.close() }
            throw e
        }
        upstream = ds
        // Server boleh memberi lebih sedikit dari yang diminta (EOF).
        chunkRemaining = when {
            openedLength == C.LENGTH_UNSET.toLong() -> length
            openedLength > 0 -> openedLength
            else -> 0
        }
        if (chunkRemaining == 0L) {
            runCatching { ds.close() }
            upstream = null
            return false
        }
        return true
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            val ds = upstream ?: return C.RESULT_END_OF_INPUT
            if (chunkRemaining <= 0) {
                runCatching { ds.close() }
                upstream = null
                if (!openChunk()) return C.RESULT_END_OF_INPUT
                continue
            }
            val toRead = minOf(length.toLong(), chunkRemaining).toInt()
            val n = ds.read(buffer, offset, toRead)
            if (n == C.RESULT_END_OF_INPUT) {
                // Potongan habis lebih awal dari janji server (EOF asli
                // atau koneksi ditutup): anggap potongan selesai dan
                // coba lanjut dari posisi berikutnya; 416/EOF di sana
                // akan mengakhiri dengan bersih.
                nextPosition += chunkRemaining
                if (remaining > 0) remaining -= chunkRemaining
                chunkRemaining = 0
                continue
            }
            if (n > 0) {
                chunkRemaining -= n
                nextPosition += n
                if (remaining > 0) remaining -= n
                bytesTransferred(n)
            }
            return n
        }
    }

    override fun getUri(): Uri? = upstream?.uri ?: spec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        upstream?.responseHeaders ?: emptyMap()

    override fun close() {
        val ds = upstream
        upstream = null
        spec = null
        if (opened) {
            opened = false
            transferEnded()
        }
        ds?.close()
    }

    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val chunkBytes: Long = CHUNK_BYTES,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ChunkedHttpDataSource(upstreamFactory, chunkBytes)
    }

    companion object {
        /** 512 KB: terbukti 1,00 MB/s berurutan di probe; cukup kecil
         *  untuk lolos pacing, cukup besar agar overhead request kecil
         *  bahkan di jaringan 7 KB/s. */
        const val CHUNK_BYTES: Long = 512L * 1024
    }
}
