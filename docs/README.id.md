# App Isolation Tools

[![GitHub stars](https://img.shields.io/github/stars/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=e0a500&label=stars)](https://github.com/Android-Mods-Tools/AppIsolationTools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/Android-Mods-Tools/AppIsolationTools/total?style=flat-square&color=007ec6)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases)
[![GitHub release](https://img.shields.io/github/v/release/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=2da44e)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases/latest)
![Android 15–17](https://img.shields.io/badge/Android-15%E2%80%9317-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · Bahasa Indonesia · [Türkçe](README.tr.md) · [Español](README.es.md)

App Isolation Tools adalah aplikasi pengelola Android **khusus untuk root sementara dengan bootloader terkunci (Locked Bootloader)**. Aplikasi ini memungkinkan Anda mengonfigurasi isolasi per aplikasi, memeriksa apakah mesin sedang berjalan, serta memantau mount pada proses aplikasi target.

## Cara mendapatkan aplikasi

Unduh APK rilis dari [GitHub Releases](https://github.com/Android-Mods-Tools/AppIsolationTools/releases) atau pilih **App Isolation Tools** di [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager).

APK rilis menyertakan dua komponen yang dibangun dari [commit mesin `6f0d4e9`](https://github.com/Android-Mods-Tools/app-isolation-engine/commit/6f0d4e94adccab19d9f06a28528bc2d31b8c02cd). Anda dapat memasang dan memperbarui keduanya langsung dari pengelola tanpa perlu membangunnya sendiri:

- Mesin OnyxZygisk v1.09 yang dimodifikasi (`v1.09-isolation.1`)
- Modul pendamping `app_isolation_zn` untuk Zygisk Next (v1.1.0, ditampilkan sebagai `1.1.0-6f0d4e9`)

## Persyaratan dan batasan

- Android 15 / 16 / 17 (API 35 atau lebih baru), ARM64. Termasuk arrows M08 yang menjalankan Android 16.
- Memerlukan Zygisk Next atau OnyxZygisk v1.09. OnyxZygisk diprioritaskan jika keduanya aktif.
- Pengelola ini menangani aplikasi milik pengguna utama perangkat (user 0).

**Perangkat dengan bootloader terbuka (BLU) tidak didukung.** Melalui [Android Key Attestation](https://source.android.com/docs/security/features/keystore/attestation) berbasis perangkat keras, pihak pemeriksa dapat mengidentifikasi bootloader yang terbuka dari kolom `deviceLocked` dan `verifiedBootState` pada `RootOfTrust`. Isolasi mount maupun modul tidak dapat mengubah atestasi ini.

Bahkan pada perangkat dengan bootloader terkunci, tidak ada jaminan bahwa isolasi akan menghapus seluruh jejak root atau membuat pemeriksaan aplikasi tertentu pasti lolos.

## Cara kerja isolasi

- **Isolasi mount.** Pada kedua backend, `StrictClean` mencakup mount OverlayFS dari Hybrid Mount di `/system/lib64` dan `/vendor/lib64`, serta mount yang teridentifikasi terkait root di bawah `/adb/*`. Mekanisme ini menelusuri relasi `parent_id` untuk melepas mount anak sebelum induknya, menjalankan hingga tiga kali lintasan, lalu memindai ulang untuk memastikan tidak ada target yang tersisa.
- **Pemuatan modul.** Mesin OnyxZygisk yang dimodifikasi melewati pemuatan modul Classic dan FN baik pada proses reguler maupun proses terisolasi dari aplikasi yang dipilih. Pada Zygisk Next, modul pendamping mengisolasi mount.
- **Perlindungan jalur opsional.** Pada sistem TempRoot yang kompatibel, Anda dapat menggunakan SUSFS berbasis LKM untuk menyembunyikan jalur milik alat ini sendiri.

APK target beserta pemeriksaannya tetap utuh. Alat ini tidak melakukan hook pada fungsi Java, JNI, atau native milik aplikasi target maupun mengganti hasil pemeriksaan. Pengelola tidak memiliki izin `INTERNET` maupun layanan latar belakang permanen.

## Perbandingan backend

| Backend | Cara kerja | Cakupan dan catatan |
| --- | --- | --- |
| OnyxZygisk v1.09 modifikasi | Mesin mengontrol pemuatan modul dan `StrictClean`. | Mencakup proses reguler dan proses terisolasi dari aplikasi yang dipilih. Setelan aplikasi lain tetap tidak berubah. |
| Zygisk Next asli dengan pendamping | `app_isolation_zn` menerapkan `StrictClean` sesuai `policy.v1`. | Mencakup aplikasi yang dipilih. Modul Zygisk lain tetap dapat dimuat bergantung pada setelannya masing-masing. |
| Zygisk Next asli dengan integrasi KernelSU | Pemberlakuan DenyList dan isolasi mount KernelSU memiliki cakupan yang berbeda. | Isolasi mount KernelSU memengaruhi semua aplikasi non-root yang mengaktifkan **Lepas mount modul** di KernelSU. Aplikasi yang tidak dipilih pun dapat kehilangan akses ke driver GPU atau modul audio. |

**Integrasi mount KernelSU bersifat hanya-baca di pengelola.** Pengelola tidak mendaftarkan atau menghapus pendaftaran mount. Tab **Diagnostik** menampilkan setelan `memory_type`, `linker`, dan DenyList dari Zygisk Next beserta jumlah sinkronisasi KernelSU pada boot saat ini. Angka tersebut hanya mencatat pendaftaran mount dan tidak dapat membuktikan apakah aplikasi tertentu berhasil diisolasi atau modul mana saja yang dimuat.

Tidak ada tolok ukur perbandingan waktu mulai atau penggunaan memori pada konfigurasi perangkat, aplikasi, dan modul yang sama. Tabel di atas menjelaskan perbedaan cakupan dan tidak mengklaim keunggulan performa atau tingkat pemblokiran yang dijamin.

## Penyiapan awal

Buka pengelola, berikan akses root, lalu periksa backend dan versi yang terdeteksi di **Diagnostik**.

Jika pengelola tidak dapat memastikan akses root, aplikasi akan menampilkan **Akses root tidak tersedia** sebagai pengganti pesan galat `su` mentah. Berikan izin superuser untuk App Isolation Tools di pengelola root Anda (seperti KernelSU), lalu ketuk **Periksa lagi**.

### Zygisk Next

Instal Zygisk Next secara terpisah. Pada tab **Aplikasi**, pilih **Instal modul bawaan** di bawah **Mesin sistem**. Setelah terpasang, simpan pekerjaan Anda, ketuk **Mulai ulang sekarang** di bagian atas layar, lalu konfirmasi mulai ulang perangkat.

Pemberlakuan DenyList mencegah modul pendamping dimuat di aplikasi yang terdaftar. Jika kartu peringatan bentrokan muncul, Anda dapat memilih **Beralih ke lepas mount saja (just_umount)** pada kartu tersebut. **Perubahan ini memengaruhi seluruh DenyList.**

### OnyxZygisk v1.09

Pilih **Siapkan pembaruan mesin** untuk mencadangkan file saat ini dan menyiapkan mesin yang kompatibel. Simpan pekerjaan Anda, pilih **Aktifkan mesin · Soft restart**, lalu konfirmasi. Tindakan ini memuat ulang daemon dan kerangka kerja Android secara bersamaan sehingga aplikasi yang sedang berjalan akan ditutup.

Pengelola juga mengenali mesin yang di-flash langsung sebagai sudah disiapkan apabila hash SHA-256 file modul dan file runtime cocok dengan salinan bawaan. Memasang mesin secara langsung tidak membuat cadangan pemulihan di pengelola.

## Memilih aplikasi target

1. Ketuk **Pilih aplikasi target** untuk membuka pemilih layar penuh. Cari berdasarkan nama aplikasi atau nama paket, lalu saring menurut **Aplikasi pengguna**, **Diisolasi**, atau **Semua**. **Semua** menampilkan kandidat aplikasi yang diizinkan Android untuk dilihat oleh pengelola.
2. Ketuk salah satu aplikasi untuk kembali ke pengelola. Sekadar memilih aplikasi tidak mengubah setelannya.
3. Aktifkan atau nonaktifkan **Isolasi pada peluncuran berikutnya**, lalu konfirmasi dengan **Terapkan ke aplikasi ini**. Hanya aplikasi target yang ditutup, dan perubahan mulai berlaku saat Anda membukanya lagi. Tidak diperlukan soft restart maupun mulai ulang perangkat.
4. Ketuk baris di bawah **Aplikasi diisolasi** untuk beralih ke tampilan aplikasi lain tanpa mengubah setelannya.

**Diisolasi** berarti aturan isolasi telah tersimpan. **Diagnostik** menampilkan status pemuatan mesin, proses target, serta jumlah mount OverlayFS sistem. Buka aplikasi target untuk memverifikasi perilaku sebenarnya.

## SUSFS berbasis LKM pada TempRoot

### Deteksi otomatis

Kartu SUSFS hanya muncul di **Aplikasi** dan **Diagnostik** ketika `susfs_guard_lkm` sedang berjalan (`live`) dan KernelSU melaporkan `Supported` untuk SUSFS sekaligus fitur `SUSFS_LKM_MODULES`. Pengelola hanya menerima `ksud` berupa tautan simbolik jika target aslinya adalah file reguler yang dapat dieksekusi di bawah `/data/adb`.

Kartu ini menampilkan versi, fitur utama yang aktif, serta jumlah jalur terdaftar dan total jalur alat yang benar-benar ada. Jika jumlah tidak tersedia, akan ditampilkan **Tidak diketahui**. Jumlah saja tidak dapat menentukan siapa yang mendaftarkan suatu jalur maupun apa yang terlihat oleh masing-masing aplikasi.

Kartu di **Diagnostik** bersifat hanya-baca. Patch sumber kernel resmi KernelSU tidak didukung. Perangkat tanpa SUSFS tetap menggunakan antarmuka biasa tanpa kartu ini.

### Melindungi jalur alat sendiri (opsional)

**Lindungi jalur alat** muncul di tab **Aplikasi** ketika `CONFIG_KSU_SUSFS_SUS_PATH` aktif dan pengelola dapat membaca serta menulis `/proc/susfs_path`.

- **Aktifkan** lalu konfirmasi untuk mendaftarkan satu per satu setiap jalur yang ada dan belum terdaftar dari tabel di bawah ini ke `/proc/susfs_path` (maksimal empat jalur).
- **Nonaktifkan** untuk menghapus hanya jalur yang ditambahkan oleh pengelola selama boot saat ini. Aplikasi memanfaatkan boot ID dan catatan penambahannya agar pendaftaran manual sebelumnya maupun aturan dari modul lain tetap terjaga.
- **Sinkronisasi ulang** berjalan otomatis maksimal satu kali per sesi apabila pengelola mendeteksi pendaftaran yang hilang saat dibuka—misalnya setelah memulai ulang perangkat dalam kondisi perlindungan aktif. Anda juga dapat mengetuk **Sinkronkan sekarang** saat ada pendaftaran yang belum lengkap.

### Pemulihan izin direktori otomatis

Pengelola memeriksa izin sebelum setiap operasi jalur dan mengembalikan izin aman semula setelahnya, termasuk jika operasi gagal. Direktori juga diperiksa ulang setiap kali operasi pengaktifan, penonaktifan, atau sinkronisasi selesai. Jika izin memperbolehkan penulisan oleh grup atau pengguna lain seperti `0777`, nilai bawaan berikut akan dipulihkan:

| Direktori | Nilai bawaan pemulihan |
| --- | --- |
| `/data/adb/app-isolation-tools` | `0700` |
| `/data/adb/onyxzygisk` | `0555` |
| `/data/adb/modules/onyxzygisk` | `0755` |
| `/data/adb/modules/app_isolation_zn` | `0755` |

## Pembaruan dan pemulihan

Pengelola memeriksa pembaruan saat Anda membukanya atau meminta pemeriksaan status. Jika versi terpasang berbeda dari versi bawaan dan memenuhi syarat, pembaruan disiapkan secara otomatis. OnyxZygisk memerlukan riwayat pemasangan sebelumnya lewat pengelola; untuk Zygisk Next, modul pendamping harus sudah terpasang tanpa ada pembaruan yang tertunda.

Pengelola mencoba pembaruan otomatis maksimal satu kali per backend per sesi. Snackbar akan memberi tahu saat selesai, sementara kartu di bagian atas **Aplikasi** tetap menampilkan tindakan yang diperlukan untuk menerapkan pembaruan. **Pembaruan tidak pernah memicu mulai ulang otomatis.** Baik soft restart maupun mulai ulang perangkat hanya dijalankan setelah Anda memberikan konfirmasi secara eksplisit.

- **Untuk menonaktifkan isolasi satu aplikasi**, matikan sakelar isolasinya lalu konfirmasi. Untuk aplikasi yang sudah dicopot pemasangannya, pilih entrinya di daftar **Aplikasi diisolasi** dan pilih **Hapus pendaftaran ini**.
- **Pulihkan kebijakan isolasi** mencadangkan file kebijakan yang rusak dan mempertahankan aturan yang valid serta tidak ambigu. Jika tidak ada yang dapat dipulihkan, kebijakan akan dikosongkan.
- **Zygisk Next** mempertahankan setelan isolasi Anda saat memilih **Hapus modul**. Tindakan ini menghapus modul pendamping beserta file pembaruan tertunda. Modul pendamping yang sedang berjalan akan berhenti setelah perangkat dimulai ulang.
- **OnyxZygisk** menyediakan **Pulihkan mesin sebelumnya** untuk mengembalikan file yang dicadangkan sambil menjaga semua aturan isolasi aplikasi. Jika pembaruan sempat terganggu, jalankan langkah pemulihan ini terlebih dahulu sebelum menyiapkan pembaruan lagi. Versi yang dipulihkan berlaku saat mesin sistem dimuat ulang.

## Bahasa yang didukung

Aplikasi ini mendukung 10 bahasa:

- English / 日本語 / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

Mendukung setelan bahasa per aplikasi pada Android 13 ke atas (`locales_config.xml`), sehingga Anda dapat memilih bahasa tampilan khusus aplikasi ini melalui Setelan Android.

## Kode sumber dan lisensi

[Pengelola](https://github.com/Android-Mods-Tools/AppIsolationTools) dan [mesin](https://github.com/Android-Mods-Tools/app-isolation-engine) dipublikasikan di bawah lisensi [AGPL-3.0](../LICENSE). Penulisnya adalah ryuya0124. Buka **Tentang** → **Lisensi sumber terbuka** untuk melihat lisensi dan pemberitahuan bagi OnyxZygisk hulu serta pustaka dependensi.

[Dokumentasi pengembang](DEVELOPMENT.md) · [Lingkungan build](build-environment.md) · [Panduan rilis](releasing.md)

## Dukung pengembangan

Jika proyek ini bermanfaat bagi Anda, Anda bisa mendukung pengembangannya melalui [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Dukung pengembangan](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
