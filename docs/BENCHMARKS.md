# Benchmarks

Every number on this page comes from a recorded run under [`bench/results/`](../bench/results/):
raw JMH output, a summary, and the machine and commit it ran on (`env.json`).

## How we measure

- **Micro benchmarks** use [JMH](https://github.com/openjdk/jmh): several forked JVMs, warmup iterations before
  measurement, and a 99.9% confidence interval for every score.
- **A claim needs a significant difference:** the confidence intervals of the two results must not overlap.
  Otherwise we report "no measurable difference".
- **The hypothesis is written before the run** (in each run's `README.md`) and is not changed afterwards. Results
  that contradict it are reported too.
- **Same conditions:** same machine, fixed heap (`-Xms2g -Xmx2g`), committed code only (`git_dirty: false`).
  Benchmarks never run in CI: shared runners are too noisy.
- Reproduce any run with `bash bench/run.sh <name> <benchmark regex>` (see [`bench/run.sh`](../bench/run.sh)).

## Highlights

| What | Before | After | Factor | Conditions | Run |
|---|---|---|---|---|---|
| Glob worst-case (`a*a*a*a*a*b`, `n=40`) | `881.5 us/op` (`NaiveGlob`) | `0.07089 us/op` (`Glob`) | `1.243e+04x` | JDK 21.0.13.1, `-Xms2g -Xmx2g`, i5-12450H, 3×5×5 | [`2026-12-17-1835-glob`](../bench/results/2026-12-17-1835-glob/) |
| Glob typical (`user:*`, `n=40`) | `0.01885 us/op` (`NaiveGlob`) | `0.007273 us/op` (`Glob`) | `2.592x` | JDK 21.0.13.1, `-Xms2g -Xmx2g`, i5-12450H, 3×5×5 | [`2026-12-17-1835-glob`](../bench/results/2026-12-17-1835-glob/) |
| Dict fill from empty (`1024` `Bytes` keys, incl. resize) | `15.98 ns/op` (`HashMap`) | `13.44 ns/op` (`Dict`) | `1.189x` | JDK 21.0.13.1, `-Xms2g -Xmx2g`, i5-12450H, 3×5×5 | [`2026-12-17-1842-dict`](../bench/results/2026-12-17-1842-dict/) |
| Docker E2E `SET` (`50` clients, `50k` req, `5` runs) | `40,883 RPS` (`thread-pool`, 64w) | `55,494 RPS` (`virtual`) / `50,000 RPS` (`multi-reactor`, 4t) | — (median; see runs) | Docker `--cpus=2 --memory=2g`, `-Xms1g -Xmx1g` | [`virtual`](../bench/results/2026-12-17-1850-e2e-virtual/) · [`multi-reactor`](../bench/results/2026-12-17-1848-e2e-multi-reactor/) |

## All experiments

| Date | Experiment | Question | Verdict |
|---|---|---|---|
| 2026-12-17 | [`2026-12-17-1835-glob`](../bench/results/2026-12-17-1835-glob/) | Non-recursive `Glob` vs recursive `NaiveGlob` (`n=10,20,40`) | Worst-case `79.1x` / `700.7x` / `1.243e+04x` (`difference is significant`); typical `5.078x` / `1.959x` / `2.592x` (`difference is significant`) |
| 2026-12-17 | [`2026-12-17-1842-dict`](../bench/results/2026-12-17-1842-dict/) | `Dict` vs `HashMap` (`get` 1K/1M, `fill` 1K `Bytes`) | `get`: `no claim: confidence intervals overlap` (1K: `8.659` vs `8.496 ns/op`, 1M: `126.9` vs `126.9 ns/op`); `fill`: `1.189x` (`15.98` → `13.44 ns/op`, `difference is significant`) |
| 2026-12-17 | [`2026-12-17-1848-e2e-multi-reactor`](../bench/results/2026-12-17-1848-e2e-multi-reactor/) | Docker E2E `multi-reactor` (`--io-threads 4`) vs `redis:7.0.15` (`c=50, n=50k, runs=5`) | Median RPS: `SET` `50000.0` vs `80775.4` (`p99` `1.071` vs `1.111 ms`), `GET` `44603.0` vs `92081.0`, `PING_MBULK` `43290.0` vs `61050.1` |
| 2026-12-17 | [`2026-12-17-1850-e2e-virtual`](../bench/results/2026-12-17-1850-e2e-virtual/) | Docker E2E `virtual` (`Thread.ofVirtual`) vs `redis:7.0.15` (`c=50, n=50k, runs=5`) | Median RPS: `SET` `55493.9` vs `71530.8` (`p99` `1.303` vs `1.239 ms`), `GET` `51546.4` vs `76335.9`, `PING_INLINE` `46860.4` vs `66755.7` |
| 2026-12-17 | [`2026-12-17-1852-e2e-thread-pool`](../bench/results/2026-12-17-1852-e2e-thread-pool/) | Docker E2E `thread-pool` (`--worker-threads 64`) vs `redis:7.0.15` (`c=50, n=50k, runs=5`) | Median RPS: `SET` `40883.1` vs `91743.1` (`p99` `1.159` vs `0.703 ms`), `GET` `41050.9` vs `99601.6`, `PING_INLINE` `28473.8` vs `98425.2` |
