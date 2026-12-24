package com.zave.kafkaplay.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyList;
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
import com.zave.kafkaplay.service.KafkaProducerService;

@ExtendWith(MockitoExtension.class)
@DisplayName("ProducerController")
class ProducerControllerTest {

    @Mock
    private KafkaProducerService kafkaProducerService;

    @Captor
    private ArgumentCaptor<List<RecordInfo>> recordsCaptor;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new ProducerController(kafkaProducerService)).build();
    }

    @Nested
    @DisplayName("POST /api/topic/produce/single")
    class ProduceSingle {

        @Test
        @DisplayName("returns 200 with produced record metadata")
        void produceSingle_validRecord_returnsOkWithProducedRecord() throws Exception {
            RecordInfo produced = new RecordInfo("orders", 1, 42L, 1_700_000_000L, "order-1", "payload");
            when(kafkaProducerService.produce(anyList())).thenReturn(List.of(produced));

            mockMvc.perform(post("/api/topic/produce/single")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {
                          "topic": "orders",
                          "partition": 1,
                          "key": "order-1",
                          "value": "payload"
                        }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Record sent successfully"))
                .andExpect(jsonPath("$.records.length()").value(1))
                .andExpect(jsonPath("$.records[0].topic").value("orders"))
                .andExpect(jsonPath("$.records[0].partition").value(1))
                .andExpect(jsonPath("$.records[0].offset").value(42))
                .andExpect(jsonPath("$.records[0].timestamp").value(1_700_000_000L))
                .andExpect(jsonPath("$.records[0].key").value("order-1"))
                .andExpect(jsonPath("$.records[0].value").value("payload"));

            verify(kafkaProducerService).produce(recordsCaptor.capture());
            assertThat(recordsCaptor.getValue())
                .extracting(RecordInfo::getTopic, RecordInfo::getPartition, RecordInfo::getKey, RecordInfo::getValue)
                .containsExactly(tuple("orders", 1, "order-1", "payload"));
        }

        @Test
        @DisplayName("returns 400 when producer service throws an exception")
        void produceSingle_serviceThrows_returnsBadRequest() throws Exception {
            when(kafkaProducerService.produce(anyList())).thenThrow(new RuntimeException("broker down"));

            mockMvc.perform(post("/api/topic/produce/single")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {
                          "topic": "orders",
                          "key": "k1",
                          "value": "v1"
                        }
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to send record: broker down"));
        }
    }

    @Nested
    @DisplayName("POST /api/topic/produce/multiple")
    class ProduceMultiple {

        @Test
        @DisplayName("returns 200 with all produced records in order")
        void produceMultiple_validRecords_returnsOkWithProducedRecords() throws Exception {
            List<RecordInfo> produced = List.of(
                new RecordInfo("orders", 0, 10L, 1_000L, "k1", "v1"),
                new RecordInfo("orders", 1, 20L, 2_000L, "k2", "v2")
            );
            when(kafkaProducerService.produce(anyList())).thenReturn(produced);

            mockMvc.perform(post("/api/topic/produce/multiple")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        [
                          { "topic": "orders", "partition": 0, "key": "k1", "value": "v1" },
                          { "topic": "orders", "partition": 1, "key": "k2", "value": "v2" }
                        ]
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Records sent successfully"))
                .andExpect(jsonPath("$.records.length()").value(2))
                .andExpect(jsonPath("$.records[0].key").value("k1"))
                .andExpect(jsonPath("$.records[0].offset").value(10))
                .andExpect(jsonPath("$.records[1].key").value("k2"))
                .andExpect(jsonPath("$.records[1].offset").value(20));

            verify(kafkaProducerService).produce(recordsCaptor.capture());
            assertThat(recordsCaptor.getValue())
                .extracting(RecordInfo::getTopic, RecordInfo::getPartition, RecordInfo::getKey, RecordInfo::getValue)
                .containsExactly(
                    tuple("orders", 0, "k1", "v1"),
                    tuple("orders", 1, "k2", "v2")
                );
        }

        @Test
        @DisplayName("returns 200 with empty records list when input array is empty")
        void produceMultiple_emptyList_returnsOkWithEmptyRecords() throws Exception {
            when(kafkaProducerService.produce(anyList())).thenReturn(List.of());

            mockMvc.perform(post("/api/topic/produce/multiple")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("[]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Records sent successfully"))
                .andExpect(jsonPath("$.records").isEmpty());

            verify(kafkaProducerService).produce(recordsCaptor.capture());
            assertThat(recordsCaptor.getValue()).isEmpty();
        }

        @Test
        @DisplayName("returns 400 when producer service throws an exception")
        void produceMultiple_serviceThrows_returnsBadRequest() throws Exception {
            when(kafkaProducerService.produce(anyList())).thenThrow(new RuntimeException("batch failed"));

            mockMvc.perform(post("/api/topic/produce/multiple")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        [
                          { "topic": "orders", "key": "k1", "value": "v1" }
                        ]
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Failed to send records: batch failed"));
        }
    }
}
