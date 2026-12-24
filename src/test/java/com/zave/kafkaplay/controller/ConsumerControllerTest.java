package com.zave.kafkaplay.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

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

import com.zave.kafkaplay.model.RecordInfo;
import com.zave.kafkaplay.model.consumergroup.ConsumeRequest;
import com.zave.kafkaplay.service.KafkaConsumerService;

@ExtendWith(MockitoExtension.class)
@DisplayName("ConsumerController")
class ConsumerControllerTest {

    @Mock
    private KafkaConsumerService kafkaConsumerService;

    @Captor
    private ArgumentCaptor<ConsumeRequest> requestCaptor;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new ConsumerController(kafkaConsumerService)).build();
    }

    @Nested
    @DisplayName("POST /api/consumer/consume/single")
    class ConsumeSingle {

        @Test
        @DisplayName("sets endOffset equal to startOffset and returns the first consumed record")
        void consumeSingle_recordFound_setsEndOffsetAndReturnsOk() throws Exception {
            RecordInfo recordInfo = new RecordInfo("events", 2, 5L, 1_500L, "k1", "v1");
            when(kafkaConsumerService.consumeRecords(any(ConsumeRequest.class))).thenReturn(List.of(recordInfo));

            mockMvc.perform(post("/api/consumer/consume/single")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {
                          "topic": "events",
                          "partition": 2,
                          "groupId": "group-a",
                          "startOffset": 5,
                          "endOffset": 99,
                          "commitNeeded": true
                        }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.record.topic").value("events"))
                .andExpect(jsonPath("$.record.partition").value(2))
                .andExpect(jsonPath("$.record.offset").value(5))
                .andExpect(jsonPath("$.record.key").value("k1"))
                .andExpect(jsonPath("$.record.value").value("v1"));

            verify(kafkaConsumerService).consumeRecords(requestCaptor.capture());
            ConsumeRequest captured = requestCaptor.getValue();
            assertThat(captured.getTopic()).isEqualTo("events");
            assertThat(captured.getPartition()).isEqualTo(2);
            assertThat(captured.getGroupId()).isEqualTo("group-a");
            assertThat(captured.getStartOffset()).isEqualTo(5L);
            assertThat(captured.getEndOffset()).isEqualTo(5L);
            assertThat(captured.isCommitNeeded()).isTrue();
        }

        @Test
        @DisplayName("returns 400 when no records are returned")
        void consumeSingle_emptyResult_returnsBadRequest() throws Exception {
            when(kafkaConsumerService.consumeRecords(any(ConsumeRequest.class))).thenReturn(List.of());

            mockMvc.perform(post("/api/consumer/consume/single")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {
                          "topic": "events",
                          "partition": 0,
                          "groupId": "group-a",
                          "startOffset": 10,
                          "commitNeeded": false
                        }
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", startsWith("Failed to consume messages:")));
        }

        @Test
        @DisplayName("returns 400 when consumer service throws an exception")
        void consumeSingle_serviceThrows_returnsBadRequest() throws Exception {
            when(kafkaConsumerService.consumeRecords(any(ConsumeRequest.class)))
                .thenThrow(new RuntimeException("poll timeout"));

            mockMvc.perform(post("/api/consumer/consume/single")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {
                          "topic": "events",
                          "partition": 0,
                          "groupId": "group-a",
                          "startOffset": 0,
                          "commitNeeded": false
                        }
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to consume messages: poll timeout"));
        }
    }

    @Nested
    @DisplayName("POST /api/consumer/consume/range")
    class ConsumeRange {

        @Test
        @DisplayName("returns 200 with consumed records and count preserving request bounds")
        void consumeRange_recordsFound_returnsOkWithRecordsAndCount() throws Exception {
            List<RecordInfo> records = List.of(
                new RecordInfo("events", 0, 1L, 1_000L, "k1", "v1"),
                new RecordInfo("events", 0, 2L, 2_000L, "k2", "v2")
            );
            when(kafkaConsumerService.consumeRecords(any(ConsumeRequest.class))).thenReturn(records);

            mockMvc.perform(post("/api/consumer/consume/range")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {
                          "topic": "events",
                          "partition": 0,
                          "groupId": "group-a",
                          "startOffset": 1,
                          "endOffset": 2,
                          "commitNeeded": false
                        }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.records.length()").value(2))
                .andExpect(jsonPath("$.records[0].offset").value(1))
                .andExpect(jsonPath("$.records[0].value").value("v1"))
                .andExpect(jsonPath("$.records[1].offset").value(2))
                .andExpect(jsonPath("$.records[1].value").value("v2"));

            verify(kafkaConsumerService).consumeRecords(requestCaptor.capture());
            ConsumeRequest captured = requestCaptor.getValue();
            assertThat(captured.getTopic()).isEqualTo("events");
            assertThat(captured.getPartition()).isZero();
            assertThat(captured.getGroupId()).isEqualTo("group-a");
            assertThat(captured.getStartOffset()).isEqualTo(1L);
            assertThat(captured.getEndOffset()).isEqualTo(2L);
            assertThat(captured.isCommitNeeded()).isFalse();
        }

        @Test
        @DisplayName("returns 200 with empty list and zero count when no records match range")
        void consumeRange_noRecords_returnsOkWithZeroCount() throws Exception {
            when(kafkaConsumerService.consumeRecords(any(ConsumeRequest.class))).thenReturn(List.of());

            mockMvc.perform(post("/api/consumer/consume/range")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {
                          "topic": "events",
                          "partition": 0,
                          "groupId": "group-a",
                          "startOffset": 100,
                          "endOffset": 105,
                          "commitNeeded": false
                        }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(0))
                .andExpect(jsonPath("$.records").isEmpty());
        }

        @Test
        @DisplayName("returns 400 when consumer service throws an exception")
        void consumeRange_serviceThrows_returnsBadRequest() throws Exception {
            when(kafkaConsumerService.consumeRecords(any(ConsumeRequest.class)))
                .thenThrow(new RuntimeException("invalid offset"));

            mockMvc.perform(post("/api/consumer/consume/range")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {
                          "topic": "events",
                          "partition": 0,
                          "groupId": "group-a",
                          "startOffset": 5,
                          "endOffset": 1,
                          "commitNeeded": false
                        }
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to consume messages: invalid offset"));
        }
    }
}
