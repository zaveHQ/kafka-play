package com.zave.kafkaplay.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.AlterConfigOp.OpType;
import org.apache.kafka.clients.admin.AlterConfigsResult;
import org.apache.kafka.clients.admin.AlterConsumerGroupOffsetsResult;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.admin.CreateTopicsResult;
import org.apache.kafka.clients.admin.DeleteTopicsResult;
import org.apache.kafka.clients.admin.DescribeConfigsResult;
import org.apache.kafka.clients.admin.DescribeConsumerGroupsResult;
import org.apache.kafka.clients.admin.DescribeTopicsResult;
import org.apache.kafka.clients.admin.GroupListing;
import org.apache.kafka.clients.admin.ListConsumerGroupOffsetsResult;
import org.apache.kafka.clients.admin.ListGroupsResult;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.ListTopicsResult;
import org.apache.kafka.clients.admin.MemberAssignment;
import org.apache.kafka.clients.admin.MemberDescription;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.GroupState;
import org.apache.kafka.common.GroupType;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.TopicPartitionInfo;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.config.ConfigResource.Type;
import org.apache.kafka.common.internals.KafkaFutureImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.zave.kafkaplay.model.TopicRequest;

@ExtendWith(MockitoExtension.class)
@DisplayName("KafkaAdminServiceImpl")
class KafkaAdminServiceImplTest {

    @Mock
    private AdminClient adminClient;

    @Captor
    private ArgumentCaptor<Collection<NewTopic>> newTopicsCaptor;

    @Captor
    private ArgumentCaptor<Collection<String>> stringCollectionCaptor;

    @Captor
    private ArgumentCaptor<Collection<ConfigResource>> configResourcesCaptor;

    @Captor
    private ArgumentCaptor<Map<ConfigResource, Collection<AlterConfigOp>>> alterConfigsCaptor;

    @Captor
    private ArgumentCaptor<Map<TopicPartition, OffsetSpec>> offsetSpecsCaptor;

    private KafkaAdminServiceImpl kafkaAdminService;

    @BeforeEach
    void setUp() {
        kafkaAdminService = new KafkaAdminServiceImpl(adminClient);
    }

    private static <T> KafkaFuture<T> failedFuture(Throwable cause) {
        KafkaFutureImpl<T> future = new KafkaFutureImpl<>();
        future.completeExceptionally(cause);
        return future;
    }

    @Nested
    @DisplayName("topics")
    class Topics {

        @Test
        @DisplayName("listTopics returns topic names from AdminClient")
        void listTopics_returnsNamesFromAdminClient() throws Exception {
            ListTopicsResult listTopicsResult = mock(ListTopicsResult.class);
            when(listTopicsResult.names()).thenReturn(KafkaFuture.completedFuture(Set.of("topic-a", "topic-b")));
            when(adminClient.listTopics()).thenReturn(listTopicsResult);

            Set<String> topics = kafkaAdminService.listTopics();

            assertThat(topics).containsExactlyInAnyOrder("topic-a", "topic-b");
        }

        @Test
        @DisplayName("listTopics returns empty set when no topics exist")
        void listTopics_emptyResult_returnsEmptySet() throws Exception {
            ListTopicsResult listTopicsResult = mock(ListTopicsResult.class);
            when(listTopicsResult.names()).thenReturn(KafkaFuture.completedFuture(Set.of()));
            when(adminClient.listTopics()).thenReturn(listTopicsResult);

            Set<String> topics = kafkaAdminService.listTopics();

            assertThat(topics).isEmpty();
        }

        @Test
        @DisplayName("createTopic builds NewTopic from request and invokes AdminClient")
        void createTopic_buildsNewTopicAndCallsAdminClient() throws Exception {
            CreateTopicsResult createTopicsResult = mock(CreateTopicsResult.class);
            when(createTopicsResult.all()).thenReturn(KafkaFuture.completedFuture(null));
            when(adminClient.createTopics(newTopicsCaptor.capture())).thenReturn(createTopicsResult);

            kafkaAdminService.createTopic(new TopicRequest("my-topic", 3, (short) 2));

            NewTopic created = newTopicsCaptor.getValue().iterator().next();
            assertThat(created.name()).isEqualTo("my-topic");
            assertThat(created.numPartitions()).isEqualTo(3);
            assertThat(created.replicationFactor()).isEqualTo((short) 2);
        }

