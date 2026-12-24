package com.zave.kafkaplay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.TopicPartitionInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.zave.kafkaplay.kafka.KafkaAdminService;
import com.zave.kafkaplay.model.dashboard.OffsetRow;

@ExtendWith(MockitoExtension.class)
@DisplayName("DashboardService")
class DashboardServiceTest {

    @Mock
    private KafkaAdminService kafkaAdminService;

    @Mock
    private KafkaConsumerService kafkaConsumerService;

    private DashboardService dashboardService;

    @BeforeEach
    void setUp() {
        dashboardService = new DashboardService(kafkaAdminService, kafkaConsumerService);
    }

    private static TopicDescription topicWithPartitions(String topic, int... partitions) {
        List<TopicPartitionInfo> partitionInfos = Arrays.stream(partitions)
            .mapToObj(p -> new TopicPartitionInfo(p, new Node(1, "host", 9092), List.of(), List.of()))
            .toList();
        return new TopicDescription(topic, false, partitionInfos);
    }

    @Nested
    @DisplayName("group registration and listing")
    class GroupManagement {

        @Test
        @DisplayName("registerGroup adds a new group with no topics")
        void registerGroup_addsNewGroupWithNoTopics() throws Exception {
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of());

            dashboardService.registerGroup("group-a");

            assertThat(dashboardService.listGroups()).containsExactly("group-a");
        }

        @Test
        @DisplayName("registerGroup is idempotent when called multiple times")
        void registerGroup_calledTwice_isIdempotent() throws Exception {
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of());

            dashboardService.registerGroup("group-a");
            dashboardService.registerGroup("group-a");

