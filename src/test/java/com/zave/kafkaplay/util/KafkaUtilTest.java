package com.zave.kafkaplay.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.zave.kafkaplay.model.RecordInfo;
import com.zave.kafkaplay.model.consumergroup.ConsumerGroupOffsetsInfo;

@DisplayName("KafkaUtil")
class KafkaUtilTest {

    @Nested
    @DisplayName("getProducerRecord")
    class GetProducerRecord {

        @Test
        @DisplayName("sets partition, key, and value when partition is provided")
        void getProducerRecord_withPartition_setsPartitionKeyValue() {
            RecordInfo recordInfo = new RecordInfo("my-topic", 2, null, null, "key", "value");

            ProducerRecord<String, String> producerRecord = KafkaUtil.getProducerRecord(recordInfo);

            assertThat(producerRecord.topic()).isEqualTo("my-topic");
            assertThat(producerRecord.partition()).isEqualTo(2);
            assertThat(producerRecord.key()).isEqualTo("key");
            assertThat(producerRecord.value()).isEqualTo("value");
        }

        @Test
        @DisplayName("omits partition when partition is null")
        void getProducerRecord_withoutPartition_omitsPartition() {
            RecordInfo recordInfo = new RecordInfo();
            recordInfo.setTopic("my-topic");
            recordInfo.setKey("key");
            recordInfo.setValue("value");

            ProducerRecord<String, String> producerRecord = KafkaUtil.getProducerRecord(recordInfo);

            assertThat(producerRecord.topic()).isEqualTo("my-topic");
            assertThat(producerRecord.partition()).isNull();
            assertThat(producerRecord.key()).isEqualTo("key");
            assertThat(producerRecord.value()).isEqualTo("value");
        }
    }

    @Nested
    @DisplayName("getRecordInfo")
    class GetRecordInfo {

        @Test
        @DisplayName("maps all fields from ConsumerRecord")
        void getRecordInfo_mapsAllFieldsFromConsumerRecord() {
            ConsumerRecord<String, String> consumerRecord =
                new ConsumerRecord<>("my-topic", 1, 42L, 1_700_000_000_000L, null, 0, 0, "key", "value", new RecordHeaders(), Optional.empty());

            RecordInfo recordInfo = KafkaUtil.getRecordInfo(consumerRecord);

            assertThat(recordInfo.getTopic()).isEqualTo("my-topic");
            assertThat(recordInfo.getPartition()).isEqualTo(1);
            assertThat(recordInfo.getOffset()).isEqualTo(42L);
            assertThat(recordInfo.getTimestamp()).isEqualTo(1_700_000_000_000L);
            assertThat(recordInfo.getKey()).isEqualTo("key");
            assertThat(recordInfo.getValue()).isEqualTo("value");
        }
    }

    @Nested
    @DisplayName("getTpVsOffsetMeta")
    class GetTpVsOffsetMeta {

        @Test
        @DisplayName("maps offset entries into a TopicPartition-keyed map")
        void getTpVsOffsetMeta_mapsListToTopicPartitionKeyedMap() {
            List<ConsumerGroupOffsetsInfo> input = List.of(
                new ConsumerGroupOffsetsInfo("topic-a", 0, 10L, "meta-a"),
                new ConsumerGroupOffsetsInfo("topic-b", 1, 20L, "meta-b")
            );

            Map<TopicPartition, OffsetAndMetadata> result = KafkaUtil.getTpVsOffsetMeta(input);

            assertThat(result).hasSize(2);
            assertThat(result.get(new TopicPartition("topic-a", 0)))
                .extracting(OffsetAndMetadata::offset, OffsetAndMetadata::metadata)
                .containsExactly(10L, "meta-a");
            assertThat(result.get(new TopicPartition("topic-b", 1)))
                .extracting(OffsetAndMetadata::offset, OffsetAndMetadata::metadata)
                .containsExactly(20L, "meta-b");
        }

        @Test
        @DisplayName("returns empty map for empty input list")
        void getTpVsOffsetMeta_emptyList_returnsEmptyMap() {
            Map<TopicPartition, OffsetAndMetadata> result = KafkaUtil.getTpVsOffsetMeta(List.of());

            assertThat(result).isEmpty();
        }
    }
}
