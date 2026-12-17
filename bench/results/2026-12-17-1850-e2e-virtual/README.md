# E2E Docker Benchmark: `virtual` vs `redis:7.0.15` (2026-12-17)

- **Soru:** Java 21 `virtual` (`Thread.ofVirtual()`, `16` shard, `RWLOCK`) modeli, aynı Docker kaynak sınırında (`--cpus=2 --memory=2g`, `50` istemci, `50.000` istek, `5` koşu) gerçek `redis:7.0.15`'e kıyasla hangi throughput ve gecikme değerlerine ulaşır?
- **Koşul:** `env.json` (`git_dirty: false`, `7d11769`, `--protected-mode no --io-model virtual`, `-Xms1g -Xmx1g`).
- **Özet:** Bkz. `summary.md` (`redis-benchmark -c 50 -n 50000 -t ping,set,get --csv`).
