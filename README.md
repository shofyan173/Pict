# Photo Filter Studio

Aplikasi Android native Kotlin untuk pengeditan foto offline.

## Fitur prototipe
- Pilih foto dari galeri.
- 500 variasi filter parametrik bawaan, dibuat oleh mesin aplikasi (bukan 500 paket preset pihak ketiga).
- Slider intensitas dan preview foto.
- Impor preset LUT `.cube`.
- Impor preset Lightroom `.xmp` untuk subset parameter dasar yang didukung.
- Simpan hasil JPG ke Pictures/PhotoFilterStudio.

## Build APK
Workflow GitHub Actions tersedia pada `.github/workflows/android.yml`. Buka tab Actions lalu jalankan **Android APK Build**. APK debug akan tersedia sebagai artifact.

## Batasan prototipe
XMP Lightroom kompleks (kurva, profil kamera, masking, calibration, dan parameter proprietary) belum direplikasi penuh. LUT CUBE memakai interpolasi nearest-neighbor pada versi ini. Pemrosesan foto resolusi besar dan ekspor PNG belum dioptimalkan/ditambahkan. Belum layak disebut rilis produksi sebelum pengujian perangkat nyata.