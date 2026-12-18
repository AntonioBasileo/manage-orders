package it.manage.orders.config.kafka;

import org.apache.kafka.common.compress.Compression;
import org.apache.kafka.common.record.internal.MemoryRecords;
import org.apache.kafka.common.record.internal.SimpleRecord;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le librerie di compressione sono forzate a versioni diverse da quelle di {@code kafka-clients}: un topic
 * può contenere batch compressi da altri produttori, che il consumer deve saper leggere.
 */
class KafkaCompressionTest {

    @ParameterizedTest
    @ValueSource(strings = {"snappy", "lz4"})
    void shouldRoundTripACompressedBatch(String type) {
        byte[] value = "ordine ".repeat(200).getBytes(StandardCharsets.UTF_8);

        var records = MemoryRecords.withRecords(Compression.of(type).build(), new SimpleRecord(value));

        var batch = records.batches().iterator().next();
        assertThat(batch.compressionType().name).isEqualTo(type);
        assertThat(records.sizeInBytes()).isLessThan(value.length);
        // l'iterazione decomprime il batch
        var read = batch.iterator().next().value();
        var bytes = new byte[read.remaining()];
        read.get(bytes);
        assertThat(bytes).isEqualTo(value);
    }
}
