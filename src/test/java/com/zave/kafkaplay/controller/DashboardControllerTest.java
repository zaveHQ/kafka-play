package com.zave.kafkaplay.controller;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.zave.kafkaplay.model.RecordInfo;
import com.zave.kafkaplay.model.dashboard.OffsetRow;
import com.zave.kafkaplay.service.DashboardService;
import com.zave.kafkaplay.service.KafkaConsumerService;

@ExtendWith(MockitoExtension.class)
@DisplayName("DashboardController")
class DashboardControllerTest {

    @Mock
    private DashboardService dashboardService;

    @Mock
    private KafkaConsumerService kafkaConsumerService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
            .standaloneSetup(new DashboardController(dashboardService, kafkaConsumerService))
            .build();
    }

    @Nested
    @DisplayName("GET /api/dashboard/groups")
    class ListGroups {

        @Test
        @DisplayName("returns 200 with registered and broker consumer groups")
        void groups_returnsOkWithSet() throws Exception {
            when(dashboardService.listGroups()).thenReturn(Set.of("group-a", "group-b"));

            mockMvc.perform(get("/api/dashboard/groups"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", containsInAnyOrder("group-a", "group-b")));
        }

        @Test
        @DisplayName("returns 500 when dashboard service throws an exception")
        void groups_serviceThrows_returnsInternalServerError() throws Exception {
            when(dashboardService.listGroups()).thenThrow(new RuntimeException("kafka down"));

            mockMvc.perform(get("/api/dashboard/groups"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Failed to list consumer groups: kafka down"));
        }
    }

    @Nested
    @DisplayName("POST /api/dashboard/group")
    class CreateGroup {

        @Test
        @DisplayName("trims groupId, registers it, and returns 200")
        void createGroup_validGroupId_trimsAndRegisters() throws Exception {
            mockMvc.perform(post("/api/dashboard/group")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        { "groupId": "  my-group  " }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Consumer group registered"))
                .andExpect(jsonPath("$.groupId").value("my-group"));

            verify(dashboardService).registerGroup("my-group");
        }

        @ParameterizedTest(name = "rejects payload {0}")
        @MethodSource("com.zave.kafkaplay.controller.DashboardControllerTest#invalidGroupPayloads")
        @DisplayName("returns 400 when groupId is missing or blank")
        void createGroup_blankOrMissingGroupId_returnsBadRequest(String payload) throws Exception {
            mockMvc.perform(post("/api/dashboard/group")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("groupId is required"));

            verify(dashboardService, never()).registerGroup(anyString());
        }
    }

    @Nested
    @DisplayName("POST /api/dashboard/map")
    class MapGroupToTopic {

        @Test
        @DisplayName("trims groupId and topic, maps them, and returns 200")
        void mapGroupToTopic_validRequest_trimsAndMaps() throws Exception {
            mockMvc.perform(post("/api/dashboard/map")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        { "groupId": " group-a ", "topic": " orders " }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Group mapped to topic"));

            verify(dashboardService).mapGroupToTopic("group-a", "orders");
        }

        @ParameterizedTest(name = "rejects payload {0}")
        @MethodSource("com.zave.kafkaplay.controller.DashboardControllerTest#invalidGroupTopicPayloads")
        @DisplayName("returns 400 when groupId or topic is missing or blank")
        void mapGroupToTopic_blankFields_returnsBadRequest(String payload) throws Exception {
            mockMvc.perform(post("/api/dashboard/map")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("groupId and topic are required"));

            verify(dashboardService, never()).mapGroupToTopic(anyString(), anyString());
        }

        @Test
        @DisplayName("returns 500 when dashboard service fails to map")
        void mapGroupToTopic_serviceThrows_returnsInternalServerError() throws Exception {
            doThrow(new RuntimeException("topic missing"))
                .when(dashboardService).mapGroupToTopic("group-a", "orders");

            mockMvc.perform(post("/api/dashboard/map")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        { "groupId": "group-a", "topic": "orders" }
                        """))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Failed to map group to topic: topic missing"));
        }
    }

    @Nested
    @DisplayName("GET /api/dashboard/overview")
    class Overview {

        @Test
        @DisplayName("returns 200 with offset rows including uncommitted partitions")
        void overview_returnsOkWithOffsetRows() throws Exception {
            List<OffsetRow> rows = List.of(
                new OffsetRow("group-a", "orders", 0, 100L, 80L, 20L),
                new OffsetRow("group-a", "orders", 1, 50L, null, 50L)
            );
            when(dashboardService.overview()).thenReturn(rows);

            mockMvc.perform(get("/api/dashboard/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].groupId").value("group-a"))
                .andExpect(jsonPath("$[0].topic").value("orders"))
                .andExpect(jsonPath("$[0].partition").value(0))
                .andExpect(jsonPath("$[0].producedOffset").value(100))
                .andExpect(jsonPath("$[0].consumedOffset").value(80))
                .andExpect(jsonPath("$[0].lag").value(20))
                .andExpect(jsonPath("$[1].partition").value(1))
                .andExpect(jsonPath("$[1].consumedOffset").value(nullValue()))
                .andExpect(jsonPath("$[1].lag").value(50));
        }

        @Test
        @DisplayName("returns 500 when dashboard service throws an exception")
        void overview_serviceThrows_returnsInternalServerError() throws Exception {
            when(dashboardService.overview()).thenThrow(new RuntimeException("broker timeout"));

            mockMvc.perform(get("/api/dashboard/overview"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Failed to build overview: broker timeout"));
        }
    }

    @Nested
    @DisplayName("POST /api/dashboard/consume")
    class Consume {

        @Test
        @DisplayName("trims inputs, defaults max to 10 when omitted, and returns records and count")
        void consume_nullMax_defaultsToTen() throws Exception {
            RecordInfo recordInfo = new RecordInfo("orders", 0, 1L, 1_000L, "k1", "v1");
            when(kafkaConsumerService.consumeNext("group-a", "orders", 10)).thenReturn(List.of(recordInfo));

            mockMvc.perform(post("/api/dashboard/consume")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        { "groupId": " group-a ", "topic": " orders " }
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.records.length()").value(1))
                .andExpect(jsonPath("$.records[0].key").value("k1"))
                .andExpect(jsonPath("$.records[0].value").value("v1"));

            verify(kafkaConsumerService).consumeNext("group-a", "orders", 10);
        }

        @ParameterizedTest(name = "requested max={0} -> clamped max={1}")
        @CsvSource({
            "-5, 1",
            "0, 1",
            "1, 1",
            "25, 25",
            "1000, 1000",
            "5000, 1000"
        })
        @DisplayName("clamps max between 1 and 1000")
        void consume_clampsMaxWithinBounds(int requestedMax, int expectedMax) throws Exception {
            when(kafkaConsumerService.consumeNext("group-a", "orders", expectedMax)).thenReturn(List.of());

            mockMvc.perform(post("/api/dashboard/consume")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        { "groupId": "group-a", "topic": "orders", "max": %d }
                        """.formatted(requestedMax)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(0))
                .andExpect(jsonPath("$.records").isEmpty());

            verify(kafkaConsumerService).consumeNext("group-a", "orders", expectedMax);
        }

        @ParameterizedTest(name = "rejects payload {0}")
        @MethodSource("com.zave.kafkaplay.controller.DashboardControllerTest#invalidGroupTopicPayloads")
        @DisplayName("returns 400 when groupId or topic is missing or blank")
        void consume_blankFields_returnsBadRequest(String payload) throws Exception {
            mockMvc.perform(post("/api/dashboard/consume")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("groupId and topic are required"));

            verify(kafkaConsumerService, never()).consumeNext(anyString(), anyString(), anyInt());
        }

        @Test
        @DisplayName("returns 500 when consumer service throws an exception")
        void consume_serviceThrows_returnsInternalServerError() throws Exception {
            when(kafkaConsumerService.consumeNext("group-a", "orders", 10))
                .thenThrow(new RuntimeException("poll failed"));

            mockMvc.perform(post("/api/dashboard/consume")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        { "groupId": "group-a", "topic": "orders" }
                        """))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Failed to consume messages: poll failed"));
        }
    }

    static Stream<Arguments> invalidGroupPayloads() {
        return Stream.of(
            Arguments.of("{}"),
            Arguments.of("{\"groupId\": null}"),
            Arguments.of("{\"groupId\": \"\"}"),
            Arguments.of("{\"groupId\": \"   \"}")
        );
    }

    static Stream<Arguments> invalidGroupTopicPayloads() {
        return Stream.of(
            Arguments.of("{}"),
            Arguments.of("{\"groupId\": \"\", \"topic\": \"orders\"}"),
            Arguments.of("{\"groupId\": \"   \", \"topic\": \"orders\"}"),
            Arguments.of("{\"groupId\": \"group-a\", \"topic\": null}"),
            Arguments.of("{\"groupId\": \"group-a\", \"topic\": \"\"}"),
            Arguments.of("{\"groupId\": \"group-a\", \"topic\": \"   \"}")
        );
    }
}
