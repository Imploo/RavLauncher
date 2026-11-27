package nl.tv.home

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.util.Log

data class Channel(val id: Long, val pkg: String, val name: String, val browsable: Boolean)

data class Program(
    val channelId: Long,
    val pkg: String,
    val title: String,
    val poster: String?,
    val intent: String?,
)

data class WatchNext(
    val pkg: String,
    val title: String,
    val episodeTitle: String?,
    val poster: String?,
    val intent: String?,
    val engagedAt: Long,
    val position: Long,
    val duration: Long,
)

class TvSnapshot(
    val channels: List<Channel>,
    val programs: Map<Long, List<Program>>,
    val watchNext: List<WatchNext>,
) {
    /** Channels of [pkg] that have at least one program. Browsable first: tvlauncher sets that flag, others may not. */
    fun channelsFor(pkg: String): List<Channel> =
        channels.filter { it.pkg == pkg && !programs[it.id].isNullOrEmpty() }
            .sortedWith(compareByDescending<Channel> { it.browsable }.thenBy { it.id })

    /** Fresh Continue-watching rows of [pkg]: engaged in the last 30 days and not (nearly) finished. */
    fun watchNextFor(pkg: String, now: Long = System.currentTimeMillis()): List<WatchNext> =
        watchNext.filter { w ->
            w.pkg == pkg &&
                (w.engagedAt == 0L || now - w.engagedAt < 30L * 24 * 3600 * 1000) &&
                !(w.duration > 0 && w.position > 0 && w.position.toDouble() / w.duration > 0.95)
        }.sortedByDescending { it.engagedAt }

    companion object {
        val EMPTY = TvSnapshot(emptyList(), emptyMap(), emptyList())
    }
}

/**
 * Reads the TV provider with READ_TV_LISTINGS. Without ACCESS_ALL_EPG_DATA a selection throws, so we read
 * whole tables with named projections and filter in code (see cleanyourtv docs/watch-next.md).
 */
object TvData {
    private const val TAG = "TvHome"

    fun load(ctx: Context): TvSnapshot {
        val channels = query(ctx, "channel",
            arrayOf("_id", "package_name", "display_name", "browsable", "type")) { c ->
            if (c.str("type") != "TYPE_PREVIEW") null
            else Channel(c.long("_id"), c.str("package_name") ?: "", c.str("display_name") ?: "", c.long("browsable") == 1L)
        }
        val programs = query(ctx, "preview_program",
            arrayOf("_id", "package_name", "channel_id", "title", "poster_art_uri", "thumbnail_uri", "intent_uri")) { c ->
            Program(
                c.long("channel_id"), c.str("package_name") ?: "", c.str("title") ?: "",
                c.str("poster_art_uri") ?: c.str("thumbnail_uri"), c.str("intent_uri"),
            )
        }.groupBy { it.channelId }
        val watchNext = query(ctx, "watch_next_program",
            arrayOf("_id", "package_name", "title", "episode_title", "poster_art_uri", "thumbnail_uri", "intent_uri",
                "last_engagement_time_utc_millis", "last_playback_position_millis", "duration_millis")) { c ->
            WatchNext(
                c.str("package_name") ?: "", c.str("title") ?: "", c.str("episode_title"),
                c.str("poster_art_uri") ?: c.str("thumbnail_uri"), c.str("intent_uri"),
                c.long("last_engagement_time_utc_millis"), c.long("last_playback_position_millis"), c.long("duration_millis"),
            )
        }
        return TvSnapshot(channels, programs, watchNext)
    }

    private fun <T> query(ctx: Context, table: String, cols: Array<String>, map: (Cursor) -> T?): List<T> {
        val out = ArrayList<T>()
        try {
            ctx.contentResolver.query(Uri.parse("content://android.media.tv/$table"), cols, null, null, null)?.use { c ->
                while (c.moveToNext()) map(c)?.let(out::add)
            }
        } catch (e: Exception) {
            Log.w(TAG, "query $table failed", e)
        }
        return out
    }

    private fun Cursor.str(col: String): String? {
        val i = getColumnIndex(col)
        return if (i < 0 || isNull(i)) null else getString(i)
    }

    private fun Cursor.long(col: String): Long {
        val i = getColumnIndex(col)
        return if (i < 0 || isNull(i)) 0L else getLong(i)
    }
}
