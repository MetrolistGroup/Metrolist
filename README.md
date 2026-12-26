<div align="center">

<img src="assets/donnify/hero.png" alt="Donnify — pemutar YouTube Music bergaya kaca untuk Android" width="100%" />

<br>

<a href="https://github.com/donnn67/Donnify/releases/latest/download/Donnify.apk"><img src="https://img.shields.io/badge/UNDUH_APK-2b2b30?style=for-the-badge&labelColor=0a0a0c" alt="Unduh APK terbaru" height="38" /></a>
&nbsp;
<a href="https://github.com/donnn67/Donnify/releases"><img src="https://img.shields.io/github/v/release/donnn67/Donnify?style=for-the-badge&label=RILIS&labelColor=0a0a0c&color=2b2b30" alt="Rilis terbaru" height="38" /></a>
&nbsp;
<a href="LICENSE"><img src="https://img.shields.io/badge/LISENSI-GPL--3.0-2b2b30?style=for-the-badge&labelColor=0a0a0c" alt="Lisensi GPL-3.0" height="38" /></a>

<br><br>

<sub><code>ANDROID 7+</code> &nbsp;·&nbsp; <code>TANPA IKLAN</code> &nbsp;·&nbsp; <code>FORK DARI METROLIST</code></sub>

</div>

<br>

<img src="assets/donnify/divider.png" width="100%" alt="" />

## `01` &nbsp; Sekilas

