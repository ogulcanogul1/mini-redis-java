package io.github.ogulcanogul1.miniredis.ds;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class BloomFilterTest {

    @Test
    void optimalSizingNoFalseNegativesAndBoundedFalsePositives() {
        BloomFilter bf = BloomFilter.create(0.01, 500);
        assertThat(bf.bitSize()).isGreaterThanOrEqualTo(4_800);
        assertThat(bf.hashFunctions()).isBetween(6, 8);

        assertThat(bf.add(Bytes.ascii("member:0"))).isTrue();
        // Re-adding an existing item returns false (no new bits set).
        assertThat(bf.add(Bytes.ascii("member:0"))).isFalse();

        for (int i = 1; i < 500; i++) {
            Bytes item = Bytes.ascii("member:" + i);
            bf.add(item);
            assertThat(bf.mightContain(item)).isTrue();
        }

        int falsePositives = 0;
        for (int i = 500; i < 2_500; i++) {
            if (bf.mightContain(Bytes.ascii("member:" + i))) {
                falsePositives++;
            }
        }
        // Expected ~1% of 2000 = ~20; allow generous 3% ceiling for deterministic seed.
        assertThat(falsePositives).isLessThanOrEqualTo(60);
    }

    @Test
    void rejectsInvalidParametersAndDefensivelyCopiesWords() {
        assertThatThrownBy(() -> BloomFilter.create(0.0, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BloomFilter.create(1.0, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BloomFilter.create(0.01, 0)).isInstanceOf(IllegalArgumentException.class);

        BloomFilter bf = BloomFilter.create(0.05, 64);
        bf.add(Bytes.ascii("x"));
        long[] words = bf.toWordArray();
        words[0] = 0L;
        assertThat(bf.mightContain(Bytes.ascii("x"))).isTrue();
    }
}
