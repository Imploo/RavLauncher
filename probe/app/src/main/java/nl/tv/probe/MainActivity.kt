package nl.tv.probe

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Reads the TV provider (channels, preview programs, watch next) with READ_TV_LISTINGS,
 * writes everything to files/probe.json and prints a per-app summary on screen and to logcat.
 * No selection is passed: without ACCESS_ALL_EPG_DATA that throws SecurityException.
 */
class MainActivity : Activity() {

    private val tables = linkedMapOf(
        "channel" to arrayOf(
            "_id", "package_name", "input_id", "type", "display_name", "description",
            "browsable", "searchable", "app_link_intent_uri", "app_link_poster_art_uri", "internal_provider_id"
        ),
        "preview_program" to arrayOf(
            "_id", "package_name", "channel_id", "type", "title", "episode_title", "short_description",
            "poster_art_uri", "thumbnail_uri", "poster_art_aspect_ratio", "intent_uri",
            "browsable", "searchable", "last_playback_position_millis", "duration_millis"
        ),
        "watch_next_program" to arrayOf(
            "_id", "package_name", "type", "watch_next_type", "title", "episode_title",
            "season_display_number", "episode_display_number", "poster_art_uri", "thumbnail_uri",
            "intent_uri", "last_engagement_time_utc_millis", "last_playback_position_millis",
            "duration_millis", "browsable", "searchable"
        ),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val out = JSONObject()
        val summary = StringBuilder()
        summary.append("READ_TV_LISTINGS granted: ")
            .append(checkSelfPermission("android.permission.READ_TV_LISTINGS") == 0).append("\n\n")

        for ((table, cols) in tables) {
            val rows = JSONArray()
            val perPkg = sortedMapOf<String, Int>()
            try {
                contentResolver.query(Uri.parse("content://android.media.tv/$table"), cols, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val row = JSONObject()
                        for (i in cols.indices) {
                            val v: Any? = when (c.getType(i)) {
                                android.database.Cursor.FIELD_TYPE_NULL -> null
                                android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                                android.database.Cursor.FIELD_TYPE_BLOB -> "<blob>"
                                else -> c.getString(i)
                            }
                            row.put(cols[i], v ?: JSONObject.NULL)
                        }
                        rows.put(row)
                        val pkg = row.optString("package_name", "?")
                        perPkg[pkg] = (perPkg[pkg] ?: 0) + 1
                    }
                }
                summary.append("== $table: ${rows.length()} rows\n")
                perPkg.forEach { (p, n) -> summary.append("   $n  $p\n") }
            } catch (e: Exception) {
                summary.append("== $table: ERROR ${e.javaClass.simpleName}: ${e.message}\n")
                out.put("${table}_error", e.toString())
            }
            out.put(table, rows)
            summary.append("\n")
        }

        val file = File(filesDir, "probe.json")
        file.writeText(out.toString(2))
        summary.append("Saved: ${file.absolutePath}\n")
        summary.lines().forEach { Log.i("TVPROBE", it) }

        setContentView(ScrollView(this).apply {
            addView(TextView(this@MainActivity).apply {
                text = summary
                textSize = 18f
                setPadding(64, 48, 64, 48)
            })
        })
    }
}
