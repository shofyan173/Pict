# Photo Filter Studio

Aplikasi Android native Kotlin untuk pengeditan foto offline.

## Fitur
- Editor foto offline dengan tampilan gelap terinspirasi alur kerja Lightroom Mobile.
- Preset menggunakan LUT bawaan serta preset LUT/XMP yang diimpor pengguna; preset Aesthetic 1–500 telah dihapus.
- Thumbnail preset dirender dari foto yang sedang diedit dan cache dipisahkan per foto.
- Panel editor bergaya Lightroom: Light, Color, Color Mix, Effects, Detail, dan Optics. Beberapa panel lanjutan masih berupa kerangka UI dan belum memiliki kontrol pemrosesan.
- Panel Color: Temperature, Tint, Saturation, Vibrance, dan Fade.
- Impor LUT `.cube`, preset `.xmp`, dan ekstraksi metadata XMP dari `.dng` yang kompatibel.
- Intensitas look, preview, dan ekspor JPG kualitas tinggi.
- Pemrosesan preview dan ekspor berjalan di worker thread; file asli tidak ditimpa.

## Video editor
Fitur edit video dinonaktifkan dan dikeluarkan dari navigasi serta manifest untuk sementara karena masih memiliki bug. Fokus rilis ini hanya editor foto.

## Build APK
GitHub Actions: **Android APK Build**. APK debug diunggah sebagai artifact setelah build berhasil.

## Catatan kompatibilitas
XMP kompleks seperti masking, kurva, profil kamera, dan calibration belum seluruhnya didukung. LUT CUBE memakai interpolasi nearest-neighbor pada versi ini. LUT bawaan diunduh saat proses build dan tersedia offline setelah APK terpasang.


## Editor 1.3.0
- Rebuilt the photo editor workspace with a dark, Lightroom-inspired layout.
- Photo preview is the main canvas; editing controls are grouped into Light, Color, and Effects.
- Bottom navigation includes Edit, Preset selection, and 90-degree rotation.
- Long-press the preview to compare with the original photo.
- Video editing remains excluded while the photo workflow is stabilized.
- Existing look filters, imported CUBE/XMP presets, and JPG export are retained.
