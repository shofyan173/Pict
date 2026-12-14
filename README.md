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

## Bundled third-party filters
The Android build workflow downloads and bundles 88 additional redistributable .cube LUTs for offline use:
- 64 LUT Archive looks (MIT)
- 16 Clipabay looks (CC0-1.0)
- 8 Lightframes looks (CC0-1.0)

The app lists these separately from the 500 generated styles. Original source and license information is included in the APK at `assets/luts/THIRD_PARTY_LICENSES.txt`. The build requires network access to retrieve these packs; the installed app can use the bundled LUTs offline.