            assertThat(dashboardService.listGroups()).containsExactly("group-a");
        }

        @Test
        @DisplayName("mapGroupToTopic delegates to consumer service and tracks the group")
        void mapGroupToTopic_delegatesToConsumerService_andTracksTopic() throws Exception {
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of());

            dashboardService.mapGroupToTopic("group-a", "topic-x");

            verify(kafkaConsumerService).mapGroupToTopic("group-a", "topic-x");
            assertThat(dashboardService.listGroups()).containsExactly("group-a");
        }

        @Test
        @DisplayName("mapGroupToTopic does not register group when consumer service throws")
        void mapGroupToTopic_whenConsumerServiceThrows_doesNotRegisterGroup() throws Exception {
            doThrow(new RuntimeException("kafka error"))
                .when(kafkaConsumerService).mapGroupToTopic("group-a", "topic-x");
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of());

            assertThatThrownBy(() -> dashboardService.mapGroupToTopic("group-a", "topic-x"))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("kafka error");
            assertThat(dashboardService.listGroups()).isEmpty();
        }

        @Test
        @DisplayName("listGroups merges Kafka and registered groups sorted and deduplicated")
        void listGroups_mergesKafkaGroupsWithRegisteredGroups_sortedAndDeduplicated() throws Exception {
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of("b-group", "a-group"));
            dashboardService.registerGroup("c-group");
            dashboardService.registerGroup("a-group");

            Set<String> groups = dashboardService.listGroups();

            assertThat(groups).containsExactly("a-group", "b-group", "c-group");
        }
    }

    @Nested
    @DisplayName("overview")
    class Overview {

        @Test
        @DisplayName("builds rows from committed offsets and latest log-end offsets")
        void overview_buildsRowsFromCommittedOffsetsAndLogEndOffsets() throws Exception {
            TopicPartition tp = new TopicPartition("topic-x", 0);
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of("group-a"));
            when(kafkaAdminService.listConsumerGroupOffsets("group-a")).thenReturn(Map.of(tp, new OffsetAndMetadata(5L)));
            when(kafkaAdminService.describeTopic("topic-x")).thenReturn(topicWithPartitions("topic-x", 0));
            when(kafkaAdminService.getOffsetInfo(eq(Set.of(tp)), any(OffsetSpec.LatestSpec.class)))
                .thenReturn(Map.of(tp, new ListOffsetsResultInfo(10L, -1L, Optional.empty())));

            List<OffsetRow> rows = dashboardService.overview();

            assertThat(rows).containsExactly(new OffsetRow("group-a", "topic-x", 0, 10L, 5L, 5L));
        }

        @Test
        @DisplayName("sorts rows by group, topic, and partition ascending")
        void overview_sortsRowsByGroupTopicAndPartition() throws Exception {
            TopicPartition tp0 = new TopicPartition("topic-x", 0);
            TopicPartition tp1 = new TopicPartition("topic-x", 1);
            TopicPartition tp2 = new TopicPartition("topic-x", 2);
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of("group-a"));
            when(kafkaAdminService.listConsumerGroupOffsets("group-a")).thenReturn(Map.of(
                tp2, new OffsetAndMetadata(2L),
                tp0, new OffsetAndMetadata(0L),
                tp1, new OffsetAndMetadata(1L)
            ));
            when(kafkaAdminService.describeTopic("topic-x")).thenReturn(topicWithPartitions("topic-x", 2, 0, 1));
            when(kafkaAdminService.getOffsetInfo(eq(Set.of(tp0, tp1, tp2)), any(OffsetSpec.LatestSpec.class)))
                .thenReturn(Map.of(
                    tp0, new ListOffsetsResultInfo(10L, -1L, Optional.empty()),
                    tp1, new ListOffsetsResultInfo(10L, -1L, Optional.empty()),
                    tp2, new ListOffsetsResultInfo(10L, -1L, Optional.empty())
                ));

            List<OffsetRow> rows = dashboardService.overview();

            assertThat(rows).extracting(OffsetRow::partition).containsExactly(0, 1, 2);
        }

        @Test
        @DisplayName("skips topics that throw ExecutionException when described")
        void overview_skipsTopicsThatNoLongerExist() throws Exception {
            TopicPartition tp = new TopicPartition("deleted-topic", 0);
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of("group-a"));
            when(kafkaAdminService.listConsumerGroupOffsets("group-a")).thenReturn(Map.of(tp, new OffsetAndMetadata(5L)));
            when(kafkaAdminService.describeTopic("deleted-topic"))
                .thenThrow(new ExecutionException("topic gone", new RuntimeException("unknown topic")));

            List<OffsetRow> rows = dashboardService.overview();

            assertThat(rows).isEmpty();
            verify(kafkaAdminService, never()).getOffsetInfo(any(), any());
        }

        @Test
        @DisplayName("skips topics when describeTopic returns null")
        void overview_nullTopicDescription_skipsTopic() throws Exception {
            TopicPartition tp = new TopicPartition("missing-topic", 0);
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of("group-a"));
            when(kafkaAdminService.listConsumerGroupOffsets("group-a")).thenReturn(Map.of(tp, new OffsetAndMetadata(5L)));
            when(kafkaAdminService.describeTopic("missing-topic")).thenReturn(null);

            List<OffsetRow> rows = dashboardService.overview();

            assertThat(rows).isEmpty();
            verify(kafkaAdminService, never()).getOffsetInfo(any(), any());
        }

        @Test
        @DisplayName("restores thread interrupt flag on InterruptedException")
        void overview_handlesInterruptedException_restoresInterruptFlag() throws Exception {
            TopicPartition tp = new TopicPartition("topic-x", 0);
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of("group-a"));
            when(kafkaAdminService.listConsumerGroupOffsets("group-a")).thenReturn(Map.of(tp, new OffsetAndMetadata(5L)));
            when(kafkaAdminService.describeTopic("topic-x")).thenThrow(new InterruptedException("interrupted"));

            try {
                List<OffsetRow> rows = dashboardService.overview();

                assertThat(rows).isEmpty();
                assertThat(Thread.currentThread().isInterrupted()).isTrue();
            } finally {
                Thread.interrupted(); // clear the flag so it doesn't leak into other tests
            }
        }

        @Test
        @DisplayName("returns empty list without querying offsets when no topics exist")
        void overview_noPartitionsAcrossAnyTopic_returnsEmptyList() throws Exception {
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of());

            List<OffsetRow> rows = dashboardService.overview();

            assertThat(rows).isEmpty();
            verify(kafkaAdminService, never()).getOffsetInfo(any(), any());
        }

        @Test
        @DisplayName("skips partitions missing from log-end offset response")
        void overview_missingLogEndForPartition_skipsRow() throws Exception {
            TopicPartition tp0 = new TopicPartition("topic-x", 0);
            TopicPartition tp1 = new TopicPartition("topic-x", 1);
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of("group-a"));
            when(kafkaAdminService.listConsumerGroupOffsets("group-a"))
                .thenReturn(Map.of(tp0, new OffsetAndMetadata(1L), tp1, new OffsetAndMetadata(2L)));
            when(kafkaAdminService.describeTopic("topic-x")).thenReturn(topicWithPartitions("topic-x", 0, 1));
            // Only tp0 has log-end info back from the admin client; tp1 is missing (e.g. partial admin response)
            when(kafkaAdminService.getOffsetInfo(eq(Set.of(tp0, tp1)), any(OffsetSpec.LatestSpec.class)))
                .thenReturn(Map.of(tp0, new ListOffsetsResultInfo(10L, -1L, Optional.empty())));

            List<OffsetRow> rows = dashboardService.overview();

            assertThat(rows).containsExactly(new OffsetRow("group-a", "topic-x", 0, 10L, 1L, 9L));
        }

        @Test
        @DisplayName("sets consumed offset to null and lag to produced when group has no committed offset")
        void overview_groupWithNoCommittedOffset_consumedIsNullAndLagEqualsProduced() throws Exception {
            TopicPartition tp = new TopicPartition("topic-x", 0);
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of());
            dashboardService.mapGroupToTopic("group-a", "topic-x");
            when(kafkaAdminService.listConsumerGroupOffsets("group-a")).thenReturn(Map.of());
            when(kafkaAdminService.describeTopic("topic-x")).thenReturn(topicWithPartitions("topic-x", 0));
            when(kafkaAdminService.getOffsetInfo(eq(Set.of(tp)), any(OffsetSpec.LatestSpec.class)))
                .thenReturn(Map.of(tp, new ListOffsetsResultInfo(7L, -1L, Optional.empty())));

            List<OffsetRow> rows = dashboardService.overview();

            assertThat(rows).hasSize(1);
            OffsetRow row = rows.get(0);
            assertThat(row.consumedOffset()).isNull();
            assertThat(row.producedOffset()).isEqualTo(7L);
            assertThat(row.lag()).isEqualTo(7L);
        }
    }
}
