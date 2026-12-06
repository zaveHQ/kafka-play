package com.zave.kafkaplay.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.springframework.stereotype.Service;

import com.zave.kafkaplay.kafka.KafkaAdminService;
import com.zave.kafkaplay.model.dashboard.OffsetRow;

@Service
public class DashboardService {

    private static final Logger LOGGER = Logger.getLogger(DashboardService.class.getName());

    private final KafkaAdminService kafkaAdminService;
    private final KafkaConsumerService kafkaConsumerService;

    // Groups registered from the dashboard that may not hold any committed offsets yet, with their mapped topics
    private final Map<String, Set<String>> registeredGroups = new ConcurrentHashMap<>();

    public DashboardService(KafkaAdminService kafkaAdminService, KafkaConsumerService kafkaConsumerService) {
        this.kafkaAdminService = kafkaAdminService;
        this.kafkaConsumerService = kafkaConsumerService;
    }

    public void registerGroup(String groupId) {
        registeredGroups.computeIfAbsent(groupId, g -> ConcurrentHashMap.newKeySet());
    }

    public void mapGroupToTopic(String groupId, String topic) {
        kafkaConsumerService.mapGroupToTopic(groupId, topic);
        registeredGroups.computeIfAbsent(groupId, g -> ConcurrentHashMap.newKeySet()).add(topic);
    }

    public Set<String> listGroups() throws Exception {
        Set<String> groups = new TreeSet<>(kafkaAdminService.listConsumerGroups());
        groups.addAll(registeredGroups.keySet());
        return groups;
    }

    public List<OffsetRow> overview() throws Exception {
        // group -> topics, from committed offsets in Kafka plus the dashboard's own mappings
        Map<String, Set<String>> groupTopics = new TreeMap<>();
        Map<String, Map<TopicPartition, OffsetAndMetadata>> committedByGroup = new TreeMap<>();

        for (String group : listGroups()) {
            Map<TopicPartition, OffsetAndMetadata> committed = kafkaAdminService.listConsumerGroupOffsets(group);
            committedByGroup.put(group, committed);
            Set<String> topics = new TreeSet<>(registeredGroups.getOrDefault(group, Set.of()));
            committed.keySet().forEach(tp -> topics.add(tp.topic()));
            groupTopics.put(group, topics);
        }

        // topic -> partitions (topics that were deleted are skipped)
        Map<String, Set<TopicPartition>> topicPartitions = new TreeMap<>();
        for (String topic : groupTopics.values().stream().flatMap(Set::stream).collect(Collectors.toSet())) {
            try {
                TopicDescription description = kafkaAdminService.describeTopic(topic);
                if (description != null) {
                    topicPartitions.put(topic, description.partitions().stream()
                        .map(p -> new TopicPartition(topic, p.partition()))
                        .collect(Collectors.toSet()));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException e) {
                // Topic no longer exists (e.g. UnknownTopicOrPartitionException) - skip it
                LOGGER.log(Level.WARNING, "Skipping topic {0}: {1}", new Object[] { topic, e.getMessage() });
            }
        }

        Set<TopicPartition> allPartitions = topicPartitions.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
        Map<TopicPartition, ListOffsetsResultInfo> logEnds = allPartitions.isEmpty()
            ? Map.of()
            : kafkaAdminService.getOffsetInfo(allPartitions, OffsetSpec.latest());

        List<OffsetRow> rows = new ArrayList<>();
        groupTopics.forEach((group, topics) -> {
            Map<TopicPartition, OffsetAndMetadata> committed = committedByGroup.get(group);
            for (String topic : topics) {
                topicPartitions.getOrDefault(topic, Set.of()).stream()
                    .sorted((a, b) -> Integer.compare(a.partition(), b.partition()))
                    .forEach(tp -> {
                        ListOffsetsResultInfo logEnd = logEnds.get(tp);
                        if (logEnd == null) {
                            // No log-end offset available for this partition (e.g. partial admin response) - skip it
                            return;
                        }
                        long produced = logEnd.offset();
                        OffsetAndMetadata offset = committed.get(tp);
                        Long consumed = offset != null ? offset.offset() : null;
                        rows.add(new OffsetRow(group, topic, tp.partition(), produced, consumed,
                            produced - (consumed != null ? consumed : 0)));
                    });
            }
        });
        return rows;
    }
}
