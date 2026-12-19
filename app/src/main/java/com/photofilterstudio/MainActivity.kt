package com.photofilterstudio

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.widget.*
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.util.concurrent.Executors
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

data class Look(val name:String, val contrast:Float, val saturation:Float, val warmth:Float, val fade:Float)
data class Lut(val size:Int, val rgb:List<FloatArray>)

class MainActivity : Activity() {
    private lateinit var editorRoot:android.view.View
    private var showingPresetPage=false
    private lateinit var image:ImageView
    private lateinit var label:TextView
    private lateinit var picker:Spinner
    private lateinit var strength:SeekBar
    private var source:Bitmap?=null
    private var previewSource:Bitmap?=null
    private var output:Bitmap?=null
    private val worker=Executors.newSingleThreadExecutor()
    private val thumbnailWorker=Executors.newSingleThreadExecutor()
    private val mainHandler=Handler(Looper.getMainLooper())
    private val renderToken=AtomicInteger(0)
    private val galleryToken=AtomicInteger(0)
    private var selectedPresetPosition=0
    private var saving=false
    private var currentPhotoKey:String="no-photo"
    private val adjustments = linkedMapOf<String, Float>()
    private val adjustmentRanges = linkedMapOf("Exposure" to (-2f..2f), "Brightness" to (-100f..100f), "Contrast" to (-100f..100f), "Highlights" to (-100f..100f), "Shadows" to (-100f..100f), "Whites" to (-100f..100f), "Blacks" to (-100f..100f), "Temperature" to (-100f..100f), "Tint" to (-100f..100f), "Saturation" to (-100f..100f), "Vibrance" to (-100f..100f), "Texture" to (-100f..100f), "Clarity" to (-100f..100f), "Dehaze" to (-100f..100f), "Vignette" to (-100f..100f), "Grain" to (0f..100f), "Fade" to (-100f..100f), "Sharpening" to (0f..100f), "Noise Reduction" to (0f..100f), "Lens Shading" to (0f..100f), "CA Reduction" to (0f..100f))
    private var cube:Lut?=null
    private val userLutDir:File by lazy { File(filesDir,"lut-library").apply { mkdirs() } }
    private val userXmpDir:File by lazy { File(filesDir,"xmp-library").apply { mkdirs() } }
    private val userLuts:List<File> get() = userLutDir.listFiles { file -> file.isFile && file.extension.equals("cube",true) }?.sortedBy { it.name.lowercase() } ?: emptyList()
    private val userXmps:List<File> get() = userXmpDir.listFiles { file -> file.isFile && file.extension.equals("xmp",true) }?.sortedBy { it.name.lowercase() } ?: emptyList()
    private val parsedXmpCache=mutableMapOf<String,Look>()
    private val bundledLuts:List<String> by lazy { listAssetLuts("luts").sorted() }
    private val bundledCubeCache=mutableMapOf<String,Lut>()
    private val xmpStartIndex:Int get() = bundledLuts.size + userLuts.size
    private fun filterNames():List<String> = bundledLuts.map { "LUT: " + it.substringAfterLast('/').removeSuffix(".cube") } + userLuts.map { it.nameWithoutExtension } + userXmps.map { it.nameWithoutExtension }
    private fun refreshFilterList(selectPosition:Int?=null) {
        picker.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,filterNames())
        if(selectPosition!=null && selectPosition in filterNames().indices) { picker.setSelection(selectPosition); selectedPresetPosition=selectPosition }
    }
    private fun listAssetLuts(path:String):List<String> = (assets.list(path)?: emptyArray()).flatMap { name ->
        val child="$path/$name"
        val nested=assets.list(child)
        if(nested!=null && nested.isNotEmpty()) listAssetLuts(child)
        else if(name.endsWith(".cube",true)) listOf(child) else emptyList()
    }
    private val neutralLook=Look("Neutral",1f,1f,0f,0f)

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor=Color.rgb(8,9,11)
        window.navigationBarColor=Color.rgb(8,9,11)
        window.decorView.systemUiVisibility=0

        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(15,16,18))
        }
        fun text(value:String,size:Float=13f,color:Int=Color.WHITE,bold:Boolean=false)=TextView(this).apply {
            text=value;textSize=size;setTextColor(color)
            if(bold)setTypeface(null,android.graphics.Typeface.BOLD)
        }
        fun action(value:String,callback:()->Unit)=TextView(this).apply {
            text=value;textSize=13f;gravity=Gravity.CENTER;setTextColor(Color.WHITE)
            setPadding(dp(10),dp(8),dp(10),dp(8));isClickable=true
            setOnClickListener{callback()}
        }
        val top=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(8),dp(2),dp(8),dp(2));setBackgroundColor(Color.rgb(15,16,18))
        }
        top.addView(action("‹"){finish()},LinearLayout.LayoutParams(dp(42),dp(46)))
        top.addView(text("Photo Filter Studio",15f,Color.WHITE,true),LinearLayout.LayoutParams(0,dp(46),1f))
        top.addView(action("↶"){resetAdjustments()},LinearLayout.LayoutParams(dp(42),dp(46)))
        top.addView(action("＋"){choose(10,"image/*")},LinearLayout.LayoutParams(dp(42),dp(46)))
        top.addView(action("✓"){save()},LinearLayout.LayoutParams(dp(42),dp(46)))
        root.addView(top)

        val photoStage=FrameLayout(this).apply { setBackgroundColor(Color.rgb(5,6,7)) }
        image=ImageView(this).apply {
            scaleType=ImageView.ScaleType.FIT_CENTER
            contentDescription="Pratinjau foto; tekan dan tahan untuk membandingkan foto asli"
            setOnTouchListener{_,event->
                when(event.action){
                    android.view.MotionEvent.ACTION_DOWN->{source?.let{renderToken.incrementAndGet();setImageBitmap(it)};true}
                    android.view.MotionEvent.ACTION_UP,android.view.MotionEvent.ACTION_CANCEL->{if(source!=null)applyFilter();true}
                    else->true
                }
            }
        }
        photoStage.addView(image,FrameLayout.LayoutParams(-1,-1))
        root.addView(photoStage,LinearLayout.LayoutParams(-1,0,1f))

        label=text("Pilih foto untuk mulai mengedit",11f,Color.rgb(160,164,170))
        label.gravity=Gravity.CENTER_VERTICAL
        label.setPadding(dp(14),dp(4),dp(14),dp(4))
        root.addView(label,LinearLayout.LayoutParams(-1,dp(26)))

        val importRow=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(10),dp(2),dp(10),dp(5));setBackgroundColor(Color.rgb(19,20,22))
        }
        val pick=action("＋  Tambah foto"){choose(10,"image/*")}
        importRow.addView(pick,LinearLayout.LayoutParams(0,dp(38),1f))
        val import=action("⇧  Impor LUT / XMP"){choose(11,"*/*")}
        importRow.addView(import,LinearLayout.LayoutParams(0,dp(38),1f))
        root.addView(importRow)

        val categoryStrip=HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled=false
            setBackgroundColor(Color.rgb(24,25,28))
        }
        val categoryRow=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL;setPadding(dp(6),dp(2),dp(6),dp(2))
        }
        categoryStrip.addView(categoryRow)
        root.addView(categoryStrip,LinearLayout.LayoutParams(-1,dp(48)))

        val controlsScroll=ScrollView(this).apply {
            isFillViewport=true;setBackgroundColor(Color.rgb(24,25,28))
        }
        val controls=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(16),dp(8),dp(16),dp(12))
        }
        controlsScroll.addView(controls)
        root.addView(controlsScroll,LinearLayout.LayoutParams(-1,dp(174)))

        val groups=linkedMapOf(
            "LIGHT" to listOf("Exposure","Contrast","Highlights","Shadows","Whites","Blacks"),
            "COLOR" to listOf("Temperature","Tint","Vibrance","Saturation"),
            "COLOR MIX" to emptyList(),
            "EFFECTS" to listOf("Texture","Clarity","Dehaze","Vignette","Grain"),
            "DETAIL" to listOf("Sharpening","Noise Reduction"),
            "OPTICS" to listOf("Lens Shading","CA Reduction")
        )
        val categoryIcons=mapOf("LIGHT" to "☼","COLOR" to "◉","COLOR MIX" to "◌","EFFECTS" to "✧","DETAIL" to "▤","OPTICS" to "◎")
        var activeCategory="LIGHT"
        fun renderCategory(){
            controls.removeAllViews()
            controls.addView(text(activeCategory,11f,Color.rgb(190,193,199),true))
            controls.addView(text(when(activeCategory){
                "LIGHT"->"Atur pencahayaan dan rentang tonal."
                "COLOR"->"Atur suhu warna, tint, dan intensitas."
                "COLOR MIX"->"Kontrol HSL per warna akan ditambahkan pada panel ini."
                "EFFECTS"->"Atur tekstur, kejernihan, haze, vignette, dan grain."
                "DETAIL"->"Atur ketajaman dan pengurangan noise."
                else->"Koreksi shading lensa dan chromatic aberration."
            },11f,Color.rgb(139,143,150)))
            groups[activeCategory]?.forEach{name->
                val range=adjustmentRanges.getValue(name)
                addAdjustmentControl(controls,name,range.start,range.endInclusive)
            }
        }
        val categories=listOf("LIGHT","COLOR","COLOR MIX","EFFECTS","DETAIL","OPTICS")
        categories.forEach{category->
            val tab=LinearLayout(this).apply{
                orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
                setPadding(dp(11),dp(2),dp(11),dp(2));isClickable=true
            }
            val glyph=text(categoryIcons[category]?: "◦",19f,if(category==activeCategory)Color.WHITE else Color.rgb(145,148,154))
            glyph.gravity=Gravity.CENTER
            val caption=text(category,9f,if(category==activeCategory)Color.WHITE else Color.rgb(145,148,154),category==activeCategory)
            caption.gravity=Gravity.CENTER
            tab.addView(glyph);tab.addView(caption)
            tab.setOnClickListener{
                activeCategory=category;renderCategory()
                for(i in 0 until categoryRow.childCount){
                    val item=categoryRow.getChildAt(i) as? LinearLayout ?: continue
                    val selected=categories[i]==activeCategory
                    (item.getChildAt(0) as? TextView)?.setTextColor(if(selected)Color.WHITE else Color.rgb(145,148,154))
                    (item.getChildAt(1) as? TextView)?.apply{setTextColor(if(selected)Color.WHITE else Color.rgb(145,148,154));setTypeface(null,if(selected)android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)}
                }
            }
            categoryRow.addView(tab,LinearLayout.LayoutParams(dp(76),dp(44)))
        }
        renderCategory()

        val bottom=LinearLayout(this).apply{
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER
            setBackgroundColor(Color.rgb(10,11,13));setPadding(dp(3),dp(3),dp(3),dp(3))
        }
        fun bottomItem(glyph:String,title:String,callback:()->Unit){
            val item=LinearLayout(this).apply{
                orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
                setPadding(dp(3),dp(2),dp(3),dp(2));isClickable=true
            }
            item.addView(text(glyph,20f,Color.WHITE),LinearLayout.LayoutParams(-1,dp(27)))
            item.addView(text(title,10f,Color.rgb(205,207,211)),LinearLayout.LayoutParams(-1,dp(18)))
            item.setOnClickListener{callback()}
            bottom.addView(item,LinearLayout.LayoutParams(0,dp(50),1f))
        }
        bottomItem("☷","Edit"){
            categoryStrip.visibility=android.view.View.VISIBLE
            controlsScroll.visibility=android.view.View.VISIBLE
            renderCategory()
        }
        bottomItem("✦","Preset"){showPresetGallery()}
        bottomItem("▣","Crop"){showCropEditor()}
        bottomItem("⇧","Impor"){choose(11,"*/*")}
        root.addView(bottom)
        editorRoot=root
        setContentView(root)

        picker=Spinner(this)
        picker.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,filterNames())
        strength=SeekBar(this).apply{max=100;progress=100}
    }

    private fun thumbnailCacheFile(position:Int,name:String):File {
        val identity=buildString {
            append(currentPhotoKey); append('|'); append(name); append('|')
            val file=when {
                position>=xmpStartIndex -> userXmps.getOrNull(position-xmpStartIndex)
                position>=bundledLuts.size -> userLuts.getOrNull(position-bundledLuts.size)
                else -> null
            }
            if(file!=null) { append(file.lastModified()); append('|'); append(file.length()) }
        }
        val digest=java.security.MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val dir=File(cacheDir,"preset-thumbnails").apply { mkdirs() }
        return File(dir,"$digest.webp")
    }

    private fun loadOrCreatePresetThumbnail(position:Int,name:String):Bitmap? {
        val target=thumbnailCacheFile(position,name)
        if(target.exists()) {
            BitmapFactory.decodeFile(target.absolutePath)?.let { return it }
        }
        val current=previewSource ?: source ?: return null
        val scale=minOf(1f,320f/maxOf(current.width,current.height))
        val small=Bitmap.createScaledBitmap(current,(current.width*scale).toInt().coerceAtLeast(1),(current.height*scale).toInt().coerceAtLeast(1),true)
        return try {
            val rendered=render(small,position,1f)
            val thumb=Bitmap.createScaledBitmap(rendered,100,100,true)
            if(rendered!==small) rendered.recycle()
            target.outputStream().buffered().use { thumb.compress(Bitmap.CompressFormat.WEBP_LOSSY,78,it) }
            thumb
        } finally { if(small!==current) small.recycle() }
    }

    private fun showPresetGallery() {
        val names=filterNames()
        if(source==null) { label.text="Pilih foto dahulu sebelum memilih preset"; return }
        showingPresetPage=true
        val page=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16,18,22))
            setPadding(dp(12),dp(8),dp(12),dp(8))
        }
        val header=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
        header.addView(actionButton("‹  KEMBALI") {
            showingPresetPage=false
            setContentView(editorRoot)
        },LinearLayout.LayoutParams(dp(120),dp(48)))
        val heading=TextView(this).apply {
            text="PILIH PRESET"; textSize=16f; setTextColor(Color.WHITE)
            setTypeface(null,android.graphics.Typeface.BOLD); gravity=Gravity.CENTER
        }
        header.addView(heading,LinearLayout.LayoutParams(0,dp(48),1f))
        page.addView(header)
        val intensityRow=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(6),dp(8),dp(6),dp(8)) }
        val intensityTitle=TextView(this).apply {
            text="INTENSITAS PRESET  ${strength.progress}%"; textSize=13f
            setTextColor(Color.rgb(230,233,238))
        }
        intensityRow.addView(intensityTitle)
        strength.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar:SeekBar?,progress:Int,fromUser:Boolean) {
                intensityTitle.text="INTENSITAS PRESET  ${progress}%"
                if(source!=null) applyFilter()
            }
            override fun onStartTrackingTouch(bar:SeekBar?) {}
            override fun onStopTrackingTouch(bar:SeekBar?) {}
        })
        intensityRow.addView(strength,LinearLayout.LayoutParams(-1,dp(42)))
        page.addView(intensityRow)
        val scroll=ScrollView(this).apply { isFillViewport=true }
        val grid=GridLayout(this).apply {
            columnCount=3
            setPadding(dp(3),dp(5),dp(3),dp(8))
            useDefaultMargins=false
        }
        scroll.addView(grid)
        page.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val cards=mutableListOf<Triple<Int,String,ImageView>>()
        val thisGalleryToken=galleryToken.incrementAndGet()
        names.forEachIndexed { position,name ->
            val card=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER
                setPadding(dp(5),dp(5),dp(5),dp(7))
                background=android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.rgb(35,39,46)); cornerRadius=dp(9).toFloat()
                }
                isClickable=true; isFocusable=true
            }
            val thumb=ImageView(this).apply {
                scaleType=ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.rgb(20,22,26))
                contentDescription="Pratinjau preset $name pada foto aktif"
            }
            card.addView(thumb,LinearLayout.LayoutParams(-1,dp(92)))
            val caption=TextView(this).apply {
                text=name.removePrefix("LUT: "); textSize=10f; gravity=Gravity.CENTER
                maxLines=2; ellipsize=android.text.TextUtils.TruncateAt.END
                setTextColor(Color.WHITE); setPadding(dp(2),dp(5),dp(2),0)
            }
            card.addView(caption,LinearLayout.LayoutParams(-1,dp(34)))
            card.setOnClickListener {
                picker.setSelection(position)
                selectedPresetPosition=position
                applyFilter()
                showingPresetPage=false
                setContentView(editorRoot)
            }
            grid.addView(card,GridLayout.LayoutParams().apply {
                width=0; height=dp(136)
                columnSpec=GridLayout.spec(GridLayout.UNDEFINED,1f)
                setMargins(dp(4),dp(4),dp(4),dp(4))
            })
            cards.add(Triple(position,name,thumb))
        }
        setContentView(page)
        cards.forEach { (position,name,view) ->
            val cached=thumbnailCacheFile(position,name)
            if(cached.exists()) BitmapFactory.decodeFile(cached.absolutePath)?.let { view.setImageBitmap(it) }
        }
        thumbnailWorker.execute {
            for((position,name,view) in cards) {
                if(thisGalleryToken!=galleryToken.get() || !showingPresetPage || isFinishing || isDestroyed) break
                val cached=thumbnailCacheFile(position,name)
                if(cached.exists()) continue
                try {
                    val bitmap=loadOrCreatePresetThumbnail(position,name) ?: continue
                    mainHandler.post {
                        if(thisGalleryToken!=galleryToken.get() || !showingPresetPage || isFinishing || isDestroyed) bitmap.recycle()
                        else view.setImageBitmap(bitmap)
                    }
                } catch(_:Exception) {}
            }
        }
    }

    private fun actionButton(title:String, callback:()->Unit)=TextView(this).apply {
        text=title; textSize=13f; gravity=Gravity.CENTER
        setTextColor(Color.WHITE); setPadding(dp(8),dp(8),dp(8),dp(8))
        setOnClickListener { callback() }
    }

    private fun resetAdjustments() {
        adjustments.keys.toList().forEach { adjustments[it]=0f }
        applyFilter()
    }

    private fun showCropEditor() {
        val bitmap=source ?: run { label.text="Pilih foto dahulu"; return }
        val selector=CropSelectorView(this,bitmap).apply { layoutParams=LinearLayout.LayoutParams(-1,dp(360)) }
        val dialog=android.app.AlertDialog.Builder(this).setTitle("POTONG FOTO")
            .setView(selector).setNegativeButton("BATAL",null).setPositiveButton("TERAPKAN",null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val r=selector.bitmapCropRect()
                    val cropped=Bitmap.createBitmap(bitmap,r[0],r[1],r[2],r[3])
                    source?.takeIf { it !== bitmap }?.recycle()
                    previewSource?.takeIf { it !== bitmap && it !== source }?.recycle()
                    output?.takeIf { it !== bitmap && it !== source && it !== previewSource }?.recycle()
                    source=cropped;previewSource=makePreview(cropped);output=null
                    currentPhotoKey=currentPhotoKey+"|crop:"+cropped.width+"x"+cropped.height+":"+System.currentTimeMillis()
                    renderToken.incrementAndGet();image.setImageBitmap(previewSource)
                    dialog.dismiss()
                    label.text="Crop diterapkan: \${cropped.width} × \${cropped.height}"
                    applyFilter()
                } catch(e:Exception) { label.text="Gagal crop: \${e.message}" }
            }
        }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels*.96f).toInt(),
            (resources.displayMetrics.heightPixels*.78f).toInt())
    }

    private inner class CropSelectorView(context:android.content.Context,private val bitmap:Bitmap):android.view.View(context) {
        private val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val rect=android.graphics.RectF(.1f,.1f,.9f,.9f)
        private val imageRect=android.graphics.RectF()
        private var mode=0
        private var lastX=0f
        private var lastY=0f
        override fun onDraw(canvas:android.graphics.Canvas) {
            super.onDraw(canvas)
            if(width==0||height==0)return
            val scale=minOf(width.toFloat()/bitmap.width,height.toFloat()/bitmap.height)
            val w=bitmap.width*scale;val h=bitmap.height*scale
            imageRect.set((width-w)/2f,(height-h)/2f,(width+w)/2f,(height+h)/2f)
            canvas.drawColor(Color.rgb(8,9,12));canvas.drawBitmap(bitmap,null,imageRect,paint)
            val l=imageRect.left+rect.left*imageRect.width();val t=imageRect.top+rect.top*imageRect.height()
            val r=imageRect.left+rect.right*imageRect.width();val b=imageRect.top+rect.bottom*imageRect.height()
            paint.color=0x99000000.toInt();paint.style=android.graphics.Paint.Style.FILL
            canvas.drawRect(imageRect.left,imageRect.top,imageRect.right,t,paint)
            canvas.drawRect(imageRect.left,b,imageRect.right,imageRect.bottom,paint)
            canvas.drawRect(imageRect.left,t,l,b,paint);canvas.drawRect(r,t,imageRect.right,b,paint)
            paint.color=Color.WHITE;paint.style=android.graphics.Paint.Style.STROKE;paint.strokeWidth=dp(2).toFloat()
            canvas.drawRect(l,t,r,b,paint);paint.style=android.graphics.Paint.Style.FILL
            listOf(l to t,r to t,l to b,r to b).forEach { (x,y)->canvas.drawCircle(x,y,dp(5).toFloat(),paint) }
        }
        override fun onTouchEvent(e:android.view.MotionEvent):Boolean {
            if(imageRect.width()<=0)return true
            val x=((e.x-imageRect.left)/imageRect.width()).coerceIn(0f,1f)
            val y=((e.y-imageRect.top)/imageRect.height()).coerceIn(0f,1f)
            when(e.action) {
                android.view.MotionEvent.ACTION_DOWN->{
                    val cs=listOf(rect.left to rect.top,rect.right to rect.top,rect.left to rect.bottom,rect.right to rect.bottom)
                    val nearest=cs.indices.minByOrNull { i->kotlin.math.hypot(cs[i].first-x,cs[i].second-y) }?:0
                    mode=if(kotlin.math.hypot(cs[nearest].first-x,cs[nearest].second-y)<.14f)nearest+1 else 5
                    lastX=x;lastY=y;return true
                }
                android.view.MotionEvent.ACTION_MOVE->{
                    val dx=x-lastX;val dy=y-lastY
                    when(mode) {
                        1->{rect.left=x.coerceAtMost(rect.right-.12f);rect.top=y.coerceAtMost(rect.bottom-.12f)}
                        2->{rect.right=x.coerceAtLeast(rect.left+.12f);rect.top=y.coerceAtMost(rect.bottom-.12f)}
                        3->{rect.left=x.coerceAtMost(rect.right-.12f);rect.bottom=y.coerceAtLeast(rect.top+.12f)}
                        4->{rect.right=x.coerceAtLeast(rect.left+.12f);rect.bottom=y.coerceAtLeast(rect.top+.12f)}
                        5->{rect.offset(dx,dy);if(rect.left<0)rect.offset(-rect.left,0f);if(rect.top<0)rect.offset(0f,-rect.top);if(rect.right>1)rect.offset(1-rect.right,0f);if(rect.bottom>1)rect.offset(0f,1-rect.bottom)}
                    }
                    lastX=x;lastY=y;invalidate();return true
                }
                android.view.MotionEvent.ACTION_UP,android.view.MotionEvent.ACTION_CANCEL->{mode=0;return true}
            }
            return true
        }
        fun bitmapCropRect():IntArray {
            val l=(rect.left*bitmap.width).toInt().coerceIn(0,bitmap.width-1)
            val t=(rect.top*bitmap.height).toInt().coerceIn(0,bitmap.height-1)
            val r=(rect.right*bitmap.width).toInt().coerceIn(l+1,bitmap.width)
            val b=(rect.bottom*bitmap.height).toInt().coerceIn(t+1,bitmap.height)
            return intArrayOf(l,t,r-l,b-t)
        }
    }

    private fun rotatePhoto90() {
        val current=source ?: run { label.text="Pilih foto dahulu"; return }
        worker.execute {
            try {
                val matrix=Matrix().apply { postRotate(90f) }
                val rotated=Bitmap.createBitmap(current,0,0,current.width,current.height,matrix,true)
                mainHandler.post {
                    if(isFinishing || isDestroyed) { rotated.recycle(); return@post }
                    source=rotated
                    currentPhotoKey=currentPhotoKey+"|rotate:"+System.currentTimeMillis()
                    previewSource=makePreview(rotated)
                    output?.takeIf { it!==current && it!==previewSource }?.recycle()
                    if(current!==previewSource) current.recycle()
                    image.setImageBitmap(previewSource)
                    label.text="Foto diputar 90°"
                    applyFilter()
                }
            } catch(e:Exception) {
                mainHandler.post { label.text="Gagal memutar foto: ${e.message}" }
            }
        }
    }

    private fun addAdjustmentControl(parent: LinearLayout, name: String, min: Float, max: Float) {
        adjustments.putIfAbsent(name, 0f)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(this).apply { text = name; textSize = 13f; setTextColor(Color.rgb(218,222,229)) }
        val value = TextView(this).apply { text = "0"; textSize = 12f; gravity = Gravity.END; setTextColor(Color.rgb(160,170,184)) }
        row.addView(title, LinearLayout.LayoutParams(0, dp(32), 1f)); row.addView(value, LinearLayout.LayoutParams(dp(54), dp(32)))
        parent.addView(row)
        val seek = SeekBar(this).apply { this.max = 200; progress = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = min + (max-min) * progress / 200f; adjustments[name] = v
                    value.text = if (name == "Exposure") "%.2f EV".format(v) else if (v > 0) "+%.0f".format(v) else "%.0f".format(v)
                    if (source != null) applyFilter()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        parent.addView(seek, LinearLayout.LayoutParams(-1, dp(38)).apply { bottomMargin = dp(5) })
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun sectionTitle(value: String) = TextView(this).apply {
        text = value
        textSize = 17f
        setTextColor(Color.WHITE)
        setTypeface(null, android.graphics.Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(8))
    }

    private fun primaryButton(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 15f
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.rgb(65,105,150))
            cornerRadius = dp(12).toFloat()
        }
        minHeight = dp(54)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        setOnClickListener { action() }
    }

    private fun secondaryButton(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 14f
        isAllCaps = false
        setTextColor(Color.rgb(220,225,232))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.rgb(48,53,61))
            cornerRadius = dp(12).toFloat()
        }
        minHeight = dp(54)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setOnClickListener { action() }
    }

    private fun choose(req:Int,type:String) {
        val i=if(req==10) Intent(Intent.ACTION_GET_CONTENT).setType(type) else Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type)
        if(req==11) {
            i.setType("*/*")
            // Keep the document picker unrestricted: XMP providers use several MIME types.
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(Intent.createChooser(i,if(req==10)"Pilih foto" else "Pilih preset"),req)
    }

    @Deprecated("Legacy picker callback for compatibility")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(resultCode!=RESULT_OK) return
        val uri=data?.data
        try {
            if(requestCode==10) {
                if(uri==null) return
                label.text="Membuka foto..."
                worker.execute {
                    try {
                        val decoded=decodeOrientedBitmap(uri)
                        mainHandler.post {
                            source?.takeIf { it!==previewSource }?.recycle()
                            previewSource?.takeIf { it!==source }?.recycle()
                            output?.takeIf { it!==source && it!==previewSource }?.recycle()
                            source=decoded
                            currentPhotoKey=uri.toString()
                            previewSource=makePreview(decoded)
                            output=null
                            image.setImageBitmap(previewSource)
                            label.text="Foto siap: ${decoded.width} × ${decoded.height}"
                            applyFilter()
                        }
                    } catch(e:Exception) {
                        mainHandler.post { label.text="Gagal membuka foto: ${e.message}" }
                    }
                }
            } else if(requestCode==11) {
                val uris=mutableListOf<Uri>()
                data?.clipData?.let { clip -> for(i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri) }
                if(uris.isEmpty() && uri!=null) uris.add(uri)
                if(uris.isEmpty()) return
                importPresets(uris)
            }
        } catch(e:Exception) { label.text="Gagal: ${e.message}" }
    }

    private fun displayName(uri:Uri):String = contentResolver.query(uri,null,null,null,null)?.use { c ->
        val ix=c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if(c.moveToFirst()&&ix>=0)c.getString(ix) else "preset_${System.currentTimeMillis()}.cube"
    } ?: "preset_${System.currentTimeMillis()}.cube"

    private fun importPresets(uris:List<Uri>) {
        var imported=0
        var failed=0
        var xmpImported=0
        var firstImportedName:String?=null
        var firstXmpName:String?=null
        val newlyAdded=mutableListOf<String>()
        val errors=mutableListOf<String>()
        uris.distinct().forEach { uri ->
            val name=displayName(uri)
            try {
                when {
                    name.endsWith(".cube",true) -> {
                        // Parse first; only add a valid LUT to the permanent app library.
                        val parsed=contentResolver.openInputStream(uri)?.use { parseCube(it) }
                            ?: error("File tidak dapat dibaca")
                        val safe=name.substringBeforeLast('.')
                            .replace(Regex("[^A-Za-z0-9._ -]"),"_").trim()
                            .ifBlank { "LUT" }
                        var target=File(userLutDir,"$safe.cube")
                        var suffix=2
                        while(target.exists()) {
                            target=File(userLutDir,"$safe ($suffix).cube")
                            suffix++
                        }
                        contentResolver.openInputStream(uri)?.use { input ->
                            target.outputStream().buffered().use { output -> input.copyTo(output) }
                        } ?: error("File tidak dapat disalin")
                        // Keep the validated LUT cached so it is immediately selectable.
                        bundledCubeCache[target.absolutePath]=parsed
                        newlyAdded.add("LUT:"+target.name)
                        if(firstImportedName==null) firstImportedName=target.name
                        imported++
                    }
                    name.endsWith(".xmp",true) -> {
                        // Validate the preset before copying it into persistent app storage.
                        val parsed=contentResolver.openInputStream(uri)?.use { parseXmp(it) }
                            ?: error("File XMP tidak dapat dibaca")
                        val safe=name.substringBeforeLast('.')
                            .replace(Regex("[^A-Za-z0-9._ -]"),"_").trim()
                            .ifBlank { "Preset XMP" }
                        var target=File(userXmpDir,"$safe.xmp")
                        var suffix=2
                        while(target.exists()) {
                            target=File(userXmpDir,"$safe ($suffix).xmp")
                            suffix++
                        }
                        contentResolver.openInputStream(uri)?.use { input ->
                            target.outputStream().buffered().use { output -> input.copyTo(output) }
                        } ?: error("File XMP tidak dapat disalin")
                        parsedXmpCache[target.absolutePath]=parsed
                        newlyAdded.add("XMP:"+target.name)
                        if(firstXmpName==null) firstXmpName=target.name
                        xmpImported++
                    }
                    name.endsWith(".dng",true) -> {
                        // DNG is a RAW/TIFF container. Import only its embedded editable XMP metadata.
                        val parsed=contentResolver.openInputStream(uri)?.use { parseDngXmp(it) }
                            ?: error("File DNG tidak dapat dibaca")
                        val safe=name.substringBeforeLast('.')
                            .replace(Regex("[^A-Za-z0-9._ -]"),"_").trim()
                            .ifBlank { "Preset DNG" }
                        var target=File(userXmpDir,"$safe (DNG).xmp")
                        var suffix=2
                        while(target.exists()) {
                            target=File(userXmpDir,"$safe (DNG $suffix).xmp")
                            suffix++
                        }
                        target.writeText(parsed.second)
                        parsedXmpCache[target.absolutePath]=parsed.first
                        newlyAdded.add("XMP:"+target.name)
                        if(firstXmpName==null) firstXmpName=target.name
                        xmpImported++
                    }
                    else -> {
                        failed++
                        errors.add("$name: format bukan .CUBE/.XMP/.DNG")
                    }
                }
            } catch(e:Exception) {
                failed++
                errors.add("$name: ${e.message ?: "gagal dibaca"}")
            }
        }
        // Rebuild the selector and automatically open the first newly imported preset.
        refreshFilterList()
        val selectedCubeIndex=firstImportedName?.let { addedName ->
            userLuts.indexOfFirst { it.name==addedName }.takeIf { it>=0 }?.let { bundledLuts.size+it }
        }
        val selectedXmpIndex=firstXmpName?.let { addedName ->
            userXmps.indexOfFirst { it.name==addedName }.takeIf { it>=0 }?.let { xmpStartIndex+it }
        }
        val selectedIndex=selectedCubeIndex ?: selectedXmpIndex
        if(selectedIndex!=null) {
            picker.setSelection(selectedIndex)
            selectedPresetPosition=selectedIndex
        }
        // Pre-generate imported preset thumbnails with the shared demo image.
        if(newlyAdded.isNotEmpty()) thumbnailWorker.execute {
            newlyAdded.forEach { entry ->
                try {
                    val isLut=entry.startsWith("LUT:")
                    val fileName=entry.substringAfter(':')
                    val position=if(isLut) bundledLuts.size+userLuts.indexOfFirst { it.name==fileName }
                        else xmpStartIndex+userXmps.indexOfFirst { it.name==fileName }
                    if(position>=0) loadOrCreatePresetThumbnail(position,filterNames().getOrNull(position) ?: fileName)?.recycle()
                } catch(_:Exception) { }
            }
        }
        label.text=buildString {
            append("$imported LUT .CUBE berhasil masuk")
            if(xmpImported>0) append("; $xmpImported preset .XMP berhasil masuk")
            if(imported+xmpImported==0) append("Tidak ada preset yang berhasil diimpor")
            if(failed>0) append("; $failed file gagal/dilewati")
            if(errors.isNotEmpty()) append(". ").append(errors.take(3).joinToString(" | "))
        }
        if(imported>0 || xmpImported>0) applyFilter()
    }

    private fun deleteSelectedUserLut() {
        val index=picker.selectedItemPosition-bundledLuts.size
        val file=userLuts.getOrNull(index) ?: return
        if(file.delete()) {
            bundledCubeCache.remove(file.absolutePath)
            refreshFilterList(0)
            label.text="LUT ${file.name} dihapus dari Library"
            applyFilter()
        } else label.text="Gagal menghapus LUT"
    }

    private fun parseCube(input:java.io.InputStream):Lut {
        var n=0
        val vals=mutableListOf<FloatArray>()
        input.bufferedReader().useLines { lines -> lines.forEach { raw ->
            val s=raw.trim()
            if(s.isEmpty()||s.startsWith("#")||s.startsWith("TITLE")||s.startsWith("DOMAIN_")) return@forEach
            if(s.startsWith("LUT_3D_SIZE")) n=s.substringAfter("LUT_3D_SIZE").trim().toInt()
            else { val a=s.split(Regex("\\s+")).take(3).mapNotNull{it.toFloatOrNull()}; if(a.size==3) vals.add(a.toFloatArray()) }
        } }
        require(n in 2..64 && vals.size>=n*n*n){"Data LUT tidak lengkap"}
        return Lut(n,vals.take(n*n*n))
    }

    private fun parseXmp(input:java.io.InputStream):Look {
        val p=XmlPullParserFactory.newInstance().newPullParser(); p.setInput(input,null)
        var contrast=0f; var saturation=0f; var temp=0f; var exposure=0f
        var e=p.eventType
        while(e!=XmlPullParser.END_DOCUMENT) {
            if(e==XmlPullParser.START_TAG) for(i in 0 until p.attributeCount) {
                val k=p.getAttributeName(i).substringAfterLast(':').lowercase()
                val v=p.getAttributeValue(i).toFloatOrNull()?:continue
                when(k){"contrast2012"->contrast=v;"saturation"->saturation=v;"temperature"->temp=v;"exposure2012"->exposure=v}
            }
            e=p.next()
        }
        return Look("XMP",1f+contrast/100f,1f+saturation/100f,(temp/100f*22+exposure*8).coerceIn(-30f,30f),0f)
    }

    private fun parseDngXmp(input:java.io.InputStream):Pair<Look,String> {
        val data=input.readBytes()
        require(data.size>=8) { "File DNG terlalu kecil" }
        val little=when {
            data[0].toInt().toChar()=='I' && data[1].toInt().toChar()=='I' -> true
            data[0].toInt().toChar()=='M' && data[1].toInt().toChar()=='M' -> false
            else -> error("Struktur TIFF/DNG tidak dikenali")
        }
        fun u16(offset:Int):Int {
            require(offset>=0 && offset+2<=data.size) { "Metadata DNG tidak lengkap" }
            val a=data[offset].toInt() and 255
            val b=data[offset+1].toInt() and 255
            return if(little) a or (b shl 8) else (a shl 8) or b
        }
        fun u32(offset:Int):Long {
            require(offset>=0 && offset+4<=data.size) { "Metadata DNG tidak lengkap" }
            val a=data[offset].toLong() and 255L
            val b=data[offset+1].toLong() and 255L
            val c=data[offset+2].toLong() and 255L
            val d=data[offset+3].toLong() and 255L
            return if(little) a or (b shl 8) or (c shl 16) or (d shl 24)
                else (a shl 24) or (b shl 16) or (c shl 8) or d
        }
        require(u16(2)==42) { "Format TIFF/DNG belum didukung" }
        val ifd=u32(4)
        require(ifd<=Int.MAX_VALUE && ifd+2<=data.size) { "Direktori metadata DNG tidak valid" }
        val start=ifd.toInt()
        val count=u16(start)
        require(count<=4096 && start.toLong()+2L+count*12L<=data.size) { "Direktori DNG rusak" }
        var packet:ByteArray?=null
        for(i in 0 until count) {
            val entry=start+2+i*12
            if(u16(entry)!=700) continue
            val type=u16(entry+2)
            val length=u32(entry+4)
            require(type==1 || type==7) { "Format metadata XMP DNG tidak didukung" }
            require(length in 1..(2L*1024L*1024L)) { "Ukuran metadata XMP DNG tidak valid" }
            val offset=if(length<=4) entry+8 else {
                val pos=u32(entry+8)
                require(pos<=Int.MAX_VALUE) { "Lokasi metadata DNG tidak valid" }
                pos.toInt()
            }
            require(offset>=0 && offset.toLong()+length<=data.size) { "Metadata XMP DNG terpotong" }
            packet=data.copyOfRange(offset,offset+length.toInt())
            break
        }
        val xmp=packet ?: error("DNG ini tidak memiliki metadata preset XMP")
        val xml=xmp.toString(Charsets.UTF_8).trim().trim('\u0000')
        require(xml.contains("<") && xml.contains("xmp",true)) { "Metadata XMP tidak valid" }
        val parsed=parseXmp(xml.byteInputStream())
        val hasSettings=Regex("(?i)(crs:|Contrast2012|Saturation|Exposure2012|Temperature|Tint|Highlights2012|Shadows2012|Whites2012|Blacks2012)")
            .containsMatchIn(xml)
        require(hasSettings) { "XMP DNG tidak berisi pengaturan edit yang dikenali" }
        return parsed to xml
    }

    private fun decodeOrientedBitmap(uri:Uri):Bitmap {
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,bounds) }
        require(bounds.outWidth>0 && bounds.outHeight>0) { "File foto tidak valid" }
        var sample=1
        while(bounds.outWidth/sample>2400 || bounds.outHeight/sample>2400) sample*=2
        val opts=BitmapFactory.Options().apply { inSampleSize=sample; inPreferredConfig=Bitmap.Config.ARGB_8888 }
        val decoded=contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,opts) }
            ?: error("Tidak dapat membaca foto")
        val orientation=contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL
        val w=decoded.width.toFloat(); val h=decoded.height.toFloat()
        val values=when(orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> floatArrayOf(-1f,0f,w, 0f,1f,0f, 0f,0f,1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> floatArrayOf(-1f,0f,w, 0f,-1f,h, 0f,0f,1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> floatArrayOf(1f,0f,0f, 0f,-1f,h, 0f,0f,1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> floatArrayOf(0f,1f,0f, 1f,0f,0f, 0f,0f,1f)
            ExifInterface.ORIENTATION_ROTATE_90 -> floatArrayOf(0f,-1f,h, 1f,0f,0f, 0f,0f,1f)
            ExifInterface.ORIENTATION_TRANSVERSE -> floatArrayOf(0f,-1f,h, -1f,0f,w, 0f,0f,1f)
            ExifInterface.ORIENTATION_ROTATE_270 -> floatArrayOf(0f,1f,0f, -1f,0f,w, 0f,0f,1f)
            else -> null
        }
        if(values==null) return decoded
        val matrix=Matrix().apply { setValues(values) }
        val fixed=Bitmap.createBitmap(decoded,0,0,decoded.width,decoded.height,matrix,true)
        if(fixed!==decoded) decoded.recycle()
        return fixed
    }

    private fun makePreview(src:Bitmap):Bitmap {
        val maxSide=1200
        val largest=maxOf(src.width,src.height)
        if(largest<=maxSide) return src
        val ratio=maxSide.toFloat()/largest
        return Bitmap.createScaledBitmap(src,(src.width*ratio).toInt().coerceAtLeast(1),
            (src.height*ratio).toInt().coerceAtLeast(1),true)
    }

    private fun selectedLook(pos:Int):Look {
        if(pos>=xmpStartIndex) {
            val file=userXmps.getOrNull(pos-xmpStartIndex) ?: return neutralLook
            return parsedXmpCache.getOrPut(file.absolutePath) {
                file.inputStream().use { parseXmp(it) }
            }
        }
        return neutralLook
    }

    private fun selectedLut(pos:Int):Lut? {
        val index=pos
        return when {
            index in bundledLuts.indices -> bundledCubeCache.getOrPut(bundledLuts[index]) {
                assets.open(bundledLuts[index]).use { parseCube(it) }
            }
            index in bundledLuts.size until bundledLuts.size+userLuts.size -> {
                val file=userLuts[index-bundledLuts.size]
                bundledCubeCache.getOrPut(file.absolutePath) { file.inputStream().use { parseCube(it) } }
            }
            else -> null
        }
    }

    private fun render(src:Bitmap,pos:Int,amount:Float,expectedToken:Int?=null):Bitmap {
        val look=selectedLook(pos)
        val lut=selectedLut(pos)
        fun adj(name: String) = adjustments[name] ?: 0f
        val exposureGain = Math.pow(2.0, adj("Exposure").toDouble()).toFloat()
        val brightness = adj("Brightness") * 1.15f
        val contrast = 1f + adj("Contrast") / 100f
        val saturation = 1f + adj("Saturation") / 100f
        val temperature = adj("Temperature") * 0.55f
        val tint = adj("Tint") * 0.35f
        val highlights = adj("Highlights") / 100f
        val shadows = adj("Shadows") / 100f
        val whites = adj("Whites") / 100f
        val blacks = adj("Blacks") / 100f
        val vibrance = adj("Vibrance") / 100f
        val texture = adj("Texture") / 100f
        val clarity = adj("Clarity") / 100f
        val dehaze = adj("Dehaze") / 100f
        val vignette = adj("Vignette") / 100f
        val grain = adj("Grain") / 100f
        val fade = adj("Fade") / 100f
        val sharpening=adj("Sharpening")/100f
        val noiseReduction=adj("Noise Reduction")/100f
        val lensShading=adj("Lens Shading")/100f
        val caReduction=adj("CA Reduction")/100f
        val w=src.width; val h=src.height
        val pixels=IntArray(w*h)
        src.getPixels(pixels,0,w,0,0,w,h)
        val originalPixels=pixels.copyOf()
        for(i in pixels.indices) {
            if(expectedToken!=null && (i and 16383)==0 && expectedToken!=renderToken.get())
                throw java.util.concurrent.CancellationException("Preview diperbarui")
            val c=originalPixels[i]
            val x=i%w; val y=i/w
            fun channelAt(xx:Int,yy:Int,channel:Int):Float {
                val q=originalPixels[yy.coerceIn(0,h-1)*w+xx.coerceIn(0,w-1)]
                return when(channel) { 0->Color.red(q).toFloat(); 1->Color.green(q).toFloat(); else->Color.blue(q).toFloat() }
            }
            val r=Color.red(c).toFloat(); val g=Color.green(c).toFloat(); val b=Color.blue(c).toFloat()
            val localR=(channelAt(x-1,y,0)+channelAt(x+1,y,0)+channelAt(x,y-1,0)+channelAt(x,y+1,0))*0.25f
            val localG=(channelAt(x-1,y,1)+channelAt(x+1,y,1)+channelAt(x,y-1,1)+channelAt(x,y+1,1))*0.25f
            val localB=(channelAt(x-1,y,2)+channelAt(x+1,y,2)+channelAt(x,y-1,2)+channelAt(x,y+1,2))*0.25f
            val detailR=(r+(r-localR)*sharpening*1.4f)*(1f-noiseReduction*0.18f)+localR*noiseReduction*0.18f
            val detailG=(g+(g-localG)*sharpening*1.4f)*(1f-noiseReduction*0.18f)+localG*noiseReduction*0.18f
            val detailB=(b+(b-localB)*sharpening*1.4f)*(1f-noiseReduction*0.18f)+localB*noiseReduction*0.18f
            val correctedR=detailR*(1f-caReduction*0.05f)+channelAt(x-1,y,0)*caReduction*0.05f
            val correctedB=detailB*(1f-caReduction*0.05f)+channelAt(x+1,y,2)*caReduction*0.05f
            val rgb=lut?.let { l ->
                val n=l.size
                val ri=(r/255f*(n-1)).toInt().coerceIn(0,n-1)
                val gi=(g/255f*(n-1)).toInt().coerceIn(0,n-1)
                val bi=(b/255f*(n-1)).toInt().coerceIn(0,n-1)
                l.rgb[bi*n*n+gi*n+ri]
            }
            val gray=.299f*r+.587f*g+.114f*b
            val nr=rgb?.get(0)?.times(255f) ?: ((gray+(r-gray)*look.saturation-128)*look.contrast+128+look.warmth)
            val ng=rgb?.get(1)?.times(255f) ?: ((gray+(g-gray)*look.saturation-128)*look.contrast+128)
            val nb=rgb?.get(2)?.times(255f) ?: ((gray+(b-gray)*look.saturation-128)*look.contrast+128-look.warmth)
            fun tone(v: Float): Float {
                val exposed = v * exposureGain + brightness
                val lum = (exposed / 255f).coerceIn(0f, 1f)
                val shaped = exposed + highlights * 70f * lum * lum + shadows * 65f * (1f-lum) * (1f-lum) + whites * 55f * lum * lum * lum + blacks * 45f * (1f-lum) * (1f-lum) * (1f-lum)
                val microContrast = 1f + clarity * 0.22f + texture * 0.12f
                val hazeContrast = 1f + dehaze * 0.32f
                return (((shaped-128f)*contrast*microContrast*hazeContrast+128f) - dehaze*18f).coerceIn(0f,255f)
            }
            val satBoost = (1f + vibrance * (1f - kotlin.math.abs(gray/127.5f-1f))).coerceIn(0f,2f)
            val tr=tone(nr)+temperature+tint
            val tg=tone(ng)-tint*0.35f
            val tb=tone(nb)-temperature
            val lum=.299f*tr+.587f*tg+.114f*tb
            val sat=saturation*satBoost
            val f=(look.fade+fade*0.0035f).coerceIn(-0.3f,0.5f)
            val px=(i%w).toFloat()/w.coerceAtLeast(1)-0.5f
            val py=(i/w).toFloat()/h.coerceAtLeast(1)-0.5f
            val radial=(px*px+py*py)*3.2f
            val vignetteFactor=(1f-vignette*radial).coerceIn(0.35f,1.6f)
            val lensFactor=(1f+lensShading*radial*0.12f).coerceIn(1f,1.35f)
            val noise=(((i*1103515245L+12345L) ushr 16).toInt() and 255)/127.5f-1f
            val grainNoise=noise*grain*13f
            fun mix(a:Float,z:Float)=((a+(z-a)*amount).coerceIn(0f,255f)).toInt()
            pixels[i]=Color.argb(Color.alpha(c),
                mix(r,((lum+(correctedR-lum)*sat)*(1-f)+128*f)*vignetteFactor*lensFactor+grainNoise),
                mix(g,((lum+(detailG-lum)*sat)*(1-f)+128*f)*vignetteFactor*lensFactor+grainNoise),
                mix(b,((lum+(correctedB-lum)*sat)*(1-f)+128*f)*vignetteFactor*lensFactor+grainNoise))
        }
        return Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).apply { setPixels(pixels,0,w,0,0,w,h) }
    }

    private fun applyFilter() {
        val src=source?:return
        val pos=selectedPresetPosition
        val amount=strength.progress/100f
        val ticket=renderToken.incrementAndGet()
        label.text="Memproses preview..."
        val preview=previewSource?:makePreview(src)
        worker.execute {
            try {
                val result=render(preview,pos,amount,ticket)
                mainHandler.post {
                    if(ticket==renderToken.get()) {
                        output?.takeIf { it!==source }?.recycle()
                        output=result
                        image.setImageBitmap(result)
                        label.text="Preview siap"
                    } else result.recycle()
                }
            } catch(e:Exception) {
                mainHandler.post { if(ticket==renderToken.get()) label.text="Filter gagal: ${e.message}" }
            }
        }
    }

    private fun save() {
        val src=source
        if(src==null){label.text="Pilih foto dahulu";return}
        if(saving)return
        saving=true
        val pos=selectedPresetPosition
        val amount=strength.progress/100f
        label.text="Menyimpan foto kualitas penuh..."
        worker.execute {
            var uri:Uri?=null
            try {
                val bmp=render(src,pos,amount)
                val values=ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME,"PhotoFilter_${System.currentTimeMillis()}.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/PhotoFilterStudio")
                }
                uri=contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)
                    ?: error("Gagal membuat file")
                val written=contentResolver.openOutputStream(uri!!)?.use { bmp.compress(Bitmap.CompressFormat.JPEG,95,it) } ?: false
                bmp.recycle()
                if(!written) error("Gagal menulis JPG")
                mainHandler.post { saving=false; label.text="Berhasil disimpan: Pictures/PhotoFilterStudio" }
            } catch(e:Exception) {
                uri?.let { contentResolver.delete(it,null,null) }
                mainHandler.post { saving=false; label.text="Gagal menyimpan: ${e.message}" }
            }
        }
    }

    @Deprecated("Back navigation compatibility")
    override fun onBackPressed() {
        if(showingPresetPage) {
            showingPresetPage=false
            galleryToken.incrementAndGet()
            setContentView(editorRoot)
        } else super.onBackPressed()
    }

    override fun onDestroy() {
        renderToken.incrementAndGet()
        worker.shutdown()
        thumbnailWorker.shutdownNow()
        super.onDestroy()
    }
}