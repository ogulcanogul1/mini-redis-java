# E2E Docker Benchmark: `thread-pool` vs `redis:7.0.15` (2026-12-17)

- **Soru:** Blocking `thread-pool` (`--worker-threads 64`, `16` shard, `RWLOCK`) modeli, aynı Docker kaynak sınırında (`--cpus=2 --memory=2g`, `50` istemci, `50.000` istek, `5` koşu) gerçek `redis:7.0.15`'e kıyasla hangi throughput ve gecikme değerlerine ulaşır?
- **Not:** Blocking I/O'da her worker açık bağlantıyı sonuna kadar tuttuğu için 50 eşzamanlı `redis-benchmark` bağlantısının kuyrukta kilitlenmemesi adına `--worker-threads 64` (varsayılan `8` yerine) verildi.
- **Koşul:** `env.json` (`git_dirty: false`, `d052e0f`, `--protected-mode no --io-model thread-pool --worker-threads 64`, `-Xms1g -Xmx1g`).
- **Özet:** Bkz. `summary.md` (`redis-benchmark -c 50 -n 50000 -t ping,set,get --csv`).
