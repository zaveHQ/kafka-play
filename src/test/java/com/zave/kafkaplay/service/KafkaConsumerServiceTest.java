package com.zave.kafkaplay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import com.zave.kafkaplay.config.ConsumerProperties;
import com.zave.kafkaplay.model.RecordInfo;
import com.zave.kafkaplay.model.consumergroup.ConsumeRequest;

/**
 * {@link KafkaConsumerService} constructs a {@link KafkaConsumer} internally via {@code new}, so it
 * cannot be injected with a mock in the usual way. Instead, these tests use Mockito's
 * {@link Mockito#mockConstruction} to intercept every {@code new KafkaConsumer<>(...)} call made by
 * the service under test and replace it with a mock we fully control.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("KafkaConsumerService")
class KafkaConsumerServiceTest {

    @Mock
    private ConsumerProperties consumerProperties;

    @Captor
    private ArgumentCaptor<Map<TopicPartition, OffsetAndMetadata>> offsetsCaptor;

    private Map<String, Object> baseConfig;
    private KafkaConsumerService kafkaConsumerService;

    @BeforeEach
    void setUp() {
        baseConfig = new HashMap<>(Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092"));
        when(consumerProperties.toMap()).thenReturn(baseConfig);
        kafkaConsumerService = new KafkaConsumerService(consumerProperties);
    }

    private static PartitionInfo partitionInfo(String topic, int partition) {
        return new PartitionInfo(topic, partition, new Node(1, "host", 9092), new Node[0], new Node[0]);
    }

    private static ConsumerRecords<String, String> recordsOf(Map<TopicPartition, List<ConsumerRecord<String, String>>> records) {
        return new ConsumerRecords<>(records, Map.of());
    }

    @Nested
    @DisplayName("consumeRecords")
    class ConsumeRecords {

        @Test
        @DisplayName("returns records up to end offset, sets group id without mutating base config, and commits when requested")
        @SuppressWarnings({ "rawtypes", "unchecked" })
        void consumeRecords_returnsRecordsUpToEndOffset_andCommitsWhenRequested() {
            TopicPartition tp = new TopicPartition("my-topic", 0);
            ConsumeRequest request = new ConsumeRequest("my-topic", 0, "my-group", 0L, 1L, true);
            Map<String, Object>[] capturedConfig = new Map[1];

            try (MockedConstruction<KafkaConsumer> mocked = Mockito.mockConstruction(KafkaConsumer.class, (mock, context) -> {
                capturedConfig[0] = (Map<String, Object>) context.arguments().get(0);
                ConsumerRecord<String, String> record0 = new ConsumerRecord<>("my-topic", 0, 0L, "k0", "v0");
                ConsumerRecord<String, String> record1 = new ConsumerRecord<>("my-topic", 0, 1L, "k1", "v1");
                when(mock.poll(any(Duration.class))).thenReturn(recordsOf(Map.of(tp, List.of(record0, record1))));
            })) {
                List<RecordInfo> result = kafkaConsumerService.consumeRecords(request);

                assertThat(capturedConfig[0]).containsEntry(ConsumerConfig.GROUP_ID_CONFIG, "my-group");
                assertThat(baseConfig).doesNotContainKey(ConsumerConfig.GROUP_ID_CONFIG);

                assertThat(result).hasSize(2);
                assertThat(result.get(0).getOffset()).isEqualTo(0L);
                assertThat(result.get(1).getOffset()).isEqualTo(1L);

                KafkaConsumer<String, String> consumer = mocked.constructed().get(0);
                verify(consumer).assign(List.of(tp));
                verify(consumer).seek(tp, 0L);
                verify(consumer).commitSync(Map.of(tp, new OffsetAndMetadata(2L)));
            }
        }

        @Test
        @DisplayName("stops at end offset even when poll returns additional records beyond it")
        @SuppressWarnings({ "rawtypes", "unchecked" })
        void consumeRecords_batchExceedsEndOffset_stopsAtEndOffset() {
            TopicPartition tp = new TopicPartition("my-topic", 0);
            ConsumeRequest request = new ConsumeRequest("my-topic", 0, "my-group", 0L, 1L, true);

            try (MockedConstruction<KafkaConsumer> mocked = Mockito.mockConstruction(KafkaConsumer.class, (mock, context) -> {
                ConsumerRecord<String, String> record0 = new ConsumerRecord<>("my-topic", 0, 0L, "k0", "v0");
                ConsumerRecord<String, String> record1 = new ConsumerRecord<>("my-topic", 0, 1L, "k1", "v1");
                ConsumerRecord<String, String> record2 = new ConsumerRecord<>("my-topic", 0, 2L, "k2", "v2");
                when(mock.poll(any(Duration.class))).thenReturn(recordsOf(Map.of(tp, List.of(record0, record1, record2))));
            })) {
                List<RecordInfo> result = kafkaConsumerService.consumeRecords(request);

                assertThat(result).extracting(RecordInfo::getOffset).containsExactly(0L, 1L);
                KafkaConsumer<String, String> consumer = mocked.constructed().get(0);
                verify(consumer).commitSync(Map.of(tp, new OffsetAndMetadata(2L)));
            }
        }

        @Test
        @DisplayName("does not commit offsets when commitNeeded is false")
        @SuppressWarnings({ "rawtypes", "unchecked" })
        void consumeRecords_commitNotNeeded_doesNotCommit() {
            TopicPartition tp = new TopicPartition("my-topic", 0);
            ConsumeRequest request = new ConsumeRequest("my-topic", 0, "my-group", 0L, 0L, false);

            try (MockedConstruction<KafkaConsumer> mocked = Mockito.mockConstruction(KafkaConsumer.class, (mock, context) -> {
                ConsumerRecord<String, String> record0 = new ConsumerRecord<>("my-topic", 0, 0L, "k0", "v0");
                when(mock.poll(any(Duration.class))).thenReturn(recordsOf(Map.of(tp, List.of(record0))));
            })) {
                List<RecordInfo> result = kafkaConsumerService.consumeRecords(request);

                assertThat(result).hasSize(1);
                KafkaConsumer<String, String> consumer = mocked.constructed().get(0);
                verify(consumer, never()).commitSync(anyMap());
            }
        }

        @Test
        @Tag("slow")
        @Timeout(value = 10, unit = TimeUnit.SECONDS)
        @DisplayName("throws IllegalStateException when deadline elapses before end offset is reached")
        @SuppressWarnings("rawtypes")
        void consumeRecords_timesOut_throwsIllegalStateException() {
            // No record ever reaches the requested end offset, so the service polls until its
            // internal 5-second deadline elapses. This test therefore takes ~5s to run.
            ConsumeRequest request = new ConsumeRequest("my-topic", 0, "my-group", 0L, 99L, false);

            try (MockedConstruction<KafkaConsumer> mocked = Mockito.mockConstruction(KafkaConsumer.class, (mock, context) ->
                when(mock.poll(any(Duration.class))).thenReturn(ConsumerRecords.empty())
            )) {
                assertThatThrownBy(() -> kafkaConsumerService.consumeRecords(request))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("99");
            }
        }
    }

    @Nested
    @DisplayName("mapGroupToTopic")
    class MapGroupToTopic {

        @Test
        @DisplayName("commits earliest offsets only for uncommitted partitions")
        @SuppressWarnings({ "rawtypes", "unchecked" })
        void mapGroupToTopic_commitsEarliestOffsetForUncommittedPartitionsOnly() {
            TopicPartition tp0 = new TopicPartition("my-topic", 0);
            TopicPartition tp1 = new TopicPartition("my-topic", 1);

            try (MockedConstruction<KafkaConsumer> mocked = Mockito.mockConstruction(KafkaConsumer.class, (mock, context) -> {
                when(mock.partitionsFor("my-topic")).thenReturn(List.of(partitionInfo("my-topic", 0), partitionInfo("my-topic", 1)));
                Map<TopicPartition, OffsetAndMetadata> committed = new HashMap<>();
                committed.put(tp0, new OffsetAndMetadata(50L));
                committed.put(tp1, null);
                when(mock.committed(Set.of(tp0, tp1))).thenReturn(committed);
                when(mock.beginningOffsets(Set.of(tp0, tp1))).thenReturn(Map.of(tp0, 0L, tp1, 5L));
            })) {
                kafkaConsumerService.mapGroupToTopic("my-group", "my-topic");

                KafkaConsumer<String, String> consumer = mocked.constructed().get(0);
                verify(consumer).commitSync(Map.of(tp1, new OffsetAndMetadata(5L)));
            }
        }

        @Test
        @DisplayName("does not commit when all partitions already have committed offsets")
        @SuppressWarnings({ "rawtypes", "unchecked" })
        void mapGroupToTopic_allPartitionsAlreadyCommitted_doesNotCommit() {
            TopicPartition tp0 = new TopicPartition("my-topic", 0);

            try (MockedConstruction<KafkaConsumer> mocked = Mockito.mockConstruction(KafkaConsumer.class, (mock, context) -> {
                when(mock.partitionsFor("my-topic")).thenReturn(List.of(partitionInfo("my-topic", 0)));
                when(mock.committed(Set.of(tp0))).thenReturn(Map.of(tp0, new OffsetAndMetadata(50L)));
                when(mock.beginningOffsets(Set.of(tp0))).thenReturn(Map.of(tp0, 0L));
            })) {
                kafkaConsumerService.mapGroupToTopic("my-group", "my-topic");

                KafkaConsumer<String, String> consumer = mocked.constructed().get(0);
                verify(consumer, never()).commitSync(anyMap());
            }
        }
    }

    @Nested
    @DisplayName("consumeNext")
    class ConsumeNext {

        @Test
        @DisplayName("seeks from committed or earliest offsets and commits next offset per partition")
        @SuppressWarnings({ "rawtypes", "unchecked" })
        void consumeNext_seeksFromCommittedOrEarliestOffset_andCommitsNextOffsetPerPartition() {
            TopicPartition tp0 = new TopicPartition("my-topic", 0);
            TopicPartition tp1 = new TopicPartition("my-topic", 1);
            Set<TopicPartition> partitions = Set.of(tp0, tp1);

            try (MockedConstruction<KafkaConsumer> mocked = Mockito.mockConstruction(KafkaConsumer.class, (mock, context) -> {
                when(mock.partitionsFor("my-topic")).thenReturn(List.of(partitionInfo("my-topic", 0), partitionInfo("my-topic", 1)));
                Map<TopicPartition, OffsetAndMetadata> committed = new HashMap<>();
                committed.put(tp0, new OffsetAndMetadata(10L));
                committed.put(tp1, null);
                when(mock.committed(partitions)).thenReturn(committed);
                when(mock.beginningOffsets(partitions)).thenReturn(Map.of(tp0, 0L, tp1, 0L));

                ConsumerRecord<String, String> rec0a = new ConsumerRecord<>("my-topic", 0, 10L, "k0a", "v0a");
                ConsumerRecord<String, String> rec0b = new ConsumerRecord<>("my-topic", 0, 11L, "k0b", "v0b");
                ConsumerRecord<String, String> rec1 = new ConsumerRecord<>("my-topic", 1, 5L, "k1", "v1");
                when(mock.poll(any(Duration.class))).thenReturn(recordsOf(Map.of(
                    tp0, List.of(rec0a, rec0b),
                    tp1, List.of(rec1)
                )));
            })) {
                List<RecordInfo> result = kafkaConsumerService.consumeNext("my-group", "my-topic", 3);

                assertThat(result).hasSize(3);

                KafkaConsumer<String, String> consumer = mocked.constructed().get(0);
                verify(consumer).assign(partitions);
                verify(consumer).seek(tp0, 10L);
                verify(consumer).seek(tp1, 0L);

                verify(consumer).commitSync(offsetsCaptor.capture());
                Map<TopicPartition, OffsetAndMetadata> committedBack = offsetsCaptor.getValue();
                assertThat(committedBack.get(tp0).offset()).isEqualTo(12L);
                assertThat(committedBack.get(tp1).offset()).isEqualTo(6L);
            }
        }

        @Test
        @DisplayName("caps returned records at max and only commits offsets for returned records")
        @SuppressWarnings({ "rawtypes", "unchecked" })
        void consumeNext_pollReturnsMoreThanMax_capsAtMaxAndCommitsOnlyReturned() {
            TopicPartition tp = new TopicPartition("my-topic", 0);
            Set<TopicPartition> partitions = Set.of(tp);

            try (MockedConstruction<KafkaConsumer> mocked = Mockito.mockConstruction(KafkaConsumer.class, (mock, context) -> {
                when(mock.partitionsFor("my-topic")).thenReturn(List.of(partitionInfo("my-topic", 0)));
                when(mock.committed(partitions)).thenReturn(Map.of(tp, new OffsetAndMetadata(0L)));
                when(mock.beginningOffsets(partitions)).thenReturn(Map.of(tp, 0L));

                ConsumerRecord<String, String> rec0 = new ConsumerRecord<>("my-topic", 0, 0L, "k0", "v0");
                ConsumerRecord<String, String> rec1 = new ConsumerRecord<>("my-topic", 0, 1L, "k1", "v1");
                ConsumerRecord<String, String> rec2 = new ConsumerRecord<>("my-topic", 0, 2L, "k2", "v2");
                when(mock.poll(any(Duration.class))).thenReturn(recordsOf(Map.of(tp, List.of(rec0, rec1, rec2))));
            })) {
                List<RecordInfo> result = kafkaConsumerService.consumeNext("my-group", "my-topic", 2);

                assertThat(result).extracting(RecordInfo::getOffset).containsExactly(0L, 1L);
                KafkaConsumer<String, String> consumer = mocked.constructed().get(0);
                verify(consumer).commitSync(Map.of(tp, new OffsetAndMetadata(2L)));
            }
        }

        @Test
        @DisplayName("returns empty without polling or committing when max is zero")
        @SuppressWarnings({ "rawtypes", "unchecked" })
        void consumeNext_maxZero_returnsEmptyWithoutPollingOrCommitting() {
            TopicPartition tp = new TopicPartition("my-topic", 0);
            Set<TopicPartition> partitions = Set.of(tp);

            try (MockedConstruction<KafkaConsumer> mocked = Mockito.mockConstruction(KafkaConsumer.class, (mock, context) -> {
                when(mock.partitionsFor("my-topic")).thenReturn(List.of(partitionInfo("my-topic", 0)));
                when(mock.committed(partitions)).thenReturn(Map.of(tp, new OffsetAndMetadata(0L)));
                when(mock.beginningOffsets(partitions)).thenReturn(Map.of(tp, 0L));
            })) {
                List<RecordInfo> result = kafkaConsumerService.consumeNext("my-group", "my-topic", 0);

                assertThat(result).isEmpty();
                KafkaConsumer<String, String> consumer = mocked.constructed().get(0);
                verify(consumer, never()).poll(any(Duration.class));
                verify(consumer, never()).commitSync(anyMap());
            }
        }

        @Test
        @DisplayName("stops polling early when an empty poll follows received records")
        @SuppressWarnings({ "rawtypes", "unchecked" })
        void consumeNext_pollReturnsEmptyAfterSomeRecords_stopsPollingEarly() {
            TopicPartition tp = new TopicPartition("my-topic", 0);
            Set<TopicPartition> partitions = Set.of(tp);

            try (MockedConstruction<KafkaConsumer> mocked = Mockito.mockConstruction(KafkaConsumer.class, (mock, context) -> {
                when(mock.partitionsFor("my-topic")).thenReturn(List.of(partitionInfo("my-topic", 0)));
                when(mock.committed(partitions)).thenReturn(Map.of(tp, new OffsetAndMetadata(0L)));
                when(mock.beginningOffsets(partitions)).thenReturn(Map.of(tp, 0L));

                ConsumerRecord<String, String> record = new ConsumerRecord<>("my-topic", 0, 0L, "k", "v");
                when(mock.poll(any(Duration.class))).thenReturn(recordsOf(Map.of(tp, List.of(record))), ConsumerRecords.empty());
            })) {
                // max is higher than what will ever be produced, so the test proves the loop breaks
                // as soon as a poll returns nothing more, instead of waiting out the full deadline.
                List<RecordInfo> result = kafkaConsumerService.consumeNext("my-group", "my-topic", 10);

                assertThat(result).hasSize(1);
                KafkaConsumer<String, String> consumer = mocked.constructed().get(0);
                verify(consumer).commitSync(Map.of(tp, new OffsetAndMetadata(1L)));
            }
        }
    }
}
