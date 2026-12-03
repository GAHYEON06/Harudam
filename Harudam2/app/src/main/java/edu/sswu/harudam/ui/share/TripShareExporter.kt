package edu.sswu.harudam.ui.share

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import edu.sswu.harudam.model.TravelPlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Input model for generating a share card.  Never requires an external place URL. */
data class TripShareDay(
    val dayNumber: Int,
    val dateLabel: String,
    val places: List<TravelPlace>,
    val memo: String = "",
)

/**
 * Draws separate, fixed-width share cards. Maps are intentionally omitted: MapView tiles
 * cannot be reliably captured through Compose and must retain their attribution if exported.
 * Each day is split into groups so long itineraries aren't cut off by screen height.
 */
object TripShareExporter {
    private const val WIDTH = 1080
    private const val MARGIN = 72f
    private const val PLACE_GROUP_SIZE = 7
    private val WHITE = android.graphics.Color.WHITE
    private val MINT = android.graphics.Color.rgb(160, 232, 203)
    private val SOFT_MINT = android.graphics.Color.rgb(231, 249, 240)
    private val DARK = android.graphics.Color.rgb(47, 60, 52)
    private val MUTED = android.graphics.Color.rgb(107, 119, 111)

    suspend fun createImages(
        context: Context,
        tripTitle: String,
        tripPeriod: String,
        days: List<TripShareDay>,
        includeMemo: Boolean,
    ): List<File> = withContext(Dispatchers.IO) {
        require(days.isNotEmpty()) { "공유할 날짜가 없어요." }
        val destination = File(context.cacheDir, "harudam_share/${UUID.randomUUID()}")
        check(destination.mkdirs()) { "이미지 작업 폴더를 만들 수 없어요." }
        val created = mutableListOf<File>()
        try {
            for (day in days) {
                val pages = day.places.chunked(PLACE_GROUP_SIZE).ifEmpty { listOf(emptyList()) }
                for ((pageIndex, places) in pages.withIndex()) {
                    val showMemo = includeMemo && pageIndex == pages.lastIndex && day.memo.isNotBlank()
                    val bitmap = drawCard(
                        tripTitle = tripTitle,
                        tripPeriod = tripPeriod,
                        day = day,
                        places = places,
                        pageIndex = pageIndex,
                        pageCount = pages.size,
                        memo = if (showMemo) day.memo else null,
                    )
                    try {
                        val file = File(destination, "day_${day.dayNumber}_page_${pageIndex + 1}.png")
                        FileOutputStream(file).use { stream ->
                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                                "이미지 파일 저장에 실패했어요."
                            }
                        }
                        created.add(file)
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
            created
        } catch (e: Exception) {
            destination.deleteRecursively()
            throw e
        }
    }

    /** Decodes only a scaled copy for UI preview, avoiding huge bitmaps in Compose state. */
    fun previewBitmap(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > 800 || bounds.outHeight / sampleSize > 1800) {
            sampleSize *= 2
        }
        return BitmapFactory.decodeFile(file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sampleSize })
    }

