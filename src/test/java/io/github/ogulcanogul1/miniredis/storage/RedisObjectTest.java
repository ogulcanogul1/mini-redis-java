package io.github.ogulcanogul1.miniredis.storage;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ogulcanogul1.miniredis.ds.Bytes;
import org.junit.jupiter.api.Test;

class RedisObjectTest {

    @Test
    void stringObjectStoresValueTypeAndTouchesLru() {
        Bytes payload = Bytes.ascii("hello");
        RedisObject obj = RedisObject.string(payload, 1_000L);
        assertThat(obj.type()).isEqualTo(RedisObject.Type.STRING);
        assertThat(obj.asString()).isEqualTo(payload);
        assertThat(obj.lru()).isEqualTo(1_000L);
        assertThat(obj.lfuCounter(1_000L)).isEqualTo(RedisObject.LFU_INIT_VAL);

        obj.touch(2_500L);
        assertThat(obj.lru()).isEqualTo(2_500L);
        assertThat(obj.lfuCounter(2_500L)).isEqualTo(RedisObject.LFU_INIT_VAL + 1);
    }

    @Test
    void morrisLfuCounterIncrementsProbabilisticallyAndDecaysPerMinute() {
        RedisObject obj = RedisObject.string(Bytes.ascii("v"), 60_000L);
        assertThat(obj.lfuCounter(60_000L)).isEqualTo(5);

        // First access at counter=5 has p = 1 / (0 * 10 + 1) = 1.0 -> always increments to 6.
        obj.touch(60_000L, 0.99);
        assertThat(obj.lfuCounter(60_000L)).isEqualTo(6);

        // At counter=6, baseVal=1 -> p = 1 / 11 (~0.0909). Sample 0.5 does not increment; 0.05 increments to 7.
        obj.touch(60_500L, 0.50);
        assertThat(obj.lfuCounter(60_500L)).isEqualTo(6);
        obj.touch(61_000L, 0.05);
        assertThat(obj.lfuCounter(61_000L)).isEqualTo(7);

        // 4 minutes later (301_000 ms), counter decays by 4 -> 7 - 4 = 3.
        assertThat(obj.lfuCounter(301_000L)).isEqualTo(3);

        // After 60 minutes without access, counter decays to 0 and never underflows.
        assertThat(obj.lfuCounter(3_660_000L)).isZero();
    }
}
