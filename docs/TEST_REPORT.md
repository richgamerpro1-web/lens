# Laporan pengujian

29 Desember 2026, Linux, Python 3.13, JDK 21. Hanya hasil yang benar-benar dijalankan yang dicatat.

## Ringkasan

| Pengujian | Hasil |
| --- | --- |
| Backend, Qdrant tertanam (pytest, model CLIP asli) | 146 lulus, 0 gagal |
| Backend, server Qdrant 1.21 | 146 lulus, 0 gagal |
| Android, tes unit dan UI (Robolectric, layar 320×480 dp) | 38 lulus, 0 gagal |
| Build APK debug | Berhasil |

Setelah semua tes Android selesai, log mencetak satu baris `Exception in thread "DefaultDispatcher-worker"` tanpa pesan atau jejak, saat proses tes ditutup. Tidak ada tes yang gagal karenanya; penyebab pastinya belum ditemukan.

## Pencarian langsung yang sungguhan

Hanya sumber gratis, tanpa kunci apa pun:

| Pencarian | Waktu | Hasil |
| --- | --- | --- |
| Foto kucing, tanpa kata kunci, Bantuan AI | 10,3 detik | AI (OVHcloud) memilih "kucing tabby / tabby cat"; Bluesky 39, Mastodon 40; 76 Similar, 3 Sesuai Kata Kunci |
| Foto kucing + "kucing" | 5,7 detik | Bluesky 40, Mastodon 33; 45 Similar, 28 Sesuai Kata Kunci |
| "kartu kucing" tanpa gambar | 3,6 detik | Bluesky 6, Mastodon 33 (diperluas ke "kartu, kucing") |

- Impor satu postingan Bluesky dan satu postingan Mastodon dari tautannya berhasil, lalu ditemukan lagi sebagai Exact Match.
- Pencarian kata kunci tanpa gambar tidak dapat menyaring tema. Untuk "kartu kucing" sebagian hasilnya tidak relevan.
- Opsi berbayar Monid dicoba sebelumnya: foto kucing + "kucing" menghasilkan 65 postingan (Threads 15, X 20, TikTok 30) dalam 28 detik, sekitar US$0,0046.

## Ambang kemiripan

Diukur dengan `backend/scripts/calibrate.py` pada 120 foto Imagenette.

| Ukuran | Hasil |
| --- | --- |
| Jarak pHash setelah ubah ukuran, kompresi, atau kecerahan | paling jauh 10 |
| Jarak pHash antara foto yang berbeda | paling dekat 14 |
| Jarak pHash setelah potong 3% per sisi | sampai 14 |
| Jarak pHash setelah potong 10% per sisi | sampai 34 (menjadi Similar Match) |
| Cosine ≥ 0,65 untuk pasangan sekelas | 65,2% |
| Cosine ≥ 0,65 untuk pasangan beda kelas | 0,7% |

## Server

Pencarian di koleksi sekitar 0,1 detik. Unggahan 12 MB ditolak dengan 413. Memori sekitar 362 MB.

## Emulator Android 9 (480×800)

APK terbaru dengan server sungguhan dan sumber gratis saja:

- Sambung ke server dengan kunci, pilih foto kucing lewat pemilih gambar sistem, dialog izin, lalu **Pakai AI**: AI memilih "kucing tabby / tabby cat" dan 79 hasil muncul (Bluesky 39, Mastodon 40) dengan gambar, nama pengguna, dan waktu posting.
- Simpan ke favorit, layar Favorit, dan layar Riwayat berfungsi. Tidak ada crash tercatat.

Dengan APK yang lebih lama: pesan kesalahan koneksi dan Exact Match 100% terhadap koleksi.

Tidak dicoba di emulator: kamera, ekspor CSV, penghapusan, dan **Buka sumber** (selain kamera, semuanya diuji otomatis).

## Belum diuji

- Ponsel sungguhan, dan versi Android selain 9 di emulator.
- Alur kamera (tidak ada tes otomatis maupun manual).
- Token asli X, Threads, dan TikTok, termasuk pencarian resmi Threads.
- Groq, Cloudflare, OpenRouter, dan Gemini dengan kunci asli; hanya respons tiruan.
- `Dockerfile` dan `docker-compose.yml` (tidak ada Docker di lingkungan uji).
- Build release.
