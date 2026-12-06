package com.zave.kafkaplay.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.admin.MemberAssignment;
import org.apache.kafka.clients.admin.MemberDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.GroupState;
import org.apache.kafka.common.GroupType;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.zave.kafkaplay.kafka.KafkaAdminService;

@ExtendWith(MockitoExtension.class)
@DisplayName("ConsumerGroupController")
class ConsumerGroupControllerTest {

    @Mock
    private KafkaAdminService kafkaAdminService;

    @Captor
    private ArgumentCaptor<Map<TopicPartition, OffsetAndMetadata>> offsetsCaptor;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new ConsumerGroupController(kafkaAdminService)).build();
    }

    @Nested
    @DisplayName("GET /api/consumerGroup/list")
    class ListConsumerGroups {

        @Test
        @DisplayName("returns 200 with consumer group IDs")
        void listConsumerGroups_returnsOkWithGroupSet() throws Exception {
            when(kafkaAdminService.listConsumerGroups()).thenReturn(Set.of("group-a", "group-b"));

            mockMvc.perform(get("/api/consumerGroup/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", containsInAnyOrder("group-a", "group-b")));
        }

        @Test
        @DisplayName("returns 400 when admin service throws an exception")
        void listConsumerGroups_serviceThrows_returnsBadRequest() throws Exception {
            when(kafkaAdminService.listConsumerGroups()).thenThrow(new RuntimeException("admin error"));

            mockMvc.perform(get("/api/consumerGroup/list"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to list consumer groups: admin error"));
        }
    }

    @Nested
    @DisplayName("GET /api/consumerGroup/describe")
    class DescribeConsumerGroup {

        @Test
        @DisplayName("returns 200 with mapped ConsumerGroupInfo and members")
        void describeConsumerGroup_existingGroup_returnsOkWithGroupInfo() throws Exception {
            MemberDescription member = new MemberDescription(
                "consumer-1", Optional.empty(), "client-1", "/127.0.0.1",
                new MemberAssignment(Set.of()), Optional.empty(), Optional.empty(), Optional.empty());
            ConsumerGroupDescription description = new ConsumerGroupDescription(
                "group-a", false, List.of(member), "range",
                GroupType.CLASSIC, GroupState.STABLE, new Node(1, "broker-1", 9092),
                Set.of(), Optional.empty(), Optional.empty());

            when(kafkaAdminService.describeConsumerGroup("group-a")).thenReturn(description);

            mockMvc.perform(get("/api/consumerGroup/describe").param("groupId", "group-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupId").value("group-a"))
                .andExpect(jsonPath("$.state").value("Stable"))
                .andExpect(jsonPath("$.members.length()").value(1))
                .andExpect(jsonPath("$.members[0].memberId").value("consumer-1"))
                .andExpect(jsonPath("$.members[0].clientId").value("client-1"))
                .andExpect(jsonPath("$.members[0].host").value("/127.0.0.1"));
        }

        @Test
        @DisplayName("returns 400 when admin service throws an exception")
        void describeConsumerGroup_serviceThrows_returnsBadRequest() throws Exception {
            when(kafkaAdminService.describeConsumerGroup("missing"))
                .thenThrow(new RuntimeException("group not found"));

            mockMvc.perform(get("/api/consumerGroup/describe").param("groupId", "missing"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to describe consumer group: group not found"));
        }
    }

    @Nested
    @DisplayName("GET /api/consumerGroup/offsets")
    class GetConsumerGroupOffsets {

        @Test
        @DisplayName("returns 200 with partition offsets and normalizes null metadata to empty string")
        void getConsumerGroupOffsets_returnsOkWithOffsetsList() throws Exception {
            Map<TopicPartition, OffsetAndMetadata> offsets = new LinkedHashMap<>();
            offsets.put(new TopicPartition("orders", 0), new OffsetAndMetadata(15L, "meta-0"));
            offsets.put(new TopicPartition("orders", 1), new OffsetAndMetadata(25L, null));

            when(kafkaAdminService.listConsumerGroupOffsets("group-a")).thenReturn(offsets);

            mockMvc.perform(get("/api/consumerGroup/offsets").param("groupId", "group-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].topic").value("orders"))
                .andExpect(jsonPath("$[0].partition").value(0))
                .andExpect(jsonPath("$[0].offset").value(15))
                .andExpect(jsonPath("$[0].metadata").value("meta-0"))
                .andExpect(jsonPath("$[1].topic").value("orders"))
                .andExpect(jsonPath("$[1].partition").value(1))
                .andExpect(jsonPath("$[1].offset").value(25))
                .andExpect(jsonPath("$[1].metadata").value(""));
        }

        @Test
        @DisplayName("returns 400 when admin service throws an exception")
        void getConsumerGroupOffsets_serviceThrows_returnsBadRequest() throws Exception {
            when(kafkaAdminService.listConsumerGroupOffsets("group-a"))
                .thenThrow(new RuntimeException("offsets unavailable"));

            mockMvc.perform(get("/api/consumerGroup/offsets").param("groupId", "group-a"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to get consumer group offsets: offsets unavailable"));
        }
    }

    @Nested
    @DisplayName("PUT /api/consumerGroup/offsets/alter")
    class AlterConsumerGroupOffsets {

        @Test
        @DisplayName("returns 200 and converts request list into TopicPartition offset map")
        void alterConsumerGroupOffsets_validRequest_returnsOk() throws Exception {
            mockMvc.perform(put("/api/consumerGroup/offsets/alter")
                    .param("groupId", "group-a")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        [
                          { "topic": "orders", "partition": 0, "offset": 100, "metadata": "reset" },
                          { "topic": "orders", "partition": 1, "offset": 200, "metadata": "" }
                        ]
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Consumer group offsets altered successfully."));

            verify(kafkaAdminService).alterConsumerGroupOffsets(eq("group-a"), offsetsCaptor.capture());
            Map<TopicPartition, OffsetAndMetadata> captured = offsetsCaptor.getValue();
            assertThat(captured)
                .hasSize(2)
                .containsEntry(new TopicPartition("orders", 0), new OffsetAndMetadata(100L, "reset"))
                .containsEntry(new TopicPartition("orders", 1), new OffsetAndMetadata(200L, ""));
        }

        @Test
        @DisplayName("returns 400 when admin service fails to alter offsets")
        void alterConsumerGroupOffsets_serviceThrows_returnsBadRequest() throws Exception {
            doThrow(new RuntimeException("group not empty"))
                .when(kafkaAdminService).alterConsumerGroupOffsets(eq("group-a"), anyMap());

            mockMvc.perform(put("/api/consumerGroup/offsets/alter")
                    .param("groupId", "group-a")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        [
                          { "topic": "orders", "partition": 0, "offset": 10, "metadata": "" }
                        ]
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to alter consumer group offsets: group not empty"));
        }
    }
}
