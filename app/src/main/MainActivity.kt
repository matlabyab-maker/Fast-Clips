package com.fastclips.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import android.graphics.Color
import android.graphics.Typeface
import android.view.ViewGroup
import android.widget.VideoView
import kotlin.math.ceil

data class Clip(val uri: Uri, val name: String, val durationMs: Long)

class MainActivity : Activity() {
    private val clips = mutableListOf<Clip>()
    private val selected = mutableSetOf<Int>()
    private lateinit var clipList: LinearLayout
    private lateinit var storyboard: LinearLayout
    private lateinit var player: VideoView
    private lateinit var status: TextView
    private var audioQuality = false
    private var original = true
    private var keepTags = true
    private var rename = false
    private var split = true

    private val pickVideos = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(22, 29, 42)
        window.navigationBarColor = Color.BLACK
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 8, 8, 8)
            setBackgroundColor(Color.rgb(18, 24, 36))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(button("Import") { importVideos() }, weight())
        top.addView(button("Audio Quality") { showAudioSettings() }, weight())
        top.addView(button("Output") { showOutputSettings() }, weight())
        top.addView(button("Settings") { showSettings() }, weight())
        root.addView(top)

        player = VideoView(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(player, LinearLayout.LayoutParams(-1, 190).apply { topMargin = 6; bottomMargin = 4 })

        val playback = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        playback.addView(button("Previous") { playClip((currentIndex() - 1).coerceAtLeast(0)) }, weight())
        playback.addView(button("Play / Pause") {
            if (player.isPlaying) player.pause() else player.start()
        }, weight())
        playback.addView(button("Next") { playClip((currentIndex() + 1).coerceAtMost(clips.lastIndex)) }, weight())
        root.addView(playback)

        status = TextView(this).apply { setTextColor(Color.WHITE); text = "No videos imported"; setPadding(4, 8, 4, 8) }
        root.addView(status)

        val clipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = true }
        clipList = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        clipScroll.addView(clipList)
        root.addView(clipScroll, LinearLayout.LayoutParams(-1, 72))

        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        tools.addView(button("Select All") { selected.clear(); selected.addAll(clips.indices); refresh() }, weight())
        tools.addView(button("Invert") { clips.indices.forEach { if (!selected.add(it)) selected.remove(it) }; refresh() }, weight())
        tools.addView(button("Delete") { deleteSelected() }, weight())
        tools.addView(button("Show All") { selected.clear(); refresh() }, weight())
        root.addView(tools)

        val scroll = ScrollView(this).apply { isFillViewport = false }
        storyboard = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(storyboard)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = TextView(this).apply {
            text = "Fast Clips  •  Temporary thumbnails every 10 seconds"
            setTextColor(Color.LTGRAY); textSize = 11f; gravity = Gravity.CENTER; setPadding(4, 8, 4, 4)
        }
        root.addView(bottom)
        setContentView(root)
        refresh()
    }

    private fun weight() = LinearLayout.LayoutParams(0, 48, 1f).apply { setMargins(1, 1, 1, 1) }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        textSize = 11f
        isAllCaps = false
        setPadding(2, 2, 2, 2)
        setOnClickListener { action() }
    }

    private fun importVideos() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(intent, pickVideos)
    }

    @Deprecated("Legacy activity result API retained for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pickVideos || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        uris.forEach { uri ->
            if (clips.none { it.uri == uri }) {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this, uri)
                    val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    val name = uri.lastPathSegment?.substringAfterLast('/')?.take(24) ?: "Video ${clips.size + 1}"
                    clips.add(Clip(uri, name, duration))
                } catch (_: Exception) {
                } finally { retriever.release() }
            }
        }
        if (clips.isNotEmpty() && player.tag == null) playClip(0)
        refresh()
    }

    private fun currentIndex(): Int = clips.indexOfFirst { it.uri == player.tag }

    private fun playClip(index: Int) {
        if (index !in clips.indices) return
        player.tag = clips[index].uri
        player.setVideoURI(clips[index].uri)
        player.setOnPreparedListener { it.isLooping = false; player.start() }
        status.text = "${clips[index].name}  •  ${formatTime(clips[index].durationMs)}"
    }

    private fun refresh() {
        clipList.removeAllViews()
        clips.forEachIndexed { i, clip ->
            val b = Button(this).apply {
                text = (if (i in selected) "✓ " else "") + clip.name
                textSize = 10f; isAllCaps = false
                setOnClickListener {
                    if (!selected.add(i)) selected.remove(i)
                    playClip(i); refresh()
                }
            }
            clipList.addView(b, LinearLayout.LayoutParams(150, -1).apply { setMargins(2, 0, 2, 0) })
        }
        storyboard.removeAllViews()
        val count = clips.sumOf { ceil(it.durationMs / 10_000.0).toInt().coerceAtLeast(1) }
        val header = TextView(this).apply {
            text = "STORYBOARD  •  $count thumbnails (10 sec interval)"
            setTextColor(Color.WHITE); textSize = 13f; setTypeface(null, Typeface.BOLD); setPadding(4, 8, 4, 8)
        }
        storyboard.addView(header)
        clips.forEachIndexed { clipIndex, clip ->
            val title = TextView(this).apply {
                text = "${clipIndex + 1}. ${clip.name}  (${formatTime(clip.durationMs)})"
                setTextColor(Color.LTGRAY); setPadding(4, 6, 4, 2)
            }
            storyboard.addView(title)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val frames = ceil(clip.durationMs / 10_000.0).toInt().coerceAtLeast(1)
            for (frame in 0 until frames) {
                val tile = TextView(this).apply {
                    text = "${frame * 10}s\nLoading"
                    gravity = Gravity.CENTER; textSize = 10f; setTextColor(Color.WHITE)
                    setBackgroundColor(Color.rgb(48, 62, 82))
                    setOnClickListener { playClip(clipIndex); player.seekTo((frame * 10_000L).coerceAtMost(clip.durationMs).toInt()) }
                }
                row.addView(tile, LinearLayout.LayoutParams(84, 62).apply { setMargins(1, 1, 1, 1) })
                Thread {
                    val bmp = try {
                        val r = MediaMetadataRetriever()
                        r.setDataSource(this, clip.uri)
                        val b = r.getFrameAtTime(frame * 10_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        r.release()
                        b
                    } catch (_: Exception) { null }
                    runOnUiThread {
                        if (bmp != null) {
                            tile.text = "${frame * 10}s"
                            tile.setCompoundDrawablesWithIntrinsicBounds(null, null, null, null)
                            tile.background = android.graphics.drawable.BitmapDrawable(resources, Bitmap.createScaledBitmap(bmp, 160, 72, true))
                        } else tile.text = "${frame * 10}s\nNo frame"
                    }
                }.start()
            }
            val horizontal = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = true; addView(row) }
            storyboard.addView(horizontal)
        }
        if (clips.isEmpty()) {
            storyboard.addView(TextView(this).apply { text = "Import multiple videos to build the storyboard"; setTextColor(Color.LTGRAY); setPadding(8, 20, 8, 20) })
        }
        status.text = if (clips.isEmpty()) "No videos imported" else "${clips.size} videos • $count temporary frame previews"
    }

    private fun deleteSelected() {
        if (selected.isEmpty()) return
        val indexes = selected.sortedDescending()
        indexes.forEach { if (it in clips.indices) clips.removeAt(it) }
        selected.clear()
        if (clips.isEmpty()) { player.stopPlayback(); player.tag = null } else playClip(0)
        refresh()
    }

    private fun showAudioSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 10, 20, 10) }
        val check = CheckBox(this).apply { text = "Audio Quality (re-encode audio)"; isChecked = audioQuality }
        box.addView(check)
        box.addView(TextView(this).apply { text = "When unchecked, original audio is stream-copied. Video stream remains unchanged." })
        AlertDialogBuilder(this).show("Audio Quality", box) { audioQuality = check.isChecked }
    }

    private fun showOutputSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 10, 20, 10) }
        val originalBox = CheckBox(this).apply { text = "Original (copy original video stream)"; isChecked = original }
        val tagBox = CheckBox(this).apply { text = "Tag (keep metadata)"; isChecked = keepTags }
        val renameBox = CheckBox(this).apply { text = "Rename"; isChecked = rename }
        val splitBox = CheckBox(this).apply { text = "Split selected time ranges"; isChecked = split }
        listOf(originalBox, tagBox, renameBox, splitBox).forEach { box.addView(it) }
        val folder = EditText(this).apply { hint = "Output folder name"; setText("Fast Clips") }
        box.addView(folder)
        AlertDialogBuilder(this).show("Output", box) {
            original = originalBox.isChecked; keepTags = tagBox.isChecked
            rename = renameBox.isChecked; split = splitBox.isChecked
            Toast.makeText(this, "Output options saved. Export engine is the next implementation stage.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showSettings() {
        AlertDialogBuilder(this).show("Settings", TextView(this).apply {
            text = "Temporary thumbnails are generated every 10 seconds. They are kept while this session is open."
            setPadding(20, 20, 20, 20)
        }) {}
    }

    private fun formatTime(ms: Long): String {
        val sec = ms / 1000
        return "%02d:%02d".format(sec / 60, sec % 60)
    }

    private class AlertDialogBuilder(private val activity: Activity) {
        fun show(title: String, view: View, save: () -> Unit) {
            android.app.AlertDialog.Builder(activity).setTitle(title).setView(view)
                .setNegativeButton("Cancel", null).setPositiveButton("OK") { _, _ -> save() }.show()
        }
    }
}
