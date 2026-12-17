# GlobBenchmark (2026-12-17)

- **Soru:** Çok sayıda `*` içeren eşleşmeyen desende (`a*a*a*a*a*b`) ve sıradan desende (`user:*`) özyinelemesiz `Glob.matches`, saf özyinelemeli `NaiveGlob.matches`'a göre nasıl ölçeklenir?
- **Hipotez:** En kötü durumda `NaiveGlob` `O(n^k)` büyürken `Glob` `O(n*m)` kalır; sıradan desende ek maliyet oluşmaz.
- **Koşul:** `env.json` (`git_dirty: false`, `cc3aab8`, JDK 21.0.13.1, `-Xms2g -Xmx2g`, 3 fork × 5 warmup × 5 measurement).
- **Karar (`report.py compare`):**
  - `[n=10]` `worstCaseNaive` `1.972 us/op` → `worstCaseOurs` `0.02493 us/op` | `79.1x` | **difference is significant**
  - `[n=20]` `worstCaseNaive` `30.41 us/op` → `worstCaseOurs` `0.04339 us/op` | `700.7x` | **difference is significant**
  - `[n=40]` `worstCaseNaive` `881.5 us/op` → `worstCaseOurs` `0.07089 us/op` | `1.243e+04x` | **difference is significant**
  - `[n=10]` `typicalNaive` `0.03888 us/op` → `typicalOurs` `0.007657 us/op` | `5.078x` | **difference is significant**
  - `[n=20]` `typicalNaive` `0.01523 us/op` → `typicalOurs` `0.007771 us/op` | `1.959x` | **difference is significant**
  - `[n=40]` `typicalNaive` `0.01885 us/op` → `typicalOurs` `0.007273 us/op` | `2.592x` | **difference is significant**