        @Test
        @DisplayName("createTopic propagates ExecutionException when future fails")
        void createTopic_whenFutureFails_propagatesExecutionException() {
            CreateTopicsResult createTopicsResult = mock(CreateTopicsResult.class);
            RuntimeException cause = new RuntimeException("broker error");
            when(createTopicsResult.all()).thenReturn(failedFuture(cause));
            when(adminClient.createTopics(newTopicsCaptor.capture())).thenReturn(createTopicsResult);

            assertThatThrownBy(() -> kafkaAdminService.createTopic(new TopicRequest("my-topic", 3, (short) 2)))
                .isInstanceOf(ExecutionException.class)
                .hasCause(cause);
        }

        @Test
        @DisplayName("describeTopic returns TopicDescription for requested topic")
        void describeTopic_returnsDescriptionForGivenTopic() throws Exception {
            TopicPartitionInfo partitionInfo = new TopicPartitionInfo(0, new Node(1, "host", 9092), List.of(), List.of());
            TopicDescription description = new TopicDescription("my-topic", false, List.of(partitionInfo));
            DescribeTopicsResult describeTopicsResult = mock(DescribeTopicsResult.class);
            when(describeTopicsResult.allTopicNames())
                .thenReturn(KafkaFuture.completedFuture(Map.of("my-topic", description)));
            when(adminClient.describeTopics(stringCollectionCaptor.capture())).thenReturn(describeTopicsResult);

            TopicDescription result = kafkaAdminService.describeTopic("my-topic");

            assertThat(result).isSameAs(description);
            assertThat(stringCollectionCaptor.getValue()).containsExactly("my-topic");
        }

        @Test
        @DisplayName("describeTopic returns null when topic is absent from response")
        void describeTopic_unknownTopic_returnsNull() throws Exception {
            DescribeTopicsResult describeTopicsResult = mock(DescribeTopicsResult.class);
            when(describeTopicsResult.allTopicNames()).thenReturn(KafkaFuture.completedFuture(Map.of()));
            when(adminClient.describeTopics(stringCollectionCaptor.capture())).thenReturn(describeTopicsResult);

            TopicDescription result = kafkaAdminService.describeTopic("missing-topic");

            assertThat(result).isNull();
            assertThat(stringCollectionCaptor.getValue()).containsExactly("missing-topic");
        }

        @Test
        @DisplayName("deleteTopic calls AdminClient.deleteTopics with topic name")
        void deleteTopic_callsAdminClientDeleteTopics() throws Exception {
            DeleteTopicsResult deleteTopicsResult = mock(DeleteTopicsResult.class);
            when(deleteTopicsResult.all()).thenReturn(KafkaFuture.completedFuture(null));
            when(adminClient.deleteTopics(stringCollectionCaptor.capture())).thenReturn(deleteTopicsResult);

            kafkaAdminService.deleteTopic("my-topic");

            assertThat(stringCollectionCaptor.getValue()).containsExactly("my-topic");
        }

        @Test
        @DisplayName("deleteTopic propagates ExecutionException when future fails")
        void deleteTopic_whenFutureFails_propagatesExecutionException() {
            DeleteTopicsResult deleteTopicsResult = mock(DeleteTopicsResult.class);
            RuntimeException cause = new RuntimeException("delete failed");
            when(deleteTopicsResult.all()).thenReturn(failedFuture(cause));
            when(adminClient.deleteTopics(stringCollectionCaptor.capture())).thenReturn(deleteTopicsResult);

            assertThatThrownBy(() -> kafkaAdminService.deleteTopic("my-topic"))
                .isInstanceOf(ExecutionException.class)
                .hasCause(cause);
        }
    }

    @Nested
    @DisplayName("consumer groups")
    class ConsumerGroups {

