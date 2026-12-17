# Dict(Get|Put)Benchmark (2026-12-17)

- **Soru:** Kendi `Dict` uygulamamız (`Bytes` anahtarlarıyla, `Hasher.standard()`), `java.util.HashMap`'e kıyasla `get` (1.024 ve 1.048.576 anahtar) ve sıfırdan doldurma (`fill`, 1.024 anahtar, tüm resize'lar dahil) işlemlerinde nasıl performans gösterir?
- **Hipotez:** `Dict`, hem `get` hem `put` için `HashMap` ile aynı büyüklük mertebesinde (~2x içinde) kalır.
- **Koşul:** `env.json` (`git_dirty: false`, `2a5ac28`, JDK 21.0.13.1, `-Xms2g -Xmx2g`, 3 fork × 5 warmup × 5 measurement).
- **Karar (`report.py compare`):**
  - `[size=1024]` `getHashMap` `8.659 ns/op` → `getDict` `8.496 ns/op` | `1.019x` | **no claim: confidence intervals overlap**
  - `[size=1048576]` `getHashMap` `126.9 ns/op` → `getDict` `126.9 ns/op` | `1x` | **no claim: confidence intervals overlap**
  - `[no params]` `fillHashMap` `15.98 ns/op` → `fillDict` `13.44 ns/op` | `1.189x` | **difference is significant**
