package com.zave.kafkaplay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import com.zave.kafkaplay.model.RecordInfo;

@ExtendWith(MockitoExtension.class)
@DisplayName("KafkaProducerService")
class KafkaProducerServiceTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Captor
    private ArgumentCaptor<ProducerRecord<String, String>> producerRecordCaptor;

    private KafkaProducerService kafkaProducerService;

    @BeforeEach
    void setUp() {
        kafkaProducerService = new KafkaProducerService(kafkaTemplate);
    }

    private static RecordMetadata recordMetadata(String topic, int partition, long offset, long timestamp) {
        return new RecordMetadata(new TopicPartition(topic, partition), offset, 0, timestamp, 0, 0);
    }

    @Nested
    @DisplayName("produce")
    class Produce {

        @Test
        @DisplayName("returns broker-assigned partition, offset, and timestamp for a single record")
        void produce_singleRecord_returnsRecordWithBrokerAssignedPartitionOffset() throws Exception {
            RecordInfo recordInfo = new RecordInfo();
            recordInfo.setTopic("my-topic");
            recordInfo.setKey("key");
            recordInfo.setValue("value");

            when(kafkaTemplate.send(ArgumentMatchers.<ProducerRecord<String, String>>any())).thenAnswer(invocation -> {
                ProducerRecord<String, String> sent = invocation.getArgument(0);
                SendResult<String, String> sendResult = new SendResult<>(sent, recordMetadata("my-topic", 2, 42L, 1_000L));
                return CompletableFuture.completedFuture(sendResult);
            });

            List<RecordInfo> result = kafkaProducerService.produce(List.of(recordInfo));

            verify(kafkaTemplate).send(producerRecordCaptor.capture());
            ProducerRecord<String, String> sentRecord = producerRecordCaptor.getValue();
            assertThat(sentRecord.topic()).isEqualTo("my-topic");
            assertThat(sentRecord.partition()).isNull();
            assertThat(sentRecord.key()).isEqualTo("key");
            assertThat(sentRecord.value()).isEqualTo("value");

            assertThat(result).hasSize(1);
            RecordInfo produced = result.get(0);
            assertThat(produced.getTopic()).isEqualTo("my-topic");
            assertThat(produced.getPartition()).isEqualTo(2);
            assertThat(produced.getOffset()).isEqualTo(42L);
            assertThat(produced.getTimestamp()).isEqualTo(1_000L);
            assertThat(produced.getKey()).isEqualTo("key");
            assertThat(produced.getValue()).isEqualTo("value");
            verify(kafkaTemplate).flush();
        }

        @Test
        @DisplayName("sends all records in order and flushes once")
        void produce_multipleRecords_sendsAllAndFlushes_preservesOrder() throws Exception {
            RecordInfo first = new RecordInfo("my-topic", 0, "key-1", "value-1");
            RecordInfo second = new RecordInfo("my-topic", 1, "key-2", "value-2");
            when(kafkaTemplate.send(ArgumentMatchers.<ProducerRecord<String, String>>any())).thenAnswer(invocation -> {
                ProducerRecord<String, String> sent = invocation.getArgument(0);
                long offset = sent.partition() == 0 ? 10L : 20L;
                SendResult<String, String> sendResult =
                    new SendResult<>(sent, recordMetadata("my-topic", sent.partition(), offset, 1_000L));
                return CompletableFuture.completedFuture(sendResult);
            });

            List<RecordInfo> result = kafkaProducerService.produce(List.of(first, second));

            verify(kafkaTemplate, times(2)).send(producerRecordCaptor.capture());
            assertThat(producerRecordCaptor.getAllValues())
                .extracting(ProducerRecord::topic, ProducerRecord::partition, ProducerRecord::key, ProducerRecord::value)
                .containsExactly(
                    tuple("my-topic", 0, "key-1", "value-1"),
                    tuple("my-topic", 1, "key-2", "value-2")
                );

            assertThat(result).hasSize(2);
            assertThat(result.get(0).getKey()).isEqualTo("key-1");
            assertThat(result.get(0).getOffset()).isEqualTo(10L);
            assertThat(result.get(1).getKey()).isEqualTo("key-2");
            assertThat(result.get(1).getOffset()).isEqualTo(20L);
            verify(kafkaTemplate).flush();
        }

        @Test
        @DisplayName("propagates CompletionException when a send fails")
        void produce_sendFailure_propagatesException() {
            List<RecordInfo> records = List.of(new RecordInfo("my-topic", 0, "key", "value"));
            CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
            failed.completeExceptionally(new RuntimeException("broker unavailable"));
            when(kafkaTemplate.send(ArgumentMatchers.<ProducerRecord<String, String>>any())).thenReturn(failed);

            assertThatThrownBy(() -> kafkaProducerService.produce(records))
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(RuntimeException.class)
                .hasMessageContaining("broker unavailable");
            verify(kafkaTemplate).flush();
        }

        @Test
        @DisplayName("propagates CompletionException when one record in a batch fails")
        void produce_partialBatchFailure_propagatesExceptionAfterFlush() {
            List<RecordInfo> records = List.of(
                new RecordInfo("my-topic", 0, "key-1", "value-1"),
                new RecordInfo("my-topic", 1, "key-2", "value-2")
            );
            ProducerRecord<String, String> sentFirst = new ProducerRecord<>("my-topic", 0, "key-1", "value-1");
            CompletableFuture<SendResult<String, String>> succeeded = CompletableFuture.completedFuture(
                new SendResult<>(sentFirst, recordMetadata("my-topic", 0, 10L, 1_000L)));
            CompletableFuture<SendResult<String, String>> failed = new CompletableFuture<>();
            failed.completeExceptionally(new RuntimeException("partition offline"));

            when(kafkaTemplate.send(ArgumentMatchers.<ProducerRecord<String, String>>any()))
                .thenReturn(succeeded)
                .thenReturn(failed);

            assertThatThrownBy(() -> kafkaProducerService.produce(records))
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(RuntimeException.class)
                .hasMessageContaining("partition offline");
            verify(kafkaTemplate).flush();
        }

        @Test
        @DisplayName("returns empty list without sending when input is empty")
        void produce_emptyList_returnsEmptyList() throws Exception {
            List<RecordInfo> result = kafkaProducerService.produce(List.of());

            assertThat(result).isEmpty();
            verify(kafkaTemplate, never()).send(ArgumentMatchers.<ProducerRecord<String, String>>any());
            verify(kafkaTemplate).flush();
        }
    }
}