Donnify adalah fork dari [Metrolist](https://github.com/MetrolistGroup/Metrolist), klien YouTube Music yang bebas iklan. Mesin pemutarnya tetap Metrolist. Yang berubah adalah **tampilannya**: semuanya dibuat berlapis kaca, dan halaman profil serta pemutarnya dirombak.

<br>

<img src="assets/donnify/divider.png" width="100%" alt="" />

## `02` &nbsp; Tampilan

<table>
  <tr>
    <td align="center" width="33%"><img src="assets/donnify/home.webp" alt="Beranda" width="100%" /><br><sub><code>01</code> &nbsp;BERANDA</sub></td>
    <td align="center" width="33%"><img src="assets/donnify/library.webp" alt="Library" width="100%" /><br><sub><code>02</code> &nbsp;LIBRARY</sub></td>
    <td align="center" width="33%"><img src="assets/donnify/profile.webp" alt="Profil" width="100%" /><br><sub><code>03</code> &nbsp;PROFIL</sub></td>
  </tr>
  <tr>
    <td align="center" width="33%"><img src="assets/donnify/player.webp" alt="Pemutar" width="100%" /><br><sub><code>04</code> &nbsp;PEMUTAR</sub></td>
    <td align="center" width="33%"><img src="assets/donnify/lyrics.webp" alt="Lirik" width="100%" /><br><sub><code>05</code> &nbsp;LIRIK</sub></td>
    <td align="center" width="33%"><img src="assets/donnify/settings.webp" alt="Pengaturan" width="100%" /><br><sub><code>06</code> &nbsp;PENGATURAN</sub></td>
  </tr>
</table>

<br>

<img src="assets/donnify/divider.png" width="100%" alt="" />

## `03` &nbsp; Yang beda dari Metrolist

| | |
|---|---|
| **Kaca** | Bar navigasi dan mini player melayang bergaya kaca. Pill **Audio / Video** di pemutar ikut bergaya kaca. Tingkat efeknya diatur di **Glass & widgets**, dan **Performance** membatasi efek visual untuk HP yang lebih lemah. Tiap widget kaca punya pengaturan sendiri: latar, warna aksen, transparansi, dan font. Saat Hemat Baterai aktif, blur berat dimatikan otomatis. |
| **Pemutar** | Mode *ambient* layar penuh. **Bentuk suara** punya 18 preset (Bass tebal, Lo-fi, Pelan + gema, dan lainnya), bisa disesuaikan dan disimpan sendiri. Lirik tampil dengan **romanisasi dan terjemahan**. |
| **Profil** | Nama dengan **chip streak** berapi yang bergerak dan menunjukkan progres (misalnya `4/7`). Bubble mood, lagu favorit di atas, dan **podium top artist** dengan juara 1 di tengah. Putaran berulang tetap dihitung. |
| **Streak** | Streak yang padam bisa **dipulihkan**: maksimal **5× per bulan**, dengan syarat sudah mendengarkan **minimal 10 menit** hari itu. Best streak dan strip minggu ada di sheet streak. |
| **Latar belakang** | Ada opsi **tetap putar bersama aplikasi lain**. Lagu tidak terjeda saat kamu membuka video status WhatsApp. Letaknya di **Pengaturan → Playback → While playing**. |
| **Wrapped** | Kartu **Wrapped** tahunan muncul di Beranda. |

Semua fitur bawaan Metrolist tetap ada: login atau tanpa login, scrobbling, Listen Together, casting, pengenal lagu, filter konten, dan lainnya. Daftar lengkapnya ada di [README Metrolist](https://github.com/MetrolistGroup/Metrolist#features).

<br>

<img src="assets/donnify/divider.png" width="100%" alt="" />

## `04` &nbsp; Pasang

1. Buka **[Releases](https://github.com/donnn67/Donnify/releases/latest)** dan unduh `Donnify.apk`.
2. Ketuk file-nya dan izinkan **pasang dari sumber ini** kalau diminta.
3. **Update**: unduh APK terbaru dan pasang di atas yang lama. Data tetap aman selama tanda tangannya sama.

> [!NOTE]
> Rilis dibuat otomatis oleh GitHub Actions setiap ada build baru. Memakai format versi `MAJOR.MINOR.PATCH` (`v<major>.<minor>.<patch>`). Sebelum diterbitkan, sertifikat APK dicocokkan dengan rilis sebelumnya supaya update di atas versi lama tetap bisa dipasang.

<details>
<summary><b>Build sendiri</b></summary>

<br>

Siapkan JDK dan Android SDK seperti di [docs/development.md](docs/development.md), lalu jalankan:

```sh
bash gradlew :androidApp:assembleStandardBenchmark
```

APK keluar di `androidApp/build/outputs/apk/standard/benchmark/`. Workflow CI ada di [`.github/workflows/donn3.yml`](.github/workflows/donn3.yml).

</details>

<br>

<img src="assets/donnify/divider.png" width="100%" alt="" />

## `05` &nbsp; Baca dulu

> [!WARNING]
> Memakai Donnify untuk mengakses YouTube Music **bisa melanggar Ketentuan Layanan YouTube**. Risikonya ada di kamu sendiri, dan para pengembang tidak bertanggung jawab atas tindakan terhadap akunmu. Sampai sekarang belum ada laporan akun terkena pembatasan, tapi itu bukan jaminan.
>
> YouTube Music dibatasi per wilayah. Kalau layanannya tidak tersedia di tempatmu, pakai [VPN atau proxy](https://one.one.one.one/) ke wilayah yang didukung.

<br>

<img src="assets/donnify/divider.png" width="100%" alt="" />

## `06` &nbsp; Kredit

Donnify berdiri di atas kerja banyak orang. Terima kasih untuk:

| Proyek | Peran |
|---|---|
| [**Metrolist**](https://github.com/MetrolistGroup/Metrolist) | Basis seluruh aplikasi. Fork ini mengikuti lisensi GPL-3.0 yang sama. |
| [InnerTubeX](https://github.com/MetrolistGroup/innertubex) | Mesin streaming YouTube |
| [MusicRecognizer](https://github.com/aleksey-saenko/MusicRecognizer) | Pengenal lagu lewat Shazam API |
| [metroserver](https://github.com/MetrolistGroup/metroserver) | Backend sinkronisasi Listen Together |
| Lyprio | Penyedia lirik |

Terjemahan aplikasi dikelola Metrolist lewat [Weblate](https://hosted.weblate.org/projects/Metrolist/). Mau menyumbang kode atau donasi ke proyek aslinya? Lihat [repo Metrolist](https://github.com/MetrolistGroup/Metrolist).

<br>

> [!IMPORTANT]
> Proyek ini tidak berafiliasi, didanai, diizinkan, atau didukung oleh YouTube, Google LLC, MetroList MLS, maupun afiliasi dan anak perusahaannya. Semua merek dagang dan hak kekayaan intelektual yang disebut adalah milik pemiliknya masing-masing.

<br>

<div align="center">

<img src="assets/donnify/logo.png" alt="" width="56" />

<sub><code>DONNIFY</code> &nbsp;·&nbsp; dibuat oleh <a href="https://github.com/donnn67">donnn67</a> &nbsp;·&nbsp; GPL-3.0</sub>

</div>
