package com.zave.kafkaplay.model.dashboard;

/**
 * One row of the dashboard: produced offset is the partition's log-end offset,
 * consumed offset is the group's committed offset (null if nothing committed yet).
 */
public record OffsetRow(
        String groupId,
        String topic,
        int partition,
        long producedOffset,
        Long consumedOffset,
        long lag) {
}