        @Test
        @DisplayName("listConsumerGroups maps GroupListing entries to group IDs")
        void listConsumerGroups_mapsGroupListingsToIds() throws Exception {
            GroupListing groupA = new GroupListing("group-a", Optional.of(GroupType.CLASSIC), "protocol", Optional.of(GroupState.STABLE));
            GroupListing groupB = new GroupListing("group-b", Optional.of(GroupType.CLASSIC), "protocol", Optional.of(GroupState.STABLE));
            ListGroupsResult listGroupsResult = mock(ListGroupsResult.class);
            when(listGroupsResult.all()).thenReturn(KafkaFuture.completedFuture(List.of(groupA, groupB)));
            when(adminClient.listGroups()).thenReturn(listGroupsResult);

            Set<String> groups = kafkaAdminService.listConsumerGroups();

            assertThat(groups).containsExactlyInAnyOrder("group-a", "group-b");
        }

        @Test
        @DisplayName("listConsumerGroups returns empty set when no groups exist")
        void listConsumerGroups_emptyResult_returnsEmptySet() throws Exception {
            ListGroupsResult listGroupsResult = mock(ListGroupsResult.class);
            when(listGroupsResult.all()).thenReturn(KafkaFuture.completedFuture(List.of()));
            when(adminClient.listGroups()).thenReturn(listGroupsResult);

            Set<String> groups = kafkaAdminService.listConsumerGroups();

            assertThat(groups).isEmpty();
        }

        @Test
        @DisplayName("describeConsumerGroup returns description for requested group ID")
        void describeConsumerGroup_returnsDescriptionForGroupId() throws Exception {
            MemberDescription member = new MemberDescription(
                "consumer-1", Optional.empty(), "client-1", "host-1", new MemberAssignment(Set.of()));
            ConsumerGroupDescription description = new ConsumerGroupDescription(
                "my-group", false, List.of(member), "range",
                GroupType.CLASSIC, GroupState.STABLE, new Node(1, "host", 9092),
                Set.of(), Optional.empty(), Optional.empty());

            DescribeConsumerGroupsResult describeConsumerGroupsResult = mock(DescribeConsumerGroupsResult.class);
            when(describeConsumerGroupsResult.describedGroups())
                .thenReturn(Map.of("my-group", KafkaFuture.completedFuture(description)));
            when(adminClient.describeConsumerGroups(stringCollectionCaptor.capture())).thenReturn(describeConsumerGroupsResult);

            ConsumerGroupDescription result = kafkaAdminService.describeConsumerGroup("my-group");

            assertThat(result).isSameAs(description);
            assertThat(stringCollectionCaptor.getValue()).containsExactly("my-group");
        }

        @Test
        @DisplayName("describeConsumerGroup throws NullPointerException when group is absent")
        void describeConsumerGroup_unknownGroup_throwsNullPointerException() {
            DescribeConsumerGroupsResult describeConsumerGroupsResult = mock(DescribeConsumerGroupsResult.class);
            when(describeConsumerGroupsResult.describedGroups()).thenReturn(Map.of());
            when(adminClient.describeConsumerGroups(stringCollectionCaptor.capture())).thenReturn(describeConsumerGroupsResult);

            assertThatThrownBy(() -> kafkaAdminService.describeConsumerGroup("missing-group"))
                .isInstanceOf(NullPointerException.class);
            assertThat(stringCollectionCaptor.getValue()).containsExactly("missing-group");
        }

        @Test
        @DisplayName("listConsumerGroupOffsets preserves metadata and clears leader epoch")
        void listConsumerGroupOffsets_returnsOffsetMap_preservingMetadataAndClearingLeaderEpoch() throws Exception {
            TopicPartition tp = new TopicPartition("my-topic", 0);
            OffsetAndMetadata original = new OffsetAndMetadata(100L, Optional.of(5), "meta");
            ListConsumerGroupOffsetsResult listConsumerGroupOffsetsResult = mock(ListConsumerGroupOffsetsResult.class);
            when(listConsumerGroupOffsetsResult.partitionsToOffsetAndMetadata())
                .thenReturn(KafkaFuture.completedFuture(new HashMap<>(Map.of(tp, original))));
            when(adminClient.listConsumerGroupOffsets("my-group")).thenReturn(listConsumerGroupOffsetsResult);

            Map<TopicPartition, OffsetAndMetadata> result = kafkaAdminService.listConsumerGroupOffsets("my-group");

            assertThat(result).hasSize(1);
            OffsetAndMetadata resultOffset = result.get(tp);
            assertThat(resultOffset.offset()).isEqualTo(100L);
            assertThat(resultOffset.metadata()).isEqualTo("meta");
            assertThat(resultOffset.leaderEpoch()).isEmpty();
        }

