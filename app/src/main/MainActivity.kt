package com.fastclips.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.math.ceil

data class Clip(val uri: Uri, val name: String, val durationMs: Long)
data class FrameItem(val clipIndex: Int, val timeMs: Long, val label: String)

class MainActivity : Activity() {
    private val clips = mutableListOf<Clip>()
    private val frames = mutableListOf<FrameItem>()
    private val selectedClips = mutableSetOf<Int>()
    private val selectedFrames = mutableSetOf<Int>()
    private lateinit var player: VideoView
    private lateinit var status: TextView
    private lateinit var clipGrid: GridLayout
    private lateinit var storyboardGrid: GridLayout
    private lateinit var storyboardScroll: ScrollView
    private lateinit var timeSpinner: Spinner
    private lateinit var columnSpinner: Spinner
    private var columns = 3
    private var intervalSeconds = 3
    private var rangeMode = 0 // 0 off, 1 select, -1 deselect
    private var rangeAnchor = -1
    private var outputTree: Uri? = null
    private var outputFolderName = "Fast Clips Folder"

    private val pickVideos = 1001
    private val pickOutputTree = 1002

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(15, 24, 48)
        window.navigationBarColor = Color.BLACK
        buildUi()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 8, 8, 10)
            setBackgroundColor(Color.rgb(18, 24, 39))
        }
        val pageScroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            isHorizontalScrollBarEnabled = false
            addView(page)
        }

        val top = GridLayout(this).apply { columnCount = 4; rowCount = 1 }
        listOf(
            "Import" to { importVideos() },
            "Output" to { showOutputSettings() },
            "Audio" to { showAudioInfo() },
            "Settings" to { showSettings() }
        ).forEach { (label, action) -> top.addView(button(label, action), gridCell(1f, 46)) }
        page.addView(top)

        player = VideoView(this).apply {
            setBackgroundColor(Color.BLACK)
            keepScreenOn = true
        }
        page.addView(player, LinearLayout.LayoutParams(-1, 190).apply { topMargin = 6; bottomMargin = 4 })

        val playback = GridLayout(this).apply { columnCount = 3 }
        playback.addView(button("Previous") { playClip((currentIndex() - 1).coerceAtLeast(0)) }, gridCell(1f, 42))
        playback.addView(button("Play / Pause") { if (player.isPlaying) player.pause() else player.start() }, gridCell(1f, 42))
        playback.addView(button("Next") { playClip((currentIndex() + 1).coerceAtMost(clips.lastIndex)) }, gridCell(1f, 42))
        page.addView(playback)

        status = TextView(this).apply {
            text = "No videos imported"
            setTextColor(Color.WHITE); textSize = 13f
            setPadding(4, 8, 4, 8)
        }
        page.addView(status)

        val clipTitle = sectionTitle("VIDEOS")
        page.addView(clipTitle)
        clipGrid = GridLayout(this).apply { columnCount = 2; alignmentMode = GridLayout.ALIGN_BOUNDS }
        page.addView(clipGrid, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))

        page.addView(sectionTitle("STORYBOARD"))
        val actions1 = GridLayout(this).apply { columnCount = 6 }
        actions1.addView(button("Select All") { selectedFrames.clear(); selectedFrames.addAll(frames.indices); refreshStoryboardSelection() }, gridCell(1f, 44))
        actions1.addView(button("Invert") { frames.indices.forEach { if (!selectedFrames.add(it)) selectedFrames.remove(it) }; refreshStoryboardSelection() }, gridCell(1f, 44))
        actions1.addView(button("Delete") { deleteSelectedClips() }, gridCell(1f, 44))
        actions1.addView(button("Range +") { rangeMode = 1; rangeAnchor = -1; status.text = "Range selection: tap start, then end" }, gridCell(1f, 44))
        actions1.addView(button("Range −") { rangeMode = -1; rangeAnchor = -1; status.text = "Range deselection: tap start, then end" }, gridCell(1f, 44))
        actions1.addView(button("Show All") { selectedFrames.clear(); rangeMode = 0; refreshStoryboardSelection() }, gridCell(1f, 44))
        page.addView(actions1)

        val actions2 = GridLayout(this).apply { columnCount = 5 }
        timeSpinner = spinner(listOf("3 sec", "5 sec", "10 sec", "15 sec", "30 sec", "60 sec"), 0) {
            intervalSeconds = listOf(3, 5, 10, 15, 30, 60)[it]
            rebuildStoryboard()
        }
        columnSpinner = spinner(listOf("2 Col", "3 Col", "4 Col", "5 Col"), 1) {
            columns = it + 2
            rebuildStoryboard()
        }
        actions2.addView(timeSpinner, gridCell(1.2f, 44))
        actions2.addView(columnSpinner, gridCell(1.2f, 44))
        actions2.addView(button("Top") { storyboardScroll.post { storyboardScroll.smoothScrollTo(0, 0) } }, gridCell(0.9f, 44))
        actions2.addView(button("Middle") { storyboardScroll.post { storyboardScroll.smoothScrollTo(0, storyboardGrid.height / 2) } }, gridCell(0.9f, 44))
        actions2.addView(button("Bottom") { storyboardScroll.post { storyboardScroll.fullScroll(View.FOCUS_DOWN) } }, gridCell(0.9f, 44))
        page.addView(actions2)

        storyboardScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            isHorizontalScrollBarEnabled = false
        }
        storyboardGrid = GridLayout(this).apply { columnCount = columns; useDefaultMargins = false }
        storyboardScroll.addView(storyboardGrid)
        page.addView(storyboardScroll, LinearLayout.LayoutParams(-1, 520))

        val foot = TextView(this).apply {
            text = "Fast Clips • Temporary frame previews"
            setTextColor(Color.LTGRAY); textSize = 11f; gravity = Gravity.CENTER; setPadding(4, 8, 4, 4)
        }
        page.addView(foot)
        setContentView(pageScroll)
        rebuildStoryboard()
    }

    private fun gridCell(weight: Float, height: Int): GridLayout.LayoutParams =
        GridLayout.LayoutParams().apply {
            width = 0; this.height = height
            columnSpec = GridLayout.spec(GridLayout.UNDEFINED, weight)
            setMargins(1, 1, 1, 1)
        }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 10.5f; isAllCaps = false
        setPadding(1, 1, 1, 1); minWidth = 0; minimumWidth = 0
        setOnClickListener { action() }
    }

    private fun sectionTitle(text: String) = TextView(this).apply {
        this.text = text; setTextColor(Color.rgb(255, 190, 55))
        textSize = 13f; setTypeface(null, Typeface.BOLD)
        setPadding(4, 10, 4, 5)
    }

    private fun spinner(items: List<String>, selected: Int, onChange: (Int) -> Unit) =
        Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(selected)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) {}
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = onChange(position)
            }
        }

    private fun importVideos() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "video/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, pickVideos)
    }

    @Deprecated("Legacy result API retained for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == pickVideos) {
            val uris = mutableListOf<Uri>()
            data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
            if (uris.isEmpty()) data.data?.let { uris.add(it) }
            uris.forEach { uri ->
                if (clips.none { it.uri == uri }) {
                    try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(this, uri)
                        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        val name = "Video ${clips.size + 1}"
                        clips.add(Clip(uri, name, duration))
                    } catch (_: Exception) {
                    } finally { retriever.release() }
                }
            }
            if (clips.isNotEmpty() && player.tag == null) playClip(0)
            rebuildAll()
        } else if (requestCode == pickOutputTree) {
            val tree = data.data ?: return
            outputTree = tree
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            try { contentResolver.takePersistableUriPermission(tree, flags) } catch (_: Exception) {}
            exportVideos()
        }
    }

    private fun currentIndex() = clips.indexOfFirst { it.uri == player.tag }

    private fun playClip(index: Int) {
        if (index !in clips.indices) return
        player.tag = clips[index].uri
        player.setVideoURI(clips[index].uri)
        player.setOnPreparedListener { mp -> mp.isLooping = false; player.start() }
        status.text = "${clips[index].name} • ${formatTime(clips[index].durationMs)}"
    }

    private fun rebuildAll() {
        clipGrid.removeAllViews()
        clips.forEachIndexed { index, clip ->
            val b = button((if (index in selectedClips) "✓ " else "") + clip.name + "\n" + formatTime(clip.durationMs)) {
                if (!selectedClips.add(index)) selectedClips.remove(index)
                playClip(index); rebuildAll()
            }
            clipGrid.addView(b, gridCell(1f, 58))
        }
        rebuildStoryboard()
    }

    private fun rebuildStoryboard() {
        frames.clear()
        clips.forEachIndexed { ci, clip ->
            val count = ceil(clip.durationMs / (intervalSeconds * 1000.0)).toInt().coerceAtLeast(1)
            for (n in 0 until count) frames.add(FrameItem(ci, n * intervalSeconds * 1000L, "${n * intervalSeconds}s"))
        }
        selectedFrames.retainAll(frames.indices.toSet())
        storyboardGrid.removeAllViews()
        storyboardGrid.columnCount = columns
        storyboardGrid.rowCount = maxOf(1, ceil(frames.size.toDouble() / columns).toInt())
        frames.forEachIndexed { index, frame ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(2, 2, 2, 2)
                setBackgroundColor(if (index in selectedFrames) Color.rgb(112, 83, 23) else Color.rgb(43, 57, 78))
            }
            val image = ImageView(this).apply {
                setBackgroundColor(Color.BLACK)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            val label = TextView(this).apply {
                text = "${frame.label}  ${if (index in selectedFrames) "✓" else ""}"
                setTextColor(Color.WHITE); textSize = 10f; gravity = Gravity.CENTER
            }
            tile.addView(image, LinearLayout.LayoutParams(-1, 66))
            tile.addView(label, LinearLayout.LayoutParams(-1, 24))
            tile.setOnClickListener { onFrameTap(index); label.text = "${frame.label}  ${if (index in selectedFrames) "✓" else ""}"; tile.setBackgroundColor(if (index in selectedFrames) Color.rgb(112,83,23) else Color.rgb(43,57,78)) }
            val tileWidth = ((storyboardGrid.width.takeIf { it > 0 }
                ?: (resources.displayMetrics.widthPixels - dp(16))) - dp(columns * 2)) / columns
            val rowIndex = index / columns
            val columnIndex = index % columns
            storyboardGrid.addView(tile, GridLayout.LayoutParams().apply {
                width = tileWidth.coerceAtLeast(dp(48))
                height = dp(96)
                rowSpec = GridLayout.spec(rowIndex)
                columnSpec = GridLayout.spec(columnIndex)
                setMargins(dp(1), dp(1), dp(1), dp(1))
            })
            Thread {
                val bmp = try {
                    val r = MediaMetadataRetriever()
                    r.setDataSource(this, clips[frame.clipIndex].uri)
                    val result = r.getFrameAtTime(frame.timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    r.release(); result
                } catch (_: Exception) { null }
                runOnUiThread {
                    if (bmp != null) image.setImageBitmap(Bitmap.createScaledBitmap(bmp, 240, 135, true))
                }
            }.start()
        }
        if (frames.isEmpty()) {
            storyboardGrid.addView(TextView(this).apply {
                text = "Import videos to create storyboard frames"
                setTextColor(Color.LTGRAY); setPadding(10, 18, 10, 18)
            })
        }
        status.text = if (clips.isEmpty()) "No videos imported" else "${clips.size} videos • ${frames.size} previews • interval ${intervalSeconds}s"
    }

    private fun onFrameTap(index: Int) {
        if (rangeMode != 0) {
            if (rangeAnchor < 0) {
                rangeAnchor = index
                status.text = "Range start selected • now tap the end"
            } else {
                val start = minOf(rangeAnchor, index)
                val end = maxOf(rangeAnchor, index)
                for (i in start..end) {
                    if (rangeMode > 0) selectedFrames.add(i) else selectedFrames.remove(i)
                }
                rangeAnchor = -1; rangeMode = 0
                refreshStoryboardSelection()
                return
            }
        } else {
            if (!selectedFrames.add(index)) selectedFrames.remove(index)
        }
        val frame = frames[index]
        playClip(frame.clipIndex)
        player.seekTo(frame.timeMs.coerceAtMost(clips[frame.clipIndex].durationMs).toInt())
    }

    private fun refreshStoryboardSelection() {
        rebuildStoryboard()
    }

    private fun deleteSelectedClips() {
        if (selectedClips.isEmpty()) {
            Toast.makeText(this, "Select video cards first", Toast.LENGTH_SHORT).show()
            return
        }
        selectedClips.sortedDescending().forEach { if (it in clips.indices) clips.removeAt(it) }
        selectedClips.clear(); selectedFrames.clear()
        if (clips.isEmpty()) { player.stopPlayback(); player.tag = null } else playClip(0)
        rebuildAll()
    }

    private fun showAudioInfo() {
        AlertDialog.Builder(this).setTitle("Audio")
            .setMessage("The current lightweight export copies the original audio and video streams without re-encoding. Audio quality conversion is not implemented in this build.")
            .setPositiveButton("OK", null).show()
    }

    private fun showOutputSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(18, 8, 18, 8) }
        val folder = EditText(this).apply { hint = "Output folder name"; setText(outputFolderName) }
        box.addView(TextView(this).apply { text = "Destination folder will be created inside the storage location you choose." })
        box.addView(folder)
        AlertDialog.Builder(this).setTitle("Output")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Choose folder & Export") { _, _ ->
                outputFolderName = folder.text.toString().trim().ifBlank { "Fast Clips Folder" }
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                startActivityForResult(intent, pickOutputTree)
            }.show()
    }

    private fun exportVideos() {
        val tree = outputTree ?: return
        val indices = if (selectedClips.isEmpty()) clips.indices.toList() else selectedClips.sorted()
        if (indices.isEmpty()) {
            Toast.makeText(this, "Import videos first", Toast.LENGTH_SHORT).show(); return
        }
        Thread {
            try {
                val rootDocId = DocumentsContract.getTreeDocumentId(tree)
                val rootDoc = DocumentsContract.buildDocumentUriUsingTree(tree, rootDocId)
                val folderUri = DocumentsContract.createDocument(contentResolver, rootDoc, DocumentsContract.Document.MIME_TYPE_DIR, outputFolderName)
                    ?: throw IllegalStateException("Could not create output folder")
                var completed = 0
                indices.forEach { i ->
                    val clip = clips[i]
                    val temp = File(cacheDir, "fastclips_${System.currentTimeMillis()}_$i.mp4")
                    remuxToMp4(clip.uri, temp)
                    val outUri = DocumentsContract.createDocument(contentResolver, folderUri, "video/mp4", safeName(clip.name) + ".mp4")
                        ?: throw IllegalStateException("Could not create output file")
                    contentResolver.openOutputStream(outUri)?.use { output ->
                        FileInputStream(temp).use { input -> input.copyTo(output) }
                    } ?: throw IllegalStateException("Could not write output file")
                    temp.delete(); completed++
                }
                runOnUiThread { Toast.makeText(this, "$completed video(s) exported to $outputFolderName", Toast.LENGTH_LONG).show() }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun remuxToMp4(source: Uri, target: File) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(this, source, null)
            muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val trackMap = mutableMapOf<Int, Int>()
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    trackMap[i] = muxer.addTrack(format)
                }
            }
            muxer.start()
            val buffer = ByteBuffer.allocate(2 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                  info.offset = 0
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                info.presentationTimeUs = extractor.sampleTime
                info.flags = extractor.sampleFlags
                val outputTrack = trackMap[extractor.sampleTrackIndex]
                if (outputTrack != null) muxer.writeSampleData(outputTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
        } finally {
            try { muxer?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }

    private fun showSettings() {
        val options = arrayOf("Output folder name", "Storyboard interval", "Storyboard columns")
        AlertDialog.Builder(this).setTitle("Settings")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showOutputSettings()
                    1 -> timeSpinner.performClick()
                    2 -> columnSpinner.performClick()
                }
            }.show()
    }

    private fun formatTime(ms: Long): String {
        val total = ms / 1000
        return "%02d:%02d".format(total / 60, total % 60)
    }

    private fun safeName(value: String): String =
        value.replace(Regex("[\\\\/:*?\\\"<>|]"), "_").ifBlank { "Video" }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}

      
