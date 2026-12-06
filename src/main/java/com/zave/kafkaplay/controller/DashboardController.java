package com.zave.kafkaplay.controller;

import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.zave.kafkaplay.model.RecordInfo;
import com.zave.kafkaplay.model.dashboard.GroupTopicRequest;
import com.zave.kafkaplay.service.DashboardService;
import com.zave.kafkaplay.service.KafkaConsumerService;

@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private static final int DEFAULT_MAX = 10;
    private static final int MAX_LIMIT = 1000;

    private final DashboardService dashboardService;
    private final KafkaConsumerService kafkaConsumerService;

    public DashboardController(DashboardService dashboardService, KafkaConsumerService kafkaConsumerService) {
        this.dashboardService = dashboardService;
        this.kafkaConsumerService = kafkaConsumerService;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    // 400: the caller sent an invalid request
    private static ResponseEntity<Map<String, String>> error(String message) {
        return ResponseEntity.badRequest().body(Map.of("error", message));
    }

    // 500: the request was valid but the server/Kafka failed to fulfil it
    private static ResponseEntity<Map<String, String>> serverError(String message) {
        return ResponseEntity.internalServerError().body(Map.of("error", message));
    }

    @GetMapping("/groups")
    public ResponseEntity<?> groups() {
        try {
            return ResponseEntity.ok(dashboardService.listGroups());
        } catch (Exception e) {
            return serverError("Failed to list consumer groups: " + e.getMessage());
        }
    }

    @PostMapping("/group")
    public ResponseEntity<?> createGroup(@RequestBody GroupTopicRequest request) {
        if (blank(request.groupId())) {
            return error("groupId is required");
        }
        dashboardService.registerGroup(request.groupId().trim());
        return ResponseEntity.ok(Map.of("message", "Consumer group registered", "groupId", request.groupId().trim()));
    }

    @PostMapping("/map")
    public ResponseEntity<?> mapGroupToTopic(@RequestBody GroupTopicRequest request) {
        if (blank(request.groupId()) || blank(request.topic())) {
            return error("groupId and topic are required");
        }
        try {
            dashboardService.mapGroupToTopic(request.groupId().trim(), request.topic().trim());
            return ResponseEntity.ok(Map.of("message", "Group mapped to topic"));
        } catch (Exception e) {
            return serverError("Failed to map group to topic: " + e.getMessage());
        }
    }

    @GetMapping("/overview")
    public ResponseEntity<?> overview() {
        try {
            return ResponseEntity.ok(dashboardService.overview());
        } catch (Exception e) {
            return serverError("Failed to build overview: " + e.getMessage());
        }
    }

    @PostMapping("/consume")
    public ResponseEntity<?> consume(@RequestBody GroupTopicRequest request) {
        if (blank(request.groupId()) || blank(request.topic())) {
            return error("groupId and topic are required");
        }
        int max = request.max() == null ? DEFAULT_MAX : Math.max(1, Math.min(request.max(), MAX_LIMIT));
        try {
            List<RecordInfo> records = kafkaConsumerService.consumeNext(request.groupId().trim(), request.topic().trim(), max);
            return ResponseEntity.ok(Map.of("records", records, "count", records.size()));
        } catch (Exception e) {
            return serverError("Failed to consume messages: " + e.getMessage());
        }
    }
}
