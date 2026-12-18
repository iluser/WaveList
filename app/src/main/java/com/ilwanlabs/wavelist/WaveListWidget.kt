package com.ilwanlabs.wavelist

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Widget layar utama WaveList (Tahap 5): artwork, judul/artis, dan
 * prev/play-pause/next. Keadaan terakhir disimpan di SharedPreferences
 * supaya widget tetap benar walau service sudah mati; PlaybackService
 * memperbaruinya setiap lagu/status berubah.
 */
object WidgetState {
    private const val PREFS = "wavelist_widget"

    fun save(
        context: Context,
        title: String?,
        artist: String?,
        isPlaying: Boolean,
        artworkUrl: String?,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("title", title)
            .putString("artist", artist)
            .putBoolean("playing", isPlaying)
            .putString("artwork", artworkUrl)
            .apply()
    }

    fun load(context: Context): Saved {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Saved(
            title = prefs.getString("title", null),
            artist = prefs.getString("artist", null),
            isPlaying = prefs.getBoolean("playing", false),
            artworkUrl = prefs.getString("artwork", null),
        )
    }

    data class Saved(
        val title: String?,
        val artist: String?,
        val isPlaying: Boolean,
        val artworkUrl: String?,
    )
}

object WaveListWidgetUpdater {
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var cachedArtworkUrl: String? = null
    @Volatile private var cachedArtwork: Bitmap? = null

    /** Gambar ulang semua widget dari keadaan tersimpan. */
    fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, WaveListWidgetProvider::class.java)
        )
        if (ids.isEmpty()) return
        val state = WidgetState.load(context)
        val views = buildViews(context, state, artworkFor(state.artworkUrl))
        ids.forEach { manager.updateAppWidget(it, views) }
        // Artwork belum ter-cache: unduh kecil di latar lalu gambar ulang.
        val url = state.artworkUrl
        if (url != null && url != cachedArtworkUrl) {
            io.execute {
                val bitmap = fetchBitmap(context, url)
                if (bitmap != null) {
                    cachedArtworkUrl = url
                    cachedArtwork = bitmap
                    val fresh = WidgetState.load(context)
                    if (fresh.artworkUrl == url) {
                        val manager2 = AppWidgetManager.getInstance(context)
                        val ids2 = manager2.getAppWidgetIds(
                            ComponentName(context, WaveListWidgetProvider::class.java)
                        )
                        val views2 = buildViews(context, fresh, bitmap)
                        ids2.forEach { manager2.updateAppWidget(it, views2) }
                    }
                }
            }
        }
    }

    private fun artworkFor(url: String?): Bitmap? =
        if (url != null && url == cachedArtworkUrl) cachedArtwork else null

    private fun fetchBitmap(context: Context, url: String): Bitmap? = runCatching {
        // Sampul album lagu lokal adalah URI konten MediaStore.
        if (url.startsWith("content://")) {
            return@runCatching context.contentResolver
                .openInputStream(android.net.Uri.parse(url))
                ?.use { BitmapFactory.decodeStream(it) }
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = true
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.use { BitmapFactory.decodeStream(it) }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun buildViews(
        context: Context,
        state: WidgetState.Saved,
        artwork: Bitmap?,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_wavelist)
        val hasSong = !state.title.isNullOrBlank()
        views.setTextViewText(
            R.id.widget_title,
            if (hasSong) state.title else "WaveList",
        )
        views.setTextViewText(
            R.id.widget_artist,
            if (hasSong) state.artist ?: "" else "Ketuk untuk putar",
        )
        if (artwork != null) {
            views.setImageViewBitmap(R.id.widget_artwork, artwork)
        } else {
            views.setImageViewResource(R.id.widget_artwork, R.drawable.widget_logo)
        }
        views.setImageViewResource(
            R.id.widget_play,
            if (state.isPlaying) R.drawable.ic_widget_pause
            else R.drawable.ic_widget_play,
        )
        // Ketuk badan widget = buka aplikasi; tombol = aksi pemutaran.
        views.setOnClickPendingIntent(
            R.id.widget_root,
            PendingIntent.getActivity(
                context, 10,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        views.setOnClickPendingIntent(
            R.id.widget_prev,
            actionIntent(context, WaveListWidgetProvider.ACTION_PREV, 11),
        )
        views.setOnClickPendingIntent(
            R.id.widget_play,
            actionIntent(context, WaveListWidgetProvider.ACTION_TOGGLE, 12),
        )
        views.setOnClickPendingIntent(
            R.id.widget_next,
            actionIntent(context, WaveListWidgetProvider.ACTION_NEXT, 13),
        )
        return views
    }

    private fun actionIntent(context: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, code,
            Intent(context, WaveListWidgetProvider::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}

class WaveListWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        WaveListWidgetUpdater.updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action !in ACTIONS) return
        // Kendalikan player lewat MediaController ke PlaybackService —
        // jalur yang sama dengan UI/notifikasi. Belum ada lagu: buka app.
        val token = SessionToken(
            context, ComponentName(context, PlaybackService::class.java)
        )
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            runCatching { future.get() }.onSuccess { controller ->
                if (controller.mediaItemCount == 0) {
                    context.startActivity(
                        Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                    )
                } else {
                    when (action) {
                        ACTION_TOGGLE ->
                            if (controller.isPlaying) controller.pause()
                            else controller.play()
                        ACTION_NEXT -> controller.seekToNextMediaItem()
                        ACTION_PREV -> controller.seekToPreviousMediaItem()
                    }
                }
                // Beri service waktu menerima perintah sebelum lepas.
                Handler(Looper.getMainLooper()).postDelayed(
                    { MediaController.releaseFuture(future) }, 600,
                )
            }.onFailure { MediaController.releaseFuture(future) }
        }, MoreExecutors.directExecutor())
    }

    companion object {
        const val ACTION_TOGGLE = "com.ilwanlabs.wavelist.widget.TOGGLE"
        const val ACTION_NEXT = "com.ilwanlabs.wavelist.widget.NEXT"
        const val ACTION_PREV = "com.ilwanlabs.wavelist.widget.PREV"
        private val ACTIONS = setOf(ACTION_TOGGLE, ACTION_NEXT, ACTION_PREV)
    }
}
