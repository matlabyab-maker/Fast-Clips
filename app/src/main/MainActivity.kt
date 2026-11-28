package com.fastclips.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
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
import android.widget.FrameLayout
import android.widget.*
import android.text.Editable
import android.text.TextWatcher
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.math.ceil
import java.util.concurrent.Executors

data class Clip(val uri: Uri, val name: String, val durationMs: Long)
data class FrameItem(val clipIndex: Int, val timeMs: Long, val label: String)

class MainActivity : Activity() {
    private val clips = mutableListOf<Clip>()
    private val frames = mutableListOf<FrameItem>()
    private val deletedFrameKeys = mutableSetOf<String>()
    private val thumbnailExecutor = Executors.newFixedThreadPool(2)
    private val selectedFrames = mutableSetOf<Int>()
    private lateinit var player: VideoView
    private lateinit var playerPoster: ImageView
    private lateinit var status: TextView
    private lateinit var storyboardGrid: GridLayout
    private lateinit var storyboardScroll: ScrollView
    private lateinit var storyboardHandle: ScrollHandleView
    private lateinit var outputLocationLabel: TextView
    private lateinit var playPauseButton: Button
    private lateinit var intervalInput: EditText
    private lateinit var columnSpinner: Spinner
    private var columns = 3
    private var intervalSeconds = 3.0
    private var rangeAnchor = -1
    private var rangeSelectMode = true
    private var playerRequestId = 0
    private var preparedPlayerUri: Uri? = null
    private var outputTree: Uri? = null
    private val prefs by lazy { getSharedPreferences("fast_clips_settings", MODE_PRIVATE) }

