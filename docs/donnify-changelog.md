# Donnify — catatan perubahan

## Fitur baru
- **Pencapaian (badge).** Sheet streak di Profil sekarang punya 11 lencana: streak 7/30/100/365 hari, 50 dan 200 hari mendengarkan, 25 dan 100 lagu dalam sehari, 100 dan 1000 lagu berbeda, serta "Bangkit lagi" untuk streak yang dipulihkan. Lencana yang belum terbuka tampil redup dengan ikon gembok.
- **Bagikan streak.** Tombol "Bagikan streak" di sheet streak membuat kartu gambar (api, jumlah hari, nama Donnify) yang bisa dikirim ke WhatsApp, Instagram, dan aplikasi lain.
- **Pengingat streak.** Opsi baru di Pengaturan, satu notifikasi per hari pada jam pilihan (18:00–22:00) kalau streak sedang jalan dan hari itu belum mendengarkan. Mati secara default.
- **Widget streak.** Widget 2×2 yang menampilkan jumlah hari streak. Diperbarui tiap 30 menit, saat aplikasi dibuka, dan saat pengingat berjalan. Ketuk untuk membuka aplikasi.
- **Hemat baterai otomatis.** Saat Penghemat Baterai Android aktif atau baterai 20% ke bawah (dan tidak sedang diisi), blur kaca, lensa kaca, dan latar bergerak di layar Ambient dimatikan sementara. Pengaturan pengguna tidak diubah; efek kembali normal otomatis. Bisa dimatikan di Pengaturan > Performa.
- **Gaya kaca pribadi.** Dua aksi baru di Pengaturan kaca: "Simpan gaya kaca saya" dan "Pakai gaya kaca saya", melengkapi preset Soft, Clear, dan Dense.

## Perbaikan
- Efek kaca kini aktif secara default di instalasi baru. Instalasi lama perlu menyalakannya sendiri.
- Menambahkan tes unit untuk logika streak, pemulihan streak, pencapaian, dan jadwal pengingat.
- Workflow rilis menjalankan tes unit sebelum membangun APK, jadi rilis berhenti kalau tes gagal.

## Sudah ada sebelumnya (tidak diubah)
- Kartu bagikan lirik (`LyricsShareDialog`) dan kartu bagikan Wrapped/Statistik (`StatisticsShareDialog`) sudah ada dari Metrolist.

## Catatan teknis
- Patch ini belum dibangun atau dijalankan di lingkungan Android; tes dan build pertama berjalan di GitHub Actions.
- Nama build type `benchmark` dan package `com.metrolist.music.benchmark` sengaja tidak diubah agar update tetap bisa dipasang di atas versi lama.