        @Test
        @DisplayName("alterConsumerGroupOffsets delegates to AdminClient with given map")
        void alterConsumerGroupOffsets_callsAdminClientWithGivenMap() throws Exception {
            TopicPartition tp = new TopicPartition("my-topic", 0);
            Map<TopicPartition, OffsetAndMetadata> offsets = Map.of(tp, new OffsetAndMetadata(5L));
            AlterConsumerGroupOffsetsResult alterResult = mock(AlterConsumerGroupOffsetsResult.class);
            when(alterResult.all()).thenReturn(KafkaFuture.completedFuture(null));
            when(adminClient.alterConsumerGroupOffsets("my-group", offsets)).thenReturn(alterResult);

            kafkaAdminService.alterConsumerGroupOffsets("my-group", offsets);

            verify(adminClient).alterConsumerGroupOffsets("my-group", offsets);
        }

        @Test
        @DisplayName("alterConsumerGroupOffsets propagates ExecutionException when future fails")
        void alterConsumerGroupOffsets_whenFutureFails_propagatesExecutionException() {
            TopicPartition tp = new TopicPartition("my-topic", 0);
            Map<TopicPartition, OffsetAndMetadata> offsets = Map.of(tp, new OffsetAndMetadata(5L));
            AlterConsumerGroupOffsetsResult alterResult = mock(AlterConsumerGroupOffsetsResult.class);
            RuntimeException cause = new RuntimeException("alter offsets failed");
            when(alterResult.all()).thenReturn(failedFuture(cause));
            when(adminClient.alterConsumerGroupOffsets("my-group", offsets)).thenReturn(alterResult);

            assertThatThrownBy(() -> kafkaAdminService.alterConsumerGroupOffsets("my-group", offsets))
                .isInstanceOf(ExecutionException.class)
                .hasCause(cause);
        }
    }

    @Nested
    @DisplayName("topic configs")
    class TopicConfigs {

        @Test
        @DisplayName("getTopicConfig returns config entry value for topic")
        void getTopicConfig_returnsConfigEntryValue() throws Exception {
            ConfigResource resource = new ConfigResource(Type.TOPIC, "my-topic");
            ConfigEntry entry = new ConfigEntry("retention.ms", "60000");
            Config config = new Config(List.of(entry));
            DescribeConfigsResult describeConfigsResult = mock(DescribeConfigsResult.class);
            when(describeConfigsResult.all()).thenReturn(KafkaFuture.completedFuture(Map.of(resource, config)));
            when(adminClient.describeConfigs(configResourcesCaptor.capture())).thenReturn(describeConfigsResult);

            String value = kafkaAdminService.getTopicConfig("my-topic", "retention.ms");

            assertThat(value).isEqualTo("60000");
            assertThat(configResourcesCaptor.getValue()).containsExactly(resource);
        }

        @Test
        @DisplayName("getTopicConfig throws NullPointerException when config key is absent")
        void getTopicConfig_missingConfigKey_throwsNullPointerException() {
            ConfigResource resource = new ConfigResource(Type.TOPIC, "my-topic");
            Config config = new Config(List.of());
            DescribeConfigsResult describeConfigsResult = mock(DescribeConfigsResult.class);
            when(describeConfigsResult.all()).thenReturn(KafkaFuture.completedFuture(Map.of(resource, config)));
            when(adminClient.describeConfigs(configResourcesCaptor.capture())).thenReturn(describeConfigsResult);

            assertThatThrownBy(() -> kafkaAdminService.getTopicConfig("my-topic", "missing.key"))
                .isInstanceOf(NullPointerException.class);
            assertThat(configResourcesCaptor.getValue()).containsExactly(resource);
        }