    /**
     * Stores files into Pictures/HARUDAM on Android 10+. Older Android versions require
     * the legacy external-storage permission, so we intentionally do not write without it.
     */
    suspend fun saveToGallery(context: Context, files: List<File>): Int = withContext(Dispatchers.IO) {
        require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "Android 9 이하에서는 갤러리 직접 저장을 지원하지 않아요. 공유 기능을 사용해 주세요."
        }
        var saved = 0
        val resolver = context.contentResolver
        for (file in files) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME,
                    "HARUDAM_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}_${saved + 1}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/HARUDAM")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("갤러리에 이미지를 생성할 수 없어요.")
            try {
                resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                    ?: error("갤러리에 이미지를 기록할 수 없어요.")
                resolver.update(uri, ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }, null, null)
                saved++
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
        saved
    }

    /** Share cache PNGs directly; sharing does not silently add copies to the gallery. */
    fun launchAndroidShare(context: Context, files: List<File>) {
        require(files.isNotEmpty()) { "공유할 이미지가 없어요." }
        val uris = ArrayList(files.map { file ->
            FileProvider.getUriForFile(context, "${context.packageName}.harudam_share", file)
        })
        val intent = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/png"
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, "HARUDAM itinerary", uris.first()).also { clip ->
                uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            }
        }
        context.startActivity(Intent.createChooser(intent, "HARUDAM 여행 일정 공유"))
    }

    private data class Line(val layout: StaticLayout, val height: Float)

    private fun textLine(text: String, size: Float, color: Int, width: Int, bold: Boolean = false): Line {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
        }
        val safeText = text.ifBlank { " " }
        val layout = StaticLayout.Builder.obtain(safeText, 0, safeText.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()
        return Line(layout, layout.height.toFloat())
    }

    private fun drawCard(
        tripTitle: String,
        tripPeriod: String,
        day: TripShareDay,
        places: List<TravelPlace>,
        pageIndex: Int,
        pageCount: Int,
        memo: String?,
    ): Bitmap {
        val contentWidth = (WIDTH - 2 * MARGIN).toInt()
        val title = textLine(tripTitle, 58f, DARK, contentWidth - 90, bold = true)
        val period = textLine(tripPeriod, 29f, MUTED, contentWidth)
        val placeTitle = textLine("오늘의 여행 장소", 35f, DARK, contentWidth, bold = true)
        val placeRows = places.map { place ->
            val name = textLine(place.name, 35f, DARK, contentWidth - 88, bold = true)
            val address = place.address.trim().takeIf { it.isNotEmpty() }
                ?.let { textLine(it, 27f, MUTED, contentWidth - 88) }
            name to address
        }
        val memoTitle = memo?.let { textLine("오늘의 메모", 33f, DARK, contentWidth - 52, bold = true) }
        val memoBody = memo?.let { textLine(it.take(1_000), 28f, DARK, contentWidth - 52) }

        var height = 100f + title.height + 12 + period.height + 62f + 100f + 48f + placeTitle.height + 40
        for ((name, address) in placeRows) {
            height += maxOf(105f, name.height + (address?.let { 8f + it.height } ?: 0f) + 16f) + 16f
        }
        if (placeRows.isEmpty()) height += 100
        if (memoBody != null && memoTitle != null) height += 48 + 32 + memoTitle.height + 18 + memoBody.height + 48
        height += 125f
        val bitmap = Bitmap.createBitmap(WIDTH, height.toInt().coerceAtLeast(950), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun rounded(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int) {
            paint.color = color
            canvas.drawRoundRect(RectF(x, y, x + w, y + h), radius, radius, paint)
        }
        fun drawLine(line: Line, x: Float, y: Float): Float {
            canvas.save()
            canvas.translate(x, y)
            line.layout.draw(canvas)
            canvas.restore()
            return y + line.height
        }
        var y = 85f
        paint.color = android.graphics.Color.rgb(42, 141, 101)
        paint.textSize = 29f
        paint.typeface = Typeface.DEFAULT_BOLD
        canvas.drawText("HARUDAM", MARGIN, y, paint)
        y += 40
        y = drawLine(title, MARGIN, y)
        y += 12
        y = drawLine(period, MARGIN, y)
        y += 33
        rounded(MARGIN, y, contentWidth.toFloat(), 98f, 23f, MINT)
        val dayLabel = textLine("${day.dayNumber}일차  ·  ${day.dateLabel}" +
                (if (pageCount > 1) "  (${pageIndex + 1}/$pageCount)" else ""), 34f, DARK, contentWidth - 44, true)
        drawLine(dayLabel, MARGIN + 26f, y + 28f)
        y += 145
        y = drawLine(placeTitle, MARGIN, y)
        y += 28
        if (placeRows.isEmpty()) {
            y = drawLine(textLine("등록된 장소가 없어요.", 30f, MUTED, contentWidth), MARGIN, y) + 50
        } else {
            for ((index, row) in placeRows.withIndex()) {
                val rowHeight = maxOf(105f, row.first.height + (row.second?.let { 8f + it.height } ?: 0f) + 16f)
                rounded(MARGIN, y + 4f, 56f, 56f, 28f, SOFT_MINT)
                paint.color = DARK
                paint.textSize = 27f
                paint.typeface = Typeface.DEFAULT_BOLD
                val displayIndex = pageIndex * PLACE_GROUP_SIZE + index + 1
                val numberString = displayIndex.toString()
                canvas.drawText(numberString, MARGIN + 28f - paint.measureText(numberString) / 2f, y + 41f, paint)
                val nameBottom = drawLine(row.first, MARGIN + 84f, y + 7)
                row.second?.let { drawLine(it, MARGIN + 84f, nameBottom + 8f) }
                y += rowHeight + 18
            }
        }
        if (memoBody != null && memoTitle != null) {
            y += 20
            rounded(MARGIN, y, contentWidth.toFloat(), memoTitle.height + memoBody.height + 96f, 22f, SOFT_MINT)
            y = drawLine(memoTitle, MARGIN + 26, y + 25)
            y += 16
            y = drawLine(memoBody, MARGIN + 26, y)
            y += 45
        }
        paint.color = MUTED
        paint.textSize = 26f
        paint.typeface = Typeface.DEFAULT
        canvas.drawText("Made with HARUDAM", MARGIN, bitmap.height - 45f, paint)
        return bitmap
    }
}
