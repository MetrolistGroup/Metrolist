## ✨ Donnify v35.3.1

### 🚀 Fitur & Perubahan

- **Tampilan pengaturan bergaya iOS.** Menambahkan `IosSettingsTheme` di `IosSettingsStyle.kt` dengan palet gelap, tipografi iOS, bentuk grup `iosGroupShape`, dan separator `iosSeparator`. Rute pengaturan di `MetrolistApp.kt` serta `SharedSettingsScreen.kt` kini dibungkus tema tersebut.
- **Baris pengaturan lebih ringkas dan bergrup.** `SettingsItemRow`, `SettingsMainSwitch`, `SettingsSearchResults`, dan komponen pengaturan Listen Together memakai tinggi minimum 48dp, *padding* lebih rapat, serta separator *inset* antaritem.
- **Heading dan navigasi pengaturan diperbarui.** Judul grup ditampilkan kapital, daftar halaman menggunakan tile ikon berwarna lewat `IosIconTile`, dan subjudul halaman pada daftar navigasi dihapus.
- **Switch bergaya iOS.** `ExpressiveSwitch` memakai *track* hijau atau abu dan *thumb* putih saat tema pengaturan iOS aktif. Halaman `BackupRestorePage` juga beralih dari `Switch` ke `ExpressiveSwitch`.
- **Ikon kembali menyesuaikan arah bahasa.** `settingsBackIcon()` mengganti ikon panah kembali di `SettingsSubScreen`, `UpdatesScreen`, `MetroEqScreen`, `ListenTogetherScreen`, `SharedSettingsScreen`, dan komponen pengaturan Listen Together menjadi *chevron* kiri atau kanan sesuai arah RTL.
- **Top bar pengaturan lebih terpusat.** `CollapsingTopAppBar` menengahkan judul dan memakai warna navigasi primer saat tema iOS aktif, sementara `segmentedGroupShape` di `ShapeUtils.kt` mengikuti bentuk grup iOS.
- **Kolom pencarian pengaturan diperbarui.** `SettingsSearchField` berubah dari kapsul tinggi 56dp menjadi kotak sudut 10dp tinggi 40dp, dan baris hasil pencarian memakai bentuk grup iOS.
- **Teks preset kaca dipindah ke *resource*.** Judul dan deskripsi preset `Obsidian` serta tombol reset di `ExtraSettingsRegistration.kt` kini memakai `ux_preset_obsidian_desc`, `ux_preset_reset`, dan `ux_preset_reset_desc` di `values/strings.xml`.
- **Klasifikasi catatan rilis mengenali commit `feat`.** Workflow `.github/workflows/donn3.yml` memasukkan prefix `feat` ke bagian Fitur sehingga tidak lagi masuk Lainnya.
