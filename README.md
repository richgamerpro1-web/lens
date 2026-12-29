# Social Lens AI

Aplikasi Android untuk mencari gambar yang identik, mirip, atau setema di media sosial. Setiap hasil menampilkan nama pengguna, waktu posting (jika diketahui), dan tautan ke postingan aslinya. Pencocokan dikerjakan oleh server Anda sendiri.

**Gratis:** pencarian langsung di **Threads, X, TikTok, Bluesky, dan Mastodon**. Bluesky dan Mastodon langsung jalan; tiga lainnya butuh satu kunci gratis (lihat [Pencarian langsung](#pencarian-langsung)).

> **Penting:** tidak ada platform di aplikasi ini yang API resminya menyediakan pencarian gambar terbalik. Karena itu server mencari postingan dengan **kata kunci** (Anda ketik, atau dipilih AI dari gambar), lalu membandingkan gambarnya dengan gambar Anda. Platform yang gagal atau belum aktif disebutkan di layar hasil; aplikasi tidak pernah membuat hasil palsu.

## Cara kerja

```
Android (Kotlin, Compose)  ──HTTP──►  Backend (FastAPI)
 galeri / kamera / bagikan             ├─ pHash 64-bit  → Exact Match
 riwayat & favorit (Room)              ├─ CLIP ViT-B/32 → Similar Match
                                       ├─ Qdrant (vektor) + SQLite (metadata)
                                       ├─ pencarian langsung di 5 platform
                                       └─ AI gratis: gambar → kata kunci (dengan izin)
```

| Folder | Isi |
| --- | --- |
| `android/` | Aplikasi Android |
| `backend/` | Server, tes, dan skrip kalibrasi |
| `docs/TEST_REPORT.md` | Laporan pengujian |
| `docs/FEATURES.md` | Fitur yang berfungsi dan yang butuh API resmi |

## 1. Jalankan backend

Butuh Python 3.12 atau lebih baru dan sekitar 500 MB RAM.

```bash
cd backend
python3 -m venv .venv
source .venv/bin/activate        # Windows: .venv\Scripts\activate
pip install -r requirements.txt
python scripts/download_model.py # 89 MB, sekali saja
```

Pilih kunci agar orang lain di jaringan Anda tidak bisa memakai server ini, isi kunci Monid gratis untuk Threads, X, dan TikTok, lalu jalankan:

```bash
SOCIAL_LENS_API_KEY=ganti-dengan-kunci-anda MONID_API_KEY=kunci-monid-anda uvicorn app.main:create_app --factory --host 0.0.0.0 --port 8000
```

Di Windows PowerShell, setel dulu dengan `$env:SOCIAL_LENS_API_KEY="..."` dan `$env:MONID_API_KEY="..."`. Dokumentasi API interaktif ada di `http://localhost:8000/docs`.

**Koleksi besar:** `cp .env.example .env`, isi kuncinya, lalu `docker compose up --build`. Ini memakai server Qdrant terpisah. Vektor dibuat ulang otomatis dari gambar tersimpan saat Anda berpindah dari Qdrant tertanam.

**Internet:** letakkan server di belakang HTTPS (misalnya Caddy atau Cloudflare Tunnel). Aplikasi menolak `http://` untuk alamat publik.

## 2. Pasang APK

1. Salin `SocialLensAI-1.0.0-debug.apk` (atau APK yang Anda bangun sendiri, lihat [Bangun dari source](#bangun-dari-source)) ke ponsel Android 8.0 atau lebih baru dan buka. Izinkan pemasangan dari sumber ini jika diminta.
2. Sambungkan ponsel ke Wi-Fi yang sama dengan komputer server.
3. Di aplikasi, buka **Pengaturan**, isi alamat komputer (misalnya `192.168.1.10:8000`) dan kunci API, lalu ketuk **Simpan dan uji koneksi**.

Emulator Android memakai alamat `10.0.2.2:8000`. Jika koneksi gagal, periksa firewall komputer untuk port 8000.

## 3. Pakai

- **Isi koleksi:** di TikTok, X, atau Threads pilih *Bagikan → Social Lens AI*. Formulir terbuka dengan tautannya; tambahkan gambar atau tangkapan layar lalu simpan. Bisa juga dari tab **Koleksi**.
- **Cari:** pilih gambar, foto dengan kamera, atau bagikan gambar dari aplikasi lain, lalu ketuk **Search**. Ketuk sebuah hasil untuk membuka postingan aslinya. Dengan **Bantuan AI**, kata kuncinya dipilih otomatis dalam bahasa Indonesia dan Inggris. Anda juga bisa mengetik kata kunci sendiri (dengan atau tanpa gambar), atau menempel tautan postingan.
- **Atur:** ambang kemiripan, tema, dan penyimpanan riwayat ada di **Pengaturan**.

## Pencarian langsung

| Platform | Biaya | Lewat | Syarat |
| --- | --- | --- | --- |
| Bluesky, Mastodon | Gratis | API publik resmi. Mastodon dicari lewat tagar di mastodon.social, yang juga memuat postingan dari banyak server lain | Tidak ada |
| X, TikTok, Threads | Gratis | [Monid](https://monid.ai), pihak ketiga, **bukan API resmi** | `MONID_API_KEY` |
| Threads | Gratis | API resmi, dipakai menggantikan Monid jika tokennya diisi | `THREADS_ACCESS_TOKEN` dengan izin `threads_keyword_search`. Sebelum disetujui Meta, hanya postingan pemilik token yang dicari |

Lewat Monid, server hanya memakai endpoint berharga nol: `sft/free/x/search`, `sft/free/tiktok/search`, `tinyfish/free/search`, dan `tinyfish/free/fetch`. Endpoint itu membaca postingan publik tanpa login. Jika suatu saat ada yang menagih biaya, server berhenti memakainya setelah panggilan itu.

- **Kuota gratis** (Desember 2026): X dan TikTok bersama 50 permintaan per jam dan 200 per hari, kira-kira 25 pencarian per jam. Jika habis, aplikasi mengatakannya dan platform lain tetap dicari.
- **Jumlah hasil:** X paling banyak 10 dan TikTok 20 per pencarian. X dan Threads dicari lewat mesin pencari web, jadi postingan terbaru bisa belum ada.
- Penyedia gratis dapat mengubah kuota atau berhenti kapan saja. Anda bertanggung jawab atas ketentuan tiap platform.

Dari Bluesky dan Mastodon diambil paling banyak 40 postingan bergambar. Jika sebuah frasa hanya menghasilkan sedikit, tiap katanya dicari juga dan aplikasi mengatakannya. Postingan bertanda sensitif, dan akun Bluesky yang meminta tidak ditampilkan kepada publik, dilewati.

## Bantuan AI (gratis)

AI melihat gambar dan memilih kata kuncinya. Layanan dicoba berurutan; jika satu mati atau kuotanya habis, berikutnya mengambil alih. OVHcloud langsung aktif; yang lain ikut aktif begitu kunci gratisnya diisi di server.

| Layanan | Variabel | Kunci dibuat di |
| --- | --- | --- |
| OVHcloud | tidak perlu | – |
| Groq | `GROQ_API_KEY` | console.groq.com |
| Cloudflare Workers AI | `CLOUDFLARE_ACCOUNT_ID` + `CLOUDFLARE_API_TOKEN` | dash.cloudflare.com |
| OpenRouter | `OPENROUTER_API_KEY` | openrouter.ai |
| Google Gemini | `GEMINI_API_KEY` | aistudio.google.com |

Model bisa diganti dengan `<NAMA>_MODEL` (`OVH_AI_MODEL`, `GROQ_MODEL`, dan seterusnya). `SOCIAL_LENS_AI=off` mematikan semuanya. Pada paket gratis, Google memakai masukan untuk mengembangkan produknya; karena itu Gemini dicoba paling akhir.

## Skor kemiripan

| Jenis | Skor | Bawaan |
| --- | --- | --- |
| Exact Match | `1 − jarak Hamming / 64` antara pHash | jarak ≤ 10 (≥ 84%) |
| Similar Match | cosine similarity antara embedding CLIP | ≥ 65% |
| Sesuai Kata Kunci | cosine similarity, atau tanpa skor jika tidak ada gambar | di bawah 65% |

Skor mengukur kemiripan visual, **bukan** probabilitas bahwa dua gambar berasal dari sumber yang sama. Kedua jenis memakai skala berbeda, sehingga Exact Match selalu diurutkan di atas. Potongan besar (lebih dari ±3% per sisi) biasanya lolos dari pHash dan muncul sebagai Similar Match. Ambangnya dipilih dari pengukuran; lihat laporan pengujian.

## API

Semua endpoint kecuali `/health` butuh header `X-API-Key` jika kuncinya disetel. Kesalahan selalu berbentuk `{"error": {"code", "message"}}`.

| Endpoint | Fungsi |
| --- | --- |
| `POST /search` | Cari dengan `file`, `post_url`, dan/atau `keywords`. Opsional: `ai_assist`, `similar_threshold`, `exact_max_distance`, `save_history`, `page_size` |
| `GET /search/{id}` | Halaman hasil: `platform`, `match`, `sort`, `page`, `page_size` |
| `POST /images/index` | Tambah gambar: `source_url`, `store_consent=true`, `file`, `caption` |
| `GET /images` | Daftar koleksi: `platform`, `page`, `page_size` |
| `GET /images/{id}/file`, `/thumbnail` | Berkas gambar |
| `DELETE /images/{id}` | Hapus gambar, vektor, hash, dan semua hasil yang memuatnya |
| `GET /history`, `DELETE /history[/{id}]` | Riwayat pencarian |
| `GET /stats`, `GET /platforms`, `GET /health` | Statistik, status platform, status server |
| `GET /export/csv` | Hasil satu pencarian (`search_id`) atau seluruh koleksi |

Batas unggah: 10 MB, 50 megapiksel, format JPG/JPEG, PNG, WebP (dikenali dari isi, bukan nama berkas). Satu pencarian mengembalikan paling banyak 200 Similar Match.

## Integrasi platform

Bagian ini tentang mengimpor gambar otomatis dari sebuah tautan. Tanpa token, Anda tetap bisa menambahkan gambar secara manual. Token disetel oleh operator server sebagai variabel lingkungan; aplikasi tidak pernah meminta akun media sosial.

| Platform | Variabel | Yang bisa diimpor |
| --- | --- | --- |
| Bluesky, Mastodon | tidak perlu | Postingan publik (Mastodon: tautan mastodon.social) |
| X | `X_BEARER_TOKEN` | Postingan publik, lewat API v2 berbayar per permintaan |
| Threads | `THREADS_ACCESS_TOKEN` | Hanya postingan akun pemilik token |
| TikTok | `TIKTOK_ACCESS_TOKEN` | Hanya sampul video akun pemilik token |

Adapter X, Threads, dan TikTok dibuat dari dokumentasi resmi dan diuji dengan respons tiruan. **Belum pernah diuji dengan token asli.** Anda bertanggung jawab atas hak penggunaan gambar yang disimpan dan ketentuan tiap platform.

## Privasi dan keamanan

- Aplikasi meminta persetujuan sebelum mengirim gambar pertama ke sebuah server, dan lagi jika servernya diganti. Persetujuan bisa dicabut.
- Pencarian langsung hanya mengirim **kata kunci** ke platform dan ke Monid, bukan gambar Anda.
- Bantuan AI mengirim salinan kecil gambar (512 piksel, tanpa EXIF) ke layanan AI di atas. Ini ditanyakan terpisah, hanya terjadi saat kata kunci kosong, dan bisa dimatikan di **Pengaturan**.
- Hasil pencarian langsung (gambar kecil, nama pengguna, tautan) disimpan bersama pencariannya dan ikut terhapus dengannya. Tanpa penyimpanan riwayat, datanya dihapus setelah satu jam, saat ada pencarian berikutnya.
- Gambar pencarian tidak pernah ditulis ke koleksi server. Gambar koleksi hanya disimpan setelah persetujuan terpisah.
- EXIF (lokasi, merek kamera) dibuang di ponsel dan sekali lagi di server.
- Aplikasi hanya punya izin internet. Kamera dan galeri dibuka lewat layar sistem Android.
- Riwayat yang dihapus langsung hilang dari ponsel; jika server mati, penghapusan di server diulang saat aplikasi dibuka lagi.
- Satu server adalah satu ruang bersama: semua pemegang kunci melihat koleksi yang sama.

## Bangun dari source

**Android:** JDK 21 (atau 17+), Android SDK Platform 37.2. Buka folder `android/` di Android Studio, atau:

```bash
cd android
./gradlew assembleDebug testDebugUnitTest
```

APK ada di `android/app/build/outputs/apk/debug/`. Versi release butuh kunci tanda tangan Anda sendiri.

**Backend:**

```bash
cd backend
pip install -r requirements-dev.txt
python -m pytest
```

Model CLIP: [Xenova/clip-vit-base-patch32](https://huggingface.co/Xenova/clip-vit-base-patch32), konversi ONNX dari `openai/clip-vit-base-patch32` (MIT). Ikon: Material Icons (Apache-2.0).
