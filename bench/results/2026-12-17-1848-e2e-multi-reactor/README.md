# E2E Docker Benchmark: `multi-reactor` vs `redis:7.0.15` (2026-12-17)

- **Soru:** Varsayılan `multi-reactor` (`--io-threads 4`, `16` shard, `RWLOCK`) modeli, aynı Docker kaynak sınırında (`--cpus=2 --memory=2g`, `50` istemci, `50.000` istek, `5` koşu) gerçek `redis:7.0.15`'e kıyasla hangi throughput ve gecikme değerlerine ulaşır?
- **Koşul:** `env.json` (`git_dirty: false`, `35ba6d6`, `--protected-mode no --io-model multi-reactor --io-threads 4`, `-Xms1g -Xmx1g`).
- **Özet:** Bkz. `summary.md` (`redis-benchmark -c 50 -n 50000 -t ping,set,get --csv`).
