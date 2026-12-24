package com.zave.kafkaplay.model.dashboard;

public record GroupTopicRequest(String groupId, String topic, Integer max) {
}
