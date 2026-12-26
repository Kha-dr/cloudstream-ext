# Cloudstream extensions

This repository contains a collection of extensions for [Cloudstream3](https://github.com/recloudstream/cloudstream)

## ⚙️ Cara Menggunakan

1. Buka aplikasi CloudStream.  
   Jika belum punya, download [DISINI](https://github.com/recloudstream/cloudstream/releases)
2. Masuk ke menu **"Pengaturan"** > **"Ekstensi"**
3. Klik tombol **"Tambahkan Repositori"**
4. Masukkan URL repositori:
   - `https://raw.githubusercontent.com/Kha-dr/cloudstream-ext/main/repo.json`
5. Klik **"Tambahkan"**
6. Ekstensi yang tersedia akan muncul di daftar
7. Pilih ekstensi yang ingin diinstal dan klik **"Instal"** ✅

---

## 🛠️ Update Constants (Anoboy & Gofile)

Situs streaming **Anoboy** sering mengubah domainnya untuk menghindari pemblokiran, dan **Gofile** secara berkala memperbarui token salt enkripsinya (`X-Website-Token`).

Untuk mempermudah pemeliharaan, repositori ini dilengkapi dengan script otomatisasi Node.js (`update-constants.js`) yang secara otomatis mendeteksi domain Anoboy yang aktif, memecahkan enkripsi token Gofile terbaru, dan memperbarui file source code Kotlin secara langsung.

### ⚡ Jalankan Otomatis via GitHub Actions (Rekomendasi)

Script ini sudah dikonfigurasi untuk berjalan **secara otomatis setiap kali workflow build dijalankan**. Workflow akan mendeteksi domain & salt baru, memperbarui file Kotlin, dan melakukan commit/push kembali perubahan source code secara otomatis ke branch utama Anda dengan flag `[skip ci]` (untuk mencegah perulangan tak terbatas).

### 💻 Jalankan Secara Lokal (Manual)

Jika Anda ingin memperbarui file secara lokal di komputer Anda sebelum melakukan commit manual, ikuti langkah-langkah berikut:

1. Pastikan Anda sudah menginstal **Node.js (v18 ke atas)**.
2. Buka terminal di folder root project utama dan jalankan perintah:
   ```bash
   node Anoboy/update-constants.js
   ```
3. Script akan langsung mendeteksi domain dan salt terbaru, serta memperbarui URL domain di `Anoboy.kt` dan salt di `Extractor.kt` secara otomatis.
4. Anda tinggal melakukan commit dan push perubahan tersebut.

---

## 🧲 Torlink Extension

Ekstensi **Torlink** mem-port sumber video kurasi dari [baairon/torlink](https://github.com/baairon/torlink) ke CloudStream3 (**YTS**, **EZTV**, **The Pirate Bay**, **BitTorrented**, **Nyaa**, dan **SubsPlease**) lengkap dengan katalog TMDB dan subtitle otomatis **Bahasa Indonesia & Inggris** (OpenSubtitles v3).

### Persiapan di CloudStream
1. **Aktifkan Torrent:** Masuk ke **Pengaturan** > **Umum** > **Jenis media pilihan (Preferred Media)** dan centang **Torrent**.
2. **Aktifkan DNS over HTTPS (disarankan di Indonesia):** Masuk ke **Pengaturan** > **Umum** > **DNS over HTTPS** lalu pilih Cloudflare / Google / AdGuard agar domain indexer tidak terblokir ISP.
3. **Tips Pencarian:** Gunakan pencarian biasa untuk katalog TMDB, atau awali dengan `raw:` (contoh: `raw: arcane 1080p`) untuk mencari langsung ke indexer torrent.

---

## 🎬 Cinezo & PusatFilm Extensions

- **Cinezo (`en`)**: Katalog TMDB (Movies, TV Series, Anime) dengan pemutar multi-server `player.cinezo.live` (HLS/DASH hingga 4K) dan subtitle otomatis **Bahasa Indonesia & Inggris** dari OpenSubtitles v3.
- **PusatFilm (`id`)**: Streaming Film, Serial TV, dan Asian Drama Sub Indo ringan berbasis HTTP/Jsoup (tanpa WebView) dengan dukungan extractor `KotakAjaib`, `PlayHydraX`/`Abyss`, serta auto-update domain melalui `node PusatFilm/update-constants.js`.


