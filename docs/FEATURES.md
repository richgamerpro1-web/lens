# Status fitur

Diperiksa Desember 2026. "Nyata" berarti dicoba dengan layanan sungguhan; "tiruan" berarti hanya dengan respons simulasi.

## Berfungsi tanpa API berbayar atau token

| Fitur | Bukti |
| --- | --- |
| Pilih dari galeri, terima gambar atau tautan dari menu Bagikan, pratinjau, hapus pilihan | Tes otomatis; galeri juga di emulator |
| Exact Match (pHash) dan Similar Match (CLIP) terhadap koleksi | Tes otomatis dengan model asli |
| Pencarian langsung Bluesky dan Mastodon, dengan nama pengguna dan waktu posting | Nyata |
| AI memilih kata kunci lewat OVHcloud, tanpa kunci | Nyata |
| Impor postingan dari tautan Bluesky dan Mastodon | Tiruan |
| Nama pengguna dari tautan X, Threads, TikTok; waktu posting dari ID postingan X dan TikTok | Tes otomatis; X cocok dengan contoh di dokumentasinya |
| Filter, urutan, halaman berikutnya, buka sumber, favorit, riwayat, ekspor CSV, tema, pengaturan | Tes otomatis |
| Menghapus gambar, riwayat, dan izin | Tes otomatis |

Waktu posting tidak diketahui untuk gambar Threads, Bluesky, atau Mastodon yang ditambahkan manual. Aplikasi lalu menampilkan tanggal pengindeksan.

## Butuh kunci gratis dari pemilik server

| Fitur | Syarat | Status |
| --- | --- | --- |
| Cadangan AI: Groq, Cloudflare, OpenRouter, Gemini | Kunci masing-masing | Tiruan |
| Pencarian langsung Threads | Token + izin `threads_keyword_search` dari Meta | Tiruan |
| Impor postingan Threads dan TikTok milik sendiri | Token API resmi | Tiruan |

## Hanya dengan layanan berbayar (mati secara bawaan)

| Fitur | Syarat | Status |
| --- | --- | --- |
| Pencarian langsung Threads, X, TikTok lewat Monid (pihak ketiga, bukan API resmi) | `MONID_API_KEY` | Nyata, sekitar US$0,005 per pencarian |
| Impor postingan X | `X_BEARER_TOKEN` | Tiruan |

## Tidak tersedia

- Pencarian gambar terbalik di platform mana pun: API resminya tidak menyediakannya.
- Pencarian X dan TikTok secara gratis: X berbayar, TikTok tidak membuka API pencarian untuk umum. Aplikasi menampilkannya sebagai "Tidak ada pencarian gratis".
- Postingan privat, atau yang memerlukan login.
