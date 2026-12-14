package com.photofilterstudio

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.VideoView
import androidx.media3.common.MediaItem
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File

class VideoEditorActivity : Activity() {
    private lateinit var preview: VideoView
    private lateinit var status: TextView
    private lateinit var startInput: EditText
    private lateinit var endInput: EditText
    private var selectedVideo: Uri? = null
    private var durationMs: Long = 0L
    private var transformer: Transformer? = null
    private var exporting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            setBackgroundColor(Color.rgb(246, 247, 251))
        }
        root.addView(TextView(this).apply {
            text = "Edit Video"
            textSize = 25f
            setTextColor(Color.rgb(25, 32, 48))
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Pilih video, atur bagian awal dan akhir, lalu ekspor MP4 secara offline."
            textSize = 14f
            setTextColor(Color.rgb(103, 112, 129))
            setPadding(0, dp(6), 0, dp(14))
        })
        preview = VideoView(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        root.addView(preview, LinearLayout.LayoutParams(-1, dp(230)).apply { bottomMargin = dp(12) })
        root.addView(button("PILIH VIDEO") { chooseVideo() })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startInput = EditText(this).apply {
            hint = "Mulai (detik)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine()
        }
        endInput = EditText(this).apply {
            hint = "Akhir (detik)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine()
        }
        row.addView(startInput, LinearLayout.LayoutParams(0, dp(58), 1f).apply { rightMargin = dp(6) })
        row.addView(endInput, LinearLayout.LayoutParams(0, dp(58), 1f).apply { leftMargin = dp(6) })
        root.addView(row)
        root.addView(TextView(this).apply {
            text = "Kosongkan waktu akhir untuk memakai durasi video penuh. Ekspor mempertahankan resolusi dan audio sumber jika format sumber didukung."
            textSize = 12f
            setTextColor(Color.rgb(103, 112, 129))
            setPadding(0, dp(4), 0, dp(12))
        })
        root.addView(button("EKSPOR MP4") { exportVideo() })
        status = TextView(this).apply {
            text = "Belum ada video dipilih."
            textSize = 13f
            setTextColor(Color.rgb(65, 75, 94))
            setPadding(0, dp(12), 0, 0)
        }
        root.addView(status)
        setContentView(root)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun button(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { action() }
        minHeight = dp(52)
    }

    private fun chooseVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, 71)
    }

    @Deprecated("Legacy document picker callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 71 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) { }
        selectedVideo = uri
        try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(this, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            retriever.release()
            require(durationMs > 0L) { "Durasi video tidak terbaca" }
            preview.setVideoURI(uri)
            preview.setOnPreparedListener { player ->
                player.isLooping = true
                preview.start()
            }
            startInput.setText("0")
            endInput.setText("%.2f".format(java.util.Locale.US, durationMs / 1000.0))
            status.text = "Video siap • %.1f detik".format(java.util.Locale.US, durationMs / 1000.0)
        } catch (e: Exception) {
            selectedVideo = null
            status.text = "Tidak dapat membuka video: ${e.message}"
        }
    }

    private fun exportVideo() {
        val uri = selectedVideo
        if (uri == null) { status.text = "Pilih video terlebih dahulu."; return }
        if (exporting) return
        val startSec = startInput.text.toString().toDoubleOrNull() ?: 0.0
        val endSec = endInput.text.toString().toDoubleOrNull() ?: durationMs / 1000.0
        val startMs = (startSec * 1000).toLong()
        val endMs = (endSec * 1000).toLong()
        if (startMs < 0 || endMs <= startMs || endMs > durationMs + 500) {
            status.text = "Rentang waktu tidak valid. Periksa waktu mulai dan akhir."
            return
        }
        exporting = true
        status.text = "Menyiapkan ekspor MP4..."
        val output = File(cacheDir, "pfs_video_${System.currentTimeMillis()}.mp4")
        val mediaItem = MediaItem.Builder()
            .setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs)
                    .setEndPositionMs(endMs)
                    .build()
            )
            .build()
        val edited = EditedMediaItem.Builder(mediaItem).build()
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: ExportResult) {
                runOnUiThread {
                    try {
                        val values = ContentValues().apply {
                            put(MediaStore.Video.Media.DISPLAY_NAME, "PhotoFilterStudio_${System.currentTimeMillis()}.mp4")
                            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/PhotoFilterStudio")
                        }
                        val destination = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                            ?: error("Tidak dapat membuat file tujuan")
                        contentResolver.openOutputStream(destination)?.use { out -> output.inputStream().use { it.copyTo(out) } }
                            ?: error("Tidak dapat menulis MP4")
                        output.delete()
                        exporting = false
                        status.text = "Berhasil! MP4 tersimpan di Movies/PhotoFilterStudio."
                        transformer = null
                    } catch (e: Exception) {
                        exporting = false
                        output.delete()
                        status.text = "Gagal menyimpan MP4: ${e.message}"
                    }
                }
            }

            override fun onError(
                composition: androidx.media3.transformer.Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                runOnUiThread {
                    exporting = false
                    output.delete()
                    transformer = null
                    status.text = "Ekspor gagal: ${exportException.message ?: "format video tidak didukung"}"
                }
            }
        }
        try {
            transformer = Transformer.Builder(this).addListener(listener).build()
            transformer?.start(edited, output.absolutePath)
        } catch (e: Exception) {
            exporting = false
            output.delete()
            status.text = "Tidak dapat memulai ekspor: ${e.message}"
        }
    }

    override fun onDestroy() {
        if (exporting) transformer?.cancel()
        preview.stopPlayback()
        super.onDestroy()
    }
}
