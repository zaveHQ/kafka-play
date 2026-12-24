package com.zave.kafkaplay.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.springframework.stereotype.Service;

import com.zave.kafkaplay.config.ConsumerProperties;
import com.zave.kafkaplay.model.RecordInfo;
import com.zave.kafkaplay.model.consumergroup.ConsumeRequest;
import com.zave.kafkaplay.util.KafkaUtil;

@Service
public class KafkaConsumerService {

    private static final Logger LOGGER = Logger.getLogger(KafkaConsumerService.class.getName());

    private static final long CONSUME_TIMEOUT_MS = 5000;

    private final ConsumerProperties consumerProperties;

    public KafkaConsumerService(ConsumerProperties consumerProperties) {
        this.consumerProperties = consumerProperties;
    }

    // Per-call copy so concurrent requests never share or mutate the singleton's group id
    private Map<String, Object> consumerConfig(String groupId) {
        Map<String, Object> config = new HashMap<>(consumerProperties.toMap());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        return config;
    }

    private Set<TopicPartition> partitionsOf(KafkaConsumer<String, String> consumer, String topic) {
        return consumer.partitionsFor(topic).stream()
            .map(info -> new TopicPartition(topic, info.partition()))
            .collect(Collectors.toSet());
    }

    public List<RecordInfo> consumeRecords(ConsumeRequest request) {

        List<RecordInfo> recordInfos = new ArrayList<>();
        long deadline = System.currentTimeMillis() + CONSUME_TIMEOUT_MS;

        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerConfig(request.getGroupId()))) {
            TopicPartition tp = new TopicPartition(request.getTopic(), request.getPartition());
            consumer.assign(List.of(tp));
            consumer.seek(tp, request.getStartOffset());

            while (System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> consumerRecords = consumer.poll(Duration.ofMillis(100));

                for (ConsumerRecord<String, String> consumerRecord : consumerRecords) {
                    recordInfos.add(KafkaUtil.getRecordInfo(consumerRecord));
                    if (consumerRecord.offset() >= request.getEndOffset())
                    {
                        if(request.isCommitNeeded()) {
                            consumer.commitSync(Map.of(tp, new OffsetAndMetadata(consumerRecord.offset() + 1)));
                            LOGGER.log(Level.INFO, "Committed offset for group: {0}", request.getGroupId());
                        }
                        return recordInfos;
                    }
                }
            }
        }
        throw new IllegalStateException("Timed out before reaching end offset " + request.getEndOffset());
    }

    /**
     * Kafka has no "create group" API: a group exists once it holds committed offsets.
     * Commits the earliest offset of every partition of the topic for the group, which maps group to topic.
     * Partitions the group has already committed are left untouched.
     */
    public void mapGroupToTopic(String groupId, String topic) {
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerConfig(groupId))) {
            Set<TopicPartition> partitions = partitionsOf(consumer, topic);

            Map<TopicPartition, OffsetAndMetadata> committed = consumer.committed(partitions);
            Map<TopicPartition, Long> earliest = consumer.beginningOffsets(partitions);

            Map<TopicPartition, OffsetAndMetadata> toCommit = new HashMap<>();
            for (TopicPartition tp : partitions) {
                if (committed.get(tp) == null) {
                    toCommit.put(tp, new OffsetAndMetadata(earliest.get(tp)));
                }
            }
            if (!toCommit.isEmpty()) {
                consumer.commitSync(toCommit);
            }
            LOGGER.log(Level.INFO, "Group {0} mapped to topic {1}", new Object[] { groupId, topic });
        }
    }

    /**
     * Consumes up to {@code max} records for the group starting at its committed offsets,
     * then commits the offset following the last record returned for each partition.
     */
    public List<RecordInfo> consumeNext(String groupId, String topic, int max) {

        List<RecordInfo> recordInfos = new ArrayList<>();
        Map<TopicPartition, OffsetAndMetadata> toCommit = new HashMap<>();
        long deadline = System.currentTimeMillis() + CONSUME_TIMEOUT_MS;

        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerConfig(groupId))) {
            Set<TopicPartition> partitions = partitionsOf(consumer, topic);
            consumer.assign(partitions);

            Map<TopicPartition, OffsetAndMetadata> committed = consumer.committed(partitions);
            Map<TopicPartition, Long> earliest = consumer.beginningOffsets(partitions);
            for (TopicPartition tp : partitions) {
                OffsetAndMetadata offset = committed.get(tp);
                consumer.seek(tp, offset != null ? offset.offset() : earliest.get(tp));
            }

            while (recordInfos.size() < max && System.currentTimeMillis() < deadline) {
                ConsumerRecords<String, String> consumerRecords = consumer.poll(Duration.ofMillis(300));
                if (consumerRecords.isEmpty() && !recordInfos.isEmpty()) {
                    break;
                }
                for (ConsumerRecord<String, String> consumerRecord : consumerRecords) {
                    if (recordInfos.size() >= max) {
                        break;
                    }
                    recordInfos.add(KafkaUtil.getRecordInfo(consumerRecord));
                    toCommit.put(new TopicPartition(consumerRecord.topic(), consumerRecord.partition()),
                        new OffsetAndMetadata(consumerRecord.offset() + 1));
                }
            }

            if (!toCommit.isEmpty()) {
                consumer.commitSync(toCommit);
                LOGGER.log(Level.INFO, "Group {0} consumed {1} records from {2}", new Object[] { groupId, recordInfos.size(), topic });
            }
        }
        return recordInfos;
    }
}
