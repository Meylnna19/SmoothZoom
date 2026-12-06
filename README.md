# SmoothZoom

Modul LSPosed untuk **Xiaomi Mi Camera 6.0.001240.1 (HyperOS 3)** — bikin pindah lensa 0.6x ↔ 1x jadi animasi halus (glide), bukan loncat. Plus EIS di 1080p 60fps, ShootSteady 60fps, dan watermark Leica custom.

> **Catatan:** Ini di-upload apa adanya untuk arsip, bukan rilis resmi yang dipromosikan. Sudah dites jalan di Redmi Note 10 Pro (sweet) HyperOS 3 port. Hanya dijamin untuk Mi Camera **6.0.001240.1** — versi kamera lain kemungkinan besar tidak jalan karena hook-nya spesifik ke versi itu.

LSPosed module for **Xiaomi Mi Camera 6.0.001240.1 (HyperOS 3)** — smooth animated 0.6x ↔ 1x lens switching instead of an instant jump. Plus EIS at 1080p 60fps, ShootSteady at 60fps, and a custom Leica watermark.

> **Note:** Uploaded as-is for archiving, not a promoted official release. Tested working on Redmi Note 10 Pro (sweet), HyperOS 3 port. Only guaranteed for Mi Camera **6.0.001240.1** — other camera versions most likely won't work, the hooks are version-specific.

## Fitur / Features

- **Animasi zoom halus** — pencet pil 0.6x / 1x / 2x / 3.2x / 5x di mode Foto dan Video (saat tidak merekam) jadi glide ~300ms, bukan loncat.
- **Kecepatan + kurva bisa diatur** — aplikasi pengaturan SmoothZoom: slider kecepatan (100–1000ms), grafik kurva cubic-bezier yang bisa di-drag, preset (Linear / Awal Lambat / Akhir Lambat / Halus Ganda / Lembut), tombol Terapkan, dan demo.
- **EIS di 1080p 60fps** — paksa EIS nyala di Video 1080p60 (lensa wide saja), ada toggle di pengaturan (default ON). Hardware-nya sanggup, tapi stock Mi Camera mematikan EIS di 1080p60.
- **ShootSteady 60fps** — paksa ShootSteady (super EIS) jalan di Video 1080p60, bukan mentok 30fps. Ada toggle di pengaturan (default OFF, eksperimental). Sudah dites jalan di Redmi Note 10 Pro: 1080x1920 @ 60fps dengan ShootSteady nyala.
- **Blokir ultrawide di 1080p60** — lensa ultrawide (Sony IMX355) mentok di 1080p30, jadi pil 0.6x diblokir saat 1080p60.
- **Watermark Leica custom** — ganti nama perangkat di watermark Leica, ketik bebas (nama muncul kalau watermark kamera diaktifkan di pengaturan kamera).
- **UI biru ala Furina**, bahasa Indonesia + Inggris.

## Syarat / Requirements

- HP Xiaomi/Redmi dengan **Mi Camera 6.0.001240.1** (HyperOS 3). Cek di Info aplikasi kamera.
- Root + **LSPosed** (API 102, mis. LSPosed modern / Zygisk Next).
- Android 8.0+ (minSdk 26).

## Instalasi / Install

1. Download `SmoothZoom.apk` dari [Releases](../../releases) (v1.12).
2. Uninstall versi SmoothZoom lama dulu (kalau ada).
3. Install APK, aktifkan di LSPosed (scope `com.android.camera` sudah terisi), **reboot**.
4. Buka aplikasi **SmoothZoom** sekali, tap **Terapkan** (ini menulis `settings.json` supaya pengaturan terbaca kamera; kalau diminta, beri izin "Akses semua file").
5. Buka kamera — harus muncul toast `SmoothZoom loaded` sekali saja.

## Batasan yang diketahui / Known limitations

- **Video 1080p30, pindah 1x → 0.6x tidak jalan.** Pindah lensa butuh restart modul kamera + blur, dan di jalur Video 1080p30 restart itu ke-block. (0.6x → 1x dan mode Foto jalan.)
- **Glide 1x → 0.6x tidak akan pernah halus.** Lensa wide tidak bisa menampilkan di bawah 1.0x, jadi ke 0.6x pasti ada cut/blur. Glide yang mulus butuh SAT di HAL kamera, dan ROM ini tidak punya.
- **Saat merekam Video, pil zoom hilang** (cuma pil yang aktif, mis. 1x, yang tampil) dan zoom jadi slide/dial saja (digital zoom di lensa wide). Pindah lensa saat merekam akan merusak rekaman, jadi memang diblokir.
- **1080p60 tidak ada 0.6x.** Ultrawide mentok 1080p30 (batas hardware/HAL), jadi di 1080p60 tidak ada pindah lensa sama sekali.
- **EIS 1080p60 hanya lensa wide.**

## Build dari source / Build from source

Tanpa Gradle, pakai `build.sh` (javac + d8 + aapt2 + zipalign + apksigner dari Android SDK):

```bash
bash build.sh
```

Yang dibutuhkan (tidak ikut di repo ini):

- **Android SDK** — ubah path `SDK` di `build.sh` ke lokasi SDK kamu (butuh `android.jar` API 34 dan build-tools yang berisi `aapt2`, `d8`, `zipalign`, `apksigner`).
- **libxposed API 102** — download `api-102.0.0.aar` dari [libxposed releases](https://github.com/libxposed/api/releases), taruh di `libxposed/` (bersama `classes.jar` hasil ekstrak dari AAR, atau biarkan `build.sh` mengekstraknya).
- **Ikon launcher** — taruh `ic_launcher.png` kamu sendiri di `res/mipmap-mdpi/`, `res/mipmap-hdpi/`, `res/mipmap-xhdpi/`, `res/mipmap-xxhdpi/`, `res/mipmap-xxxhdpi/` (ikon di repo asli adalah gambar Furina, tidak disertakan).
- `debug.keystore` dibuat otomatis oleh `build.sh` kalau belum ada (password `android`).

Struktur repo:

```
AndroidManifest.xml
build.sh
META-INF/xposed/          # java_init.list, module.prop, scope.list
src/com/smoothzoom/       # Hook.java, SettingsActivity.java, SettingsStore.java, SettingsProvider.java, BezierGraphView.java
res/mipmap-*/             # ikon launcher (sediakan sendiri, lihat di atas)
```

## Kredit / Credits

By **sukiAI & iNayy**. Dibagikan gratis — boleh dipakai dan disebar, kredit harus tetap ada, jangan diperjualbelikan.

Shared for free — free to use and share, credits must stay, do not sell.
