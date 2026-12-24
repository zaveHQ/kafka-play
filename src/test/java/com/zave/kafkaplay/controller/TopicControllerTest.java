package com.zave.kafkaplay.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartitionInfo;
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
import com.zave.kafkaplay.model.TopicRequest;

@ExtendWith(MockitoExtension.class)
@DisplayName("TopicController")
class TopicControllerTest {

    @Mock
    private KafkaAdminService kafkaAdminService;

    @Captor
    private ArgumentCaptor<TopicRequest> topicRequestCaptor;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new TopicController(kafkaAdminService)).build();
    }

    @Nested
    @DisplayName("GET /api/topic/list")
    class ListTopics {

        @Test
        @DisplayName("returns 200 with all topic names")
        void listTopics_returnsOkWithTopicSet() throws Exception {
            when(kafkaAdminService.listTopics()).thenReturn(Set.of("orders", "payments"));

            mockMvc.perform(get("/api/topic/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", containsInAnyOrder("orders", "payments")));
        }

        @Test
        @DisplayName("returns 400 when admin service throws an exception")
        void listTopics_serviceThrows_returnsBadRequest() throws Exception {
            when(kafkaAdminService.listTopics()).thenThrow(new ExecutionException("cluster unreachable", new RuntimeException()));

            mockMvc.perform(get("/api/topic/list"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to list topics: cluster unreachable"));
        }
    }

    @Nested
    @DisplayName("POST /api/topic/create")
    class CreateTopic {

        @Test
        @DisplayName("returns 200 and forwards TopicRequest to admin service")
        void createTopic_validRequest_returnsOk() throws Exception {
            mockMvc.perform(post("/api/topic/create")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {
                          "topicName": "orders",
                          "partitionCount": 3,
                          "replicationFactor": 2
                        }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Topic created successfully"))
                .andExpect(jsonPath("$.topic").value("orders"));

            verify(kafkaAdminService).createTopic(topicRequestCaptor.capture());
            TopicRequest captured = topicRequestCaptor.getValue();
            assertThat(captured.getTopicName()).isEqualTo("orders");
            assertThat(captured.getPartitionCount()).isEqualTo(3);
            assertThat(captured.getReplicationFactor()).isEqualTo((short) 2);
        }

        @Test
        @DisplayName("returns 400 when admin service fails to create topic")
        void createTopic_serviceThrows_returnsBadRequest() throws Exception {
            doThrow(new RuntimeException("topic already exists"))
                .when(kafkaAdminService).createTopic(any(TopicRequest.class));

            mockMvc.perform(post("/api/topic/create")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {
                          "topicName": "orders",
                          "partitionCount": 3,
                          "replicationFactor": 1
                        }
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to create topic: topic already exists"));
        }
    }

    @Nested
    @DisplayName("GET /api/topic/describe")
    class DescribeTopic {

        @Test
        @DisplayName("returns 200 with mapped TopicInfo and partition details")
        void describeTopic_existingTopic_returnsOkWithTopicInfo() throws Exception {
            Node broker1 = new Node(1, "broker-1", 9092);
            Node broker2 = new Node(2, "broker-2", 9092);
            TopicPartitionInfo p0 = new TopicPartitionInfo(0, broker1, List.of(broker1, broker2), List.of(broker1, broker2));
            TopicPartitionInfo p1 = new TopicPartitionInfo(1, broker2, List.of(broker2, broker1), List.of(broker2));
            TopicDescription description = new TopicDescription("orders", false, List.of(p0, p1));

            when(kafkaAdminService.describeTopic("orders")).thenReturn(description);

            mockMvc.perform(get("/api/topic/describe").param("topicName", "orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.topicName").value("orders"))
                .andExpect(jsonPath("$.partitionCount").value(2))
                .andExpect(jsonPath("$.replicationFactor").value(2))
                .andExpect(jsonPath("$.partitionDetails.length()").value(2))
                .andExpect(jsonPath("$.partitionDetails[0].partition").value(0))
                .andExpect(jsonPath("$.partitionDetails[0].leader").value(1))
                .andExpect(jsonPath("$.partitionDetails[0].replicas[0]").value(1))
                .andExpect(jsonPath("$.partitionDetails[0].replicas[1]").value(2))
                .andExpect(jsonPath("$.partitionDetails[0].isr.length()").value(2))
                .andExpect(jsonPath("$.partitionDetails[1].partition").value(1))
                .andExpect(jsonPath("$.partitionDetails[1].leader").value(2))
                .andExpect(jsonPath("$.partitionDetails[1].isr.length()").value(1));
        }

        @Test
        @DisplayName("maps null partition leader to -1")
        void describeTopic_partitionWithoutLeader_mapsLeaderToMinusOne() throws Exception {
            Node broker1 = new Node(1, "broker-1", 9092);
            TopicPartitionInfo p0 = new TopicPartitionInfo(0, null, List.of(broker1), List.of());
            TopicDescription description = new TopicDescription("offline-topic", false, List.of(p0));

            when(kafkaAdminService.describeTopic("offline-topic")).thenReturn(description);

            mockMvc.perform(get("/api/topic/describe").param("topicName", "offline-topic"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.partitionDetails[0].leader").value(-1));
        }

        @Test
        @DisplayName("returns 404 when topic description is null")
        void describeTopic_missingTopic_returnsNotFound() throws Exception {
            when(kafkaAdminService.describeTopic("missing")).thenReturn(null);

            mockMvc.perform(get("/api/topic/describe").param("topicName", "missing"))
                .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("returns 400 when admin service throws an exception")
        void describeTopic_serviceThrows_returnsBadRequest() throws Exception {
            when(kafkaAdminService.describeTopic("orders")).thenThrow(new RuntimeException("describe failed"));

            mockMvc.perform(get("/api/topic/describe").param("topicName", "orders"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to describe topic: describe failed"));
        }
    }

    @Nested
    @DisplayName("DELETE /api/topic/delete")
    class DeleteTopic {

        @Test
        @DisplayName("returns 200 and deletes the requested topic")
        void deleteTopic_existingTopic_returnsOk() throws Exception {
            mockMvc.perform(delete("/api/topic/delete").param("topicName", "orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Topic deleted successfully"))
                .andExpect(jsonPath("$.topic").value("orders"));

            verify(kafkaAdminService).deleteTopic("orders");
        }

        @Test
        @DisplayName("returns 400 when admin service fails to delete topic")
        void deleteTopic_serviceThrows_returnsBadRequest() throws Exception {
            doThrow(new RuntimeException("unknown topic"))
                .when(kafkaAdminService).deleteTopic("missing");

            mockMvc.perform(delete("/api/topic/delete").param("topicName", "missing"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to delete topic: unknown topic"));
        }
    }
}
