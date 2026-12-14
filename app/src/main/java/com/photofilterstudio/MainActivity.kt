package com.photofilterstudio

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.widget.*
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

data class Look(val name:String, val contrast:Float, val saturation:Float, val warmth:Float, val fade:Float)
data class Lut(val size:Int, val rgb:List<FloatArray>)

class MainActivity : Activity() {
    private lateinit var image:ImageView
    private lateinit var label:TextView
    private lateinit var picker:Spinner
    private lateinit var strength:SeekBar
    private var source:Bitmap?=null
    private var output:Bitmap?=null
    private var cube:Lut?=null
    private var xmp:Look?=null
    private val looks:List<Look> by lazy { (0 until 500).map { i ->
        Look("Aesthetic %03d".format(i+1), .82f+(i%9)*.045f, .55f+(i%13)*.065f,
            ((i*7)%31-15)*1.1f, (i%8)*.012f)
    } }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(16,16,16,16); setBackgroundColor(Color.rgb(18,20,27)) }
        root.addView(TextView(this).apply { text="PHOTO FILTER STUDIO"; textSize=21f; setTextColor(Color.WHITE); gravity=Gravity.CENTER; setPadding(0,8,0,12) })
        image=ImageView(this).apply { scaleType=ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.rgb(35,38,46)) }
        root.addView(image,LinearLayout.LayoutParams(-1,0,1f))
        label=TextView(this).apply { setTextColor(Color.LTGRAY); text="Pilih foto untuk memulai"; setPadding(0,10,0,6) }
        root.addView(label)
        val row=LinearLayout(this)
        row.addView(btn("Pilih Foto"){choose(10,"image/*")},LinearLayout.LayoutParams(0,48,1f))
        row.addView(btn("Impor .CUBE/.XMP"){choose(11,"*/*")},LinearLayout.LayoutParams(0,48,1f))
        root.addView(row)
        picker=Spinner(this)
        picker.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,looks.map{it.name}+"Preset pribadi")
        picker.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(p:android.widget.AdapterView<*>?) {}
            override fun onItemSelected(p:android.widget.AdapterView<*>?,v:android.view.View?,pos:Int,id:Long){applyFilter()}
        }
        root.addView(picker)
        root.addView(TextView(this).apply { text="Intensitas filter"; setTextColor(Color.WHITE) })
        strength=SeekBar(this).apply { max=100; progress=100; setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(s:SeekBar?,v:Int,u:Boolean){applyFilter()}
            override fun onStartTrackingTouch(s:SeekBar?){}
            override fun onStopTrackingTouch(s:SeekBar?){}
        }) }
        root.addView(strength)
        val bottom=LinearLayout(this)
        bottom.addView(btn("Asli"){source?.let{image.setImageBitmap(it);label.text="Foto asli"}},LinearLayout.LayoutParams(0,48,1f))
        bottom.addView(btn("Simpan JPG"){save()},LinearLayout.LayoutParams(0,48,1f))
        root.addView(bottom)
        setContentView(root)
    }

    private fun btn(t:String, action:()->Unit)=Button(this).apply{ text=t; isAllCaps=false; textSize=12f; setOnClickListener{action()} }
    private fun choose(req:Int,type:String) {
        val i=if(req==10) Intent(Intent.ACTION_GET_CONTENT).setType(type) else Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type)
        if(req==11) i.putExtra(Intent.EXTRA_MIME_TYPES,arrayOf("text/plain","application/octet-stream","application/xml","text/xml"))
        startActivityForResult(Intent.createChooser(i,if(req==10)"Pilih foto" else "Pilih preset"),req)
    }

    @Deprecated("Legacy picker callback for compatibility")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(resultCode!=RESULT_OK) return
        val uri=data?.data?:return
        try {
            if(requestCode==10) {
                contentResolver.openInputStream(uri)?.use { source=BitmapFactory.decodeStream(it) }
                source?.let { image.setImageBitmap(it); label.text="Foto: " + it.width + " × " + it.height; applyFilter() }
            } else if(requestCode==11) importPreset(uri)
        } catch(e:Exception) { label.text="Gagal: ${e.message}" }
    }

    private fun importPreset(uri:Uri) {
        val name=contentResolver.query(uri,null,null,null,null)?.use { c ->
            val ix=c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if(c.moveToFirst()&&ix>=0)c.getString(ix) else ""
        } ?: ""
        contentResolver.openInputStream(uri)?.use { stream ->
            if(name.endsWith(".cube",true)) { cube=parseCube(stream); xmp=null; label.text="Preset CUBE dimuat" }
            else if(name.endsWith(".xmp",true)) { xmp=parseXmp(stream); cube=null; label.text="Preset XMP dibaca (parameter dasar)" }
            else error("Pilih file .cube atau .xmp")
        }
        picker.setSelection(looks.size)
        applyFilter()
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

    private fun applyFilter() {
        val src=source?:return
        val amount=strength.progress/100f
        val pos=picker.selectedItemPosition
        val look=if(pos>=looks.size) xmp?:looks[0] else looks.getOrElse(pos){looks[0]}
        val lut=if(pos>=looks.size) cube else null
        val dst=Bitmap.createBitmap(src.width,src.height,Bitmap.Config.ARGB_8888)
        val row=IntArray(src.width)
        for(y in 0 until src.height) {
            src.getPixels(row,0,src.width,0,y,src.width,1)
            for(x in row.indices) {
                val c=row[x]; val r=Color.red(c).toFloat(); val g=Color.green(c).toFloat(); val b=Color.blue(c).toFloat()
                val rgb=lut?.let { l ->
                    val n=l.size
                    val ri=(r/255f*(n-1)).toInt().coerceIn(0,n-1); val gi=(g/255f*(n-1)).toInt().coerceIn(0,n-1); val bi=(b/255f*(n-1)).toInt().coerceIn(0,n-1)
                    l.rgb[bi*n*n+gi*n+ri]
                }
                val gray=.299f*r+.587f*g+.114f*b
                val sat=look.saturation
                val nr0=rgb?.get(0)?.times(255f) ?: ((gray+(r-gray)*sat-128)*look.contrast+128+look.warmth)
                val ng0=rgb?.get(1)?.times(255f) ?: ((gray+(g-gray)*sat-128)*look.contrast+128)
                val nb0=rgb?.get(2)?.times(255f) ?: ((gray+(b-gray)*sat-128)*look.contrast+128-look.warmth)
                val f=look.fade
                fun mix(a:Float,z:Float)=((a+(z-a)*amount).coerceIn(0f,255f)).toInt()
                row[x]=Color.argb(Color.alpha(c),mix(r,nr0*(1-f)+255*f),mix(g,ng0*(1-f)+255*f),mix(b,nb0*(1-f)+255*f))
            }
            dst.setPixels(row,0,src.width,0,y,src.width,1)
        }
        output=dst; image.setImageBitmap(dst); label.text="Preview diterapkan"
    }

    private fun save() {
        val bmp=output?:source
        if(bmp==null){label.text="Pilih foto dahulu";return}
        try {
            val values=ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME,"PhotoFilter_${System.currentTimeMillis()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/PhotoFilterStudio")
            }
            val uri=contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)?:error("Gagal membuat file")
            contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG,95,it) }
            label.text="Tersimpan di Pictures/PhotoFilterStudio"
        } catch(e:Exception){label.text="Gagal menyimpan: ${e.message}"}
    }
}