    private val pickVideos = 1001
    private val pickOutputTree = 1002

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(15, 24, 48)
        window.navigationBarColor = Color.BLACK
        outputTree = prefs.getString("output_tree_uri", null)?.let { Uri.parse(it) }
        buildUi()
    }

    private fun buildUi() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(5), dp(6), dp(5))
            layoutParams = ViewGroup.LayoutParams(-1, -1)
            setBackgroundColor(Color.rgb(18, 24, 39))
        }

        val top = GridLayout(this).apply { columnCount = 4; rowCount = 1 }
        listOf(
            "Import" to { importVideos() },
            "Output" to { showOutputSettings() },
            "Audio" to { showAudioInfo() },
            "Settings" to { showSettings() }
        ).forEach { (label, action) -> top.addView(button(label, action), gridCell(1f, 58)) }
        page.addView(top)

        val playerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val playerBox = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        player = VideoView(this).apply {
            setBackgroundColor(Color.BLACK)
            keepScreenOn = true
        }
        playerPoster = ImageView(this).apply {
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        playerBox.addView(player, FrameLayout.LayoutParams(-1, -1))
        playerBox.addView(playerPoster, FrameLayout.LayoutParams(-1, -1))
        playerRow.addView(playerBox, LinearLayout.LayoutParams(0, dp(218), 1f))

        val playerControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(3), 0, 0, 0)
        }
        playerControls.addView(button("Previous") {
            playClip((currentIndex() - 1).coerceAtLeast(0))
        }, LinearLayout.LayoutParams(-1, dp(64)).apply { bottomMargin = dp(3) })
        playPauseButton = button("Play / Pause") {
            if (player.isPlaying) {
                player.pause()
                playPauseButton.text = "Play"
            } else {
                if (clips.isEmpty()) return@button
                playerPoster.visibility = View.GONE
                player.start()
                playPauseButton.text = "Pause"
            }
        }
        playerControls.addView(playPauseButton, LinearLayout.LayoutParams(-1, dp(64)).apply {
            bottomMargin = dp(3)
        })
        playerControls.addView(button("Next") {
            playClip((currentIndex() + 1).coerceAtMost(clips.lastIndex))
        }, LinearLayout.LayoutParams(-1, dp(64)))
        playerRow.addView(playerControls, LinearLayout.LayoutParams(dp(104), dp(198)))
        page.addView(playerRow, LinearLayout.LayoutParams(-1, dp(224)).apply {
            topMargin = dp(6); bottomMargin = dp(4)
        })

        status = TextView(this).apply {
            text = "No videos imported"
            setTextColor(Color.WHITE); textSize = 13f
            setPadding(4, 8, 4, 8)
        }
        page.addView(status)

        page.addView(sectionTitle("STORYBOARD"))
        val actions1 = GridLayout(this).apply { columnCount = 4 }
        actions1.addView(button("Select All") { selectedFrames.clear(); selectedFrames.addAll(frames.indices); refreshStoryboardSelection() }, gridCell(1f, 56))
        actions1.addView(button("Invert") { frames.indices.forEach { if (!selectedFrames.add(it)) selectedFrames.remove(it) }; refreshStoryboardSelection() }, gridCell(1f, 56))
        actions1.addView(button("Delete") { deleteSelectedClips() }, gridCell(1f, 56))
        actions1.addView(button("Show All") { selectedFrames.clear(); rangeAnchor = -1; refreshStoryboardSelection() }, gridCell(1f, 56))
        page.addView(actions1)

        val actions2 = GridLayout(this).apply { columnCount = 5 }
        intervalInput = EditText(this).apply {
            setText("3.0")
            hint = "Interval (sec)"
            setHintTextColor(Color.LTGRAY)
            setTextColor(Color.rgb(255, 210, 35))
            textSize = 14f
            gravity = Gravity.CENTER
            singleLine = true
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setPadding(dp(4), 0, dp(4), 0)
            setBackgroundColor(Color.rgb(30, 39, 57))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val value = s?.toString()?.replace(',', '.')?.toDoubleOrNull()
                    if (value != null && value in 0.1..3600.0) {
                        intervalSeconds = value
                        rebuildStoryboard()
                    }
                }
            })
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    clearFocus()
                    (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                        ?.hideSoftInputFromWindow(windowToken, 0)
                    true
                } else false
            }
        }
        columnSpinner = spinner((1..15).map { "$it Col" }, 2) {
            columns = it + 1
            rebuildStoryboard()
        }
        actions2.addView(intervalInput, gridCell(1.2f, 56))
        actions2.addView(columnSpinner, gridCell(1.2f, 56))
        actions2.addView(button("Top") { storyboardScroll.post { storyboardScroll.smoothScrollTo(0, 0) } }, gridCell(0.9f, 56))
        actions2.addView(button("Middle") { storyboardScroll.post { storyboardScroll.smoothScrollTo(0, storyboardGrid.height / 2) } }, gridCell(0.9f, 56))
        actions2.addView(button("Bottom") { storyboardScroll.post { storyboardScroll.fullScroll(View.FOCUS_DOWN) } }, gridCell(0.9f, 56))
        page.addView(actions2)

        val storyboardRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        storyboardScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        storyboardGrid = GridLayout(this).apply { columnCount = columns; useDefaultMargins = false }
        storyboardScroll.addView(storyboardGrid, ScrollView.LayoutParams(-1, -2))
        storyboardRow.addView(storyboardScroll, LinearLayout.LayoutParams(0, -1, 1f))
        storyboardHandle = ScrollHandleView(this, storyboardScroll, storyboardGrid)
        storyboardRow.addView(storyboardHandle, LinearLayout.LayoutParams(dp(24), -1))
        storyboardScroll.viewTreeObserver.addOnScrollChangedListener { storyboardHandle.invalidate() }
        storyboardGrid.viewTreeObserver.addOnGlobalLayoutListener { storyboardHandle.invalidate() }
        page.addView(storyboardRow, LinearLayout.LayoutParams(-1, 0, 1f))

        val foot = TextView(this).apply {
            text = "Fast Clips • Temporary frame previews"
            setTextColor(Color.LTGRAY); textSize = 11f; gravity = Gravity.CENTER; setPadding(4, 8, 4, 4)
        }
        page.addView(foot)
        setContentView(page)
        rebuildStoryboard()
    }

    private fun gridCell(weight: Float, height: Int): GridLayout.LayoutParams =
        GridLayout.LayoutParams().apply {
            width = 0; this.height = height
            columnSpec = GridLayout.spec(GridLayout.UNDEFINED, weight)
            setMargins(1, 1, 1, 1)
        }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 11.5f; isAllCaps = false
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
            val yellow = Color.rgb(255, 210, 35)
            val dark = Color.rgb(18, 24, 39)
            adapter = object : ArrayAdapter<String>(
                this@MainActivity, android.R.layout.simple_spinner_item, items
            ) {
                private fun label(position: Int, parent: android.view.ViewGroup?): TextView {
                    return TextView(this@MainActivity).apply {
                        text = getItem(position) ?: ""
                        setTextColor(yellow)
                        textSize = 15f
                        gravity = Gravity.CENTER
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                        setBackgroundColor(dark)
                        maxLines = 1
                    }
                }
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                    label(position, parent)
                override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                    label(position, parent)
            }
            setSelection(selected)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: AdapterView<*>?) {}
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    (view as? TextView)?.setTextColor(yellow)
                    onChange(position)
                }
            }
            setBackgroundColor(dark)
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
            val freshUris = uris.distinct().filter { uri -> clips.none { it.uri == uri } }
            if (freshUris.isNotEmpty()) {
                status.text = "Reading video information…"
                thumbnailExecutor.execute {
                    val imported = freshUris.mapNotNull { uri ->
                        try {
                            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                            val retriever = MediaMetadataRetriever()
                            try {
                                retriever.setDataSource(this, uri)
                                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                                if (duration > 0L) Clip(uri, "Video", duration) else null
                            } finally { retriever.release() }
                        } catch (_: Exception) { null }
                    }
                    runOnUiThread {
                        imported.forEach { item -> clips.add(item.copy(name = "Video ${clips.size + 1}")) }
                        if (clips.isNotEmpty() && player.tag == null) playClip(0)
                        rebuildAll()
                        if (imported.isEmpty()) status.text = "Could not read selected video"
                    }
                }
            }
        } else if (requestCode == pickOutputTree) {
            val tree = data.data ?: return
            outputTree = tree
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            try { contentResolver.takePersistableUriPermission(tree, flags) } catch (_: Exception) {}
            prefs.edit().putString("output_tree_uri", tree.toString()).apply()
            if (::outputLocationLabel.isInitialized) {
                outputLocationLabel.text = "Saved output location:\\n${tree}"
            }
            Toast.makeText(this, "Output location saved", Toast.LENGTH_SHORT).show()
        }
    }

    private fun currentIndex() = clips.indexOfFirst { it.uri == player.tag }

    private fun playClip(index: Int, seekMs: Long = 0L) {
        if (index !in clips.indices) return
        val clip = clips[index]
        playerRequestId++
        val requestId = playerRequestId
        player.tag = clip.uri
        player.pause()
        playerPoster.visibility = View.VISIBLE
        playerPoster.setImageDrawable(null)
        thumbnailExecutor.execute {
            val bitmap = try {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this, clip.uri)
                    retriever.getFrameAtTime(seekMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } finally { retriever.release() }
            } catch (_: Exception) { null }
            runOnUiThread {
                if (requestId != playerRequestId) return@runOnUiThread
                if (bitmap != null) playerPoster.setImageBitmap(bitmap)
            }
        }
        player.setOnPreparedListener { mp ->
            if (requestId != playerRequestId) return@setOnPreparedListener
            mp.isLooping = false
            if (seekMs > 0L) player.seekTo(seekMs.coerceAtMost(clip.durationMs).toInt())
            player.pause()
            if (::playPauseButton.isInitialized) playPauseButton.text = "Play"
        }
        player.setOnErrorListener { _, what, extra ->
            status.text = "Video playback error ($what/$extra). Preview frame remains visible."
            playerPoster.visibility = View.VISIBLE
            if (::playPauseButton.isInitialized) playPauseButton.text = "Play"
            true
        }
        if (preparedPlayerUri != clip.uri) {
            preparedPlayerUri = clip.uri
            player.setVideoURI(clip.uri)
        } else if (seekMs > 0L) {
            player.seekTo(seekMs.coerceAtMost(clip.durationMs).toInt())
        }
        status.text = "${clip.name} • ${formatTime(clip.durationMs)}"
    }

    private fun showPlayerFrame(frame: FrameItem) {
        if (frame.clipIndex !in clips.indices) return
        val requestId = ++playerRequestId
        val clip = clips[frame.clipIndex]
        player.pause()
        playerPoster.visibility = View.VISIBLE
        playerPoster.setImageDrawable(null)
        thumbnailExecutor.execute {
            val bitmap = try {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this, clip.uri)
                    retriever.getFrameAtTime(frame.timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                        ?: retriever.getFrameAtTime(frame.timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } finally { retriever.release() }
            } catch (_: Exception) { null }
            runOnUiThread {
                if (requestId != playerRequestId) return@runOnUiThread
                if (bitmap != null) playerPoster.setImageBitmap(bitmap)
                player.tag = clip.uri
                player.setOnPreparedListener { mp ->
                    if (requestId != playerRequestId) return@setOnPreparedListener
                    mp.isLooping = false
                    player.seekTo(frame.timeMs.coerceAtMost(clip.durationMs).toInt())
                    player.pause()
                    if (::playPauseButton.isInitialized) playPauseButton.text = "Play"
                }
                player.setOnErrorListener { _, what, extra ->
                    status.text = "Preview image shown • playback error ($what/$extra)"
                    playerPoster.visibility = View.VISIBLE
                    true
                }
                if (preparedPlayerUri != clip.uri) {
                    preparedPlayerUri = clip.uri
                    player.setVideoURI(clip.uri)
                } else {
                    player.seekTo(frame.timeMs.coerceAtMost(clip.durationMs).toInt())
                }
                status.text = "${clip.name} • ${formatTime(frame.timeMs)}"
            }
        }
    }

    private fun rebuildAll() {
        rebuildStoryboard()
    }

    private fun rebuildStoryboard() {
        frames.clear()
        clips.forEachIndexed { ci, clip ->
            val intervalMs = (intervalSeconds * 1000.0).toLong().coerceAtLeast(1L)
            val count = ceil(clip.durationMs.toDouble() / intervalMs.toDouble()).toInt().coerceAtLeast(1)
            for (n in 0 until count) {
                val time = n.toLong() * intervalMs
                val item = FrameItem(ci, time, "${formatInterval(n * intervalSeconds)}s")
                if (frameKey(item) !in deletedFrameKeys) frames.add(item)
            }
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
                setBackgroundColor(
                    when {
                        index == rangeAnchor -> Color.rgb(155, 92, 24)
                        index in selectedFrames -> Color.rgb(112, 83, 23)
                        else -> Color.rgb(43, 57, 78)
                    }
                )
            }
            val image = ImageView(this).apply {
                setBackgroundColor(Color.BLACK)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val label = TextView(this).apply {
                text = "${frame.label}  ${if (index == rangeAnchor) "START" else if (index in selectedFrames) "✓" else ""}"
                setTextColor(Color.WHITE); textSize = 10f; gravity = Gravity.CENTER
            }
            val preview = FrameLayout(this)
            preview.addView(image, FrameLayout.LayoutParams(-1, -1))
            val firstOfClip = frames.firstOrNull { it.clipIndex == frame.clipIndex } == frame
            if (firstOfClip) {
                val marker = View(this).apply {
                    setBackgroundColor(Color.argb(155, 255, 65, 150))
                }
                preview.addView(marker, FrameLayout.LayoutParams(dp(16), dp(9), Gravity.TOP or Gravity.LEFT))
            }
            tile.addView(preview, LinearLayout.LayoutParams(-1, 82))
            tile.addView(label, LinearLayout.LayoutParams(-1, 24))
            tile.setOnClickListener { onFrameTap(index) }
            tile.setOnLongClickListener {
                rangeAnchor = index
                rangeSelectMode = index !in selectedFrames
                status.text = if (rangeSelectMode) "Range started • tap the last slide" else "Range removal started • tap the last slide"
                rebuildStoryboard()
                true
            }
            val rowIndex = index / columns
            val columnIndex = index % columns
            storyboardGrid.addView(tile, GridLayout.LayoutParams().apply {
                width = 0
                height = dp(112)
                rowSpec = GridLayout.spec(rowIndex)
                columnSpec = GridLayout.spec(columnIndex, 1f)
                setMargins(dp(2), dp(2), dp(2), dp(2))
            })
            thumbnailExecutor.execute {
                val bmp = try {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(this, clips[frame.clipIndex].uri)
                        val raw = r.getFrameAtTime(frame.timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (raw != null && (raw.width > dp(240) || raw.height > dp(150))) {
                            val ratio = minOf(dp(240).toFloat() / raw.width, dp(150).toFloat() / raw.height)
                            Bitmap.createScaledBitmap(raw, (raw.width * ratio).toInt().coerceAtLeast(1),
                                (raw.height * ratio).toInt().coerceAtLeast(1), true).also { if (it !== raw) raw.recycle() }
                        } else raw
                    } finally { r.release() }
                } catch (_: Exception) { null }
                runOnUiThread {
                    if (bmp != null && image.parent != null) image.setImageBitmap(bmp)
                }
            }
        }
        if (frames.isEmpty()) {
            storyboardGrid.addView(TextView(this).apply {
                text = "Import videos to create storyboard frames"
                setTextColor(Color.LTGRAY); setPadding(10, 18, 10, 18)
            })
        }
        status.text = if (clips.isEmpty()) "No videos imported" else "${clips.size} videos • ${frames.size} previews • interval ${formatInterval(intervalSeconds)}s"
    }

    private fun onFrameTap(index: Int) {
        if (index !in frames.indices) return
        val frame = frames[index]
        if (rangeAnchor >= 0) {
            val anchor = rangeAnchor
            val anchorFrame = frames.getOrNull(anchor)
            if (anchorFrame != null && anchorFrame.clipIndex == frame.clipIndex) {
                val first = minOf(anchor, index)
                val last = maxOf(anchor, index)
                for (i in first..last) {
                    if (rangeSelectMode) selectedFrames.add(i) else selectedFrames.remove(i)
                }
                rangeAnchor = -1
                rebuildStoryboard()
                status.text = if (rangeSelectMode) "${selectedFrames.size} frames selected" else "Range selection removed"
            } else {
                rangeAnchor = index
                rangeSelectMode = index !in selectedFrames
                status.text = "Choose the last slide from the same video"
                rebuildStoryboard()
            }
            showPlayerFrame(frame)
            return
        }
        if (!selectedFrames.add(index)) selectedFrames.remove(index)
        refreshStoryboardSelection()
        showPlayerFrame(frame)
        status.text = "${clips[frame.clipIndex].name} • ${formatTime(frame.timeMs)} • ${selectedFrames.size} selected"
    }

    private fun frameKey(frame: FrameItem) = "${frame.clipIndex}:${frame.timeMs}"

    private fun refreshStoryboardSelection() {
        rebuildStoryboard()
    }

    private fun deleteSelectedClips() {
        if (selectedFrames.isEmpty()) {
            Toast.makeText(this, "Select storyboard slides first", Toast.LENGTH_SHORT).show()
            return
        }
        selectedFrames.sorted().forEach { index -> frames.getOrNull(index)?.let { deletedFrameKeys.add(frameKey(it)) } }
        selectedFrames.clear()
        rangeAnchor = -1
        rebuildStoryboard()
    }

    private fun showAudioInfo() {
        AlertDialog.Builder(this).setTitle("Audio")
            .setMessage("The current lightweight export copies the original audio and video streams without re-encoding. Audio quality conversion is not implemented in this build.")
            .setPositiveButton("OK", null).show()
    }

    private fun showOutputSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(8))
        }
        outputLocationLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            text = if (outputTree == null) {
                "No output location selected"
            } else {
                "Saved output location:\\n${outputTree.toString()}"
            }
            setPadding(0, 0, 0, dp(12))
        }
        box.addView(outputLocationLabel)
        val saveAs = button("Save As") { chooseOutputLocation() }
        box.addView(saveAs, LinearLayout.LayoutParams(-1, dp(58)))
        val dialog = AlertDialog.Builder(this)
            .setTitle("Output")
            .setView(box)
            .setNegativeButton("Close", null)
            .setPositiveButton("Export", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (outputTree == null) {
                    Toast.makeText(this, "Choose a location with Save As first", Toast.LENGTH_LONG).show()
                } else {
                    dialog.dismiss()
                    exportVideos()
                }
            }
        }
        dialog.show()
    }

    private fun chooseOutputLocation() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        startActivityForResult(intent, pickOutputTree)
    }

    private data class ExportSegment(val clipIndex: Int, val startMs: Long, val endMs: Long)

    private fun buildExportSegments(): List<ExportSegment> {
        if (selectedFrames.isEmpty()) return emptyList()
        val chosen = selectedFrames.filter { it in frames.indices }.sorted()
        val groups = mutableListOf<MutableList<Int>>()
        chosen.forEach { index ->
            val frame = frames[index]
            val lastGroup = groups.lastOrNull()
            val lastIndex = lastGroup?.lastOrNull()
            val canJoin = lastIndex != null &&
                frames[lastIndex].clipIndex == frame.clipIndex &&
                index == lastIndex + 1
            if (canJoin) lastGroup!!.add(index) else groups.add(mutableListOf(index))
        }
        return groups.mapNotNull { group ->
            val first = frames[group.first()]
            val last = frames[group.last()]
            val startMs = first.timeMs
            val endMs = minOf(
                clips[first.clipIndex].durationMs,
                last.timeMs + (intervalSeconds * 1000.0).toLong().coerceAtLeast(1L)
            )
            if (endMs > startMs) ExportSegment(first.clipIndex, startMs, endMs) else null
        }
    }

    private fun exportVideos() {
        val tree = outputTree ?: return
        val segments = buildExportSegments()
        if (segments.isEmpty()) {
            Toast.makeText(this, "Select storyboard frames before exporting", Toast.LENGTH_LONG).show()
            return
        }
        Thread {
            try {
                val rootDocId = DocumentsContract.getTreeDocumentId(tree)
                val folderUri = DocumentsContract.buildDocumentUriUsingTree(tree, rootDocId)
                var completed = 0
                segments.forEachIndexed { ordinal, segment ->
                    val clip = clips[segment.clipIndex]
                    val temp = File(cacheDir, "fastclips_${System.currentTimeMillis()}_$ordinal.mp4")
                    remuxToMp4(clip.uri, temp, segment.startMs, segment.endMs)
                    val filename = "${safeName(clip.name)}_${formatTime(segment.startMs).replace(':','-')}_${formatTime(segment.endMs).replace(':','-')}.mp4"
                    val outUri = DocumentsContract.createDocument(
                        contentResolver, folderUri, "video/mp4", filename
                    ) ?: throw IllegalStateException("Could not create output file")



                    contentResolver.openOutputStream(outUri)?.use { output ->
                        FileInputStream(temp).use { input -> input.copyTo(output) }
                    } ?: throw IllegalStateException("Could not write output file")
                    temp.delete()
                    completed++
                }
                runOnUiThread {
                    Toast.makeText(this, "$completed selected segment(s) saved", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private inner class ScrollHandleView(
        context: android.content.Context,
        private val scroll: ScrollView,
        private val content: View
    ) : View(context) {
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(55, 65, 82)
            style = Paint.Style.FILL
        }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(255, 195, 35)
            style = Paint.Style.FILL
        }
        private var dragging = false
        private var dragOffset = 0f
        private var thumbTop = 0f
        private var thumbHeight = 0f

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val left = w * 0.32f
            val right = w * 0.72f
            canvas.drawRoundRect(RectF(left, 0f, right, h), w, w, trackPaint)
            val range = (content.height - scroll.height).coerceAtLeast(0)
            thumbHeight = if (range == 0) h else
                (h * scroll.height.toFloat() / content.height.coerceAtLeast(1)).coerceIn(dp(58).toFloat(), h)
            val travel = (h - thumbHeight).coerceAtLeast(0f)
            thumbTop = if (range == 0) 0f else travel * scroll.scrollY.toFloat() / range
            canvas.drawRoundRect(
                RectF(left - dp(3), thumbTop, right + dp(3), thumbTop + thumbHeight),
                w, w, thumbPaint
            )
        }

        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            val h = height.toFloat().coerceAtLeast(1f)
            val range = (content.height - scroll.height).coerceAtLeast(0)
            if (range == 0) return true
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    dragOffset = if (event.y in thumbTop..(thumbTop + thumbHeight)) {
                        event.y - thumbTop
                    } else {
                        thumbHeight / 2f
                    }
                    updateScroll(event.y, h, range)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (dragging) updateScroll(event.y, h, range)
                    return true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return true
        }

        private fun updateScroll(y: Float, heightPx: Float, range: Int) {
            val travel = (heightPx - thumbHeight).coerceAtLeast(1f)
            val top = (y - dragOffset).coerceIn(0f, travel)
            scroll.scrollTo(0, (top / travel * range).toInt())
            invalidate()
        }
    }

    private fun remuxToMp4(source: Uri, target: File, startMs: Long, endMs: Long) {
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
            if (trackMap.isEmpty()) throw IllegalStateException("No supported audio/video tracks")
            muxer.start()
            extractor.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buffer = ByteBuffer.allocate(4 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            val basePtsUs = extractor.sampleTime.coerceAtLeast(0L)
            while (true) {
                info.offset = 0
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs >= endMs * 1000L) break
                if (sampleTimeUs < basePtsUs) {
                    extractor.advance()
                    continue
                }
                // Output timestamps are normalized to the preceding video sync sample.
                info.presentationTimeUs = sampleTimeUs - basePtsUs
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
        val options = arrayOf("Output location (Save As)", "Storyboard interval", "Storyboard columns")
        AlertDialog.Builder(this).setTitle("Settings")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showOutputSettings()
                    1 -> intervalInput.requestFocus()
                    2 -> columnSpinner.performClick()
                }
            }.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        thumbnailExecutor.shutdownNow()
    }

    private fun formatTime(ms: Long): String {
        val total = ms / 1000
        return "%02d:%02d".format(total / 60, total % 60)
    }

    private fun formatInterval(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else value.toString().trimEnd('0').trimEnd('.')

    private fun safeName(value: String): String =
        value.replace(Regex("[\\\\/:*?\\\"<>|]"), "_").ifBlank { "Video" }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}

      
 rebuildStoryboard() {
        fr