        @Test
        @DisplayName("alterTopicConfig builds incremental SET AlterConfigOp")
        void alterTopicConfig_buildsIncrementalAlterConfigsOp_withSetOpType() throws Exception {
            AlterConfigsResult alterConfigsResult = mock(AlterConfigsResult.class);
            when(alterConfigsResult.all()).thenReturn(KafkaFuture.completedFuture(null));
            when(adminClient.incrementalAlterConfigs(alterConfigsCaptor.capture())).thenReturn(alterConfigsResult);

            kafkaAdminService.alterTopicConfig("my-topic", "retention.ms", "60000");

            Map<ConfigResource, Collection<AlterConfigOp>> captured = alterConfigsCaptor.getValue();
            ConfigResource resource = new ConfigResource(Type.TOPIC, "my-topic");
            assertThat(captured).containsKey(resource);
            AlterConfigOp op = captured.get(resource).iterator().next();
            assertThat(op.opType()).isEqualTo(OpType.SET);
            assertThat(op.configEntry().name()).isEqualTo("retention.ms");
            assertThat(op.configEntry().value()).isEqualTo("60000");
        }

        @Test
        @DisplayName("alterTopicConfig propagates ExecutionException when future fails")
        void alterTopicConfig_whenFutureFails_propagatesExecutionException() {
            AlterConfigsResult alterConfigsResult = mock(AlterConfigsResult.class);
            RuntimeException cause = new RuntimeException("alter config failed");
            when(alterConfigsResult.all()).thenReturn(failedFuture(cause));
            when(adminClient.incrementalAlterConfigs(alterConfigsCaptor.capture())).thenReturn(alterConfigsResult);

            assertThatThrownBy(() -> kafkaAdminService.alterTopicConfig("my-topic", "retention.ms", "60000"))
                .isInstanceOf(ExecutionException.class)
                .hasCause(cause);
        }
    }

    @Nested
    @DisplayName("partition offsets")
    class PartitionOffsets {

        @Test
        @DisplayName("getOffsetInfo maps all partitions to OffsetSpec and returns results")
        void getOffsetInfo_buildsTopicPartitionToOffsetSpecMap_andReturnsResult() throws Exception {
            TopicPartition tp1 = new TopicPartition("topic-a", 0);
            TopicPartition tp2 = new TopicPartition("topic-a", 1);
            Map<TopicPartition, ListOffsetsResultInfo> expected = Map.of(
                tp1, new ListOffsetsResultInfo(100L, -1L, Optional.empty()),
                tp2, new ListOffsetsResultInfo(200L, -1L, Optional.empty())
            );
            ListOffsetsResult listOffsetsResult = mock(ListOffsetsResult.class);
            when(listOffsetsResult.all()).thenReturn(KafkaFuture.completedFuture(expected));
            when(adminClient.listOffsets(offsetSpecsCaptor.capture())).thenReturn(listOffsetsResult);
            OffsetSpec offsetSpec = OffsetSpec.latest();

            Map<TopicPartition, ListOffsetsResultInfo> result =
                kafkaAdminService.getOffsetInfo(Set.of(tp1, tp2), offsetSpec);

            assertThat(result).isEqualTo(expected);
            assertThat(offsetSpecsCaptor.getValue()).containsOnlyKeys(tp1, tp2);
            assertThat(offsetSpecsCaptor.getValue().values()).containsOnly(offsetSpec);
        }

        @Test
        @DisplayName("getOffsetInfo returns empty map for empty partition set")
        void getOffsetInfo_emptyPartitionSet_returnsEmptyMap() throws Exception {
            ListOffsetsResult listOffsetsResult = mock(ListOffsetsResult.class);
            when(listOffsetsResult.all()).thenReturn(KafkaFuture.completedFuture(Map.of()));
            when(adminClient.listOffsets(Map.of())).thenReturn(listOffsetsResult);

            Map<TopicPartition, ListOffsetsResultInfo> result =
                kafkaAdminService.getOffsetInfo(Set.of(), OffsetSpec.latest());

            assertThat(result).isEmpty();
        }
    }
}
